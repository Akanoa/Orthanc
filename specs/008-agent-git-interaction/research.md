# Research: Agent-Git Interaction

**Feature**: 008-agent-git-interaction | **Date**: 2026-02-14

## R-001: Git Library Choice (git2-rs vs CLI vs Hybrid)

### Decision: Hybrid — git2-rs for local reads, git CLI for network and complex operations

### Rationale

Production Rust tools are converging on this pattern. Jujutsu (jj) is actively migrating network operations from git2 to subprocess git ([PR #5228](https://github.com/jj-vcs/jj/pull/5228)) because libgit2 has critical limitations:

- **Shallow clones**: Not supported by git2-rs clone API. Orthanc requires `--depth 1` for executor Uruks.
- **Credential handling**: git2-rs does not integrate with `git-credential` helpers, SSH config, or OS keystores. The #1 bug report in Jujutsu is "push does not work" due to libgit2 auth issues.
- **Rebase/merge correctness**: libgit2 produces different results from git CLI on renamed-vs-added file conflicts ([libgit2#4921](https://github.com/libgit2/libgit2/issues/4921)). GitLab describes libgit2 as "a simplified approximation of the reference implementation."
- **Network performance**: Clone is ~2.5x slower than git CLI for large repos; delta resolution uses significantly more RAM.

git2-rs excels at type-safe, in-process local operations (status, diff, log walking, tree inspection, blame) without process spawn overhead.

### Breakdown

| Operation | Use git2-rs | Use git CLI |
|-----------|:-----------:|:-----------:|
| Clone (shallow/full) | | X |
| Fetch / Push | | X |
| Rebase | | X |
| Merge | | X |
| Read file at ref | X | |
| Diff / Status | X | |
| Commit (local) | X | |
| Branch listing/creation (local) | X | |
| Log / Blame | X | |

### Alternatives Considered

| Alternative | Why Rejected |
|-------------|-------------|
| git2-rs only | Shallow clone unsupported; credential handling broken; rebase/merge correctness issues |
| Git CLI only | Process spawn overhead for frequent local reads; brittle output parsing |
| Gitoxide (gix) only | Not feature-complete; clone performance issues; not production-proven |
| Gitoxide + CLI fallback | Premature — revisit in 12-18 months |

### Runtime Dependency

Requires `git >= 2.30` on node agent PATH. This is a reasonable requirement — all target environments (Linux servers, containers) have git installed.

---

## R-002: Credential Injection Architecture

### Decision: GIT_ASKPASS + Unix socket credential broker (HTTPS); per-Uruk ssh-agent (SSH)

### Rationale

Credentials must never appear in:
- AI agent working memory (replayed across turns via ADR-0019 summarization)
- Process environment (inherited by `shell_exec` child processes)
- Process listings (`ps`, `/proc/<pid>/cmdline`)
- Logs/observability stream
- Checkpoint state (serialized to PostgreSQL)

The `GIT_ASKPASS` + socket broker pattern satisfies all constraints:

1. **Node agent spawns a credential broker** listening on a per-Uruk Unix domain socket (`/tmp/orthanc-cred-{uruk_id}`, permissions `0600`).
2. **A minimal `askpass` helper binary** connects to the socket, retrieves the token, and prints to stdout. The helper path (not a secret) is set as `GIT_ASKPASS`.
3. **Git calls the helper on demand** — credentials flow only to git processes, never to the Uruk process environment or child processes from other capabilities.
4. **For SSH**: A per-Uruk `ssh-agent` holds the key in memory. Key loaded via `memfd_create()` (anonymous in-memory fd) — never touches filesystem. `SSH_AUTH_SOCK` set only on git process commands.

### Credential Delivery

Dedicated `ProvisionCredentials` gRPC RPC on the existing mTLS channel (ADR-0017/0018), sent **before** `AssignTask`. Credentials are NOT embedded in `AssignTaskRequest` (that message is logged, checkpointed, and enters working memory).

### Credential Rotation

- **Proactive**: Background Tokio task monitors `expires_at`, triggers renewal at 80% lifetime (e.g., at 48 min for GitHub App's 1-hour tokens).
- **Reactive**: On auth failure (HTTP 401/403), request fresh credential from broker → control plane `RenewCredentials` RPC → retry operation.
- **Memory safety**: `secrecy` crate (`SecretString` with `Zeroize` on drop). Consider `memfd_secret()` (Linux 5.14+) for SSH key material.

### Alternatives Considered

| Alternative | Why Rejected |
|-------------|-------------|
| Environment variable (`GIT_TOKEN`) | Inherited by all child processes; visible via `/proc/<pid>/environ`; AI agent could capture via `shell_exec` running `env` |
| Credential-embedded URLs (`https://token@...`) | Appears in git logs, reflog, remote configs; extremely difficult to scrub |
| `git credential-cache` daemon | Designed for interactive use; lacks programmatic provisioning API; no per-Uruk isolation |
| Embed in `AssignTaskRequest` | Proto message is logged, checkpointed, enters working memory — violates SC-005 |

---

## R-003: Proto Extension Pattern for Git Operations

### Decision: Documentation-only extension proto + new `orthanc.git.v1` package for standalone service

### Rationale

Reviewing existing orthanc proto conventions:

- **Packages**: `orthanc.<domain>.v<N>` (e.g., `orthanc.uruk.v1`, `orthanc.interaction.v1`)
- **Services**: `<Noun>Service` (e.g., `TaskService`, `ExecutionService`, `InteractionService`)
- **Messages**: `<Verb><Noun>Request/Response`
- **Enums**: `<NOUN>_<ATTRIBUTE>` (SCREAMING_SNAKE_CASE) with `_UNSPECIFIED = 0`
- **Extensions**: Documentation-only `.proto` files describing backward-compatible additions to existing messages (see `uruk_ai_interaction.proto`, `node_comms_ext.proto`)

Git operations have two integration points:

1. **Extensions to existing messages**: `StepCompletionReport` needs git-specific fields (commit SHA, modified files). `AssignTaskRequest` needs workspace config (clone depth, branch, file scope). These follow the established extension-doc pattern.

2. **New standalone service**: Git workspace provisioning, credential management, and merge serialization need their own service boundary. This follows the pattern of `InteractionService` being a separate package from `TaskService`.

### Proto Structure

```
proto/orthanc/git/v1/
└── git_operations.proto     # GitService + standalone messages

specs/008-agent-git-interaction/contracts/
└── git_operations.proto     # Design-phase proto (includes extensions to uruk.v1 messages)
```

---

## R-004: Merge Serialization for Same-Target Branches

### Decision: Control-plane-side distributed lock per target branch

### Rationale

When two Merge Master agents attempt to merge different feature branches into the same target (e.g., `main`) simultaneously, the system must serialize these operations (spec Edge Case #6). Options:

1. **Pessimistic lock (chosen)**: Control plane acquires a per-target-branch lock (PostgreSQL advisory lock or Pekko Cluster singleton actor per branch) before authorizing any merge. The lock is held for the duration of the merge operation. If the lock is held, the second Merge Master waits (with timeout).

2. **Optimistic retry**: Both merges proceed; the second one detects divergence and retries. This is simpler but risks unbounded retries under high contention.

The pessimistic approach is preferred because merges to protected branches already go through an authorization gate (ADR-0020) — the lock can be acquired as part of that gate. The lock is a natural extension of the existing authorization flow.

### Implementation

Pekko Cluster offers `ClusterSingleton` actors that can serve as branch-level coordinators. A `MergeLockActor` per target branch ensures exactly one merge proceeds at a time. This aligns with the control-plane-manages-policy pattern established in ADR-0012.

---

## R-005: Workspace Provisioning Sequence

### Decision: Provision workspace as part of capability execution, not at Uruk spawn

### Rationale

A Uruk may execute multiple capabilities in its ReAct loop (ai_complete, file_write, shell_exec, git_commit, git_read). Provisioning the git workspace eagerly at Uruk spawn wastes time and disk for Uruks that may never execute git operations (e.g., a Uruk performing only AI analysis).

**Lazy provisioning**: The `git_commit` or `git_read` capability checks for an existing workspace on first invocation. If absent, it provisions one (clone + checkout). Subsequent invocations reuse the existing workspace. This is consistent with the workspace lifecycle being tied to the Uruk (clarification Q5).

**Sequence for executor Uruk (Developer)**:
1. Uruk spawned, `ProvisionCredentials` received by node agent
2. AI agent enters ReAct loop, decides to read files → `git_read` triggers lazy clone (`git clone --depth 1 --branch <branch> <url>`)
3. AI agent modifies files via `file_write`
4. AI agent commits via `git_commit` → reuses existing workspace, stages + commits + pushes
5. Uruk decommissioned → workspace cleaned up with filesystem

**Sequence for Architect/Merge Master**:
1. Same as above, but full clone (no `--depth 1`)
2. Workspace persists across multiple tasks assigned to the same Uruk
