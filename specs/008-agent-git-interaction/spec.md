# Feature Specification: Agent-Git Interaction

**Feature Branch**: `008-agent-git-interaction`
**Created**: 2026-02-11
**Status**: Draft
**Input**: User description: "I want to write an ADR about agent <-> git interaction, there are fundamental to synchronise works on vast amount of file across agents."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Agent Commits Work to a Feature Branch (Priority: P1)

A Developer agent executes a task that produces file changes (code, tests, configuration). When the task step completes, the agent stages the modified files, creates a commit with a structured message linking back to the task, and pushes it to the task's assigned feature branch. The commit is recorded in the task's working memory and reported to the control plane as part of the step completion. If the commit fails (e.g., the branch has diverged), the agent handles the failure gracefully — either by rebasing its changes or by reporting the conflict to its parent organizer for resolution.

**Why this priority**: Committing work is the most fundamental git operation. Without it, agents cannot produce any persistent output. Every other git operation (branching, merging, reading) depends on the ability to commit reliably.

**Independent Test**: Can be fully tested by assigning a Developer agent a task that modifies files on a feature branch. Verify: commit appears on the correct branch, commit message contains task correlation ID, commit is recorded in working memory, step completion report includes the commit SHA.

**Acceptance Scenarios**:

1. **Given** a Developer agent assigned to a task on feature branch `feat/login`, **When** the agent completes a capability step that modifies files, **Then** a commit is created on `feat/login` with a structured message containing the task ID and correlation ID, and the commit SHA is recorded in the task's working memory.
2. **Given** a Developer agent attempting to commit, **When** the feature branch has diverged from the agent's local state (another agent committed first), **Then** the agent rebases its changes on top of the latest branch state and retries the commit, or reports the conflict if the rebase fails.
3. **Given** a Developer agent committing files, **When** the commit succeeds, **Then** the step completion report sent to the control plane includes the commit SHA and the list of modified file paths.

---

### User Story 2 - Multiple Agents Coordinate on Shared Feature Branch (Priority: P1)

Multiple agents (e.g., two Developer agents and an Architect) work concurrently on the same feature branch. Each agent operates on a scoped subset of files defined by its task assignment. The system ensures that concurrent commits do not conflict: agents pull the latest branch state before committing, and the branching strategy prevents overlapping file modifications. When file scopes do overlap (e.g., a shared configuration file), the system detects the conflict and routes it to the organizer agent for resolution.

**Why this priority**: Agents working in isolation on separate branches is trivial. The real challenge — and the real value — is enabling multiple agents to collaborate on the same codebase simultaneously, which is fundamental to the "virtual company" model.

**Independent Test**: Can be fully tested by assigning two Developer agents tasks on the same feature branch with non-overlapping file scopes. Verify: both agents commit successfully, the branch contains both agents' changes, no commits are lost.

**Acceptance Scenarios**:

1. **Given** two Developer agents assigned to tasks on the same feature branch with non-overlapping file scopes, **When** both agents commit concurrently, **Then** both commits appear on the branch in a consistent order and no changes are lost.
2. **Given** two Developer agents assigned to tasks on the same feature branch, **When** both agents modify the same file, **Then** the system detects the conflict before the second commit and routes the conflict to the parent organizer for resolution.
3. **Given** an organizer agent receiving a conflict notification, **When** the organizer resolves the conflict (by choosing one version, merging manually, or re-scoping the tasks), **Then** the resolved state is committed and both agents are notified to continue from the resolved state.

---

### User Story 3 - Merge Master Merges Feature Branch (Priority: P2)

A Merge Master agent reviews a completed feature branch and merges it into an integration branch (autonomous) or requests human approval for a merge into a protected branch (main, release). The merge operation follows the project's configured merge strategy (fast-forward, merge commit, or squash). The Merge Master verifies pre-merge conditions (all tasks complete, no conflicts, required reviews obtained) before proceeding.

**Why this priority**: Merging is the integration point where individual agent work becomes part of the shared codebase. Without a defined merge protocol, feature branches accumulate indefinitely and integration issues go undetected.

**Independent Test**: Can be fully tested by completing all tasks on a feature branch, then assigning a Merge Master to merge it into the integration branch. Verify: merge succeeds, merge commit references the feature branch, all commits from the feature branch are present in the target.

**Acceptance Scenarios**:

1. **Given** a feature branch with all tasks completed and no merge conflicts, **When** the Merge Master initiates a merge to an integration branch, **Then** the merge succeeds following the project's configured merge strategy, and a merge event is recorded in the observability stream.
2. **Given** a feature branch ready for merge into a protected branch (e.g., `main`), **When** the Merge Master initiates the merge, **Then** the system triggers an authorization gate (ADR-0020) to obtain human approval before completing the merge.
3. **Given** a feature branch with merge conflicts against the target, **When** the Merge Master detects the conflicts, **Then** the Merge Master reports the conflicts to the Architect for resolution or attempts an automatic resolution for trivial conflicts (e.g., non-overlapping changes in the same file).

---

### User Story 4 - Architect Creates and Manages Feature Branches (Priority: P2)

An Architect agent decomposes a feature request into tasks and creates the corresponding branch structure. This includes creating the feature branch from the appropriate base, defining file scope assignments for each sub-task, and establishing the branch's lifecycle (when it should be merged, when it should be deleted). The Architect also commits design artifacts (specs, ADRs, architecture decisions) directly to the feature branch.

**Why this priority**: Branch creation and scoping define the workspace where agents operate. Without structured branch management, agents cannot be assigned to meaningful workspaces and file scope isolation is impossible.

**Independent Test**: Can be fully tested by assigning an Architect a feature request, verifying it creates the branch, commits design artifacts, and dispatches sub-tasks with scoped file assignments on that branch.

**Acceptance Scenarios**:

1. **Given** an Architect agent receiving a feature request, **When** the Architect decomposes the work, **Then** the Architect creates a feature branch from the correct base branch, names it following the project's naming convention, and commits initial design artifacts.
2. **Given** an Architect creating sub-tasks for a feature, **When** the Architect assigns file scopes to each sub-task, **Then** each Developer agent receives a task with an explicit list of files/directories it is allowed to modify, preventing unscoped writes.
3. **Given** a feature branch that has been merged, **When** the Architect confirms completion, **Then** the feature branch is cleaned up (deleted or archived) according to the project's branch lifecycle policy.

---

### User Story 5 - Agent Reads Repository State for Context (Priority: P3)

An agent needs to read files from the repository to understand the current state of the codebase (e.g., a Developer reading existing source code before modifying it, an Architect reading the current spec to understand what's been written). The agent reads files at a specific git ref (branch head, commit SHA, or tag) to ensure consistency. Read operations are not scoped — any agent can read any file in the repository for context — but reads are always at a specific point in time to avoid mid-commit inconsistency.

**Why this priority**: Reading is a prerequisite for writing meaningful code, but it is simpler than write operations and has fewer coordination challenges (no conflicts, no ordering).

**Independent Test**: Can be fully tested by assigning an agent a task that requires reading existing source files, verifying the agent receives the correct file contents at the expected git ref.

**Acceptance Scenarios**:

1. **Given** a Developer agent assigned a task to modify an existing file, **When** the agent reads the file via the git_read capability, **Then** the agent receives the file contents at the current HEAD of its assigned branch.
2. **Given** two agents reading the same file concurrently, **When** one agent commits a change to the file between the two reads, **Then** each agent receives the file contents at the ref it requested (no torn reads).
3. **Given** an agent reading a file at a specific commit SHA, **When** the branch has since advanced past that commit, **Then** the agent still receives the file contents at the requested SHA, not at the current HEAD.

---

### Edge Cases

- What happens when an agent's task is cancelled while a commit is in progress? The system must ensure partial commits are not left on the branch — either the commit completes atomically or is rolled back.
- What happens when the remote repository is temporarily unavailable (network partition)? The agent must retry with backoff and report the failure if it persists, without losing uncommitted work (local state is preserved in the checkpoint).
- What happens when an agent attempts to commit to a protected branch directly (bypassing the Merge Master)? The system must reject the operation and log the attempted policy violation.
- How does the system handle large binary files that exceed git's efficient handling capacity? The system must either reject the commit with a clear error or route to an appropriate large file storage mechanism.
- What happens when an agent's rebase during conflict resolution results in a merge conflict that cannot be auto-resolved? The conflict is escalated to the parent organizer, and the agent's task is suspended until the conflict is resolved.
- What happens when two Merge Master agents attempt to merge different feature branches into the same target simultaneously? The system must serialize merge operations to the same target branch to prevent race conditions.

## Clarifications

### Session 2026-02-14

- Q: How should each agent's GitWorkspace be provisioned on the node? → A: Full clone per task (`git clone` + `git checkout <commit>`). Executor Uruks (Developer) use shallow clone (`--depth 1`) by default and deepen lazily on demand (e.g., when rebase is needed). Architect/Merge Master roles use full clone (needs history for merges, branch management, conflict resolution). Rationale: Uruks are distributed across nodes and don't share filesystems, ruling out worktrees and shared directories.
- Q: What is the default divergence handling strategy for concurrent same-branch commits? → A: Fetch + rebase. Agent pulls latest remote state, rebases local commits on top, then pushes. Escalation to organizer only occurs on actual content conflicts that rebase cannot auto-resolve.
- Q: What is the primary deliverable of this feature branch? → A: ADR (e.g., ADR-0021) capturing key architecture decisions, plus this spec as the detailed requirements reference. Follows the established project pattern (ADR-0012, 0015, 0020).
- Q: What should be explicitly out of scope? → A: CI/CD pipeline triggering is out of scope (deferred to a future platform-integration task covering GitHub/GitLab interactions). Git-LFS handling is in scope conceptually but will be specified in a separate ADR. Workspace disk quota/cleanup remains in scope as it directly affects agent operations.
- Q: When should a GitWorkspace be cleaned up after task completion? → A: Cleanup is role-dependent and tied to the Uruk lifecycle, not individual tasks. Long-lived roles (Architect) retain their workspace across tasks to avoid redundant re-cloning when reviewing work from other agents. Short-lived executor Uruks (Developer) with scoped, delimited tasks have their workspace cleaned up when the Uruk is decommissioned — the entire filesystem is torn down along with the Uruk.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST provide a git commit capability that stages specified files, creates a commit with a structured message, and pushes to the task's assigned branch.
- **FR-002**: The system MUST include the task ID, correlation ID, and agent role in every commit message, enabling full traceability between tasks and repository changes.
- **FR-003**: The system MUST scope write operations (commit, branch creation) to the agent's assigned branch and file paths, preventing agents from writing outside their designated workspace.
- **FR-004**: The system MUST detect when a branch has diverged before a commit and handle the divergence by fetching the latest remote state, rebasing local commits on top, and retrying the push. If rebase encounters content conflicts that cannot be auto-resolved, the system MUST escalate to the parent organizer. For shallow clones, the system deepens history as needed before rebasing.
- **FR-005**: The system MUST provide a git read capability that returns file contents at a specified git ref (branch HEAD, commit SHA, or tag) with snapshot-consistent reads.
- **FR-006**: The system MUST provide a branch creation capability that creates feature branches from a specified base, following the project's naming convention.
- **FR-007**: The system MUST provide a merge capability that merges a source branch into a target branch following the project's configured merge strategy (fast-forward, merge commit, or squash).
- **FR-008**: The system MUST enforce branch protection rules: direct commits and non-fast-forward pushes to protected branches are rejected; merges to protected branches require human authorization (via ADR-0020 interaction gates).
- **FR-009**: The system MUST support concurrent commits from multiple agents on the same branch by detecting and resolving conflicts, or escalating unresolvable conflicts to the parent organizer.
- **FR-010**: The system MUST record every git operation (commit, branch creation, merge, tag) in the observability stream with the operation type, agent identity, branch, and correlation ID.
- **FR-011**: The system MUST ensure that all git operations are atomic from the agent's perspective — either the operation completes fully or it fails cleanly with no partial state left on the branch.
- **FR-012**: The system MUST inject git credentials into agent workspaces without exposing credential material in working memory, logs, or task context.
- **FR-013**: The system MUST abstract the git hosting provider (local git, GitHub, GitLab, etc.) behind a capability interface, so agents are unaware of the specific provider.
- **FR-014**: The system MUST support a configurable merge strategy per project, including fast-forward only, merge commit, and squash merge.
- **FR-015**: The system MUST link commit SHAs to task step completion reports, enabling the control plane to track which commits belong to which task steps.
- **FR-016**: The system MUST clean up feature branches after successful merge according to the project's branch lifecycle policy (delete, archive, or retain).

### Key Entities

- **GitWorkspace**: A scoped git working directory assigned to a Uruk. Provisioned via `git clone` (shallow `--depth 1` for executor roles, full clone for Architect/Merge Master) followed by `git checkout <commit>`. Contains the repository clone, the assigned branch, and the injected credentials. The file scope (allowed write paths) is received per-task via `WorkspaceConfig` at task assignment and enforced at commit time — it is not a persistent workspace field. Shallow clones are deepened lazily (`git fetch --deepen` / `--unshallow`) when operations require history (e.g., rebase on divergence). Workspace lifecycle is tied to the Uruk, not individual tasks: long-lived roles (Architect) retain the workspace across tasks; executor Uruks have their workspace cleaned up at decommissioning along with the entire filesystem.
- **GitOperation**: A structured record of a git action performed by an agent, containing the operation type (commit, branch, merge, tag), the agent identity, the branch, the correlation ID, and operation-specific details (commit SHA, merge strategy used, etc.). Persisted in the observability stream for audit and traceability.
- **BranchPolicy**: Per-project configuration defining branch naming conventions, protection rules (which branches require human approval for merges), merge strategy preferences, and branch lifecycle rules (auto-delete after merge, retention period).
- **FileScope**: A set of file path patterns (globs) defining which files an agent is allowed to modify on its assigned branch. Assigned at task creation by the organizer agent. Write operations outside the scope are rejected.
- **MergeRequest**: A structured request from a Merge Master to merge a source branch into a target branch, containing pre-merge checks (all tasks complete, no conflicts, reviews obtained), the merge strategy, and the authorization status (approved by human for protected branches via ADR-0020).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Every commit produced by an agent is traceable to a specific task and step via correlation ID and task ID embedded in the commit message, with zero orphaned commits.
- **SC-002**: Multiple agents working concurrently on the same feature branch produce a consistent commit history with no lost changes and no corrupted branch state.
- **SC-003**: 100% of git operations (commits, merges, branch creations) are recorded in the observability stream with full provenance metadata.
- **SC-004**: Branch protection rules are enforced with zero unauthorized direct commits or merges to protected branches.
- **SC-005**: Git credential material never appears in agent working memory, task logs, or prompt context.
- **SC-006**: Merge conflicts between concurrent agents are detected before corrupting branch state, and escalated to the appropriate organizer within one escalation cycle.
- **SC-007**: The git capability interface abstracts the hosting provider such that switching providers requires zero changes to agent logic or task definitions.

## Out of Scope

- **CI/CD pipeline triggering** — deferred to a future platform-integration feature covering Orthanc interactions with GitHub, GitLab, and other external platforms.
- **Git-LFS detailed handling** — acknowledged as relevant but will be specified in a separate dedicated ADR. The current spec limits LFS to rejecting oversized commits with a clear error (see Edge Cases).

## Security Considerations

This feature introduces git credential material (SSH keys, HTTPS tokens) into the node agent environment and grants agents write access to shared repositories. The following threat vectors are addressed:

- **Credential leakage to AI working memory**: Credentials are held in the node agent's `CredentialProvider` (ADR-0015), never serialized to working memory, checkpoints, or task logs. Delivery uses a dedicated `ProvisionCredentials` RPC separate from `AssignTaskRequest` (FR-012, SC-005).
- **Credential leakage to child processes**: The `GIT_ASKPASS` + Unix socket broker pattern ensures tokens are only delivered to git processes on demand. Environment variables inherited by `shell_exec` child processes do not contain credential material.
- **Unauthorized branch writes**: FileScope enforcement (FR-003) prevents agents from writing outside their designated paths. Branch protection rules (FR-008) reject direct commits to protected branches. Policy violations are logged in the observability stream.
- **Merge race conditions**: Concurrent merges to the same target branch are serialized via a control-plane distributed lock, preventing corrupted branch state (Edge Case #6).
- **Credential persistence on disk**: SSH keys are loaded via `memfd_create` (anonymous in-memory file descriptor) and never written to the filesystem. HTTPS tokens exist only in the credential broker's memory and are zeroized on revocation (`secrecy` crate with `Zeroize` on drop).
- **Transport security**: All credential delivery and git operation reporting uses the existing mTLS-authenticated gRPC channel (ADR-0017/0018). No new unauthenticated surfaces are introduced.

## Assumptions

- The existing dual-channel communication system (ADR-0012) provides the conceptual framework for git operations as the "git channel." This feature formalizes the operational protocols on top of that framework.
- The existing capability model (ADR-0015) defines `git_commit` and `git_read` as built-in capabilities. This feature extends the capability set and specifies detailed operational semantics for all git operations.
- The human authorization mechanism for protected branch merges (ADR-0020) is available and provides the interaction gate for merge approval.
- Each Uruk operates in an isolated filesystem environment where a git working directory can be provisioned. The node agent manages the workspace lifecycle.
- The control plane manages project-level configuration (branch policies, merge strategies, naming conventions). Agents receive this configuration via their task assignment.
- Git operations are performed on the node agent side (not by the control plane), following the existing pattern where capabilities execute locally on the Uruk's node.
