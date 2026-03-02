# Feature Specification: Agent Git Write Capabilities

**Feature Branch**: `077-agent-git-write`
**Created**: 2026-03-02
**Status**: Draft
**Input**: User description: "Implement git_write, git_commit, and git_push capabilities for node-agent"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Agent writes and commits code changes (Priority: P1)

An AI agent, assigned a development task with `git_commit` and `file_write` permissions, modifies files in its workspace and commits them to its assigned feature branch. The commit is automatically pushed to the remote repository. Other team members (human or agent) can see the commit on the remote.

**Why this priority**: This is the core value of the feature -- without write+commit, agents cannot produce persistent code output. Every other capability depends on this.

**Independent Test**: Can be fully tested by assigning a task to an agent with file_write and git_commit permissions on a test repository, verifying a commit appears on the remote branch with correct content and structured metadata.

**Acceptance Scenarios**:

1. **Given** an agent with `file_write` and `git_commit` permissions and a provisioned workspace, **When** the agent calls `file_write` with a file path and content, **Then** the file is written to the workspace at the specified path.
2. **Given** an agent has written files via `file_write`, **When** the agent calls `git_commit` with a list of modified file paths and a commit message, **Then** the files are staged, committed with a structured message (including task metadata), and pushed to the remote branch.
3. **Given** a successful commit+push, **When** the operation completes, **Then** the agent receives the commit SHA and a `GitOperationEvent` (type COMMIT) is emitted for audit.
4. **Given** an agent attempts to write a file outside its allowed FileScope, **When** the agent calls `file_write`, **Then** the operation fails with a clear error explaining the scope restriction.

---

### User Story 2 - FileScope enforcement prevents unauthorized changes (Priority: P1)

The platform administrator has configured file scope restrictions for an agent role (e.g., a "frontend developer" agent may only modify files under `src/frontend/**`). When the agent attempts to write or commit files outside this scope, the operation is rejected before any changes reach the repository.

**Why this priority**: Security-critical -- without scope enforcement, agents could modify any file in the repository, including sensitive configuration, CI pipelines, or other agents' code.

**Independent Test**: Can be tested by configuring an agent with a restricted FileScope (`allowed_paths: ["src/frontend/**"]`) and verifying that writes to `src/backend/main.rs` are rejected while writes to `src/frontend/app.js` succeed.

**Acceptance Scenarios**:

1. **Given** an agent with FileScope `allowed_paths: ["src/frontend/**"]`, **When** the agent calls `file_write` for `src/frontend/index.html`, **Then** the write succeeds.
2. **Given** an agent with FileScope `allowed_paths: ["src/frontend/**"]`, **When** the agent calls `file_write` for `src/backend/server.py`, **Then** the write is rejected with a scope violation error.
3. **Given** an agent with FileScope `denied_paths: ["**/*.env", "**/secrets/**"]` overlapping with allowed paths, **When** the agent attempts to write `.env`, **Then** the deny rule overrides the allow rule and the write is rejected.
4. **Given** an agent calls `git_commit` with a mix of in-scope and out-of-scope files, **When** the commit is attempted, **Then** the entire commit is rejected (fail-closed) and no files are staged or pushed.

---

### User Story 3 - Divergence handling as safety net (Priority: P2)

Agents normally work in isolated, disposable branches and should not encounter push conflicts. However, as a safety net (e.g., two agents accidentally assigned the same branch), if an agent's push is rejected because the remote has advanced, the agent automatically fetches, rebases its local commit on top of the remote, and retries the push. Merge/rebase coordination across branches is handled by a dedicated merge master agent (out of scope).

**Why this priority**: While isolated branches prevent most conflicts, a robust safety net avoids silent failures in edge cases without requiring human intervention.

**Independent Test**: Can be tested by simulating a remote advance (push a commit to the branch externally), then having the agent attempt a commit+push. The agent should succeed after rebasing.

**Acceptance Scenarios**:

1. **Given** an agent has a local commit ready to push, **When** the remote branch has advanced since the last fetch, **Then** the agent fetches, rebases its commit, and pushes successfully.
2. **Given** a rebase succeeds without conflicts, **When** the commit is pushed, **Then** the `GitOperationEvent` includes `was_rebased: true` in the commit details.
3. **Given** a rebase encounters merge conflicts, **When** the rebase fails, **Then** the agent aborts the rebase, reports the conflict with the list of conflicting files, and emits a `GitOperationEvent` with outcome `CONFLICT_ESCALATED`.

---

### User Story 4 - Branch creation for isolated work (Priority: P2)

An agent with `create_branch` permission can create a new feature branch from the current branch before making changes. This allows agents to work in isolation and submit their changes for review or merge later.

**Why this priority**: Branch isolation is a standard git workflow. Without it, all agents would commit directly to the same branch, increasing conflict risk.

**Independent Test**: Can be tested by having an agent call `git_create_branch` with a valid branch name, then verifying the branch exists on the remote.

**Acceptance Scenarios**:

1. **Given** an agent with `create_branch` permission, **When** the agent calls `git_create_branch` with a valid branch name, **Then** a new branch is created locally and pushed to the remote.
2. **Given** an agent attempts to create a branch with an empty or invalid name, **When** the creation is attempted, **Then** it fails with a descriptive error.
3. **Given** an agent attempts to create a branch that already exists, **When** the creation is attempted, **Then** it fails with a clear error rather than overwriting.

---

### Edge Cases

- **Max commit size policy**: Deferred (FR-014). Requires `BranchPolicy.max_commit_size_bytes` delivery. No validation until BranchPolicy storage is implemented.
- **Workspace disk full**: Standard I/O error propagates as a `Permanent` capability error. No special detection needed — the OS error is descriptive enough.
- **Credential broker token expires mid-push**: `orthanc-askpass` fetches fresh credentials on each git CLI invocation. If the broker itself is unreachable, the push fails with a transient error and triggers the existing network retry loop (max 5 retries with exponential backoff in `run_git_with_retry()`).
- **Push fails after max divergence-rebase retries (3 attempts)**: The `git_commit` capability returns a `Permanent` error with the last push error message. The agent receives the error and can report it to the user or escalate.
- **Binary file write**: Supported via `encoding: "base64"` in the `file_write` input (FR-012). Content is decoded before writing.
- **Commit with no staged changes**: The `git_commit` capability rejects with an `InvalidInput` error ("no files to commit") before any git operation.
- **Two agents with non-overlapping FileScopes on same branch**: Divergence handling (US3) resolves this — second agent's push triggers fetch+rebase+retry. Since files don't overlap, rebase succeeds cleanly.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST provide a `file_write` capability that writes file content to a specified path within the agent's workspace.
- **FR-002**: System MUST validate every file path against the agent's FileScope (allowed_paths and denied_paths globs) before writing to the workspace.
- **FR-003**: Denied paths MUST override allowed paths when a file matches both.
- **FR-004**: System MUST provide a `git_commit` capability that stages specified files, creates a commit with a structured message, and pushes to the remote in a single atomic operation.
- **FR-005**: The commit message MUST include structured metadata: task ID, correlation ID, agent role, and step number, prefixed with `[orthanc]`.
- **FR-015**: Commits MUST use a per-agent author identity derived from the agent's role and ID (e.g., `frontend-dev-agent <agent-abc123@orthanc>`). The system MUST support a future extension allowing user-defined author override with the agent retained as co-author via a `Co-authored-by` git trailer.
- **FR-016**: The target branch for write operations MUST be conveyed by the control plane as part of the task assignment (via `WorkspaceConfig`). The agent MUST check out and work on this assigned branch.
- **FR-006**: System MUST reject a commit entirely (fail-closed) if any file in the commit list falls outside the agent's FileScope.
- **FR-007**: System MUST handle push rejection due to remote divergence by fetching, rebasing local commits, and retrying the push automatically.
- **FR-008**: System MUST abort the rebase and report conflict details (list of conflicting files) when a rebase encounters merge conflicts.
- **FR-009**: System MUST emit a `GitOperationEvent` for every write and commit operation, including outcome, timing, and operation-specific details.
- **FR-010**: System MUST provide a `git_create_branch` capability that creates and pushes a new branch from the current HEAD.
- **FR-011**: System MUST validate new branch names for basic correctness (non-empty, no duplicates). Naming convention validation against `BranchPolicy.naming_convention` is deferred until BranchPolicy storage and delivery are implemented (future feature).
- **FR-012**: The `file_write` capability MUST support both text and binary content (binary as base64-encoded input).
- **FR-013**: Credentials used for push MUST never be visible to the AI agent, exposed in logs, or written to disk.
- **FR-014**: *(Deferred)* System SHOULD respect the project's max commit size policy, rejecting commits that exceed the configured limit. Deferred: requires `BranchPolicy.max_commit_size_bytes` delivery via `WorkspaceConfig`, which depends on BranchPolicy storage (future feature). The validation logic will be added when BranchPolicy is delivered.

### Key Entities

- **FileScope**: Defines which file paths an agent may modify. Contains `allowed_paths` (glob patterns) and `denied_paths` (override globs). Delivered per-task via `WorkspaceConfig`.
- **GitOperationEvent**: Audit record emitted for every git operation. Contains operation type, outcome, timing, agent identity, and operation-specific details (e.g., `CommitDetails` with SHA, parent SHA, modified files, rebase flag).
- **CommitDetails**: Metadata attached to a commit event: commit SHA, parent SHA, message, list of modified files, and whether the commit was rebased before push.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An agent can write a file and commit it to a remote branch within 30 seconds of initiating the operation (excluding clone time).
- **SC-002**: FileScope violations are caught and rejected before any data reaches the remote repository in 100% of cases.
- **SC-003**: Concurrent pushes from two agents on the same branch resolve automatically (via rebase) without human intervention when changes do not conflict.
- **SC-004**: Every git write and commit operation produces a traceable audit event in the observability pipeline.
- **SC-005**: Credentials are never present in agent-visible tool outputs, commit messages, logs, or process arguments.
- **SC-006**: Agents complete the write-commit-push cycle reliably across 50 consecutive operations without manual recovery.

## Clarifications

### Session 2026-03-02

- Q: When FileScope is empty (no allowed_paths, no denied_paths), what is the default behavior? → A: Full access. Empty scope means no restrictions. The permission system gates whether an agent can write; FileScope only narrows that access.
- Q: Who is attributed as the git commit author? → A: Per-agent identity based on role/ID (e.g., `frontend-dev-agent <agent-abc123@orthanc>`). A future enhancement will allow overriding the author with user-defined name/email while retaining the agent as co-author (via `Co-authored-by` trailer).
- Q: What happens after a rebase conflict during push? → A: Developer agents work in isolated, disposable branches — conflicts are not expected. Merge/rebase coordination is handled by a dedicated merge master agent (out of scope for this feature). Divergence handling (fetch+rebase+retry) is still implemented as a safety net for rare edge cases (e.g., two agents accidentally assigned the same branch).
- Q: How does the agent know which branch to work on? → A: The branch name is conveyed by the control plane as part of the task assignment (via `WorkspaceConfig`). The agent does not choose its own branch.

## Security Considerations

- **Credential isolation**: Git push credentials are injected via `GIT_ASKPASS` (feature 076). The AI agent never sees, logs, or stores credentials. The `orthanc-askpass` binary fetches short-lived tokens from the credential broker over a Unix socket. Credentials are never written to disk or passed as CLI arguments.
- **FileScope as authorization boundary**: Every `file_write` and `git_commit` operation validates paths against the agent's FileScope before any filesystem or git operation occurs. Denied paths override allowed paths (FR-003). A commit with any out-of-scope file is rejected entirely — fail-closed (FR-006).
- **Per-agent author identity**: Commits use a derived author identity (`{role} <{task_id_prefix}@orthanc.agent>`) preventing agents from impersonating human developers or other agents. The `@orthanc.agent` domain makes agent commits visually distinct.
- **Path traversal prevention**: The `file_write` capability resolves paths relative to the workspace root. Paths containing `..` or absolute paths outside the workspace are rejected before FileScope validation.
- **Conclusion**: No new attack surface introduced. All write operations are gated by existing permission system (capability whitelist) and FileScope. Credentials remain isolated via the proven askpass mechanism from feature 076.

## Assumptions

- The workspace is already provisioned (feature 076) before write operations are attempted. Lazy provisioning from 076 handles the initial clone.
- The `git` CLI (>= 2.30) is available on all node agents at runtime.
- `orthanc-askpass` is deployed alongside the agent binary (feature 076).
- FileScope is delivered as part of the `WorkspaceConfig` proto message in `ChatTaskAssignment`. The control plane populates it based on the agent role's configuration.
- Developer agents work in isolated, disposable branches (one branch per task). The target branch name is conveyed by the control plane in the task assignment (via `WorkspaceConfig`), not chosen by the agent.
- Merge coordination across branches is performed by a dedicated merge master agent role (out of scope for this feature).
- Branch protection and merge coordination (ADR-0021 sections 7-8) are out of scope for this feature and will be addressed in a future merge-coordination feature.
- The naming convention pattern for branches is stored in `BranchPolicy` on the control plane and delivered to the agent at task assignment time.
