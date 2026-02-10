# Data Model: Uruk Data-Plane

**Feature Branch**: `003-uruk-data-plane`
**Date**: 2026-02-10
**Source**: [spec.md](spec.md) entities + [research.md](research.md) findings

## Entity Overview

```
┌─────────────┐    1      *  ┌──────────────────┐
│  TaskQuota   │─────────────│      Task         │
│ (per root)   │             │  (tree structure) │
└─────────────┘             └──────────────────┘
                                │ 1          │ 1
                                │            │
                            * │            │ *
                    ┌──────────────┐  ┌──────────────────┐
                    │  Checkpoint   │  │ WorkingMemoryEntry │
                    └──────────────┘  └──────────────────┘

┌─────────────────┐          ┌──────────────┐
│ Capability       │          │ SpawnRequest  │
│ (registry, not   │          │ (transient)   │
│  persisted)      │          └──────────────┘
└─────────────────┘

> **Note on blob references**: `WorkingMemoryEntry.blob_ref` is an opaque string reference (URI) to the centralized object store, not a separate entity. Large payloads are stored via the `StoreBlob` RPC and referenced by this string. No `BlobRef` entity is needed — the string itself is the foreign key into the object store.
```

---

## Entities

> **Scope**: This section documents persisted entities and key request types (e.g., `SpawnRequest`) that map directly to proto messages. Proto response and view types (`SpawnResponse`, `SpawnedChild`, `StepMetrics`, `ChildResultDelivery`, `QuotaSnapshot`, etc.) are documented solely in the proto files themselves; they are projections of the persisted entities and do not warrant separate data model entries.

### Task

The central entity. Represents a unit of work assigned by an organizer and executed by an Uruk.

| Field | Type | Description | Constraints |
|-------|------|-------------|-------------|
| `id` | UUID | Unique task identifier | PK, auto-generated |
| `parent_task_id` | UUID (nullable) | Parent task in the tree | FK → Task.id, NULL for root tasks |
| `root_task_id` | UUID | Root of the task tree | FK → Task.id, denormalized for O(1) quota lookups |
| `correlation_id` | UUID | Links text/git channel messages | Shared with ADR-0012 Message.correlation_id |
| `fencing_token` | u64 | Current assignment's fencing token | Monotonically increasing via sequence |
| `status` | TaskStatus (enum) | Current lifecycle state | Valid transitions enforced (see state machine) |
| `role` | String | Agent role for this task | One of the roles from ADR-0011 (architect, developer, etc.) |
| `capability_grade` | CapabilityGrade (enum) | Executor or Organizer | From ADR-0010 |
| `assigned_node` | String (nullable) | Node where the Uruk is running | NULL when pending |
| `depth` | u32 | Distance from root in the tree | 0 for root tasks, enforced ≤ max_depth |
| `task_definition` | String | What to do — the order payload | From organizer's text channel order |
| `scoped_context` | bytes | Initial context provided by organizer | Filtered per ADR-0011 scoping rules |
| `last_checkpoint_step` | u64 | Last successfully checkpointed step | 0 initially |
| `error_strategy` | ErrorStrategy (enum) | How to handle capability step failures | `retry`, `skip`, or `abort` |
| `step_timeout_ms` | u64 | Max duration for a single capability step | Default: 300000 (5 minutes) |
| `max_step_retries` | u32 | Max retries per failed step before applying error_strategy | Default: 3 |
| `backoff_base_ms` | u64 | Base delay for exponential backoff on step retry | Default: 1000 |
| `max_retries` | u32 | Max redistribution attempts (task-level) | Configurable per task |
| `retry_count` | u32 | Current redistribution count | Incremented on each reassignment |
| `created_at` | Timestamp | Creation time | |
| `updated_at` | Timestamp | Last modification time | |

**Identity rules**: Tasks are uniquely identified by `id`. The combination of `root_task_id` + `parent_task_id` defines tree membership. `fencing_token` is unique per assignment (not per task — reassignment generates a new token).

**Relationships**:
- Self-referential: `parent_task_id` → `Task.id` (tree structure)
- One-to-many: Task → Checkpoint (one per completed step)
- One-to-many: Task → WorkingMemoryEntry (append-only log)
- Many-to-one: Task → TaskQuota (via `root_task_id`)

---

### TaskStatus — State Machine

```
                         ┌──────────┐
                         │ pending  │
                         └────┬─────┘
                              │ assign
                         ┌────▼─────┐
                    ┌───►│ assigned │─────── fail ────────┐
                    │    └────┬─────┘                     │
                    │         │ start                     │
                    │    ┌────▼─────┐                     │
                    │ ┌──│ running  │◄────────────────┐   │
                    │ │  └──┬────┬──┘                 │   │
                    │ │     │    │                    │   │
                    │ │     │    │               ┌────┴───┴──┐
                    │ │     │    └──checkpoint──►│checkpointd│
                    │ │     │                    └─┬──┬──┬───┘
                    │ │     │      resume ┌────────┘  │  │
                    │ │     │             │    done   │  │ fail
                    │ │     │             │           │  │
                    │ │     ▼             ▼           │  │
                    │ │  ┌────────┐  (back to         │  │
                    │ │  │waiting │   running)         │  │
                    │ │  └─┬──┬──┘                    │  │
                    │ │    │  │ fail                   │  │
                    │ │    │  └──────────────┐  ┌─────┘  │
                    │ │    │ signal          │  │        │
                    │ │    └──►(back to running) │        │
                    │ │                      │  │        │
                    │ │  ┌────────────┐      │  │        │
                    │ └─►│ completed  │◄─────┘  │        │
                    │    └────────────┘  (terminal)       │
                    │    ┌────────────┐         │        │
                    │ ┌─►│  failed    │◄────────┴────────┘
                    │ │  └────────────┘  (terminal)
                    │ │
                    │ │  ┌────────────┐
                    │ └─►│ cancelled  │  (terminal)
                    │    └────────────┘
                    │
                    └── redistribute (from failed, on retry)
```

**Valid transitions**:

| From | To | Trigger |
|------|----|---------|
| `pending` | `assigned` | Control plane assigns task to a node/Uruk |
| `assigned` | `running` | Uruk begins execution |
| `running` | `waiting` | Uruk suspends for async operation (AI call, child completion) |
| `running` | `checkpointed` | Step completes and checkpoint is persisted |
| `running` | `failed` | Unrecoverable error, or step retries exhausted with error_strategy=abort |
| `waiting` | `running` | Signal received (provider response, child result, timeout) |
| `waiting` | `failed` | Timeout expires with no signal, or dependent child permanently failed |
| `assigned` | `failed` | Node crashes before Uruk starts, or Uruk spawn fails |
| `checkpointed` | `running` | Uruk resumes from checkpoint to execute next step |
| `checkpointed` | `completed` | Final step checkpoint persisted; no more steps remain |
| `checkpointed` | `failed` | Node fails during resume, or checkpoint is corrupted |
| `failed` | `assigned` | Redistribution to a new Uruk (if retry_count < max_retries) |
| Any non-terminal | `cancelled` | Organizer cancels the task |

**Terminal states**: `completed`, `failed` (after max retries), `cancelled`.

> **Proto convention**: The `TaskStatus` enum in `uruk_task.proto` includes a `TASK_STATUS_UNSPECIFIED = 0` sentinel value per proto3 convention. This is not a valid application state — it exists only to detect unset fields. The 8 states above are the only valid lifecycle states.

**Invariants**:
- Only one Uruk may hold a valid fencing token for a task at any time.
- `failed` → `assigned` transition increments `retry_count` and generates a new `fencing_token`.
- `cancelled` is reachable from any non-terminal state.

---

### TaskQuota

Resource budget for a task tree (attached to the root task).

| Field | Type | Description | Constraints |
|-------|------|-------------|-------------|
| `root_task_id` | UUID | Root task this quota applies to | PK, FK → Task.id |
| `max_uruks` | u32 | Maximum total Uruks in the tree | Includes the root Uruk |
| `max_depth` | u32 | Maximum spawn depth | Default: 2 |
| `max_token_budget` | u64 | Total AI tokens allowed across tree | Across all providers |
| `max_compute_seconds` | u64 | Total compute time allowed | Wall-clock time |
| `consumed_uruks` | u32 | Current total Uruks spawned | Atomically updated on spawn |
| `consumed_tokens` | u64 | Current total tokens consumed | Updated on each AI call completion |
| `consumed_compute_seconds` | u64 | Current compute seconds consumed | Updated on task completion |

**Invariants**:
- `consumed_uruks ≤ max_uruks` (enforced atomically on spawn)
- `depth ≤ max_depth` for any task in the tree (enforced on spawn)
- Quota exists for every root task (1:1 relationship)

---

### Checkpoint

Snapshot of task state after a completed capability step.

| Field | Type | Description | Constraints |
|-------|------|-------------|-------------|
| `task_id` | UUID | The task this checkpoint belongs to | FK → Task.id |
| `step_sequence` | u64 | Monotonically increasing step number | Unique per task |
| `fencing_token` | u64 | Token at time of checkpoint | Must match task's current token |
| `capability_type` | String | Which capability produced this step | e.g., "ai_complete", "git_commit" |
| `input_hash` | bytes (32) | SHA-256 of step input | For deduplication on resume |
| `output_ref` | UUID | Pointer to corresponding WorkingMemoryEntry | FK → WorkingMemoryEntry |
| `checksum` | u32 | CRC32 of serialized checkpoint payload | Integrity check |
| `created_at` | Timestamp | When checkpoint was persisted | |

**Identity**: Composite key `(task_id, step_sequence)`.

**Invariants**:
- `step_sequence` is strictly increasing per task (no gaps on normal execution; gaps possible on resume if the retried step produces a new sequence number).
- `fencing_token` must match the task's current token at write time (enforced by control plane).
- `checksum` is verified on read (corrupted checkpoints fall back to previous valid checkpoint).

**Resume Flow**: On redistribution, the control plane assembles a `TaskCheckpointState` (proto message in `uruk_task.proto`) containing the last `Checkpoint`, all accumulated `WorkingMemoryEntry` records, and the `last_step_sequence`. This is delivered to the new Uruk via `AssignTaskRequest.resume_state`. For new tasks, `resume_state` is unset (empty). If the last checkpoint is corrupted (checksum mismatch), the control plane falls back to the previous valid checkpoint and truncates working memory accordingly — this fallback is transparent to the resumed Uruk (it simply sees an older checkpoint). The control plane emits its own observability event for corruption detection.

---

### WorkingMemoryEntry

A single entry in the task's append-only context log.

| Field | Type | Description | Constraints |
|-------|------|-------------|-------------|
| `id` | UUID | Unique entry identifier | PK |
| `task_id` | UUID | The task this entry belongs to | FK → Task.id |
| `step_sequence` | u64 | Matches corresponding checkpoint | |
| `entry_type` | EntryType (enum) | Type of content | See enum below |
| `payload` | bytes | The actual content | Inline if small, blob_ref if large |
| `blob_ref` | String (nullable) | Reference to object store | Non-null when payload exceeds threshold |
| `payload_size` | u64 | Size in bytes | For context windowing budget |
| `created_at` | Timestamp | When entry was created | |
| `capability_type` | String | Which capability produced this entry | e.g., "ai_complete", "git_commit" (FR-017) |

**EntryType enum**: `prompt_sent`, `ai_response`, `artifact`, `decision`, `tool_call`, `tool_result`, `child_result`, `error`, `status_update`.

> **Proto mapping**: `EntryType` maps to `WorkingMemoryEntryType` in `uruk_task.proto`. The proto enum uses `SCREAMING_SNAKE_CASE` with a `ENTRY_TYPE_` prefix (e.g., `ENTRY_TYPE_PROMPT_SENT`) per proto3 naming conventions.

**Invariants**:
- Append-only: entries are never modified or deleted during task execution.
- `payload` and `blob_ref` are mutually exclusive for content storage (one is the inline content, the other is the reference to external storage).

---

### SpawnRequest (transient — not persisted as its own entity)

A request from a parent Uruk to the control plane to create one or more child Uruks.

| Field | Type | Description |
|-------|------|-------------|
| `parent_task_id` | UUID | The requesting parent task |
| `root_task_id` | UUID | Root of the task tree |
| `parent_fencing_token` | u64 | Fencing token of the parent (validated by control plane) |
| `children` | repeated SpawnRequestEntry | One entry per requested child |

**SpawnRequestEntry** (nested):

| Field | Type | Description |
|-------|------|-------------|
| `requested_role` | String | Role for the child Uruk |
| `sub_task_definition` | String | What the child should do |
| `context_payload` | bytes | Scoped context for the child |

> **Proto mapping**: Maps directly to `SpawnRequest` and `SpawnRequestEntry` in `uruk_execution.proto`. Multiple children are spawned by adding multiple entries to the `children` list (replaces the earlier `requested_count` concept).

**Lifecycle**: SpawnRequest is validated (quota check against `root_task_id`, depth check, role check per ADR-0011, fencing token validation) and either approved (child Tasks are created) or rejected (parent Uruk is notified with reason). The request itself is not persisted — the resulting Task entities are the durable records.

---

### Capability (runtime registry — not persisted)

Defines an operation type available to Uruks.

| Field | Type | Description |
|-------|------|-------------|
| `name` | String | Unique capability identifier | 
| `description` | String | Human-readable description (used in AI prompts) |
| `input_schema` | JSON Schema | Expected input structure |
| `output_schema` | JSON Schema | Output structure |

**Built-in capabilities** (initial set):
- `ai_complete` — Call AI provider via adapter trait (ADR-0009)
- `git_commit` — Commit changes to assigned branch
- `git_read` — Read file contents from repository
- `file_write` — Write file to workspace
- `shell_exec` — Execute sandboxed shell command
- `spawn_child` — Request child Uruk creation (organizer-grade only)

**Extensibility**: New capabilities are registered at node agent startup via `CapabilityRegistry::register()`. No engine modification required (FR-007).

---

### UrukState ↔ TaskStatus Mapping

`UrukState` (in `uruk_observability.proto`) describes the Uruk **process** state — what the worker is doing right now. `TaskStatus` (in `uruk_task.proto` and the Task entity above) describes the **task lifecycle** state — where the task is in its overall progression. They are related but not 1:1:

| UrukState (process) | Corresponding TaskStatus (lifecycle) | Notes |
|---------------------|--------------------------------------|-------|
| `URUK_STATE_IDLE` | `assigned` | Uruk spawned, waiting to start execution |
| `URUK_STATE_EXECUTING` | `running` | Uruk actively running a capability step |
| `URUK_STATE_WAITING_FOR_EXTERNAL` | `waiting` | Uruk suspended pending AI response / child result |
| `URUK_STATE_CHECKPOINTING` | `running` → `checkpointed` | Transient: Uruk persisting checkpoint; task transitions to `checkpointed` on success |
| `URUK_STATE_SHUTTING_DOWN` | `completed` / `failed` / `cancelled` | Uruk cleaning up; task has reached or is approaching a terminal state |

> `UrukState` is ephemeral (reported via heartbeat, not persisted). `TaskStatus` is durable (stored in PostgreSQL). A single `TaskStatus` may span multiple `UrukState` transitions (e.g., `running` encompasses both `EXECUTING` and brief `CHECKPOINTING` periods).

---

### Uruk Identity

`uruk_id` (used in `HeartbeatRequest`, `UrukEvent`, and `UrukStatus` in `uruk_observability.proto`) is a node-local UUID generated when the Uruk process is spawned. It is ephemeral — not persisted beyond observability events — and has a 1:1 relationship with a task assignment: one `uruk_id` per `(task_id, fencing_token)` pair. A redistributed task on a new node gets a new `uruk_id`.

---

### Heartbeat Directives

The `HeartbeatResponse` in `uruk_observability.proto` may carry `Directive` messages (`DIRECTIVE_CANCEL_TASK`, `DIRECTIVE_DRAIN_NODE`, `DIRECTIVE_UPDATE_PRIORITY`). These are best-effort hints piggybacked on the heartbeat cycle, used when the control plane cannot reach the node via a direct RPC (e.g., during partial network issues where the heartbeat channel is still open but targeted RPCs fail). They do NOT replace explicit RPCs:

- `DIRECTIVE_CANCEL_TASK` is a fallback for `CancelTask` RPC. The explicit RPC takes precedence and carries a fencing token for verification; the directive does not.
- `DIRECTIVE_DRAIN_NODE` implements the node-draining concept from the spec's edge cases. No explicit drain RPC exists; this is the sole mechanism.
- `DIRECTIVE_UPDATE_PRIORITY` is reserved for future use; no corresponding FR exists yet.

---

### NodeResourceEnvelope (local configuration — not persisted per-task, not transmitted via gRPC)

Loaded at node agent startup from local configuration (environment variables or config file). Not a gRPC message — the corresponding runtime values are reported via `ResourceUsage` in `uruk_observability.proto` heartbeats.

| Field | Type | Description | Proto `ResourceUsage` counterpart |
|-------|------|-------------|-----------------------------------|
| `node_id` | String | Node identifier | (in `HeartbeatRequest.node_id`) |
| `max_uruks` | u32 | Semaphore size for Uruk spawning | `ResourceUsage.max_uruks` |
| `memory_limit_mb` | u64 | Memory limit for all Uruks on this node | `ResourceUsage.memory_limit_mb` |
| `disk_limit_mb` | u64 | Disk space limit for Uruk workspaces | `ResourceUsage.disk_limit_mb` |

---

## Validation Rules

### Task Assignment
- Node must have available Semaphore permits (`max_uruks` not reached)
- Task must be in `pending` or `failed` (for redistribution) state
- Fencing token must be freshly generated on assignment

### Spawn Request
- Parent must be organizer-grade (FR-020)
- `parent_fencing_token` must match the parent task's current fencing token
- `root_task.consumed_uruks + len(children) ≤ root_task.max_uruks`
- `parent.depth + 1 ≤ root_task.max_depth` (FR-024, default max: 2)
- Each child's `requested_role` must exist in the role registry (ADR-0011)

### Checkpoint Persistence
- `fencing_token` in checkpoint must match task's current token
- `step_sequence` must equal `last_checkpoint_step + 1`
- `checksum` (CRC32) must validate against serialized payload
- All writes are transactional (working memory entry + checkpoint + task update)
- **RPC ordering**: `PersistCheckpoint` (TaskService) MUST succeed before `ReportStepCompletion` (ExecutionService) is called. If `PersistCheckpoint` fails, no step completion is reported. `ReportStepCompletion` is best-effort — if it fails, the checkpoint remains valid but quota accounting may be under-counted
- **Entry ID ownership**: `WorkingMemoryEntry.id` is generated client-side by the Uruk (UUID v7 for time-sortability). The control plane persists it as-is. `Checkpoint.output_ref` is derived by the control plane from the `entry.id` submitted inline in `PersistCheckpointRequest` — the Uruk does not send `output_ref` separately

### Assignment Revocation
- Control plane calls `RevokeAssignment` RPC (`uruk_task.proto`) when it detects split-brain (two Uruks holding tokens for the same task) or initiates redistribution after heartbeat timeout
- `old_fencing_token` must match the token the target Uruk is currently holding
- On receipt, the node agent MUST: log a warning, abort the Uruk's execution, release local resources
- After revocation, any subsequent `PersistCheckpoint` call using the revoked fencing token is rejected by the control plane with `PERMISSION_DENIED`
- This is the mechanism implementing fencing token invalidation described in the spec's split-brain edge case

### Task Cancellation
- Task must be in a non-terminal state
- `fencing_token` in `CancelTaskRequest` must match the task's current token
- If `cascade=true`, all children in the task tree are also cancelled recursively
- If `cascade=false`, only the target task is cancelled; children continue executing and are escalated to the dispatching organizer as orphans (see FR-025)
- Running Uruks are signalled to checkpoint and exit

---

## Context Windowing Rules

When working memory exceeds the AI provider's context window limit:

1. **Always include**: Original task definition + most recent 3 working memory entries
2. **Summarize**: Older entries are replaced with AI-generated summaries (using a dedicated summarization capability call)
3. **Priority order** (higher priority entries retained longer): `decision` > `error` > `tool_result` > `child_result` > `ai_response` > `tool_call` > `artifact` > `status_update` > `prompt_sent`
4. **Budget**: Total context size = provider's context window × 0.7 (reserve 30% for the AI's response)
5. **Configuration**: Windowing strategy is configurable per capability grade (organizer gets more context than executor)
