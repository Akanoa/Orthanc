# 0021: Agent-Git Interaction

**Status**: Accepted
**Date**: 2026-02-14
**Feature**: 008-agent-git-interaction
**Depends on**: ADR-0012 (Communication Channels), ADR-0013 (Uruk Execution Model), ADR-0014 (Task State and Working Memory), ADR-0015 (Capability Model), ADR-0017 (Node Enrollment), ADR-0018 (Node-to-Control-Plane Communication), ADR-0020 (Human-Workflow Interaction)

## Context

ADR-0012 established a dual-channel architecture: a **text channel**
for orders, responses, and status messages, and a **git channel**
for commits, branches, merges, and tags. The interaction matrix
(ADR-0012 §Interaction Matrix) shows every agent role using the git
channel — Architects commit specs, Developers commit code, Merge
Masters merge branches. However, ADR-0012 only declared the git
channel's existence; it did not define:

- How a Uruk obtains a git working directory on its node.
- How git credentials reach the Uruk without leaking into AI working
  memory (ADR-0014) or prompt context (ADR-0019).
- How concurrent agents commit to the same feature branch without
  corrupting history.
- How merges to protected branches are serialized and authorized.
- Which git library or tool the Rust node agent uses for operations.

ADR-0015 defined `git_commit` and `git_read` as built-in capabilities
with the `Capability` trait signature, but did not specify their
operational semantics — the clone strategy, divergence handling,
scope enforcement, or credential injection mechanism.

This ADR fills those gaps. It formalizes the operational protocols
for all git operations, extends the Protobuf contracts with a new
`orthanc.git.v1` package, and defines backward-compatible extensions
to existing `orthanc.uruk.v1` messages.

**Functional requirements addressed**: FR-001 through FR-016 (see
feature spec `specs/008-agent-git-interaction/spec.md`).

**Success criteria**: SC-001 through SC-007.

## Decision

### §1 — GitWorkspace Provisioning

Each Uruk requires an isolated git working directory to perform
repository operations. Since Uruks are distributed across nodes
that do not share filesystems, each workspace is a full `git clone`.

**Clone strategy by capability grade** (ADR-0010):

| Grade | Role Examples | Clone Depth | Rationale |
|-------|--------------|-------------|-----------|
| Executor | Developer | Shallow (`--depth 1`) | Minimizes bandwidth and disk; executor tasks are scoped, short-lived |
| Organizer | Architect, Merge Master | Full (no depth limit) | Needs history for rebase, merge, branch management, log inspection |

**Provisioning sequence** (lazy, on first git capability invocation):

```
1. Uruk spawned — state: UNPROVISIONED (no workspace yet)
2. AI agent invokes git_read or git_commit capability
3. Capability checks for existing workspace:
   a. If absent → transition to CLONING
   b. git clone [--depth 1] --branch <branch> <url> <path>
   c. git checkout <commit_ref>  (if specific commit requested)
   d. Transition to READY
4. Subsequent git operations reuse the existing workspace
```

Lazy provisioning avoids wasting time and disk for Uruks that never
execute git operations (e.g., a Uruk performing only AI analysis).

**Workspace configuration** is delivered via `WorkspaceConfig`
(field 20 on `AssignTaskRequest`):

```protobuf
message WorkspaceConfig {
  string repository_url = 1;  // Credential-free URL
  string branch = 2;          // Branch to check out
  string commit_ref = 3;      // Specific commit (or empty = HEAD)
  uint32 clone_depth = 4;     // 0 = full, 1 = shallow
  FileScope file_scope = 5;   // Writable path globs
}
```

**Workspace lifecycle** is tied to the Uruk, not to individual
tasks. Organizer Uruks (Architect, Analyst) are long-lived per the
dual-mode lifecycle defined in ADR-0013 and retain their workspace
across task assignments, updating the checked-out branch as
assignments change. Executor Uruks are task-scoped (ADR-0013) and
have their workspace cleaned up when the Uruk exits — the entire
filesystem is torn down along with the Uruk process.

**Shallow clone deepening**: When an executor Uruk needs history
(e.g., for rebase after divergence detection), the workspace
transitions to DEEPENING and runs `git fetch --deepen=<N>` or
`git fetch --unshallow`. The depth is increased incrementally
to minimize bandwidth.

### §2 — Git Library Strategy

The Rust node agent uses a **hybrid approach**: `git2-rs` (libgit2
Rust bindings) for local repository inspection, and the `git` CLI
(via `std::process::Command`) for network and complex operations.

**Rationale**: Production Rust tools are converging on this pattern.
Jujutsu (jj) is actively migrating network operations from git2 to
subprocess git because libgit2 has critical limitations:

- **Shallow clones**: Not supported by git2-rs clone API.
- **Credential handling**: git2-rs does not integrate with
  `git-credential` helpers, SSH config, or OS keystores. Jujutsu's
  #1 bug report is "push does not work" due to libgit2 auth issues.
- **Rebase/merge correctness**: libgit2 produces different results
  from git CLI on renamed-vs-added file conflicts. GitLab describes
  libgit2 as "a simplified approximation of the reference
  implementation."
- **Network performance**: Clone is ~2.5x slower than git CLI for
  large repos.

git2-rs excels at type-safe, in-process local operations without
process spawn overhead.

| Operation | Library |
|-----------|---------|
| Clone, Fetch, Push | git CLI |
| Rebase, Merge | git CLI |
| Read file at ref | git2-rs |
| Diff, Status | git2-rs |
| Commit (local) | git2-rs |
| Branch listing | git2-rs |
| Log, Blame | git2-rs |

**Runtime dependency**: `git >= 2.30` must be available on PATH on
every node agent. This is a reasonable requirement — all target
environments (Linux servers, containers) have git installed.

**Future**: Gitoxide (gix) is a pure-Rust reimplementation being
adopted by Cargo. It is not yet production-ready for all operations.
Revisit in 12–18 months.

### §3 — Commit Capability (`git_commit`)

The `git_commit` capability is an executor-grade built-in capability
(ADR-0015) that stages specified files, creates a commit with a
structured message, and pushes to the task's assigned branch.

**Structured commit message format** (FR-002, SC-001):

```
[orthanc] <summary line>

task_id: <uuid>
correlation_id: <uuid>
agent_role: <developer|architect|merge_master>
step: <step_number>
```

Every commit is traceable to a specific task and step. The control
plane can reconstruct the full commit history for any task by
querying the observability stream for `GitOperationEvent` records
matching the `task_id`.

**FileScope enforcement** (FR-003): Before staging files, the
capability validates that every modified file path matches at least
one `allowed_paths` glob and does not match any `denied_paths` glob
in the task's `FileScope`. Denied paths take precedence. Files
outside scope are rejected with a `CapabilityError::InvalidInput`,
and the commit is not created.

**Stage-commit-push sequence**:

```
1. Validate modified files against FileScope
2. git add <files>           (via git2-rs)
3. git commit -m <message>   (via git2-rs)
4. git push origin <branch>  (via git CLI, with GIT_ASKPASS)
5. Record commit SHA in StepCompletionReport.git_result (field 7)
6. Emit GitOperationEvent to observability stream
```

If the push fails due to divergence, the capability enters the
divergence handling flow (§4).

**Commit SHA linkage** (FR-015): The `GitStepResult` message
(field 7 on `StepCompletionReport`) links the commit SHA and
modified file list to the task step:

```protobuf
message GitStepResult {
  string commit_sha = 1;
  repeated string modified_files = 2;
  string branch = 3;
}
```

### §4 — Divergence Handling

When a push fails because the remote branch has advanced (another
agent committed first), the system uses a **fetch + rebase**
strategy (FR-004, SC-002, SC-006):

```
1. git fetch origin <branch>
2. Detect divergence: local HEAD != remote HEAD
3. If shallow clone: git fetch --deepen as needed for rebase
4. git rebase origin/<branch>
   a. If rebase succeeds (no conflicts):
      git push origin <branch>
      Record was_rebased=true in CommitDetails
   b. If rebase fails (content conflicts):
      git rebase --abort
      Escalate to parent organizer with conflict_files list
      Task transitions to WAITING (ADR-0014)
      Emit GitOperationEvent with CONFLICT_ESCALATED outcome
```

**Why rebase over merge commits**: Rebase produces a linear history
on feature branches, which is easier to reason about for both
agents and humans reviewing the branch. Merge commits create
diamond-shaped histories that complicate `git log` and `git blame`.

**Escalation**: When rebase encounters content conflicts that
cannot be auto-resolved, the conflict is a signal that two agents'
file scopes overlap in a way the organizer did not anticipate. The
organizer must resolve the conflict by choosing one version, merging
manually, or re-scoping the tasks. The resolved state is committed
and both agents are notified to continue from the resolved state.

### §5 — Credential Injection

Git credentials (HTTPS tokens, SSH keys) must reach the Uruk's git
operations without appearing in AI working memory, process
environment, logs, or checkpoint state (FR-012, SC-005).

**Threat model**:

| Vector | Risk | Mitigation |
|--------|------|------------|
| AI working memory | Critical | Credentials in `CapabilityContext`, never serialized |
| Process environment | High | `GIT_ASKPASS` broker, not env vars |
| Process listing | High | No credentials in command-line arguments |
| Disk persistence | Medium | `memfd_create` for SSH keys, no file writes |
| Logs | Medium | `GIT_TRACE=0`, no credential-embedded URLs |
| Checkpoint state | Medium | `CredentialProvider` is not `Serialize` |

**HTTPS token injection** — `GIT_ASKPASS` + Unix socket broker:

```
┌──────────────────────────────────────────────────────┐
│ Node Agent                                            │
│  ┌────────────────────┐                               │
│  │ Credential Broker   │ Holds tokens in memory       │
│  │ (Unix socket server)│ per Uruk, per task           │
│  └─────────┬──────────┘                               │
│            │ socket: /tmp/orthanc-cred-{uruk_id}      │
│            │ perms: 0600 (owner-only)                 │
│  ┌─────────┴──────────┐                               │
│  │ Uruk Process        │                               │
│  │  GIT_ASKPASS ───────┼──> askpass helper ──┐        │
│  │  git push ──────────┼──> git calls        │        │
│  │                     │    askpass ──────────┘        │
│  │  AI Agent (ReAct)   │ NEVER sees credentials       │
│  └─────────────────────┘                               │
└──────────────────────────────────────────────────────┘
```

The `askpass` helper is a minimal binary that connects to the
broker's Unix socket, retrieves the token, and prints it to stdout.
The helper path (not a secret) is set as `GIT_ASKPASS` only on
git process commands — not in the Uruk's global environment.

**SSH key injection** — per-Uruk `ssh-agent`:

For SSH-authenticated repositories, the node agent spawns a
dedicated `ssh-agent` instance per Uruk. The private key is loaded
via `memfd_create()` (anonymous in-memory file descriptor, never
touches filesystem). `SSH_AUTH_SOCK` is set only on git CLI
commands.

**Credential delivery** — `CredentialService` RPC:

Credentials are delivered from the control plane to the node agent
via a dedicated `ProvisionCredentials` gRPC RPC on the existing
mTLS channel (ADR-0017/0018). This RPC is called **before**
`AssignTask`, so credentials are never embedded in the task
assignment message (which is logged, checkpointed, and enters
working memory).

```protobuf
service CredentialService {
  rpc ProvisionCredentials(ProvisionCredentialsRequest)
      returns (ProvisionCredentialsResponse);
  rpc RenewCredentials(RenewCredentialsRequest)
      returns (RenewCredentialsResponse);
  rpc RevokeCredentials(RevokeCredentialsRequest)
      returns (RevokeCredentialsResponse);
}
```

**Credential rotation**: A background Tokio task in the credential
broker monitors `expires_at` for each credential. Proactive renewal
triggers at 80% lifetime (e.g., 48 minutes for GitHub App's 1-hour
installation tokens). Reactive renewal occurs on auth failure
(HTTP 401/403) via the `RenewCredentials` RPC.

**Memory safety**: All credential values use the `secrecy` crate
(`SecretString` with `Zeroize` on drop), ensuring credentials are
wiped from memory when no longer needed. For SSH key material,
`memfd_secret()` (Linux 5.14+) provides additional isolation by
removing the memory region from kernel page tables.

### §6 — FileScope Enforcement

Every task assignment includes a `FileScope` (delivered via
`WorkspaceConfig.file_scope`) that defines which files the agent
is permitted to modify on its assigned branch (FR-003, FR-009).

**Scope structure**:

```protobuf
message FileScope {
  repeated string allowed_paths = 1;  // Writable globs
  repeated string denied_paths = 2;   // Deny overrides
}
```

**Evaluation rules**:

1. A file path is **writable** if it matches at least one
   `allowed_paths` glob.
2. A file path is **denied** if it matches any `denied_paths`
   glob, regardless of `allowed_paths` matches (deny overrides).
3. If a file is neither allowed nor denied, it is **read-only**
   for that agent's task.

**Enforcement point**: FileScope is checked **before staging**
in the `git_commit` capability (§3, step 1). The capability
collects all modified file paths (via `git2-rs` status/diff),
validates each against the scope, and rejects the entire commit
if any file violates the scope. This is a fail-closed design —
no partial commits are created.

**Scope assignment**: The organizer agent (Architect) assigns
file scopes when decomposing a feature into sub-tasks. The
organizer is responsible for ensuring that scopes across
concurrent agents on the same branch do not overlap for mutable
files. Shared read-only files (e.g., `package.json`,
`Cargo.lock`) can appear in multiple agents' allowed paths as
long as the organizer coordinates write access.

**Per-task, not per-workspace**: FileScope is received with each
task assignment. For organizer Uruks (ADR-0013, long-lived mode)
that handle multiple tasks sequentially, the scope updates with
each new `AssignTaskRequest`. The previous scope is replaced, not
merged.

**Violation handling**: A scope violation produces a
`CapabilityError::InvalidInput` with the list of out-of-scope
paths. The error is reported to the AI agent, which can adjust
its file modifications and retry. The violation is also logged
as a `GitOperationEvent` with outcome `FAILED` for audit.

### §7 — Concurrent Commit Coordination

Multiple agents working on the same feature branch is the
primary collaboration pattern in Orthanc's "virtual company"
model (FR-009, SC-002, SC-006). The system relies on three
complementary mechanisms:

**1. FileScope partitioning** (preventive):

The organizer assigns non-overlapping file scopes to concurrent
agents on the same branch. Agent A writes `src/auth/**`, Agent B
writes `src/api/**`. Since their write sets are disjoint,
concurrent commits cannot produce content conflicts. This is the
primary coordination mechanism and the common case.

**2. Fetch + rebase** (reactive, non-conflicting):

Even with disjoint file scopes, concurrent pushes to the same
branch create divergence (one push advances the remote while
the other's local state is stale). The divergence handling
protocol (§4) resolves this: the second agent fetches, rebases
its commit on top of the first agent's commit, and pushes. Since
the file sets are disjoint, the rebase always auto-resolves.

**3. Organizer escalation** (conflicting):

When file scopes overlap (intentionally or accidentally) and
both agents modify the same file, the rebase produces a content
conflict. The system detects this, aborts the rebase, and
escalates to the parent organizer with the list of conflicting
files. The organizer resolves the conflict by:

- Choosing one agent's version (e.g., "Agent A's change takes
  precedence")
- Manually merging the conflicting sections
- Re-scoping the tasks to eliminate the overlap

The resolved state is committed by the organizer, and both
agents are notified to pull the resolved state before continuing.

**Ordering guarantees**: The system does not guarantee a specific
commit order among concurrent agents. The branch history reflects
the order in which pushes succeed (after any rebases). This is
acceptable because:

- File scopes ensure semantic independence of concurrent changes.
- The structured commit messages (§3) provide full traceability
  regardless of commit order.
- The observability stream (§12) records the causal ordering
  (which agent committed first, which was rebased).

### §8 — Merge Capability (`git_merge`)

The `git_merge` capability is an organizer-grade built-in
capability (ADR-0015) available to Merge Master agents. It
merges a source branch into a target branch following the
project's configured merge strategy (FR-007, FR-014).

**Merge strategy configuration** (per-project via `BranchPolicy`):

| Strategy | Behavior | Use Case |
|----------|----------|----------|
| `FAST_FORWARD` | ff-only; fails if not possible | Linear history enforcement |
| `MERGE_COMMIT` | Always creates a merge commit | Explicit integration points |
| `SQUASH` | Squash all source commits into one | Clean target history |

The strategy is set per-project in `BranchPolicy`, with separate
configurations for protected (`protected_merge_strategy`) and
non-protected (`default_merge_strategy`) branches.

**Merge flow via `MergeCoordinationService`**:

```
1. Merge Master invokes git_merge capability
2. Capability sends RequestMerge RPC to control plane
3. Control plane validates MergePreChecks:
   a. all_tasks_complete = true
   b. no_conflicts = true (dry-run merge check)
   c. branch_up_to_date = true (source rebased on target)
4. If target is protected branch:
   a. State → PENDING_AUTHORIZATION
   b. Control plane creates InteractionRequest (ADR-0020)
   c. Human approves or rejects
   d. If rejected → State → CANCELLED, return to Merge Master
5. Control plane acquires target branch lock
   a. State → MERGING
   b. If lock held → wait with timeout (30s default)
6. Control plane returns MERGING to node agent
7. Node agent executes git merge (via git CLI):
   a. git fetch origin <target>
   b. git checkout <target>
   c. git merge [--ff-only|--no-ff|--squash] <source>
   d. git push origin <target>
8. Node agent sends ReportMergeResult RPC
   a. Success → State → COMPLETED, lock released
   b. Failure → State → FAILED, lock released, error reported
9. GitOperationEvent emitted with MergeDetails
```

**Pre-merge checks** (`MergePreChecks`): Before requesting a
merge, the Merge Master verifies that all tasks on the source
branch are complete and no unresolved conflicts exist. Incomplete
tasks block the merge request. The control plane validates these
checks server-side — the Merge Master's self-report is verified
against the task state in PostgreSQL.

**Same-target serialization** (Edge Case #6, research R-004):
Concurrent merges to the same target branch are serialized via
a control-plane distributed lock. The lock is implemented as a
Pekko `ClusterSingleton` actor per target branch
(`MergeLockActor`). The lock is acquired as part of the
`RequestMerge` RPC and released when `ReportMergeResult` is
received (or on timeout). This prevents race conditions where
two merges interleave their fetch-merge-push sequences.

### §9 — Branch Protection

Protected branches (e.g., `main`, `release/*`) have additional
enforcement rules that prevent unauthorized modifications
(FR-008, SC-004).

**Protection rules** (configured via `BranchPolicy.protected_branches`):

1. **No direct commits**: The `git_commit` capability rejects
   pushes to branches matching any protected pattern. This is
   enforced at the capability level (before the push) and at
   the control plane level (the node agent reports the target
   branch in `GitOperationEvent`; the control plane flags
   violations).

2. **No non-fast-forward pushes**: Force pushes to protected
   branches are rejected. The git CLI command never includes
   `--force` for protected branch operations.

3. **Merge requires authorization**: Merges to protected
   branches trigger an ADR-0020 `InteractionRequest` with type
   `AUTHORIZATION`. The human reviewer sees the source branch,
   the list of commits, the merge strategy, and the pre-check
   results. The merge proceeds only after `APPROVED` status.

4. **Merge strategy enforcement**: Protected branches use the
   `protected_merge_strategy` from `BranchPolicy`, which may
   differ from the default strategy. For example, a project
   might use squash merges for feature branches but merge
   commits for releases.

**Authorization flow** (integrates with ADR-0020):

```
MergeCoordinationService.RequestMerge
  → Control plane detects target is protected
  → Creates InteractionRequest {
      type: AUTHORIZATION,
      context: { source_branch, commits, strategy, pre_checks },
      urgency: NORMAL
    }
  → Returns PENDING_AUTHORIZATION + interaction_id
  → Human reviews via interaction channel (ADR-0020)
  → On APPROVED: control plane acquires merge lock, returns MERGING
  → On REJECTED: control plane returns CANCELLED with reason
```

**Policy violation logging**: Any attempt to bypass branch
protection (direct commit to protected branch, force push) is
logged as a `GitOperationEvent` with outcome `FAILED` and a
descriptive error. The control plane can alert on repeated
violations as a potential misconfiguration or security issue.

### §10 — Branch Management (`git_branch`)

The `git_branch` capability is gated by the `create_branch`
permission (ADR-0011), which is granted to Developer, Merge Master,
and Architect roles. Any agent with this permission can create,
list, and manage feature branches (FR-006, FR-016).

**Branch creation**:

```
1. Architect invokes git_branch with action=CREATE
2. Capability validates branch name against BranchPolicy.naming_convention
   a. Pattern: "feat/{task_id}-{description}" (configurable)
   b. Reject names that don't match the pattern
3. git checkout -b <branch_name> <base_branch> (via git CLI)
4. git push -u origin <branch_name>
5. Emit GitOperationEvent with BranchCreateDetails
```

**Naming convention enforcement**: Branch names are validated
against the `naming_convention` pattern in `BranchPolicy` before
creation. The pattern supports placeholders (`{task_id}`,
`{description}`, `{agent_role}`) that are substituted from the
task context. Names that don't match are rejected with
`CapabilityError::InvalidInput`.

**Branch lifecycle after merge** (FR-016): After a successful
merge (§8), the source branch lifecycle is governed by
`BranchPolicy.branch_lifecycle`:

| Policy | Action |
|--------|--------|
| `DELETE_AFTER_MERGE` | `git push origin --delete <branch>` immediately after merge |
| `ARCHIVE_AFTER_MERGE` | Rename to `archive/<branch>` via push + delete of original |
| `RETAIN` | No action; branch remains indefinitely |

The lifecycle action is executed by the Merge Master as the final
step of the merge flow (§8, after `ReportMergeResult` succeeds).

**Tag creation** (`GitOperationType.TAG`): As part of release
lifecycle, Architect agents can create annotated tags marking
release points. Tag creation uses git CLI (`git tag -a <name>
-m <message> && git push origin <name>`) and emits a
`GitOperationEvent` with operation type `TAG`. Tags follow the
project's versioning convention. On protected branches, tag
creation requires `human_approved = true` per the branch
protection policy in ADR-0012.

**Branch cleanup responsibilities**: The Architect owns branch
lifecycle decisions. When all tasks on a feature branch are
complete and the branch has been merged, the Architect (or the
Merge Master acting on the Architect's behalf) triggers the
configured lifecycle action.

### §11 — Read Capability (`git_read`)

The `git_read` capability is an executor-grade built-in capability
(ADR-0015) available to all agent roles. It provides
snapshot-consistent file reads from the repository (FR-005).

**Read semantics**:

- **At branch HEAD**: `git_read(branch="main")` returns file
  contents at the current local HEAD of the specified branch.
  The Uruk's isolated workspace ensures no torn reads — the
  local state is a consistent snapshot.
- **At specific commit**: `git_read(commit="abc123")` returns
  file contents at the specified commit SHA, regardless of the
  current branch HEAD. Uses `git2-rs` tree inspection
  (`repo.find_commit(oid).tree().get_path(path)`).
- **At tag**: `git_read(tag="v1.2.0")` resolves the tag to its
  commit and reads from that tree.

**Implementation**: All read operations use `git2-rs` for
type-safe, in-process file access (§2). No git CLI subprocess
is needed — `git2-rs` excels at tree traversal and blob reading.

**No scope restriction**: Read operations are deliberately
**unscoped** — any agent can read any file in the repository.
This is essential because agents need broad context to produce
meaningful work (a Developer modifying `src/auth/` needs to read
`src/models/` and `tests/`). Only write operations are scoped
via `FileScope` (§6).

**Concurrent read consistency**: Each Uruk has its own cloned
workspace (§1). Reads are always against the local repository
state, which is a consistent snapshot. If another agent pushes a
commit, the reading agent's local state does not change until it
explicitly fetches. This provides natural snapshot isolation
without locks.

**Stale read handling**: An agent's local state may be behind
the remote. This is acceptable — agents work on their assigned
branch and fetch as needed (during divergence handling in §4).
If an agent needs the latest remote state, it can invoke
`git_read` after a fetch, or the capability can auto-fetch when
the requested ref is not found locally.

### §12 — Git Operation Observability

Every git operation produces a `GitOperationEvent` that is sent
to the control plane via the existing `ObservabilityService`
(FR-010, SC-003).

**Event structure** (`orthanc.git.v1.GitOperationEvent`):

The event carries the operation type, agent identity, branch,
correlation ID, outcome, timing, and operation-specific details
(commit SHA, merge strategy, conflict files, etc.). See the
proto contract for the full message definition.

**Integration with existing observability** (ADR-0018):

Git operation events are sent as the payload of the existing
`UrukEvent` envelope message, using the new event type
`EVENT_TYPE_GIT_OPERATION = 24`. This reuses the existing
streaming infrastructure — no new gRPC service is needed.

```
UrukEvent {
  event_type: EVENT_TYPE_GIT_OPERATION,
  uruk_id: "...",
  timestamp: "...",
  payload: GitOperationEvent { ... }  // Serialized bytes
}
```

**Correlation ID propagation**: Every git operation inherits
the `correlation_id` from its parent task (ADR-0014). This
enables end-to-end tracing: a human reviewing the observability
stream can follow a task from assignment → AI reasoning →
git_commit → push → observability event, all linked by the
same correlation ID.

**Operation types covered**:

| Type | When Emitted |
|------|-------------|
| `COMMIT` | After successful or failed commit+push |
| `BRANCH_CREATE` | After branch creation |
| `BRANCH_DELETE` | After branch deletion/archival |
| `MERGE` | After merge completion or failure |
| `READ` | After file read (configurable; may be sampling-only for high-volume reads) |
| `REBASE` | After rebase (success or conflict escalation) |
| `FETCH` | After fetch operations |
| `TAG` | After tag creation |

**Storage**: `GitOperationEvent` records are persisted in
PostgreSQL as append-only audit entries, partitioned by
`project_id` and `started_at` for query performance.

### §13 — Provider Abstraction

The git capability interface abstracts the hosting provider so
that agents are unaware of whether the repository is hosted on
GitHub, GitLab, Gitea, or a bare local server (FR-013, SC-007).

**Abstraction boundary**: The `WorkspaceConfig.repository_url`
is the only provider-specific input. All other fields
(`branch`, `commit_ref`, `clone_depth`, `file_scope`) are
provider-agnostic. The node agent's git operations use standard
git protocols (HTTPS or SSH) that work identically across
providers.

**Provider-specific concerns isolated to control plane**:

| Concern | Where Handled | Provider-Specific? |
|---------|--------------|-------------------|
| Repository URL format | `WorkspaceConfig` | Yes (URL scheme) |
| Credential type/rotation | `CredentialService` | Yes (GitHub App tokens vs GitLab PATs) |
| Branch protection rules | `BranchPolicy` | No (provider-agnostic config) |
| Merge strategy | `BranchPolicy` | No (git-native strategies) |
| Webhook/CI triggers | Out of scope | Yes (future platform integration) |

The control plane translates provider-specific details (e.g.,
GitHub App installation tokens, GitLab project access tokens)
into the generic `GitHttpsCredential` or `GitSshCredential`
messages before delivering them via `ProvisionCredentials`. The
node agent never interacts with provider APIs directly.

**Zero agent-side changes**: Switching from GitHub to GitLab
requires only control-plane configuration changes (credential
provisioning, repository URLs). No changes to agent logic, task
definitions, or proto contracts. This satisfies constitution
principle IV (Technology Agnosticism).

### §14 — Atomicity & Failure Handling

Git operations must be atomic from the agent's perspective —
either the operation completes fully or it fails cleanly with
no partial state on the branch (FR-011).

**(a) Atomic operation semantics**:

- **Commit**: The stage-commit-push sequence (§3) is treated as
  an atomic unit. If the push fails, the local commit exists
  but the remote branch is unchanged. The capability retries
  (via rebase, §4) or reports failure. No partial state is
  visible to other agents.
- **Merge**: The merge flow (§8) is coordinated by the control
  plane lock. If the merge fails mid-execution (e.g., push
  after local merge fails), the lock is released and the target
  branch is unchanged. The Merge Master reports the failure.
- **Branch operations**: Branch creation and deletion use
  single git CLI commands that are inherently atomic.

**(b) Retry with exponential backoff on network partition**:

When a git network operation (clone, fetch, push) fails due to
a transient error (connection refused, timeout, HTTP 5xx), the
capability retries with exponential backoff:

```
Retry schedule: 1s, 2s, 4s, 8s, 16s (max 5 retries)
Jitter: ±25% to prevent thundering herd
```

If all retries are exhausted, the operation fails with a
`CapabilityError::NetworkError`. The task state is preserved in
the local workspace — uncommitted work is not lost. The failure
is reported to the control plane, which can reassign the task
or notify the organizer.

**Task reassignment and local state**: On task reassignment
(redistribution per ADR-0014), uncommitted local git state is
discarded. The new Uruk reconstructs its workspace from the
remote repository state and the last checkpoint. At most one
in-progress step of work is lost, consistent with the stateless
recovery model in ADR-0014.

**(c) Cancellation during commit**:

If a task is cancelled while a commit is in progress (Edge
Case #1), the system ensures clean state:

- **Before push**: Local commit is discarded (`git reset
  HEAD~1`). No remote state change.
- **During push**: The push either completes or is interrupted.
  If interrupted, the remote branch may or may not have the
  commit. The node agent checks the remote state after
  cancellation and reports the actual state to the control
  plane.
- **After push**: The commit is already on the remote. The
  cancellation is recorded but the commit remains (it may be
  reverted by a subsequent task if needed).

The cancellation handler uses a `CancellationToken` (from
`tokio_util`) that is checked between each step of the
stage-commit-push sequence.

**(d) Protected branch bypass prevention**:

The `git_commit` capability checks the target branch against
`BranchPolicy.protected_branches` before attempting a push.
If the branch is protected, the push is rejected locally
(before any network operation). This is a defense-in-depth
measure — the remote repository should also have branch
protection rules, but the local check prevents unnecessary
network round-trips and ensures the violation is logged even
if the remote's protection is misconfigured.

Policy violations are logged as `GitOperationEvent` with:
- `outcome = FAILED`
- `error_message = "Direct commit to protected branch rejected"`

Repeated violations from the same Uruk trigger an alert in
the control plane monitoring, as they may indicate a
misconfigured task scope or a misbehaving AI agent.

**(e) Max commit size rejection**:

`BranchPolicy.max_commit_size_bytes` defines the maximum
total size of staged changes in a single commit. Before
staging, the capability sums the sizes of all modified files.
If the total exceeds the threshold, the commit is rejected
with `CapabilityError::InvalidInput` and a message indicating
the size limit and the actual size.

This serves as a boundary marker for Git-LFS: files that
would push a commit over the size limit should be handled
via LFS (specified in a separate ADR). The error message
includes guidance for the AI agent to consider splitting the
commit or using LFS-tracked patterns.

## Consequences

### What Becomes Easier

- **Traceable multi-agent collaboration**: Every commit links to
  a task, step, and agent role via structured messages and
  `GitOperationEvent` records. The full history of who changed
  what, when, and why is reconstructible from the observability
  stream.

- **Safe concurrent commits**: FileScope partitioning combined
  with fetch+rebase ensures that concurrent agents on the same
  branch do not corrupt state. Conflicts are detected and
  escalated before they reach the remote.

- **Provider portability**: Switching git hosting providers
  requires only control-plane configuration changes (URLs,
  credential types). Agent logic, task definitions, and proto
  contracts remain unchanged.

- **Credential safety**: The GIT_ASKPASS + socket broker
  architecture ensures credentials never enter AI working
  memory, logs, or checkpoints — closing a critical attack
  vector in AI-assisted development.

- **Incremental capability adoption**: Agents that don't need
  git operations pay no cost (lazy provisioning). Executor
  agents pay minimal cost (shallow clones). Only organizer
  agents bear the full clone cost, and they benefit from the
  history access.

### What Becomes Harder

- **Runtime dependency on git >= 2.30**: Every node agent must
  have a compatible git installation. This adds a deployment
  prerequisite that does not exist for non-git capabilities.
  Mitigated by container base images that include git.

- **Credential broker complexity**: The Unix socket broker and
  per-Uruk ssh-agent add operational complexity to the node
  agent. Socket lifecycle, permission management, and credential
  rotation require careful implementation and testing.

- **Merge lock contention**: High-throughput projects with
  frequent merges to the same target branch may experience lock
  contention. The 30-second timeout mitigates unbounded waits,
  but sustained contention requires architectural review
  (e.g., merge queues).

- **Shallow clone limitations**: Executor agents on shallow
  clones may need to deepen unexpectedly (e.g., rebase after
  divergence), adding latency. The lazy deepening strategy
  minimizes this but doesn't eliminate it.

- **Dual library maintenance**: Maintaining both git2-rs and
  git CLI integration doubles the surface area for git-related
  bugs. The clear operation-to-library mapping (§2) reduces
  confusion, but both paths need testing.

## Alternatives Considered

### Workspace Provisioning

| Alternative | Why Rejected |
|-------------|-------------|
| **Git worktrees** | Require a shared parent repository on the same filesystem. Uruks are distributed across nodes — no shared filesystem. Also, one-branch-per-worktree constraint conflicts with multi-branch agents. |
| **Shared directory per node** | Concurrent write access from multiple Uruks would require file-level locking. Defeats isolation and introduces complex coordination. |
| **NFS/network filesystem** | Adds network latency to every file operation. Single point of failure. Incompatible with the distributed, resilient node architecture. |

### Git Library

| Alternative | Why Rejected |
|-------------|-------------|
| **git2-rs only** | Cannot do shallow clones, has broken credential handling, produces incorrect rebase/merge results on edge cases. Jujutsu is actively migrating away from git2 for network operations. |
| **Git CLI only** | Process spawn overhead for frequent local reads (status, diff, log). Brittle stdout parsing for structured data. No type safety. |
| **Gitoxide (gix) only** | Not yet production-ready for all operations. Clone performance issues. Revisit in 12-18 months as it matures. |

### Credential Injection

| Alternative | Why Rejected |
|-------------|-------------|
| **Environment variable (`GIT_TOKEN`)** | Inherited by all child processes. Visible via `/proc/<pid>/environ`. AI agent could capture via `shell_exec` running `env`. |
| **Credential-embedded URLs** | Appears in git logs, reflog, remote configs. Extremely difficult to scrub. |
| **`git credential-cache`** | Designed for interactive use. No programmatic provisioning API. No per-Uruk isolation. |
| **Embed in `AssignTaskRequest`** | Proto message is logged, checkpointed, enters working memory. Directly violates SC-005. |

### Divergence Handling

| Alternative | Why Rejected |
|-------------|-------------|
| **Merge commits** | Produces diamond-shaped history on feature branches. Harder to reason about for both agents and human reviewers. Complicates `git log` and `git blame`. |
| **Fail-fast (reject and re-assign)** | Wasteful — the agent's work is valid, just needs rebasing. Re-assignment loses context and wastes compute. |
| **Locking (pessimistic)** | Serializes all commits to a branch, eliminating concurrency benefits. Agents would block waiting for locks on every commit. |

## Constitution Compliance

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Lazy workspace provisioning (§1) — agents that don't use git pay no cost. Shallow clones for executors, full clones only for organizers. Capability grades (executor vs organizer) match the existing ADR-0015 model. |
| **II. Contract-First Design** | PASS | Full Protobuf contracts defined in `orthanc.git.v1` package before any implementation. Backward-compatible extensions to existing `orthanc.uruk.v1` messages documented with exact field numbers. `MergeCoordinationService` and `CredentialService` define the control-plane/node-agent boundary. |
| **III. Security by Default** | PASS | Credential injection via GIT_ASKPASS + socket broker ensures credentials never enter AI working memory (§5). FileScope enforcement prevents unauthorized writes (§6). Branch protection rejects direct commits to protected branches (§9). All violations logged. `secrecy` crate with `Zeroize` for credential memory safety. |
| **IV. Technology Agnosticism** | PASS | Provider abstraction (§13) isolates hosting-provider specifics to control-plane configuration. Agent logic, task definitions, and proto contracts are provider-independent. Hybrid git library strategy (§2) uses standard git protocols. |
| **V. Distributed Resilience** | PASS | Per-Uruk isolated workspaces tolerate node failures (workspace is reconstructible). Exponential backoff on network partitions (§14b). Merge lock with timeout prevents deadlocks (§8). Cancellation handling ensures clean state (§14c). Credential rotation handles token expiry (§5). |

## Success Criteria Traceability

| Criterion | Description | ADR Section(s) |
|-----------|-------------|----------------|
| SC-001 | Every commit traceable via correlation ID and task ID | §3 (structured commit messages), §12 (GitOperationEvent correlation ID propagation) |
| SC-002 | Concurrent agents produce consistent history, no lost changes | §7 (concurrent commit coordination), §4 (fetch+rebase divergence handling), §6 (FileScope partitioning) |
| SC-003 | 100% git operations recorded in observability stream | §12 (GitOperationEvent for all operation types), §3/§8/§10 (event emission in commit/merge/branch flows) |
| SC-004 | Zero unauthorized commits/merges to protected branches | §9 (branch protection rules), §14d (bypass prevention logging), §8 (merge authorization gate via ADR-0020) |
| SC-005 | Credentials never in working memory, logs, or prompt context | §5 (GIT_ASKPASS + socket broker, memfd_create, secrecy crate, ProvisionCredentials separate from AssignTask) |
| SC-006 | Merge conflicts detected and escalated within one cycle | §4 (rebase conflict → organizer escalation), §7 (overlapping scope → organizer escalation), §8 (pre-merge conflict detection) |
| SC-007 | Provider switch requires zero agent-side changes | §13 (provider abstraction — control-plane-only configuration changes for URLs and credentials) |
