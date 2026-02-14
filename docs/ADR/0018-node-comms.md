# ADR-0018: Node-to-Control-Plane Communication

**Status**: Accepted
**Date**: 2026-02-10
**Feature**: 005-node-comms
**Depends on**: ADR-0010 (Agent Tiers), ADR-0012 (Communication Channels), ADR-0013 (Uruk Execution Model), ADR-0014 (Task State and Working Memory), ADR-0015 (Capability Model), ADR-0016 (Task Tree and Quotas), ADR-0017 (Node Enrollment)

## Context

Orthanc uses a hybrid architecture (ADR-0001): a Scala 3.5+/JVM 21 control plane manages task orchestration, while Rust node agents execute work through Uruks (worker processes). ADR-0017 defined per-project node enrollment with mTLS certificates. This ADR defines how the control plane and node agents communicate after enrollment: how messages flow from the control plane to a specific Uruk, how the node routes inbound messages, how Uruks report progress back, and how per-project heartbeats carry directives.

A single node can serve multiple projects simultaneously, each with multiple Uruks. The communication model must enforce project isolation, support concurrent message dispatch without head-of-line blocking, and maintain the fencing token guarantees from ADR-0014.

### Key Design Constraints

- **Per-project mTLS isolation**: Each project enrollment uses its own gRPC connection authenticated with a project-specific X.509 client certificate (ADR-0017). One TLS connection can present only one certificate.
- **Fencing token validation**: Every message carries a fencing token validated against the routing table (ADR-0014). Stale tokens are rejected to prevent split-brain scenarios.
- **Signal channel dispatch**: Uruks receive external events through per-Uruk signal channels (ADR-0013). The routing table maps to these channels.
- **Backward-compatible extensions**: Proto changes use additive field extensions on existing `orthanc.uruk.v1` messages, following the pattern from `node_enrollment_ext.proto` (ADR-0017).

## Decision

### Section 1: Inbound Message Dispatch Pipeline

Every inbound gRPC call from the control plane follows a 6-step dispatch pipeline on the node:

**Step 1 — Authenticate**: Extract `project_id` from the TLS peer certificate on the connection. The connection's mTLS certificate is bound to exactly one project (ADR-0017). This is the authenticated project identity — no message payload field can override it.

**Step 2 — Extract target**: Extract `task_id` from the proto message field (e.g., `AssignTaskRequest.task_id`). Together with the authenticated `project_id`, this forms the routing key `(project_id, task_id)`.

**Step 3 — Routing table lookup**: Look up `(project_id, task_id)` in the node's in-memory routing table (a concurrent hash map). If no entry exists, return `DISPATCH_RESULT_TASK_NOT_FOUND`. For `AssignTask`, a new entry is created instead of looked up.

**Step 4 — Fencing token validation**: Compare the message's `fencing_token` against the routing table entry's stored token. If they do not match, return `DISPATCH_RESULT_FENCING_TOKEN_MISMATCH`. This prevents stale assignments from injecting messages into reassigned tasks.

**Step 5 — Signal channel dispatch**: Send the message payload to the Uruk's signal channel via the `signal_channel_handle` stored in the routing table entry. If the channel is full (bounded capacity), return `DISPATCH_RESULT_CHANNEL_FULL`. If the Uruk has already terminated but cleanup hasn't completed, return `DISPATCH_RESULT_URUK_TERMINATED`.

**Step 6 — Return result**: Return the `DispatchResult` enum value to the caller as the gRPC response status. The control plane uses this to determine next actions (e.g., redistribute on `TASK_NOT_FOUND`, retry on `CHANNEL_FULL`).

**Addressing model**: The control plane addresses messages by `(node_id, project_id, task_id)`. It never needs knowledge of the node's internal Uruk topology, signal channel handles, or routing table structure (FR-014). The node is solely responsible for internal routing.

**Project isolation**: A message authenticated under Project A's credential cannot be routed to a Uruk belonging to Project B, even if the `task_id` happens to match. The routing table uses the composite key `(project_id, task_id)`, and Step 1 ensures the `project_id` comes from the immutable TLS certificate, not the message payload (FR-003, FR-013).

**Proto contracts**: The `DispatchResult` enum is defined in `proto/orthanc/node/v1/node_routing.proto`. It is a node-internal type — the control plane does not import this package.

### Section 2: Routing Table Lifecycle

The routing table is the authoritative record of active Uruks on a node. It is an in-memory concurrent hash map with composite key `(project_id, task_id)`.

**Entry creation**: When the node receives an `AssignTask` RPC, it:
1. Validates the `project_id` from the mTLS certificate matches an active enrollment.
2. Validates the `project_id` field in the `AssignTaskRequest` matches the certificate's project (FR-003).
3. Creates a new `RoutingTableEntry` with the task's `fencing_token`, `capability_grade`, and a freshly created signal channel handle.
4. Spawns the Uruk async task, passing it the signal channel's receive end.
5. Returns `AssignTaskResponse { accepted: true }`.

If the node is at capacity (semaphore exhausted, per ADR-0013), the node returns `accepted: false` with a rejection reason.

**Entry removal (executor Uruks)**: When an executor Uruk terminates (completed, failed, or cancelled):
1. The Uruk's signal channel is closed.
2. The routing table entry is removed atomically.
3. Any subsequent messages for that `(project_id, task_id)` receive `DISPATCH_RESULT_TASK_NOT_FOUND`.

**Entry update (organizer Uruks)**: When an organizer Uruk
(ADR-0013) completes a task and receives a new `AssignTaskRequest`
for a subsequent task, the routing table is updated rather than
torn down:
1. The old `(project_id, old_task_id)` entry is removed.
2. A new `(project_id, new_task_id)` entry is created pointing to
   the **same** signal channel handle (the organizer Uruk's
   existing channel).
3. The Uruk does not re-spawn; it remains active on the same Tokio
   task.
When an organizer Uruk is decommissioned (project unenrollment,
graceful drain, or idle timeout), the entry is removed and the
signal channel is closed, as with executor termination.

**Concurrent access**: The hash map supports concurrent reads and writes. Entry creation and removal are atomic operations. Multiple gRPC handler threads can dispatch to different Uruks simultaneously without contention, as each dispatches to an independent signal channel (FR-008).

**Schema**: The `RoutingTableEntry` message is defined in `proto/orthanc/node/v1/node_routing.proto`. The `signal_channel_handle` field is runtime-only (not serialized in the proto) — it is an opaque handle to the Uruk's async channel.

### Section 3: Project Connection Model

Each project enrollment on a node establishes its own persistent gRPC connection to the control plane, authenticated with the project's mTLS client certificate (ADR-0017).

**Connection establishment**: After `EnrollNode` succeeds and the node receives its project-specific X.509 certificate, the node:
1. Opens a gRPC channel to the control plane using the certificate for TLS client authentication.
2. Immediately opens the bidirectional heartbeat stream on this channel.
3. The heartbeat is the first message on the connection, serving as both application-level liveness detection and transport-level keepalive.

**Connection state machine**:

```
                 EnrollNode succeeds
                        │
                        ▼
                   CONNECTED
                   │       │
    connection     │       │  DIRECTIVE_UNENROLL_PROJECT
    lost           │       │  or credential revoked
                   ▼       ▼
              RECONNECTING  DRAINING
                   │           │
    reconnect      │           │  all in-flight Uruks
    succeeds       │           │  terminated
                   │           ▼
                   │      DISCONNECTED
                   │
                   └──► CONNECTED (on success)
                   └──► DISCONNECTED (on max retries exceeded)
```

**States**:
- `CONNECTED`: Active and healthy. All RPCs for this project use this channel.
- `RECONNECTING`: Connection lost due to transient network issue. The node reconnects using the same certificate. The heartbeat stream is re-established on reconnection.
- `DRAINING`: Triggered by `DIRECTIVE_UNENROLL_PROJECT` or credential revocation. No new tasks are accepted for this project. In-flight Uruks continue to natural completion.
- `DISCONNECTED`: Terminal state. The connection is closed and the `ProjectConnection` entry is removed.

**Isolation guarantee**: Each project has its own connection. Failure of one project's connection (e.g., certificate revocation, network partition) does not affect other projects' connections on the same node (FR-010).

**Proto contract**: The `ProjectConnection` message and `ProjectConnectionStatus` enum are defined in `proto/orthanc/node/v1/node_routing.proto`.

### Section 4: Cancellation Routing

Task cancellation follows the same dispatch pipeline as any other inbound message, ensuring consistent authentication and routing.

**CancelTask RPC flow**:
1. The control plane sends `CancelTask` on the project's gRPC connection.
2. The node executes the 6-step dispatch pipeline: authenticate project_id from mTLS cert, extract `task_id`, look up routing table, validate `fencing_token`, dispatch to signal channel.
3. The Uruk receives a `Cancel` signal on its signal channel (FR-017). The signal does not interrupt the current step — it is queued and processed after the current step completes or at the next signal check point in the Uruk's execution loop (ADR-0013).
4. The Uruk enters graceful shutdown: checkpoints current state, reports completion, and terminates.
5. On termination, the routing table entry is removed (FR-018).

**RevokeAssignment RPC flow**:
1. The control plane sends `RevokeAssignment` with the `old_fencing_token` being revoked.
2. The node looks up the routing table entry and compares the stored fencing token against `old_fencing_token`.
3. If they match, the Uruk is sent a cancellation signal and the entry is marked for removal.
4. If they don't match (the assignment has already been superseded), the revocation is a no-op — the stale token is already invalid.

**Targeted delivery**: Cancellation messages are routed to the specific targeted Uruk only. Other Uruks on the same node, even within the same project, are unaffected (FR-009).

**Directive-based cancellation**: In addition to direct RPC, the control plane can send `DIRECTIVE_CANCEL_TASK` via heartbeat responses with `target_task_id` specifying which task to cancel. This serves as a fallback path when the direct RPC fails. Both paths are idempotent — a task that is already cancelling or terminated ignores duplicate cancellation signals (FR-011).

### Section 5: Outbound Message Attribution

Every message from a Uruk to the control plane must carry sufficient context for the control plane to attribute it to the correct project, task, and quota ledger (FR-006, FR-016).

**Required fields on every outbound message**:
- `project_id`: Identifies the project for audit attribution and quota accounting.
- `task_id`: Identifies the specific task within the project.
- `fencing_token`: The current valid fencing token for this assignment. The control plane validates this on every inbound message (Section 6).

**Node-side injection**: The Uruk itself does not need to know its `project_id`. The node agent injects `project_id` into outbound messages from the connection context — the `ProjectConnection` associated with the channel the message is sent on. This ensures the `project_id` is always consistent with the mTLS certificate and cannot be spoofed by a misbehaving Uruk.

**Outbound message types**:
- `PersistCheckpoint` (TaskService): Carries `task_id` (field 1) and `fencing_token` (field 2). Node injects `project_id` from connection context before sending.
- `ReportStepCompletion` (ExecutionService): Carries `task_id` (field 1) and `fencing_token` (field 2). Node injects `project_id`.
- `StoreBlob` (TaskService): Carries `task_id` (field 1) and `fencing_token` (field 2). Node injects `project_id`.
- `ReportEvent` / `StreamEvents` (ObservabilityService): Carries `task_id` (field 4) and `fencing_token` (field 5). Node injects `project_id`.

**Audit logging requirement**: The control plane MUST log every inbound Uruk message with `(project_id, task_id, timestamp)` to the audit trail. This supports the audit attribution requirement from ADR-0017 and enables post-hoc investigation of task execution history per project.

### Section 6: Fencing Token Validation (Control Plane Side)

The control plane validates the fencing token on every message received from a Uruk (FR-007). This is the control-plane-side complement to the node-side validation in Section 1.

**Validation flow**:
1. The control plane receives a message from a Uruk (e.g., `PersistCheckpoint`).
2. It extracts `task_id` and `fencing_token` from the message.
3. It queries the task state in PostgreSQL: `SELECT fencing_token FROM tasks WHERE task_id = $task_id`.
4. If the message's `fencing_token` matches the stored value, the operation proceeds (checkpoint is persisted, step completion is recorded, etc.).
5. If the tokens do not match, the operation is rejected. The control plane returns an error indicating a stale fencing token.

**Terminal state on rejection**: When a Uruk's message is rejected due to a stale fencing token, the control plane sends a `RevokeAssignment` RPC to the node. The Uruk enters a terminal state (FAILED) and is removed from the routing table. This prevents a stale Uruk from continuing to produce outputs that would be discarded.

**Idempotency**: If the control plane receives a retried `PersistCheckpoint` with the same `(task_id, fencing_token, step_sequence)`, it treats it as idempotent — the checkpoint is already persisted and the response is a success. This handles the case where the node retries after a transport error.

**Transactional guarantees**: Fencing token validation and checkpoint persistence happen in the same database transaction. There is no window where a checkpoint can be partially persisted with a stale token.

### Section 7: Child Result Delivery Routing

When a child Uruk completes on a potentially different node, the control plane routes the result back to the parent organizer using the `ChildResultDelivery` message (FR-012).

**Cross-node flow**:
1. Child Uruk on Node-2 completes execution. The node sends `ReportStepCompletion` and the task transitions to COMPLETED.
2. The control plane detects the child's completion (via task state transition in PostgreSQL).
3. The control plane constructs a `ChildResultDelivery` message with:
   - `parent_task_id` (field 1): The parent organizer's task ID.
   - `child_task_id` (field 2): The completed child's task ID.
   - `outcome` (field 3): COMPLETED, FAILED, or CANCELLED.
   - `result_payload` / `result_blob_ref` (fields 4-5): The child's output.
   - `completed_at` (field 6): Timestamp.
   - `parent_project_id` (field 7): The parent's project ID, used for routing.
4. The control plane sends `DeliverChildResult` to Node-1 (the parent's node) on the `parent_project_id`'s gRPC connection.
5. Node-1 executes the dispatch pipeline: authenticate `parent_project_id` from mTLS cert, look up `(parent_project_id, parent_task_id)` in the routing table, validate fencing token, dispatch `ChildCompleted` signal to the parent Uruk's signal channel.
6. The parent organizer receives the signal and processes the child's result as a `WorkingMemoryEntry` of type `ENTRY_TYPE_CHILD_RESULT`.

**Same-node optimization**: If the child and parent are on the same node, the flow is identical — the control plane still routes through gRPC on the project connection. This maintains the uniform dispatch pipeline and avoids special-casing that could introduce inconsistencies.

**Correlation**: The `parent_task_id` in `ChildResultDelivery` serves as the correlation key. The parent organizer matches incoming child results against its list of spawned children (tracked in its working memory).

### Section 8: Per-Project Heartbeat Multiplexing

Each project enrollment on a node maintains its own independent bidirectional heartbeat stream on its own gRPC connection (FR-010).

**Heartbeat stream per project**: When a node is enrolled in Projects A, B, and C, it maintains three separate heartbeat streams:
- Stream A: On Project A's gRPC connection, authenticated with Project A's mTLS certificate.
- Stream B: On Project B's gRPC connection, authenticated with Project B's mTLS certificate.
- Stream C: On Project C's gRPC connection, authenticated with Project C's mTLS certificate.

**Heartbeat content**: Each heartbeat carries project-scoped data:
- `HeartbeatRequest.project_id` (field 8): Identifies which project this heartbeat represents.
- `HeartbeatRequest.resource_usage`: `ResourceUsage` with `project_id` (field 8) for per-project resource attribution.
- `HeartbeatRequest.current_state`: The aggregate Uruk state for this project's Uruks on this node.

**Independence guarantee**: The heartbeat streams are fully independent:
- **Failure isolation**: If Project A's heartbeat stream fails (network partition, certificate revocation), Projects B and C's heartbeat streams continue unaffected. The control plane detects only Project A's timeout and transitions only Project A's registration to DRAINING.
- **Timing independence**: Each stream has its own heartbeat interval timer. One project's heartbeat delay does not affect others.
- **Directive isolation**: Directives received on Project A's heartbeat response apply only to Project A. A `DIRECTIVE_UNENROLL_PROJECT` on Stream A does not affect Projects B or C.

**Heartbeat response**: The control plane responds to each heartbeat with project-scoped directives:
- `HeartbeatResponse.directives`: A list of `Directive` messages, each with a `directive_id` for idempotency and optionally a `target_task_id` for task-specific targeting.

### Section 9: Directive Delivery and Idempotency

Directives are commands from the control plane to the node, delivered via two complementary paths (FR-011).

**Dual-path delivery**:
1. **Primary path — Direct RPC**: The control plane sends a direct RPC (e.g., `CancelTask`, `RevokeAssignment`) on the project's gRPC connection. This provides immediate delivery.
2. **Fallback path — Heartbeat response**: The directive is included in the next `HeartbeatResponse.directives` list. This provides reliable delivery even if the direct RPC fails due to transient network issues.

Both paths may deliver the same directive. The idempotency mechanism ensures this is harmless.

**Idempotency tracking**: Each directive carries a `directive_id` (field 3 on the `Directive` message). The node maintains a per-connection `applied_directives` set:
- When a directive arrives, the node checks if its `directive_id` is in the set.
- If present, the directive is a duplicate — it is ignored.
- If absent, the directive is applied and its `directive_id` is added to the set.

**Set bounds**: The `applied_directives` set is bounded at a configurable limit (default 10,000 entries). If capacity is reached, the oldest entries are evicted (LRU). The set is cleared when the connection transitions to DISCONNECTED (safe because directives are inherently idempotent — reapplication after reconnection is harmless). The set is in-memory only — lost on node restart, which is also safe for the same reason.

**Task-specific targeting**: The `target_task_id` field (field 4 on `Directive`) enables task-specific directives:
- `DIRECTIVE_CANCEL_TASK` with `target_task_id = "abc-123"`: Cancels only task "abc-123".
- `DIRECTIVE_UNENROLL_PROJECT` with empty `target_task_id`: Applies to all Uruks for this project.
- `DIRECTIVE_DRAIN_NODE` with empty `target_task_id`: Applies to all Uruks on this node (across all projects, but delivered per-project on each stream).

### Section 10: Per-Project Graceful Draining

When the control plane sends `DIRECTIVE_UNENROLL_PROJECT` on a project's heartbeat stream, the node initiates graceful draining for that project only (FR-015).

**Draining flow**:
1. The node receives `DIRECTIVE_UNENROLL_PROJECT` on Project B's heartbeat stream.
2. The `ProjectConnection` for Project B transitions from `CONNECTED` to `DRAINING`.
3. The node stops accepting new `AssignTask` RPCs for Project B. Any new assignment requests on this connection are rejected with `accepted: false, rejection_reason: "project draining"`.
4. In-flight Uruks for Project B continue executing to natural completion (completed, failed, or cancelled). The node does not force checkpoint or early termination during draining.
5. As each Uruk terminates, its routing table entry is removed.
6. When all routing table entries for Project B are removed (zero active Uruks), the connection transitions from `DRAINING` to `DISCONNECTED` and the gRPC channel is closed.

**Faster eviction**: If the control plane wants to accelerate draining, it sends separate `DIRECTIVE_CANCEL_TASK` directives for each individual Uruk in the project. This triggers graceful shutdown per Uruk (checkpoint and exit) rather than waiting for natural completion.

**Other projects unaffected**: Draining Project B has zero effect on Projects A and C. Their connections, heartbeat streams, and Uruks continue operating normally. This is guaranteed by the per-project connection model (Section 3).

### Section 11: Concurrent Dispatch Guarantees

The node must support concurrent message delivery to multiple Uruks without head-of-line blocking (FR-008, FR-017).

**O(1) routing**: The routing table is a concurrent hash map keyed by `(project_id, task_id)`. Lookup is O(1) regardless of the number of active Uruks. A node with 8 Uruks across 3 projects resolves the target Uruk in the same time as a node with 1 Uruk.

**Per-Uruk signal channels**: Each Uruk has its own bounded async signal channel (ADR-0013). Dispatching a message to one Uruk's channel is independent of all other channels:
- Sending to Uruk-A does not block sending to Uruk-B.
- A slow consumer (Uruk processing a long step) does not delay delivery to other Uruks.
- Channel send operations are non-blocking — they either succeed immediately or return `DISPATCH_RESULT_CHANNEL_FULL`.

**No head-of-line blocking**: The combination of O(1) routing and independent channels guarantees that a burst of 8 concurrent messages targeting different Uruks can all be dispatched without any message waiting on another. The gRPC server handles each inbound RPC on its own task/thread, and each task independently looks up the routing table and sends to the target channel.

**Backpressure**: If a Uruk's signal channel is full (bounded capacity exceeded), the dispatch returns `DISPATCH_RESULT_CHANNEL_FULL` to the control plane. The control plane can:
- Retry after a brief delay.
- Redistribute the task if the Uruk is consistently overloaded.
This backpressure is per-Uruk — other Uruks' channels may have capacity and continue accepting messages normally.

**Long-running Uruk isolation**: A Uruk executing a multi-minute AI provider call does not delay message delivery to other Uruks. The signal channel accumulates messages while the Uruk is busy, and the Uruk processes them at the next signal check point in its execution loop. Other Uruks' routing and dispatch are unaffected.

### Section 12: Terminated Uruk Handling

A race condition exists between Uruk termination and late-arriving messages. This section defines the handling semantics (FR-005, FR-018).

**Atomic removal**: When a Uruk terminates (completed, failed, or cancelled):
1. The Uruk's signal channel send end is dropped (closed).
2. The routing table entry is removed atomically.
3. These two operations happen in sequence — drop channel, then remove entry — with no window where the entry exists but the channel is closed.

**Late-arriving messages**: If a message arrives after the routing table entry is removed:
- The routing table lookup in Step 3 of the dispatch pipeline returns no entry.
- The dispatch returns `DISPATCH_RESULT_TASK_NOT_FOUND`.
- The control plane treats this as the task needing redistribution (the task may have been reassigned to another node).

**Race window**: There is a brief window between the Uruk deciding to terminate and the routing table entry being removed. During this window:
- The entry still exists in the routing table.
- The signal channel may be in the process of closing.
- A message dispatched during this window receives `DISPATCH_RESULT_URUK_TERMINATED`.
- The control plane handles this identically to `TASK_NOT_FOUND` — redistribution.

**No message loss guarantee**: Message delivery is at-most-once at the routing layer. If the node crashes during dispatch, the gRPC call fails and the control plane receives a transport error. The fencing token mechanism makes retried assignments idempotent (a retried `AssignTask` with the same fencing token is a no-op if the entry already exists).

### Section 13: Spawn-and-Collect Communication Flow

The spawn-and-collect pattern is the most complex multi-hop communication flow in the system. An organizer Uruk spawns child executors, which may run on different nodes, and eventually receives their results (FR-012, FR-014).

**Full flow**:

1. **Organizer sends SpawnRequest**: The organizer Uruk on Node-1 sends `SpawnRequest` on Project A's gRPC connection. The request carries `project_id` (field 5, inherited from the organizer's project) and `parent_fencing_token` (field 3) for validation.

2. **Control plane validates**: The control plane:
   - Validates the organizer's fencing token.
   - Checks Project A's quota (ADR-0016): max Uruks, token budget, depth limit.
   - If quota allows, selects target nodes for the child tasks (scheduling is out of scope for this ADR).
   - Creates child task entries in PostgreSQL with new fencing tokens.

3. **Control plane assigns children**: For each approved child:
   - Sends `AssignTask` to the selected node (Node-1, Node-2, or any enrolled node) on Project A's gRPC connection.
   - The `AssignTaskRequest` carries `project_id = Project A` (field 17), the child's `task_id`, and a fresh `fencing_token`.

4. **Children execute**: Each child Uruk executes independently, persisting checkpoints and reporting step completions as normal (Section 5).

5. **Children complete**: When a child completes, the control plane detects the task state transition to COMPLETED.

6. **Control plane delivers results**: The control plane sends `DeliverChildResult` to Node-1 (the parent's node) on Project A's connection:
   - `parent_task_id`: The organizer's task ID.
   - `parent_project_id` (field 7): Project A's ID.
   - `child_task_id`, `outcome`, `result_payload`: The child's output.

7. **Parent receives result**: Node-1 dispatches the `ChildCompleted` signal to the organizer's signal channel via the standard dispatch pipeline. The organizer processes the result and continues its execution.

**Quota rejection**: If the spawn request exceeds Project A's quota, the control plane returns `SpawnResponse { approved: false, rejection_reason: "quota exceeded" }`. The organizer receives this synchronously and can handle the rejection gracefully (e.g., reduce parallelism, execute sub-tasks sequentially, or report failure).

### Section 14: Spawn Rejection and Quota Enforcement

When a spawn request cannot be fulfilled, the control plane communicates the rejection back to the organizer (ADR-0016).

**Rejection flow**:
1. The organizer sends `SpawnRequest` with N children.
2. The control plane evaluates against the project's quota:
   - `max_uruks`: Would spawning N children exceed the total Uruk limit?
   - `max_depth`: Would the children exceed the depth limit? (Children's depth = parent's depth + 1.)
   - `max_token_budget`: Is the remaining token budget sufficient for the requested work?
3. If any limit is exceeded, the control plane returns `SpawnResponse { approved: false, rejection_reason: "..." }` with a descriptive reason.
4. No children are created — the rejection is atomic (all-or-nothing).

**Rejection reasons**:
- `"quota exceeded: max_uruks limit reached"`: The project has too many active Uruks.
- `"quota exceeded: depth limit reached"`: The task tree is too deep.
- `"quota exceeded: token budget exhausted"`: The project's token budget is consumed.
- `"no available nodes"`: No enrolled nodes have capacity for the children. The control plane evaluates capacity across all nodes currently enrolled in the project — a child Uruk may be placed on any such node, not only the requesting node.

**Graceful degradation**: The organizer is expected to handle rejections gracefully. Possible strategies:
- Reduce the number of children and retry.
- Execute sub-tasks sequentially instead of in parallel.
- Report the quota limitation to the parent (if the organizer itself is a child).
- Fail the task with a descriptive error.

The choice of degradation strategy is the organizer's responsibility — the control plane only reports the rejection, it does not prescribe recovery behavior.

## Consequences

**Positive**:
- **Uniform dispatch pipeline**: All inbound messages (task assignments, cancellations, child results) follow the same 6-step pipeline, reducing implementation complexity and ensuring consistent authentication/routing behavior.
- **Project isolation by design**: The per-project mTLS connection model ensures that project isolation is enforced at the transport layer, not just the application layer. A compromised credential for one project cannot affect others.
- **No head-of-line blocking**: The O(1) routing table + per-Uruk signal channel architecture ensures that concurrent message delivery scales linearly with the number of Uruks without contention.
- **Backward-compatible extensions**: All proto changes use additive field extensions, preserving wire compatibility with existing clients and avoiding a v2 migration.
- **Dual-path directive delivery**: The combination of direct RPC and heartbeat fallback provides both low latency and high reliability for directive delivery.

**Negative**:
- **Connection proliferation**: A node enrolled in N projects maintains N separate gRPC connections. For nodes enrolled in many projects, this increases the number of open connections and TLS sessions. Mitigated by the expectation that most nodes serve a small number of projects (1-5).
- **No in-node shortcut for same-node child results**: Even when parent and child Uruks are on the same node, child results route through the control plane. This adds latency but maintains the uniform pipeline and avoids local routing complexity.
- **At-most-once delivery**: The routing layer provides at-most-once delivery. If the node crashes during dispatch, the message is lost. Mitigated by fencing token idempotency for retried assignments and checkpoint-based recovery for Uruks.

**Neutral**:
- **Heartbeat interval is implementation-defined**: This ADR does not prescribe specific heartbeat interval or timeout values. These are configurable and should be tuned based on deployment characteristics.

## Alternatives Considered

### Multiplexed Connections (Rejected)

A single gRPC connection per node multiplexing traffic for all projects, using gRPC metadata for project identification. Rejected because TLS operates at the connection level — a single connection can only present one client certificate. This would break the mTLS isolation model from ADR-0017 and require a node-level certificate instead of per-project certificates.

### Actor-Based Routing (Rejected)

One actor per Uruk using Pekko-style actor addressing on the Rust node. Rejected because the Rust node agent uses async tasks with signal channels (ADR-0013), not actors. The signal channel pattern already provides mailbox semantics. Actor frameworks would add unnecessary complexity.

### New Versioned Service Package — uruk.v2 (Rejected)

A full version bump to `orthanc.uruk.v2` for the project-aware messages. Rejected because only single fields are being added to existing messages. A v2 package would force migration of all existing proto consumers for minimal benefit.

### gRPC Metadata for Project Selection (Rejected)

Carrying `project_id` in gRPC call metadata rather than proto message fields. Rejected because it loses type safety, isn't captured in proto contracts, and would require custom interceptors on both Scala and Rust sides.

### Explicit Message Envelope Wrapper (Rejected)

A `MessageEnvelope` proto type wrapping all messages with `oneof` payloads for uniform routing. Rejected because proto messages already carry routing fields, gRPC enforces per-RPC typing, and authentication comes from the transport layer (mTLS certificate), not the message body.

## Security Considerations

**mTLS project isolation**: Every gRPC connection is authenticated with a per-project X.509 client certificate (ADR-0017). The node extracts `project_id` from the TLS peer certificate — this is the immutable, trusted project identity. Message-level `project_id` fields are for routing and audit only; they are validated against the certificate and cannot override the transport-level authentication (FR-003, FR-013).

**Fencing token validation**: Both the node (inbound dispatch, Section 1) and the control plane (outbound processing, Section 6) validate fencing tokens on every message. This prevents split-brain scenarios where a stale Uruk assignment could inject messages into a reassigned task. Fencing token validation and checkpoint persistence are transactional on the control plane side (FR-006, FR-007).

**No credentials in payloads**: Authentication is handled entirely at the transport layer (mTLS). Message payloads never carry secrets, API keys, or certificates. This reduces the attack surface for message interception and eliminates credential leakage in logs or error messages (Constitution Principle III).

**Audit attribution**: Every message exchanged between node and control plane is attributable to a specific project via the `project_id` field (FR-016). The control plane logs all inbound Uruk messages with `(project_id, task_id, timestamp)` to the audit trail, supporting the audit requirements from ADR-0017.

**Directive idempotency**: Directives use unique `directive_id` values for idempotency tracking. This prevents replay attacks where a captured directive could be redelivered to produce unintended effects (FR-011).

## Constitution Compliance

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Self-contained increment: extends existing `uruk.v1` protos with project_id routing and introduces `node.v1` routing contracts. No dependency on unimplemented features — builds on ADR-0010, 0013, 0014, 0015, 0016, 0017, all in Accepted status. Deliverable as a single ADR with compilable protos. |
| **II. Contract-First Design** | PASS | Two contract files define all boundaries: `node_routing.proto` (new `orthanc.node.v1` package) and backward-compatible extensions documented in `node_comms_ext.proto`. All 8 proto field extensions are applied to canonical protos before ADR sections reference them. All dependency contracts are Accepted. |
| **III. Security by Default** | PASS | Per-project mTLS credential binding at transport layer (Section 3). Fencing token validation on every message at both node (Section 1) and control plane (Section 6). No credentials in message payloads. Project isolation enforced at routing layer (Section 1). Audit attribution on every message (Section 5). Dedicated Security Considerations section above. |
| **IV. Technology Agnosticism** | PASS | All contracts defined in language-agnostic Protobuf/gRPC. Routing logic specified behaviorally (6-step pipeline, state machines), not tied to a specific async runtime or framework. References existing tech decisions in ADR-0001 (hybrid architecture) and ADR-0002 (primary languages). |
| **V. Distributed Resilience** | PASS | 7 failure modes documented in spec with recovery strategies. Heartbeat-based failure detection with per-project independence (Section 8). Checkpoint-based recovery via ADR-0014. Per-project isolation prevents cascading failures (Section 3). Fencing tokens prevent split-brain (Section 6). At-most-once delivery with idempotent retry via fencing tokens (Section 12). |

