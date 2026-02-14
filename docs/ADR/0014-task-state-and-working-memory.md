# 0014: Task State and Working Memory

**Status**: Accepted
**Date**: 2026-02-10

## Context

Orthanc orchestrates AI agents as long-running, multi-step workers
(Uruks) distributed across nodes. Tasks take time -- a single
task may involve dozens of AI calls, file operations, and child
task coordination spanning minutes to hours. During that window,
AI calls fail, nodes crash, network partitions occur, and providers
impose rate limits. Without a durable state model, any node failure
loses all in-flight work, and the system cannot fulfill its core
promise of distributed resilience.

The [Orthanc Constitution](../../.specify/memory/constitution.md)
mandates this explicitly:

> **Principle V (Distributed Resilience)**: Agent task state MUST be
> persisted such that a crashed agent's work can be recovered or
> reassigned. No single node failure may cause data loss or render
> the orchestrator inoperable.

The spec clarification session established two foundational
decisions that shape this ADR:

1. **Step-based checkpointing**: Checkpoint after every completed
   capability step. At most one in-progress step of work is lost
   on failure (FR-004).
2. **Redistribution, not rewind**: Failed tasks are handed off from
   the last checkpoint to a new Uruk on any available node, not
   rewound on the same Uruk (FR-005). This requires that all
   durable state live in the centralized control plane. Executor
   Uruks are stateless between tasks. Organizer Uruks (ADR-0013)
   retain their workspace and local clone state across task
   boundaries, but task-specific working memory is still scoped
   to each individual task and persisted in the control plane per
   this redistribution model.

Without this architecture, Orthanc degrades to a fire-and-forget
dispatcher: every node failure loses in-flight work, every AI
timeout requires manual restart, and multi-step tasks have no
coherent memory. Users cannot trust a "virtual company" that
forgets what it was doing.

This ADR covers tasks T011 through T016 from the spec plan and
is the most detailed of the four Uruk data-plane ADRs, as it
defines the core task lifecycle that ADR-0013 (execution model),
ADR-0015 (capabilities), and ADR-0016 (task trees and quotas)
all depend on.

## Decision

### Task State Machine

Every task in Orthanc has a well-defined lifecycle expressed as a
finite state machine with eight states (FR-008). State transitions
are validated -- only permitted transitions are allowed (FR-009).

#### States

| State | Description |
|-------|-------------|
| `pending` | Task created, not yet assigned to any node |
| `assigned` | Control plane has assigned the task to a node; Uruk not yet executing |
| `running` | Uruk is actively executing a capability step |
| `waiting` | Uruk has suspended execution, awaiting an async result (AI response, child completion, signal) |
| `checkpointed` | A capability step has completed and its checkpoint has been durably persisted |
| `completed` | All steps finished; task produced its final output (terminal) |
| `failed` | Task encountered an unrecoverable error or exhausted retries (terminal after max retries) |
| `cancelled` | Task was explicitly cancelled by an organizer (terminal) |

The `TaskStatus` enum in `uruk_task.proto` includes a
`TASK_STATUS_UNSPECIFIED = 0` sentinel per proto3 convention.
This is not a valid application state -- it exists only to detect
unset fields.

#### Valid Transitions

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

**Terminal states**: `completed`, `failed` (after max retries
exhausted), `cancelled`.

#### State Diagram

```
                      ┌───────────┐
                      │  pending  │
                      └─────┬─────┘
                            │ assign
                      ┌─────▼─────┐
                 ┌───>│ assigned  │──── fail ────────────┐
                 │    └─────┬─────┘                      │
                 │          │ start                       │
                 │    ┌─────▼─────┐                      │
                 │ ┌──│  running  │<─────────────────┐   │
                 │ │  └──┬──┬──┬──┘                  │   │
                 │ │     │  │  │                     │   │
                 │ │     │  │  └── checkpoint ──>┌───┴───┴──┐
                 │ │     │  │                    │checkpoint│
                 │ │     │  │                    │   -ed    │
                 │ │     │  │       resume ┌─────┘ │    │   │
                 │ │     │  │              │  done  │    │   │
                 │ │     │  │ fail         │       │  fail  │
                 │ │     │  └────────┐     │       │    │   │
                 │ │     ▼           │     │       │    │   │
                 │ │  ┌────────┐     │     │       │    │   │
                 │ └──│waiting │     │     │       │    │   │
                 │    └─┬──┬───┘     │     ▼       │    │   │
                 │      │  │ fail    │  (back to   │    │   │
                 │      │  └─────────┤  running)   │    │   │
                 │      │ signal     │             │    │   │
                 │      └──>(back to │             │    │   │
                 │         running)  │             │    │   │
                 │                   │             │    │   │
                 │  ┌────────────┐   │             │    │   │
                 │  │ completed  │<──┼─────────────┘    │   │
                 │  └────────────┘   │     (terminal)   │   │
                 │                   │                   │   │
                 │  ┌────────────┐   │                   │   │
  redistribute──┴──│  failed    │<──┴───────────────────┘   │
  (retry_count     └────────────┘   (terminal after         │
  < max_retries)                     max retries)           │
                                                            │
                   ┌────────────┐                           │
                   │ cancelled  │<── cancel from any ───────┘
                   └────────────┘    non-terminal
                                     (terminal)
```

#### Fencing Token Model

Every task assignment generates a new fencing token via a
PostgreSQL `BIGSERIAL` sequence -- strictly monotonic, gap-free,
and crash-safe. The fencing token is the authority credential for
all writes: every `PersistCheckpoint` call includes the token, and
the control plane validates it against the task's current token
before committing. A stale Uruk (one whose token has been
superseded by redistribution) cannot corrupt state.

This implements Martin Kleppmann's fencing pattern for distributed
locking. The key properties:

- **One token per assignment**: Reassignment generates a new token
  via `nextval()`. The old token is permanently invalidated.
- **Validated on every write**: The PostgreSQL UPDATE includes
  `WHERE fencing_token = $current`. No application-level locks are
  needed -- the database enforces mutual exclusion.
- **Monotonically increasing**: A higher token always supersedes a
  lower one. There is no ambiguity about which Uruk is authoritative.

The `fencing_token` field appears on `Task`, `Checkpoint`,
`PersistCheckpointRequest`, and `CancelTaskRequest` in the proto
contract. See the split-brain resolution flow in the Checkpointing
and Redistribution section for how tokens resolve conflicts.

#### State Transition Validation

State transitions are enforced at two levels:

1. **Application-side state machine check**: The Scala control
   plane validates the `(current_state, target_state)` pair against
   the transition table before issuing a database UPDATE. Invalid
   transitions are rejected with a descriptive error before
   touching the database.

2. **Database CHECK constraint**: A PostgreSQL CHECK constraint on
   the `status` column acts as a safety net, ensuring that even if
   an application bug bypasses the state machine check, the database
   rejects illegal values. The application-level check is the
   primary enforcement; the database constraint is defense in depth.

Only one Uruk may hold a valid fencing token for a task at any
time. The `failed` to `assigned` transition (redistribution)
increments `retry_count` and generates a new `fencing_token`.
The `cancelled` state is reachable from any non-terminal state.

#### Cancellation Flow

Task cancellation is initiated via the `CancelTask` RPC defined
in `uruk_task.proto`:

```protobuf
message CancelTaskRequest {
  string task_id = 1;
  string reason = 2;
  bool cascade = 3;
  uint64 fencing_token = 4;
}
```

The flow proceeds as follows:

1. The organizer (or control plane on behalf of the organizer)
   sends `CancelTaskRequest` with the task's current
   `fencing_token`.
2. The node agent verifies the fencing token matches the token
   held by the local Uruk.
3. The Uruk checkpoints its current state (best-effort) and exits.
4. The control plane transitions the task to `cancelled`.

**Cascade semantics**: When `cascade=true`, the control plane
recursively cancels all children in the task tree. When
`cascade=false`, only the target task is cancelled; its children
continue executing independently. Orphaned children (those whose
parent is cancelled without cascade) are escalated to the original
dispatching organizer per FR-025. The dispatching organizer can
then decide whether to adopt, reassign, or cancel each orphan.

**Heartbeat-based fallback**: If the `CancelTask` RPC cannot reach
the node (partial network failure), the control plane falls back to
piggybacking a `DIRECTIVE_CANCEL_TASK` on the next heartbeat
response. The explicit RPC takes precedence and carries a fencing
token for verification; the directive is best-effort.

---

### Working Memory

Working memory is the structured, append-only context log attached
to each task (FR-003). It accumulates everything the Uruk learns
and produces during execution: prompts sent to AI providers,
responses received, artifacts generated, decisions made, tool
invocations, child task results, and errors encountered. This log
serves three purposes:

1. **Multi-step coherence**: Later capability steps reference
   outputs from earlier steps, enabling multi-turn AI interactions
   without losing prior context (US3).
2. **Crash recovery**: On redistribution, the new Uruk receives
   the full working memory and resumes with complete context (US2).
3. **Audit trail**: The append-only log is a complete, immutable
   record of everything the task did and why.

#### Entry Structure

Each working memory entry is a `WorkingMemoryEntry` message
defined in `uruk_task.proto`:

| Field | Type | Description |
|-------|------|-------------|
| `id` | UUID (string) | Unique entry identifier (PK) |
| `task_id` | UUID (string) | The task this entry belongs to |
| `step_sequence` | uint64 | Matches the corresponding checkpoint step |
| `entry_type` | WorkingMemoryEntryType | One of 9 types (see below) |
| `payload` | bytes | Inline content (if small) |
| `blob_ref` | string | Reference to object store (if large; mutually exclusive with payload) |
| `payload_size` | uint64 | Size in bytes, used for context windowing budget |
| `created_at` | Timestamp | When the entry was created |
| `capability_type` | string | Which capability produced this entry (FR-017) |

#### Entry Types

Nine entry types capture the full taxonomy of Uruk activity:

| Type | Description |
|------|-------------|
| `prompt_sent` | Prompt dispatched to an AI provider |
| `ai_response` | Response received from an AI provider |
| `artifact` | Generated output (code diff, document, analysis) |
| `decision` | Explicit decision point recorded by the Uruk |
| `tool_call` | Capability invocation request |
| `tool_result` | Result returned from a capability invocation |
| `child_result` | Output received from a completed child Uruk |
| `error` | Error encountered during execution |
| `status_update` | Lifecycle or progress notification |

The proto enum uses `SCREAMING_SNAKE_CASE` with an `ENTRY_TYPE_`
prefix (e.g., `ENTRY_TYPE_PROMPT_SENT`, `ENTRY_TYPE_DECISION`)
per proto3 naming conventions.

#### Entry ID Ownership

`WorkingMemoryEntry.id` is generated **client-side** by the Uruk
as a UUID v7 (time-sortable). The control plane persists it as-is
without modification. This design avoids a round-trip to the
control plane to obtain an ID before the Uruk can reference the
entry locally, and UUID v7's embedded timestamp provides natural
chronological ordering.

`Checkpoint.output_ref` is derived by the control plane from the
`entry.id` submitted inline in `PersistCheckpointRequest` -- the
Uruk does not send `output_ref` separately. This keeps the Uruk's
contract simple: submit the entry, and the control plane handles
the cross-reference.

#### Blob Storage for Large Responses

When an AI provider's response (or any payload) exceeds the inline
threshold, the Uruk stores it via the `StoreBlob` RPC:

```protobuf
rpc StoreBlob(StoreBlobRequest) returns (StoreBlobResponse);
```

The response contains a `blob_ref` string (an opaque URI to the
centralized object store). The Uruk then includes this `blob_ref`
in the `WorkingMemoryEntry` instead of the inline `payload`. The
`payload` and `blob_ref` fields are mutually exclusive -- one
carries inline content, the other references external storage.

This separation ensures that working memory entries remain
lightweight for context windowing calculations (the `payload_size`
field records the true size regardless of storage location) while
the full content remains available for audit and resume.

#### Invariants

- **Append-only**: Entries are never modified or deleted during
  task execution. This guarantees audit integrity and simplifies
  consistency -- there are no UPDATE/DELETE conflicts to resolve.
- **Mutual exclusivity**: `payload` and `blob_ref` are mutually
  exclusive for content storage.
- **Ordered**: Entries within a task are ordered by `step_sequence`
  and `created_at`. UUID v7 IDs provide additional time-based
  ordering.

---

### Checkpointing and Redistribution

Step-based checkpointing is the mechanism that converts Orthanc
from a fire-and-forget dispatcher into a crash-resilient
orchestrator. Every completed capability step produces a durable
checkpoint (FR-004), and any failed task can be redistributed to
a new Uruk on any available node, resuming from the last valid
checkpoint (FR-005).

#### Checkpoint Structure

Each checkpoint captures the state after one capability step:

| Field | Type | Description |
|-------|------|-------------|
| `task_id` | UUID | The task this checkpoint belongs to |
| `step_sequence` | uint64 | Monotonically increasing step number |
| `fencing_token` | uint64 | Token at time of checkpoint (must match task's current token) |
| `capability_type` | string | Which capability produced this step |
| `input_hash` | bytes (32) | SHA-256 of step input (for deduplication on resume) |
| `output_ref` | UUID | Pointer to the corresponding WorkingMemoryEntry |
| `checksum` | uint32 | CRC32 of the serialized checkpoint payload |
| `created_at` | Timestamp | When the checkpoint was persisted |

Identity is the composite key `(task_id, step_sequence)`.
`step_sequence` is strictly increasing per task.

#### PersistCheckpoint Flow

The checkpoint persistence flow is a synchronous gRPC call from
the Uruk (via the node agent) to the control plane:

```
Uruk completes capability step
  |
  v
Uruk constructs WorkingMemoryEntry (client-generated UUID v7 id)
  |
  v
Uruk sends PersistCheckpointRequest to control plane
  (includes: task_id, fencing_token, step_sequence,
   capability_type, input_hash, entry, checksum)
  |
  v
Control plane validates:
  1. fencing_token matches task's current token
  2. step_sequence == last_checkpoint_step + 1
  3. CRC32 checksum validates against serialized payload
  |
  v
Control plane writes TRANSACTIONALLY:
  - INSERT WorkingMemoryEntry
  - INSERT Checkpoint (output_ref derived from entry.id)
  - UPDATE Task SET last_checkpoint_step = step_sequence,
                     status = 'checkpointed'
  |
  v
Control plane returns PersistCheckpointResponse
  (success=true or error description)
```

All three writes (working memory entry, checkpoint, task update)
occur within a single PostgreSQL transaction. Either all succeed
or none do. This transactional guarantee is what makes the
checkpoint durable and the system crash-recoverable.

#### RPC Ordering Constraint

`PersistCheckpoint` (TaskService) MUST succeed before
`ReportStepCompletion` (ExecutionService) is called. If
`PersistCheckpoint` fails, no step completion is reported.
`ReportStepCompletion` is best-effort -- if it fails after a
successful checkpoint, the checkpoint remains valid but quota
accounting (token consumption, compute time) may be temporarily
under-counted. The control plane can reconcile quota accounting
from checkpoint records during periodic consistency checks.

#### CRC32 Integrity

Each checkpoint includes a CRC32 checksum (computed via the
`crc32fast` crate on the Rust side) covering the serialized
checkpoint payload. This is sufficient for accidental corruption
detection -- cryptographic integrity is already provided by the
authenticated gRPC/TLS transport (ADR-0006). The checksum is
verified on every read:

- If valid: proceed normally.
- If invalid: the checkpoint is considered corrupted. The control
  plane falls back to the previous valid checkpoint and truncates
  working memory entries accordingly.

#### Redistribution Flow

When the control plane detects a failed Uruk (via heartbeat
timeout or explicit failure report) and the task's `retry_count`
is below `max_retries`, it initiates redistribution:

1. **Detect failure**: Heartbeat timeout triggers failure detection.
   Control plane transitions the task to `failed`.

2. **Generate new assignment**: Control plane transitions the task
   from `failed` to `assigned`, incrementing `retry_count` and
   generating a new `fencing_token` via PostgreSQL `nextval()`.

3. **Assemble resume state**: Control plane loads the last valid
   checkpoint and all accumulated working memory entries into a
   `TaskCheckpointState` message:

   ```protobuf
   message TaskCheckpointState {
     uint64 last_step_sequence = 1;
     repeated WorkingMemoryEntry working_memory = 2;
     Checkpoint last_checkpoint = 3;
   }
   ```

4. **Deliver to new Uruk**: The `TaskCheckpointState` is included
   in `AssignTaskRequest.resume_state`. For new tasks (not
   redistributions), `resume_state` is unset.

5. **Uruk resumes**: The new Uruk reconstructs its state from the
   resume payload and continues execution from
   `last_step_sequence + 1`. It does not replay completed steps.

**Organizer Uruk redistribution**: When an organizer Uruk
(ADR-0013) crashes, its current task follows the same
checkpoint-based redistribution flow above. The new Uruk
(potentially a new organizer instance on a different node)
reconstructs its workspace from the remote repository state and
resumes from the last checkpoint. Organizer-specific local state
(workspace, local clone) is **not** transferred -- it is
reconstructed. This is consistent with the stateless recovery
model: all durable state lives in the control plane.

**Corrupted checkpoint fallback**: If the last checkpoint fails
CRC32 validation during assembly, the control plane falls back to
the previous valid checkpoint and truncates working memory entries
to match. This fallback is transparent to the resumed Uruk -- it
simply sees an older checkpoint with fewer working memory entries.
The control plane emits an observability event for corruption
detection so operators can investigate the root cause.

#### Split-Brain Resolution

A network partition can cause a scenario where the control plane
reassigns a task to a new Uruk while the original Uruk is still
running on the partitioned node. When the partition heals, two
Uruks hold tokens for the same task. The resolution flow:

1. **Control plane detects split-brain**: The original Uruk's
   heartbeat resumes, but the task has already been reassigned
   with a higher fencing token.

2. **RevokeAssignment RPC**: The control plane sends
   `RevokeAssignmentRequest` to the original Uruk's node agent
   with the `old_fencing_token`:

   ```protobuf
   message RevokeAssignmentRequest {
     string task_id = 1;
     uint64 old_fencing_token = 2;
     string reason = 3;
   }
   ```

3. **Uruk aborts**: The node agent matches the `old_fencing_token`,
   logs a warning, aborts the Uruk's execution, and releases local
   resources (Semaphore permit, memory, workspace).

4. **Stale writes rejected**: If the revoked Uruk managed to send
   a `PersistCheckpoint` before receiving the revocation, the
   control plane rejects it with `PERMISSION_DENIED` because the
   fencing token no longer matches the task's current token. No
   data corruption occurs.

This ensures that at any point in time, at most one Uruk can
successfully commit checkpoints for a given task (SC-008).

#### Cross-Reference: Failure Modes

The following table maps every failure mode from the spec to its
recovery mechanism within this architecture:

| Failure Mode | Detection | Recovery |
|---|---|---|
| Uruk process crash | Heartbeat timeout | Redistribute task from last checkpoint to new Uruk on any available node |
| AI provider timeout | Step timeout expires | Retry with exponential backoff (backoff_base_ms, max_step_retries); if exhausted, apply error_strategy (retry/skip/abort) |
| AI provider rate limit | Provider returns rate-limit signal | Uruk suspends (enters `waiting`), retries after provider's specified cooldown period |
| Network partition | Heartbeat timeout on control plane side | Reassign task with new fencing token; on partition heal, revoke original via RevokeAssignment RPC |
| Node resource exhaustion | Node resource monitor detects limit | Stop accepting new task assignments; existing Uruks checkpoint current step and drain gracefully via DIRECTIVE_DRAIN_NODE |
| Corrupted checkpoint | CRC32 checksum mismatch on read | Fall back to previous valid checkpoint; truncate working memory to match; emit observability event |
| Uruk spawn failure | AssignTaskResponse.accepted=false | Task remains in `assigned` (or falls back to `failed`); control plane retries on a different node |

---

### Context Windowing

As a task progresses through many capability steps, its working
memory grows. Eventually, the accumulated context may exceed the
AI provider's context window limit. Context windowing is the
strategy for selecting which working memory entries to include
in AI prompts when the full log no longer fits (FR-018).

#### Inclusion Rules

When working memory exceeds the provider's context window:

1. **Always include**: The original task definition and the most
   recent 3 working memory entries. These are never summarized or
   dropped -- they provide the task's purpose and immediate state.

2. **Summarize older entries**: Entries beyond the most recent 3
   are candidates for summarization. The Uruk invokes a dedicated
   summarization capability (an AI call specifically for condensing
   older context) and replaces the original entries with the
   summary in the prompt. The original entries remain intact in
   working memory storage -- only the prompt is modified.

3. **Priority-based retention**: When selecting which entries to
   retain in full versus summarize, entries are ranked by type.
   Higher-priority types are retained longer before being
   summarized:

   | Priority | Entry Type |
   |----------|------------|
   | 1 (highest) | `decision` |
   | 2 | `error` |
   | 3 | `tool_result` |
   | 4 | `child_result` |
   | 5 | `ai_response` |
   | 6 | `tool_call` |
   | 7 | `artifact` |
   | 8 | `status_update` |
   | 9 (lowest) | `prompt_sent` |

   Decisions and errors are retained longest because they represent
   the most consequential information -- losing a decision risks
   contradictory behavior, and losing an error risks repeating the
   same mistake.

4. **Budget calculation**: The total context budget is the
   provider's context window size multiplied by 0.7. The remaining
   30% is reserved for the AI's response. This ratio is a
   conservative default that prevents response truncation across
   all major providers.

5. **Grade-specific configuration**: The windowing strategy is
   configurable per capability grade (ADR-0010). Organizer-grade
   Uruks receive more context than executor-grade Uruks, reflecting
   their need for broader project awareness:

   - **Organizer**: Higher context budget, more entries retained
     in full, longer summaries.
   - **Executor**: Lower context budget, more aggressive
     summarization, focused on immediate task context.

#### Windowing Process

```
Uruk prepares prompt for AI call
  |
  v
Calculate total working memory size (sum of payload_size fields)
  |
  v
Compare against budget (provider_context_window * 0.7)
  |
  +-- Under budget: include all entries in full
  |
  +-- Over budget:
        |
        v
      1. Lock in: task_definition + 3 most recent entries
      2. Sort remaining entries by priority (type rank)
      3. Retain highest-priority entries that fit in remaining budget
      4. Summarize the rest via summarization capability
      5. Assemble final prompt: task_definition + summaries + retained + recent
```

The summarization capability call itself produces a working memory
entry (type `ai_response`), which is included in subsequent
windowing calculations. This is a one-time cost per windowing
event -- summaries are cached in working memory and reused until
new entries push the context over budget again.

## Consequences

**What becomes easier:**

- **Crash recovery**: Any node can resume any task from any
  checkpoint. The combination of step-based checkpointing,
  centralized storage, and fencing tokens means that at most one
  step of work is lost on failure, and redistribution is automatic.
  This directly satisfies Constitution Principle V and SC-003/SC-004.

- **Audit trail**: The append-only working memory log provides a
  complete, immutable record of every AI call, decision, tool
  invocation, and error for every task. Debugging production
  issues, reviewing agent behavior, and satisfying compliance
  requirements all become straightforward queries against this log.

- **Multi-step coherence**: Working memory gives Uruks the context
  they need for multi-turn AI interactions. Later steps can
  reference earlier outputs, decisions, and errors without the
  Uruk needing to maintain local state. Context windowing ensures
  this works even when the accumulated context exceeds provider
  limits.

- **Split-brain safety**: The fencing token model provides a
  simple, well-understood mechanism for resolving duplicate
  assignment conflicts. No distributed consensus protocol is
  needed -- PostgreSQL sequence monotonicity and write-time
  validation are sufficient.

**What becomes harder:**

- **Checkpoint write latency on the critical path**: Every
  capability step must complete a synchronous gRPC round-trip
  to the control plane before proceeding to the next step. This
  adds latency (typically 5-20ms for a PostgreSQL INSERT via
  gRPC) to every step boundary. For tasks with many fast steps,
  this overhead is proportionally significant. The current
  assessment is that AI calls dominate step duration (seconds to
  minutes), making checkpoint latency negligible by comparison.
  If metrics reveal otherwise, the deferred Redis optimization
  (see Alternatives Considered) can be revisited.

- **Working memory growth management**: Long-running tasks with
  many steps accumulate large working memory logs. While
  append-only simplifies consistency, it means storage grows
  monotonically. Context windowing addresses the AI prompt size
  constraint, but storage-level management (archival, compaction
  of completed tasks) is a future operational concern. The
  `payload_size` metadata on each entry provides the accounting
  needed to implement storage policies when the time comes.

- **Summarization cost**: Context windowing requires an additional
  AI call to summarize older entries. This consumes tokens from
  the task's quota and adds latency to the step that triggers
  windowing. The cost is amortized -- summaries are reused until
  new entries push the context over budget again -- but it is a
  real cost that must be accounted for in quota planning.

**Contracts affected:**

- `uruk_task.proto` `TaskService.PersistCheckpoint` -- the primary
  durability contract between Uruk and control plane.
- `uruk_task.proto` `TaskService.StoreBlob` -- large payload
  offloading for working memory entries.
- `uruk_task.proto` `TaskService.AssignTask` with
  `TaskCheckpointState` in `resume_state` -- the redistribution
  delivery mechanism.
- `uruk_task.proto` `TaskService.CancelTask` -- cancellation with
  fencing token verification and cascade semantics.
- `uruk_task.proto` `TaskService.RevokeAssignment` -- split-brain
  resolution via token invalidation.
- `uruk_observability.proto` `ReportEvent` -- state transitions
  emit `UrukEvent` entries with types `EVENT_TYPE_TASK_COMPLETED`,
  `EVENT_TYPE_TASK_FAILED`, `EVENT_TYPE_TASK_CANCELLED`,
  `EVENT_TYPE_CHECKPOINT_PERSISTED`, and
  `EVENT_TYPE_CONTEXT_WINDOW_APPLIED` (FR-026). Each event carries
  `TraceContext` for distributed tracing (FR-027) and
  `step_sequence` for checkpoint correlation. The append-only
  working memory log complements structured events by providing
  the detailed audit trail, while `UrukEvent` provides the
  real-time operational signal visible in `GetFleetStatus` and
  `SubscribeFleetStatus` queries (FR-016).

## Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Local WAL + async replication | Rejected | Introduces node-local state, violating "any node can resume any task." An unreplicated WAL tail is lost on crash, defeating the purpose of checkpointing. |
| Full event sourcing | Rejected | We never replay from the beginning -- always resume from the last checkpoint. Working memory is naturally append-only (event-sourcing-like writes) but recovery is point-in-time, not full replay. Full event sourcing would add complexity with no corresponding benefit. |
| SQLx direct from Rust | Rejected | Uruks writing directly to PostgreSQL bypasses control plane mediation, violating ADR-0006 (all node-to-control-plane communication via gRPC). The control plane must validate fencing tokens, enforce quotas, and maintain audit logs -- none of which can be guaranteed if Uruks write directly. |
| Redis for hot checkpoints | Deferred | Not needed at current scale -- checkpoint writes occur once per capability step (seconds to minutes between steps). A single PostgreSQL INSERT per step is well within capacity. If performance metrics reveal checkpoint write latency as a bottleneck, Redis can be introduced as a write-through cache in front of PostgreSQL without changing the Uruk-side contract. |

## Constitution Compliance

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Eight states is the minimum needed to distinguish pending, in-flight, suspended, checkpointed, and terminal. Context windowing uses a simple priority list, not a complex relevance algorithm. No premature abstraction. |
| II. Contract-First Design | PASS | All state transitions, checkpoint persistence, and working memory structure are defined as explicit proto contracts (`uruk_task.proto`) before implementation. Fencing token validation rules are formally specified. |
| III. Security by Default | PASS | Fencing tokens prevent unauthorized checkpoint commits. Working memory is stored in PostgreSQL and inherits the cluster's encryption-at-rest guarantees (volume-level or PostgreSQL TDE — configured per deployment, not application-managed). AI credentials are never persisted in working memory — only ephemeral, runtime-scoped references appear in `CapabilityContext` (ADR-0015). CancelTask RPC requires fencing token verification. |
| IV. Technology Agnosticism | PASS | The state machine, working memory model, and checkpointing protocol are defined in language-agnostic protobuf contracts. Context windowing references provider context windows generically, not specific provider limits. |
| V. Distributed Resilience | PASS | This ADR is the primary implementation of Principle V. Step-based checkpointing, centralized storage, fencing tokens, and redistribution ensure that no single node failure causes data loss. Split-brain resolution, corrupted checkpoint fallback, and cascade cancellation cover the full failure mode taxonomy. |
