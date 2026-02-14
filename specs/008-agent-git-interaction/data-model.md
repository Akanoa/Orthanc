# Data Model: Agent-Git Interaction

**Feature**: 008-agent-git-interaction | **Date**: 2026-02-14

## Entities

### GitWorkspace

A scoped git working directory assigned to a Uruk for the duration of its lifecycle.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `workspace_id` | `string (UUID)` | PK, unique | Unique identifier for this workspace instance |
| `uruk_id` | `string (UUID)` | FK → Uruk, not null | The Uruk that owns this workspace |
| `project_id` | `string (UUID)` | FK → Project, not null | Project repository being worked on |
| `repository_url` | `string (URL)` | not null | Remote repository URL (credential-free) |
| `branch` | `string` | not null | Currently checked-out branch |
| `commit_ref` | `string (SHA)` | not null | Commit SHA the workspace was checked out at |
| `local_path` | `string (path)` | not null, unique per node | Filesystem path to the working directory |
| `clone_depth` | `uint32` | nullable | Shallow clone depth; null = full clone |
| `file_scope` | `FileScope` | not null | Allowed write paths (glob patterns) |
| `state` | `WorkspaceState` | not null | Current lifecycle state |
| `created_at` | `timestamp` | not null | When the workspace was provisioned |
| `last_operation_at` | `timestamp` | nullable | Timestamp of most recent git operation |

**State Transitions**:

```
UNPROVISIONED → CLONING → READY → DEEPENING → READY
                   ↓                              ↓
                 FAILED                        FAILED
                                                  ↓
READY → DECOMMISSIONED (terminal — filesystem cleanup)
```

- `UNPROVISIONED`: Uruk spawned, no git workspace yet (lazy provisioning)
- `CLONING`: Clone in progress
- `READY`: Workspace available for operations
- `DEEPENING`: Shallow clone being deepened (e.g., for rebase)
- `FAILED`: Clone/deepen failed; retry or escalate
- `DECOMMISSIONED`: Uruk decommissioned; workspace cleaned up

**Input vs. Runtime fields**: The `WorkspaceConfig` proto message (delivered via `AssignTaskRequest`) provides the *input* for workspace creation: `repository_url`, `branch`, `commit_ref`, `clone_depth`, and `file_scope`. The remaining fields (`workspace_id`, `local_path`, `state`, `created_at`, `last_operation_at`) are populated by the node agent at runtime during provisioning. `file_scope` is per-task (received with each task assignment), not a persistent workspace property — for long-lived Uruks (Architect) the scope updates with each new task.

**Identity & Uniqueness**: One workspace per Uruk per project. If a Uruk works on multiple projects (unlikely but possible for Architect), each gets a separate workspace.

---

### GitOperation

An immutable audit record of a git action performed by an agent.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `operation_id` | `string (UUID)` | PK, unique | Unique operation identifier |
| `operation_type` | `GitOperationType` | not null | Type of operation performed |
| `uruk_id` | `string (UUID)` | FK → Uruk, not null | Agent that performed the operation |
| `agent_role` | `string` | not null | Role of the agent (developer, architect, merge_master) |
| `task_id` | `string (UUID)` | FK → Task, not null | Task context for this operation |
| `correlation_id` | `string (UUID)` | not null | Distributed tracing correlation ID |
| `branch` | `string` | not null | Branch the operation was performed on |
| `project_id` | `string (UUID)` | FK → Project, not null | Project repository |
| `details` | `GitOperationDetails` (oneof) | not null | Operation-specific details |
| `outcome` | `GitOperationOutcome` | not null | Success/failure/escalated |
| `started_at` | `timestamp` | not null | When the operation began |
| `completed_at` | `timestamp` | nullable | When the operation completed |
| `error_message` | `string` | nullable | Error details if failed |

**GitOperationType** enum:
- `COMMIT` — staged files, created commit, pushed
- `BRANCH_CREATE` — created a new branch from base
- `BRANCH_DELETE` — deleted/archived a branch
- `MERGE` — merged source into target branch
- `READ` — read file(s) at a specific ref
- `REBASE` — rebased local commits on updated remote
- `FETCH` — fetched remote state
- `TAG` — created a tag

**GitOperationOutcome** enum:
- `SUCCESS` — operation completed normally
- `FAILED` — operation failed (error_message populated)
- `CONFLICT_ESCALATED` — conflict detected, escalated to organizer
- `AUTHORIZATION_PENDING` — merge awaiting human approval (ADR-0020)

---

### GitOperationDetails (oneof)

#### CommitDetails

| Field | Type | Description |
|-------|------|-------------|
| `commit_sha` | `string` | Resulting commit SHA |
| `parent_sha` | `string` | Parent commit SHA |
| `message` | `string` | Structured commit message |
| `modified_files` | `string[]` | List of file paths modified |
| `was_rebased` | `bool` | Whether a rebase was needed before push |

#### BranchCreateDetails

| Field | Type | Description |
|-------|------|-------------|
| `branch_name` | `string` | Name of the created branch |
| `base_branch` | `string` | Branch it was created from |
| `base_commit` | `string` | Commit SHA of the base |

#### BranchDeleteDetails

| Field | Type | Description |
|-------|------|-------------|
| `branch_name` | `string` | Name of the deleted branch |
| `final_commit` | `string` | Last commit on the branch before deletion |
| `merged_into` | `string` | Target branch it was merged into (if applicable) |

#### MergeDetails

| Field | Type | Description |
|-------|------|-------------|
| `source_branch` | `string` | Branch being merged |
| `target_branch` | `string` | Branch being merged into |
| `merge_strategy` | `MergeStrategy` | Strategy used (ff, merge_commit, squash) |
| `merge_commit_sha` | `string` | Resulting merge commit SHA (if not ff) |
| `authorization_id` | `string` | ADR-0020 interaction ID (for protected branches) |

#### ReadDetails

| Field | Type | Description |
|-------|------|-------------|
| `ref` | `string` | Git ref used for the read (branch, SHA, tag) |
| `file_paths` | `string[]` | Files read |

#### RebaseDetails

| Field | Type | Description |
|-------|------|-------------|
| `rebased_commits` | `uint32` | Number of commits rebased |
| `onto_sha` | `string` | Commit rebased onto |
| `conflict_files` | `string[]` | Files with conflicts (if escalated) |

---

### BranchPolicy

Per-project configuration for branch management.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `project_id` | `string (UUID)` | FK → Project, PK | Project this policy belongs to |
| `naming_convention` | `string (pattern)` | not null | Branch naming pattern (e.g., `feat/{task_id}-{description}`) |
| `protected_branches` | `string[]` | not null | Branch patterns requiring human approval for merges (e.g., `main`, `release/*`) |
| `default_merge_strategy` | `MergeStrategy` | not null | Default strategy for non-protected merges |
| `protected_merge_strategy` | `MergeStrategy` | not null | Strategy for protected branch merges |
| `branch_lifecycle` | `BranchLifecycle` | not null | What happens after merge |
| `max_commit_size_bytes` | `uint64` | nullable | Maximum commit size; rejects if exceeded (LFS boundary) |

**MergeStrategy** enum:
- `FAST_FORWARD` — ff-only; fails if not possible
- `MERGE_COMMIT` — always create a merge commit
- `SQUASH` — squash all commits into one

**BranchLifecycle** enum:
- `DELETE_AFTER_MERGE` — delete branch immediately
- `ARCHIVE_AFTER_MERGE` — rename to `archive/<branch>` prefix
- `RETAIN` — keep branch indefinitely

---

### FileScope

Write permission boundary for an agent on its assigned branch.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `task_id` | `string (UUID)` | FK → Task, PK | Task this scope applies to |
| `allowed_paths` | `string[]` | not null, non-empty | Glob patterns of writable paths (e.g., `src/auth/**`, `tests/auth/**`) |
| `denied_paths` | `string[]` | nullable | Explicit deny overrides (takes precedence over allowed) |

**Validation rules**:
- Write operations (commit, file_write) check the modified file paths against the scope before proceeding.
- Denied paths take precedence over allowed paths.
- Read operations are NOT scoped — any agent can read any file.

---

### MergeRequest

A structured request to merge a source branch into a target.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `merge_request_id` | `string (UUID)` | PK, unique | Unique identifier |
| `project_id` | `string (UUID)` | FK → Project, not null | Target project |
| `source_branch` | `string` | not null | Branch to merge |
| `target_branch` | `string` | not null | Branch to merge into |
| `merge_strategy` | `MergeStrategy` | not null | Strategy to use (from BranchPolicy or override) |
| `requestor_uruk_id` | `string (UUID)` | FK → Uruk, not null | Merge Master that initiated |
| `task_id` | `string (UUID)` | FK → Task, not null | Task context |
| `pre_checks` | `MergePreChecks` | not null | Pre-merge validation results |
| `authorization_status` | `AuthorizationStatus` | not null | Human approval state (for protected branches) |
| `interaction_id` | `string (UUID)` | nullable | ADR-0020 interaction ID (if authorization required) |
| `state` | `MergeRequestState` | not null | Current state |
| `created_at` | `timestamp` | not null | When the request was created |
| `completed_at` | `timestamp` | nullable | When the merge completed |
| `result_commit_sha` | `string` | nullable | Merge commit SHA on success |

**MergePreChecks**:

| Field | Type | Description |
|-------|------|-------------|
| `all_tasks_complete` | `bool` | All tasks on the feature branch are done |
| `no_conflicts` | `bool` | No merge conflicts detected |
| `branch_up_to_date` | `bool` | Source branch is up-to-date with target |
| `incomplete_task_ids` | `string[]` | Task IDs still in progress (if any) |
| `conflict_files` | `string[]` | Files with conflicts (if any) |

**MergeRequestState**:
- `PENDING_CHECKS` — pre-merge checks in progress
- `CHECKS_FAILED` — pre-checks failed (conflicts, incomplete tasks)
- `PENDING_AUTHORIZATION` — waiting for human approval (protected branches)
- `AUTHORIZED` — human approved; ready to merge
- `MERGING` — merge in progress (lock acquired)
- `COMPLETED` — merge successful
- `FAILED` — merge failed
- `CANCELLED` — merge cancelled by requestor or organizer

**AuthorizationStatus**:
- `NOT_REQUIRED` — target is not a protected branch
- `PENDING` — human approval requested via ADR-0020
- `APPROVED` — human approved the merge
- `REJECTED` — human rejected the merge

---

## Relationships

```
Project 1──* BranchPolicy       (one policy per project)
Project 1──* GitWorkspace        (many workspaces across nodes)
Uruk    1──* GitWorkspace        (one per project per Uruk)
Task    1──1 FileScope           (one scope per task)
Task    1──* GitOperation        (many operations per task)
Uruk    1──* GitOperation        (many operations per Uruk)
Uruk    1──* MergeRequest        (Merge Master creates merge requests)
MergeRequest *──1 InteractionRequest  (protected merges link to ADR-0020 interaction)
```

## Storage Strategy

- **GitOperation**: Append-only audit table in PostgreSQL (control plane). High write volume; consider partitioning by `project_id` and `started_at`.
- **BranchPolicy**: PostgreSQL (control plane). Low write frequency; read on task assignment.
- **MergeRequest**: PostgreSQL (control plane). Moderate write frequency; state transitions tracked.
- **GitWorkspace**: In-memory on node agent (not persisted to PostgreSQL). Reconstructible from Uruk state — if node restarts, workspace is re-provisioned. Node agent reports workspace state to control plane via heartbeat for observability.
- **FileScope**: Delivered as part of task assignment (`AssignTaskRequest`). Stored in node agent memory alongside the task definition.
