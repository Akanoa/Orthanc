# 0016: Task Tree and Quotas

**Status**: Accepted
**Date**: 2026-02-10

## Context

Orthanc orchestrates AI agents organized as a "virtual company."
Complex tasks -- implementing a feature across multiple modules,
conducting a security audit that spans the full codebase, designing
an architecture with parallel research tracks -- benefit from
parallel execution by multiple Uruks (the execution workers defined
in the data-plane architecture).

[ADR-0010](0010-agent-tiers.md) establishes two capability grades:
**executor** (task-scoped, shallow reasoning) and **organizer**
(project-scoped, deep reasoning). Only organizer-grade Uruks may
spawn child workers. An organizer (e.g., an Architect) provides a
structural template for a task -- "1 analyst, 1 architect, 2
developers" -- but the AI driving the organizer may dynamically
request additional workers if it determines parallelism would be
beneficial.

This creates a resource control problem. Without limits, a single
organizer could spawn an unbounded number of children, each of
which could spawn more, exhausting cluster resources (compute nodes,
AI tokens, wall-clock time) and starving other task trees. The
clarification decision for the data-plane spec confirmed a hybrid
workflow model: organizer-provided structure, AI-initiated spawning,
and control-plane-enforced quotas.

The [Orthanc Constitution](../../.specify/memory/constitution.md)
mandates:
- **Principle I (Incremental Complexity)**: Keep the model simple.
  The tree structure must be the minimum necessary for quota
  enforcement and orphan recovery.
- **Principle II (Contract-First Design)**: The spawn protocol
  and quota contracts must be defined before implementation.
- **Principle V (Distributed Resilience)**: Node failures and
  agent crashes must not cause data loss. Orphaned children must
  be recoverable.

## Decision

### Task Tree Structure

Tasks form a tree via a PostgreSQL adjacency list. The `tasks`
table includes these tree-relevant columns:

| Column | Type | Description |
|--------|------|-------------|
| `id` | UUID | Primary key |
| `parent_task_id` | UUID (nullable) | FK to `tasks.id`. NULL for root tasks |
| `root_task_id` | UUID (not null) | FK to `tasks.id`. Denormalized: equals `id` for root tasks, otherwise inherited from parent |
| `depth` | u32 | Distance from root. 0 for root tasks, incremented on spawn |
| `role` | String | Agent role from the role registry ([ADR-0011](0011-agent-roles.md)) |
| `capability_grade` | enum | `executor` or `organizer` ([ADR-0010](0010-agent-tiers.md)) |
| `fencing_token` | u64 | Current assignment's fencing token, monotonically increasing via PostgreSQL sequence |
| `status` | enum | Task lifecycle state (see data-model.md for full state machine) |

The `root_task_id` denormalization is the key design choice. Every
task in a tree carries a direct reference to the root, enabling
O(1) quota lookups: a single indexed read on `task_quotas` by
`root_task_id`, with no recursive CTEs required. This trades a
small write overhead (setting `root_task_id` on spawn) for
significant read performance on every quota check.

The `depth` field is set to `parent.depth + 1` at spawn time and
enforced against `max_depth` from the quota. It prevents runaway
recursive spawning (default maximum: 2 levels, meaning root at
depth 0, children at depth 1, grandchildren at depth 2).

Full entity details including the complete state machine, error
strategy fields, and checkpoint metadata are documented in
data-model.md.

### Spawn Request Flow

When an organizer-grade Uruk determines that parallel work would
be beneficial, the following sequence executes:

**Step 1: Uruk sends SpawnRequest.**
The organizer Uruk calls the `RequestSpawn` RPC on the
`ExecutionService` (defined in `uruk_execution.proto`). The request
includes:

```protobuf
message SpawnRequest {
  string parent_task_id = 1;
  string root_task_id = 2;
  uint64 parent_fencing_token = 3;
  repeated SpawnRequestEntry children = 4;
}

message SpawnRequestEntry {
  string requested_role = 1;
  string sub_task_definition = 2;
  bytes context_payload = 3;
}
```

Multiple children are requested in a single RPC by adding entries
to the `children` list. Each entry specifies the role the child
should fill, a definition of its sub-task, and scoped context
(filtered per [ADR-0011](0011-agent-roles.md) context rules).

**Step 2: Control plane validates.**
The control plane performs five checks, all of which must pass for
approval:

1. **Grade check** (FR-020): The parent task's `capability_grade`
   is `organizer`. Executor-grade Uruks cannot spawn children.
2. **Fencing token check**: `parent_fencing_token` matches the
   parent task's current `fencing_token` in the database. This
   prevents stale or superseded Uruks from spawning children.
3. **Quota check**: The root task's quota has sufficient capacity
   for the requested children (see Quota Enforcement below).
4. **Depth check** (FR-024): `parent.depth + 1 <= max_depth`.
   If the parent is already at the maximum depth, no further
   nesting is allowed.
5. **Role check**: Each child's `requested_role` exists in the
   role registry ([ADR-0011](0011-agent-roles.md)). Invalid or
   unknown roles are rejected.

**Step 3: Atomic quota reservation.**
If all checks pass, the control plane atomically reserves quota:

```sql
UPDATE task_quotas
SET consumed_uruks = consumed_uruks + $child_count
WHERE root_task_id = $root_task_id
  AND consumed_uruks + $child_count <= max_uruks;
```

This single UPDATE statement is the concurrency control mechanism.
PostgreSQL row-level locking serializes concurrent spawn requests
against the same root task. If two organizers in the same tree
simultaneously request spawns, one will succeed and the other will
see `consumed_uruks` already incremented, possibly exceeding
`max_uruks` and receiving zero rows affected -- which the control
plane interprets as a quota rejection. No application-level locks
or distributed coordination is needed.

**Step 4: Create child Task records.**
For each approved child, the control plane:
- Creates a new `Task` row with `parent_task_id` set to the parent,
  `root_task_id` inherited from the parent, `depth` set to
  `parent.depth + 1`, status `pending`, and a freshly generated
  `fencing_token` via `nextval()`.
- Sets the child's `role` and `capability_grade` based on the
  requested role's default grade from [ADR-0011](0011-agent-roles.md).

**Step 5: Assign children to nodes.**
The control plane dispatches each child task to an available node
via the `AssignTask` RPC, following standard task assignment logic
(semaphore permits, node resource envelopes).

**Step 6: Return SpawnResponse to parent.**
The parent Uruk receives a response indicating success or failure:

```protobuf
message SpawnResponse {
  bool approved = 1;
  string rejection_reason = 2;
  repeated SpawnedChild spawned = 3;
}

message SpawnedChild {
  string task_id = 1;
  string role = 2;
  string assigned_node = 3;
}
```

On approval, the parent knows the IDs and locations of its children
and can await their results. On rejection, the parent Uruk adapts
its strategy -- typically falling back to sequential execution of
the work it intended to parallelize.

**Step 7: Rejection handling.**
A rejection includes a reason string (e.g., "quota exceeded:
consumed_uruks 8 + requested 3 > max_uruks 10",
"depth limit exceeded", "unknown role: security_wizard"). The
parent Uruk receives this reason in the `SpawnResponse` and can
incorporate it into its AI reasoning to choose an alternative
approach.

### Quota Enforcement

Each root task has an associated `task_quotas` row that defines and
tracks resource consumption for the entire tree:

| Column | Type | Description |
|--------|------|-------------|
| `root_task_id` | UUID (PK) | FK to `tasks.id`. One quota per root task |
| `max_uruks` | u32 | Maximum total Uruks in the tree (including root) |
| `max_depth` | u32 | Maximum spawn depth (default: 2) |
| `max_token_budget` | u64 | Total AI tokens allowed across all Uruks in the tree |
| `max_compute_seconds` | u64 | Total wall-clock compute time allowed |
| `consumed_uruks` | u32 | Current total Uruks spawned |
| `consumed_tokens` | u64 | Current total AI tokens consumed |
| `consumed_compute_seconds` | u64 | Current compute seconds consumed |

Quotas are enforced across three dimensions, each with a different
enforcement point:

**Uruk count** -- enforced at spawn time. The atomic
`UPDATE ... WHERE consumed_uruks + $count <= max_uruks` prevents
over-allocation even under concurrent requests. This is the
critical path: if the UPDATE affects zero rows, the spawn is
rejected.

**Token budget** -- updated on step completion. When a capability
step finishes and calls `ReportStepCompletion`, the control plane
adds the step's `tokens_consumed` to `consumed_tokens`. Token
budget is a soft limit in the sense that a step already in
progress is not interrupted mid-execution if the budget is
exceeded -- but no new steps that consume tokens will be
authorized once the budget is exhausted. The `StepCompletionAck`
returns a `QuotaSnapshot` so the Uruk can see remaining budget
and adjust its behavior (e.g., use shorter prompts).

**Compute time** -- updated on task completion. When a task
reaches a terminal state, its wall-clock duration is added to
`consumed_compute_seconds`. Like token budget, this is a soft
limit: running tasks are not forcibly terminated when compute
time is exhausted, but no new spawns are approved.

**Depth** is different from the other three dimensions. It is not
aggregated across the tree but enforced per-spawn via the
`Task.depth` field. A task at `depth = max_depth` simply cannot
spawn children, regardless of other quota availability. This is
reflected in the `QuotaSnapshot` proto message, which includes
`max_depth` but no `consumed_depth` counterpart.

**Quota exhaustion behavior.** When any quota dimension is
exhausted:
- Uruks already running continue to completion. They have already
  consumed resources, and their partial results have value.
- No new spawn requests are approved.
- The parent organizer is notified via the `QuotaSnapshot` returned
  in `StepCompletionAck` or by querying `GetQuotaStatus`.
- The organizer must complete remaining work within existing
  resources -- typically by absorbing sub-tasks into its own
  execution rather than delegating.

An organizer can proactively query quota status via the
`GetQuotaStatus` RPC before deciding whether to spawn:

```protobuf
message QuotaStatusResponse {
  QuotaSnapshot quota = 1;
  uint32 active_children = 2;
  uint32 total_children = 3;
}
```

### Child Result Delivery

When a child Uruk completes its task, the control plane delivers
the result to the parent via `DeliverChildResult` -- a reverse-
direction RPC (control plane to node agent):

```protobuf
message ChildResultDelivery {
  string parent_task_id = 1;
  string child_task_id = 2;
  ChildOutcome outcome = 3;      // COMPLETED, FAILED, or CANCELLED
  bytes result_payload = 4;
  string result_blob_ref = 5;    // For large results stored in object store
  google.protobuf.Timestamp completed_at = 6;
}
```

On receipt, the node agent dispatches a `UrukSignal::ChildCompleted`
signal to the parent Uruk's `mpsc` channel. The parent's
`tokio::select!` loop wakes up, processes the child result (which is
appended to the parent's working memory as an entry of type
`child_result`), and decides what to do next -- wait for more
children, synthesize results, or continue execution.

If the child failed (`CHILD_OUTCOME_FAILED`), the parent receives
the failure details and decides whether to retry the sub-task
(by issuing a new spawn request), absorb the work into its own
execution, or report the failure upward.

### Orphan Handling

When a parent Uruk crashes while its children are still executing,
the system follows a "let children finish, adopt on recovery"
model (FR-025):

**Children continue independently.** Each child Uruk has its own
fencing token, its own checkpoint history, and its own assignment
to a (potentially different) node. The parent's crash does not
propagate to children -- they are not cancelled. This is a
deliberate design choice: the children have already consumed
resources (AI tokens, compute time), and their results have value
regardless of whether the parent is available to collect them
immediately.

**Parent recovery.** When the control plane redistributes the
parent task to a new Uruk (via the standard crash recovery
mechanism: heartbeat timeout, task redistribution, new fencing
token), the new parent Uruk discovers its children by querying
the task tree (`SELECT * FROM tasks WHERE parent_task_id = $id`).
It collects completed children's results from working memory
entries of type `child_result` and awaits any still-running
children via the normal `ChildCompleted` signal mechanism.

**Parent not recovered.** If the parent task exhausts its maximum
redistribution attempts (`retry_count >= max_retries`) and enters
the terminal `failed` state, the orphaned children are escalated
to the root dispatching organizer -- the organizer that originally
created the root task of the tree. This organizer can then decide
how to use the children's results: incorporate them into a
different task, report them to the human user, or discard them.

**No automatic cascade cancellation on crash.** Children are never
automatically cancelled when a parent fails. Explicit cancellation
(via `CancelTask` RPC with `cascade=true`) is a separate mechanism
available to organizers who intentionally want to abort an entire
subtree. Crash recovery and intentional cancellation are distinct
operations with different semantics.

### Contract Summary

The `ExecutionService` in `uruk_execution.proto` defines four RPCs
supporting this ADR:

| RPC | Direction | Purpose |
|-----|-----------|---------|
| `RequestSpawn` | Node Agent -> Control Plane | Organizer requests child Uruks |
| `ReportStepCompletion` | Node Agent -> Control Plane | Token and compute quota accounting |
| `DeliverChildResult` | Control Plane -> Node Agent | Deliver child results to parent |
| `GetQuotaStatus` | Node Agent -> Control Plane | Query current quota consumption |

### Observability Integration

Spawn and quota events are observable through the
`ObservabilityService` (FR-026):

- **`EVENT_TYPE_SPAWN_REQUESTED`**: Emitted when an organizer
  calls `RequestSpawn`. Carries parent task ID and requested
  child count in the `details` JSON payload.
- **`EVENT_TYPE_SPAWN_APPROVED`**: Emitted on successful spawn.
  Includes spawned child task IDs and assigned nodes.
- **`EVENT_TYPE_SPAWN_REJECTED`**: Emitted on rejection. Includes
  the rejection reason (quota exceeded, depth limit, unknown role).
- **`EVENT_TYPE_CHILD_RESULT_RECEIVED`**: Emitted when a parent
  Uruk processes a `ChildCompleted` signal.

Each event carries `TraceContext` (FR-027), enabling distributed
tracing across the task tree: the parent's `span_id` becomes the
child's `parent_span_id`, creating a trace tree that mirrors the
task tree. Fleet-level monitoring via `GetFleetStatus` (FR-016)
with `root_task_filter` shows the full tree status -- active
children, quota consumption, and aggregate progress -- in a single
query. `SubscribeFleetStatus` streams real-time spawn and
completion events for dashboard visualization.

## Consequences

**What becomes easier:**

- **Intelligent parallelism**: The AI driving an organizer Uruk
  decides when to scale out based on task complexity, not a static
  workflow. This is the mechanism that makes a "virtual company"
  more than a sequential pipeline.
- **Cost control**: Quotas on Uruk count, token budget, and compute
  time prevent a single task tree from consuming unbounded
  resources. Operators set budgets at task creation time.
- **Full observability**: The task tree structure (adjacency list
  with `root_task_id` denormalization) makes it possible to
  visualize the complete hierarchy of a task -- which children
  were spawned, their status, aggregate quota consumption -- via
  simple queries. This directly supports SC-010.
- **Orphan recovery**: The "let children finish" model preserves
  work product even when the coordinator fails. No wasted AI
  tokens from prematurely cancelled children.

**What becomes harder:**

- **Tree coordination complexity**: The parent-child relationship
  introduces fan-out/fan-in patterns that are inherently more
  complex than flat task queues. The parent must track which
  children have completed, handle partial failures, and synthesize
  heterogeneous results.
- **Quota accounting on the critical path**: The atomic
  `UPDATE ... WHERE` on `task_quotas` is on the spawn request
  hot path. Under very high concurrent spawn rates against the
  same root task, PostgreSQL row-level locking could introduce
  contention. This is acceptable for the expected spawn frequency
  (seconds between spawns, not milliseconds) but should be
  monitored.
- **Orphan edge cases**: When a parent fails after some children
  have completed and others are still running, the recovery path
  must correctly handle the mixed state -- collecting already-
  delivered results from working memory while also awaiting
  future `ChildCompleted` signals.
- **Depth limit friction**: The configurable `max_depth` (default
  2) may frustrate deeply recursive work patterns. An organizer
  that wants three levels of delegation will be rejected. This
  is intentional -- unbounded depth is a resource safety hazard --
  but operators must tune the limit for their workloads.

## Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Flat task queue with priority | Rejected | No parent-child relationships, no quota aggregation across related tasks, no fan-out/fan-in support. Organizers cannot express "spawn 3 workers and merge their results." |
| Centralized scheduler (all decisions in one place) | Rejected | Creates a bottleneck by routing all AI reasoning through a single point. The hybrid model distributes decision-making: organizers decide *what* to parallelize, the control plane enforces *whether* it is permitted. |
| Redis for quota counters | Rejected | Quota data must be durable. A lost counter (Redis restart, eviction, replication lag) means the control plane cannot enforce limits, leading to over-quota spawning. PostgreSQL transactional UPDATE is sufficient for the expected spawn frequency and provides crash-safe durability. |
| Temporal workflow engine | Not adopted | Temporal provides sophisticated task queues, child workflows, and retry policies that overlap with Orthanc's needs. However, adopting it would duplicate orchestration infrastructure alongside Pekko Cluster, adding operational complexity without proportional benefit. Temporal's patterns (child workflows, signals, queries) informed this design without introducing a runtime dependency. |

## Constitution Compliance

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Adjacency list with `root_task_id` denormalization is the simplest tree model that supports O(1) quota lookups. Three quota dimensions (uruks, tokens, compute) are the minimum necessary. Depth limit prevents unbounded complexity. |
| II. Contract-First Design | PASS | Spawn protocol fully defined in `uruk_execution.proto` (RequestSpawn, SpawnResponse, DeliverChildResult, GetQuotaStatus). Quota schema defined in data-model.md. All contracts specified before implementation. |
| III. Security by Default | PASS | Fencing token validation on every spawn request prevents stale Uruks from spawning children. Grade check (organizer-only) prevents privilege escalation. Role check validates against the registry. |
| IV. Technology Agnosticism | PASS | The tree structure, quota model, and spawn protocol are expressed in technology-agnostic terms (SQL schema, protobuf contracts). No provider-specific logic in the spawn or quota path. |
| V. Distributed Resilience | PASS | Orphan handling explicitly defined: children survive parent failure, results are recoverable on parent redistribution, and unrecoverable orphans escalate to the root organizer. Atomic quota enforcement tolerates concurrent requests without distributed locks. |
