# 0013: Uruk Execution Model

**Status**: Accepted
**Date**: 2026-02-10

## Context

ADRs 0001 through 0012 establish the Orthanc control-plane
architecture: a Scala/Pekko Cluster control plane
([ADR-0001](0001-hybrid-architecture.md)) coordinating Rust node
agents ([ADR-0002](0002-primary-languages.md)), with capability
grades ([ADR-0010](0010-agent-tiers.md)), agent roles
([ADR-0011](0011-agent-roles.md)), and dual-channel communication
([ADR-0012](0012-communication-channels.md)). What is missing is
the **data-plane execution model**: how tasks are actually executed
on node agents once the control plane dispatches them.

This ADR fills that gap by defining the Uruk execution model -- the
async runtime architecture for task execution on Rust node agents.

### Terminology: Why "Uruk"

The worker process that executes a single task is called an **Uruk**,
not an "agent." In Orthanc's domain model, "agent" refers to the
**role concept** -- an architect, developer, or merge master with
defined responsibilities, context profiles, and permissions
(ADR-0011). The Uruk is the **execution process** that carries out
work on behalf of a role. This distinction prevents ambiguity: an
architect agent's task order is executed by an Uruk; the Uruk is
the worker, the agent is the role.

### Stateless Worker Principle

Uruks hold **no durable state**. All persistence -- task state,
working memory, checkpoints, quota counters -- is centralized in the
control plane's PostgreSQL database and object store.

Uruks operate in one of two lifecycle modes determined by their
capability grade (ADR-0010) and role (ADR-0011):

- **Executor Uruks** (e.g., developer role) are task-scoped: an
  executor receives a task assignment via gRPC
  (`AssignTaskRequest` in `uruk_task.proto`), executes capability
  steps, reports results, and **exits**. If the Uruk crashes, the
  control plane reassigns the task to a new Uruk on any available
  node, which resumes from the last persisted checkpoint.
- **Organizer Uruks** (e.g., architect, analyst roles) are
  long-lived: an organizer receives a task assignment, executes it,
  and upon completion **remains active** to receive subsequent
  assignments via the same signal channel. Organizer Uruks retain
  their workspace and local clone state across task boundaries,
  but task-specific working memory is still scoped to each
  individual task and persisted in the control plane. If an
  organizer Uruk crashes, its current task is redistributed to a
  new Uruk following the same checkpoint-based recovery model.

No node-local state is required for recovery in either mode.

This design follows directly from ADR-0001's hybrid architecture:
the Scala control plane owns all coordination and persistence; Rust
node agents are thin, stateless executors. It also satisfies
Constitution Principle V (Distributed Resilience): no single node
failure causes data loss because no durable data resides on nodes.

### Scoped Context Constraints

The scoped context model from ADR-0011 (FR-010 in the spec)
constrains what context each Uruk receives at assignment time:

- **Executor-grade Uruks** (e.g., developer role) receive
  `task_scoped` context: only the assigned task definition and its
  immediate dependencies (relevant source files, test suites for
  the module being modified). They never see full project context.
- **Organizer-grade Uruks** (e.g., architect, merge master roles)
  receive `project_scoped` context: the constitution, ADRs, specs,
  architecture, and source tree structure.

The `AssignTaskRequest` message carries the appropriate
`scoped_context` bytes and `capability_grade` enum, ensuring the
Uruk operates within its role's context boundary from the moment it
starts.

### Concurrency Requirements

A single node must support high concurrency -- at least 50
concurrent Uruks with sub-linear resource growth (SC-002). AI
provider calls are I/O-bound (network latency measured in seconds
to minutes), making cooperative async scheduling essential. A
thread-per-Uruk model would exhaust OS thread limits long before
reaching the target concurrency.

## Decision

### Channel-Driven Actor Pattern

Each Uruk is implemented as a **Tokio task** using a channel-driven
actor pattern, inspired by Alice Ryhl's "Actors with Tokio" approach.
Organizer Uruks are long-lived (persisting across task assignments);
executor Uruks are task-scoped (exiting on task completion). The core primitives are:

- **`tokio::spawn`** for each Uruk as an independent async task.
- **`mpsc::Receiver<UrukSignal>`** as the Uruk's signal channel
  for receiving external events.
- **`CancellationToken`** hierarchy for structured cancellation
  propagation.
- **`Semaphore`**-bounded concurrency for resource control.
- **`TaskTracker`** for graceful shutdown coordination.

This pattern provides actor-like isolation and message-driven
behavior without introducing an actor framework dependency. The
implementation amounts to approximately 50 lines of channel and
select code -- adopting a framework (Actix, Ractor, Kameo, Coerce)
for this would be premature abstraction per Constitution
Principle I.

### Uruk Lifecycle

An Uruk's lifecycle maps directly to the task state machine
(detailed in ADR-0014). The lifecycle has two modes depending on
the Uruk's capability grade:

#### Executor Lifecycle (task-scoped)

Used by executor-grade roles (e.g., developer). One Uruk per task.

1. **Spawn**: The node agent receives an `AssignTaskRequest` via
   gRPC. It acquires a `Semaphore` permit (see Concurrency
   Bounding below), creates a child `CancellationToken`, and
   spawns a new Tokio task via `tokio::spawn`. The Uruk receives
   the task definition, scoped context, and (for resumed tasks)
   the `TaskCheckpointState` containing the last checkpoint and
   accumulated working memory.

2. **Execute**: The Uruk enters its `select!` loop (see below),
   executing capability steps, handling signals, and checkpointing
   after each completed step.

3. **Suspend**: When the Uruk dispatches an async operation (AI
   provider call, child Uruk spawn request), it transitions to the
   `waiting` state. The Tokio task yields cooperatively -- no
   thread is blocked. The Uruk is woken by an `UrukSignal` on its
   channel when the result arrives.

4. **Complete/Fail/Cancel**: The Uruk reaches a terminal state,
   persists its final checkpoint, sends a completion/failure
   message on the text channel (ADR-0012), and **exits**. The
   `Semaphore` permit is automatically released on task drop.

#### Organizer Lifecycle (long-lived)

Used by organizer-grade roles (e.g., architect, analyst). One Uruk
handles multiple tasks sequentially.

1. **Spawn**: Same as executor -- the node agent spawns the Uruk on
   first `AssignTaskRequest`. The Uruk acquires a `Semaphore` permit
   that it holds for the duration of its session (not per-task).

2. **Execute**: Same as executor -- `select!` loop with capability
   steps.

3. **Suspend**: Same as executor -- cooperative yielding on async
   operations.

4. **Complete (task)**: The Uruk reaches a terminal state for the
   current task, persists its final checkpoint, and sends a
   completion/failure message on the text channel (ADR-0012).
   Unlike executor Uruks, the organizer **does not exit**. It
   transitions to an **idle** state, awaiting the next
   `AssignTaskRequest` on its signal channel. The workspace and
   local clone state are retained.

5. **Decommission**: The organizer Uruk exits when explicitly
   decommissioned (e.g., project unenrollment, graceful drain, or
   idle timeout). The `Semaphore` permit is released on exit.

### The `select!` Execution Loop

The heart of the Uruk is a `tokio::select!` loop that multiplexes
three concerns: the current capability step's async work, incoming
signals from the control plane or other Uruks, and cancellation.

```rust
loop {
    tokio::select! {
        // Branch 1: Current capability step completes
        result = current_step.execute() => {
            match result {
                Ok(output) => {
                    // Append output to working memory
                    // Persist checkpoint via PersistCheckpoint RPC
                    // Advance to next step or complete task
                }
                Err(e) => {
                    // Apply error strategy: retry, skip, or abort
                    // Record error in working memory
                }
            }
        }

        // Branch 2: External signal arrives
        signal = signal_rx.recv() => {
            match signal {
                Some(UrukSignal::ChildCompleted { task_id, result }) => {
                    // Append child result to working memory
                    // Resume parent workflow
                }
                Some(UrukSignal::Cancel { reason }) => {
                    // Checkpoint current state
                    // Exit gracefully
                }
                Some(UrukSignal::Pause) => {
                    // Enter paused state, stop executing steps
                    // Continue listening for Resume or Cancel
                }
                Some(UrukSignal::Resume) => {
                    // Re-enter execution from current step
                }
                Some(UrukSignal::ProviderResponse { payload }) => {
                    // Process streaming AI completion chunk
                    // or full response delivery
                }
                None => {
                    // Channel closed -- node agent shutting down
                    // Checkpoint and exit
                }
            }
        }

        // Branch 3: Cancellation token fired
        _ = cancel_token.cancelled() => {
            // Parent or node-level cancellation propagated
            // Checkpoint current state
            // Exit gracefully
        }
    }
}
```

The three branches are **not prioritized** -- `tokio::select!`
randomly selects among ready branches to avoid starvation. This is
acceptable because:

- `Cancel` and `CancellationToken` are both handled, providing
  redundant cancellation paths.
- Signal handling is lightweight (append to working memory, update
  state) and does not block.
- The capability step branch dominates execution time (AI calls
  take seconds).

### `UrukSignal` Enum

The `UrukSignal` enum defines all external events an Uruk can
receive through its `mpsc` channel:

| Variant | Source | Purpose |
|---------|--------|---------|
| `ChildCompleted { task_id, result }` | Control plane (via node agent) | Delivers a child Uruk's output to the parent. Wakes the parent to incorporate the result into its working memory. |
| `Cancel { reason }` | Control plane (via `CancelTask` RPC or heartbeat directive) | Requests graceful cancellation. The Uruk checkpoints current state and exits. |
| `Pause` | Control plane (via node agent) | Temporarily suspends step execution. The Uruk stops advancing but remains alive and responsive to further signals. |
| `Resume` | Control plane (via node agent) | Resumes a paused Uruk. Execution continues from the current step. |
| `ProviderResponse { payload }` | AI provider adapter (local) | Delivers a streaming AI completion chunk or a full response. Used for push-based AI provider integrations. |

The `mpsc::Sender<UrukSignal>` handle is held by the node agent,
which translates incoming gRPC calls and provider callbacks into
the appropriate signal variants.

### `CancellationToken` Hierarchy

Cancellation tokens form a tree that mirrors the organizational
hierarchy:

```
Node Agent Root Token
  |
  +-- Uruk A Token (child of root)
  |
  +-- Uruk B Token (child of root)
  |
  +-- Uruk C Token (child of root)
```

**Propagation rules:**

- **Downward propagation**: Cancelling the node agent's root token
  propagates cancellation to all child Uruk tokens. This is the
  mechanism for graceful node shutdown and node draining (triggered
  by `DIRECTIVE_DRAIN_NODE` in the heartbeat response).
- **No upward propagation**: A child Uruk's failure or cancellation
  does NOT cancel the parent token or sibling tokens. If Uruk A
  crashes, Uruks B and C continue unaffected. This is critical --
  a single task failure must not cascade to unrelated tasks on the
  same node.
- **Task tree cancellation**: When an organizer cancels a task with
  `cascade=true` (via `CancelTaskRequest`), the control plane
  sends individual `Cancel` signals to each child task's Uruk. The
  `CancellationToken` hierarchy is per-node, not per-task-tree --
  task tree cancellation is orchestrated by the control plane
  across potentially multiple nodes.

### Concurrency Bounding

Concurrency on each node is bounded by two mechanisms operating in
concert:

**1. `Semaphore`-bounded Uruk count**

Before spawning a new Uruk, the node agent acquires a permit from a
`tokio::sync::Semaphore` initialized to
`NodeResourceEnvelope.max_uruks`. If no permits are available, the
node rejects the `AssignTaskRequest` with `accepted=false` and
`rejection_reason = "node at capacity"`. The control plane then
routes the task to a different node.

Permits are released automatically when the Uruk's Tokio task
completes or is dropped (including crash scenarios), because the
permit is held as an owned `OwnedSemaphorePermit` within the
Uruk's task future. This guarantees that a crashed Uruk cannot
leak permits.

**Lifetime difference by mode**: Executor Uruks release their
permit when the task completes (exit). Organizer Uruks hold their
permit for the full session lifetime (across multiple task
assignments) and release it only on decommission or crash.

**2. Memory ceiling**

`NodeResourceEnvelope.memory_limit_mb` (FR-012) defines the
aggregate memory ceiling for all Uruks on a node. The node agent
monitors memory usage and reports it via `ResourceUsage` in
heartbeat messages. When memory usage approaches the limit, the
node agent stops accepting new task assignments (even if Semaphore
permits remain available) and signals the control plane via the
heartbeat's resource usage snapshot. This prevents out-of-memory
kills that would lose in-progress work.

The two mechanisms are complementary: the Semaphore provides fast,
synchronous admission control (O(1) permit check), while the
memory ceiling provides a safety net against tasks with
unexpectedly high memory consumption.

### Graceful Shutdown via `TaskTracker`

When the node agent receives a shutdown signal (SIGTERM, drain
directive, or root `CancellationToken` cancellation):

1. The root `CancellationToken` is cancelled, propagating to all
   Uruk child tokens.
2. Each Uruk detects cancellation in its `select!` loop and
   initiates a checkpoint of its current state via the
   `PersistCheckpoint` RPC.
3. The node agent uses `tokio_util::task::TaskTracker` to wait for
   all Uruk tasks to complete their checkpoint-and-exit sequence.
4. `TaskTracker::wait()` blocks the shutdown path until all tracked
   tasks have finished, with a configurable timeout. If any Uruk
   fails to exit within the timeout, its task is dropped (the
   control plane will detect the missed heartbeat and redistribute).
5. Once all tracked tasks have exited (or the timeout expires), the
   node agent completes its shutdown.

This ensures that in-flight work is not silently lost on shutdown.
Checkpointed state enables the control plane to redistribute
interrupted tasks to other nodes.

### Signal-Driven Wake-Up

Uruks spend the majority of their time suspended, waiting for
external results. The signal-driven wake-up mechanism ensures that
suspended Uruks consume minimal resources (no blocked threads, no
polling loops).

**Push-based wake-up (primary path)**:

For AI providers that support streaming completions (e.g., Claude,
GPT), the provider adapter receives chunks via an async stream and
forwards each chunk as an `UrukSignal::ProviderResponse` through
the Uruk's `mpsc` channel. The `select!` loop's signal branch
wakes the Uruk to process each chunk incrementally. This enables
real-time progress reporting and early termination if the response
indicates an error.

For child Uruk completions, the control plane delivers the child's
result to the parent's node agent via gRPC, which translates it
into an `UrukSignal::ChildCompleted` signal. The parent Uruk wakes,
incorporates the result into its working memory, and continues.

**Timeout-based fallback**:

For providers that do not support streaming, or for operations with
no natural push notification, the capability step wraps its async
work in `tokio::time::timeout`:

```rust
match tokio::time::timeout(step_timeout, capability.execute(input)).await {
    Ok(Ok(output)) => { /* process result */ }
    Ok(Err(e)) => { /* capability error, apply error strategy */ }
    Err(_) => { /* timeout elapsed, apply timeout handling */ }
}
```

The `step_timeout` is configured per task via
`AssignTaskRequest.step_timeout_ms` (default: 300,000 ms / 5
minutes). Timeout handling follows the task's `error_strategy`:
retry with exponential backoff (up to `max_step_retries`), skip
the step, or abort the task.

**Health reporting during suspension**:

While an Uruk is suspended waiting for a result, it continues to
participate in the heartbeat protocol. The `HeartbeatRequest`
message (defined in `uruk_observability.proto`) includes:

- `current_state`: set to `URUK_STATE_WAITING_FOR_EXTERNAL`
- `resource_usage`: current memory and CPU snapshot
- `fencing_token`: proves the Uruk still holds valid task ownership

Heartbeats are sent on a separate async task (not inside the Uruk's
`select!` loop) so that they are never blocked by a suspended
capability step. If the control plane does not receive a heartbeat
within the configured timeout, it marks the task as failed and
initiates redistribution -- regardless of whether the Uruk is
waiting for a provider response or genuinely crashed.

### Result Reporting

When an Uruk completes a task (or fails, or is cancelled), it
reports results through the dual-channel architecture defined in
ADR-0012:

- **Text channel**: The Uruk sends a `response` message (on
  completion) or an `escalation` message (on failure) to the
  dispatching organizer. The message carries the task's
  `correlation_id`, linking it to the original order.
- **Git channel**: If the task produced codebase modifications, the
  Uruk commits them to the assigned feature branch. The commit
  carries the same `correlation_id` for audit traceability.

This aligns with FR-011: the Uruk uses text channel for responses
and escalations, and git channel for commits and branch operations.

## Consequences

**What becomes easier:**

- **High concurrency per node**: The cooperative async model with
  `Semaphore`-bounded admission enables 50+ concurrent Uruks per
  node with sub-linear resource growth (SC-002). Suspended Uruks
  waiting for AI responses consume only their working memory
  allocation, not an OS thread.
- **Graceful cancellation propagation**: The `CancellationToken`
  hierarchy provides structured, top-down cancellation from node
  to individual Uruk. The `select!` loop detects cancellation
  within one iteration, ensuring prompt response.
- **Clean shutdown**: `TaskTracker` guarantees that the node agent
  waits for all Uruks to checkpoint before exiting, preventing
  silent work loss on deployment or scaling events.
- **Result reporting alignment**: Completion messages flow through
  the text channel (responses, escalations) and git channel
  (commits) per ADR-0012, maintaining the dual-channel separation
  of concerns.
- **Stateless recovery**: Because Uruks hold no durable state, any
  node can resume any task. The control plane simply sends a new
  `AssignTaskRequest` with the `resume_state` field populated. No
  node affinity, no local state migration.
- **Observability**: The `UrukState` enum in heartbeat messages
  gives the control plane real-time visibility into what each Uruk
  is doing (executing, waiting, checkpointing, shutting down)
  without polling.

**What becomes harder:**

- **Cancellation safety in `select!`**: When `tokio::select!`
  resolves one branch, the other branches are dropped. If the
  capability step branch was partially complete (e.g., mid-write
  to a buffer) when cancellation fires, that partial work is lost.
  Capability implementations must be designed for cancellation
  safety -- either by using cancellation-safe futures or by
  checkpointing before critical operations. This is a known Tokio
  footgun that requires discipline in capability implementation.
- **Debugging async task trees**: Stack traces in async Rust are
  fragmented across task boundaries. A panic in a capability step
  produces a stack trace that ends at `tokio::spawn`, not at the
  node agent's call site. Structured logging with task IDs and
  distributed tracing (FR-027, `TraceContext` in
  `uruk_observability.proto`) are essential compensating measures,
  but they do not fully replace the debuggability of synchronous
  call stacks.
- **Signal ordering**: Multiple `UrukSignal` variants may arrive
  simultaneously (e.g., `ChildCompleted` and `Cancel` in the same
  instant). `tokio::select!` picks one randomly. The Uruk must
  handle any ordering correctly -- for example, processing a
  `ChildCompleted` signal after the task has already been cancelled
  must be a no-op, not an error. Each signal handler must check
  the current task state before acting.
- **Heartbeat coordination**: The heartbeat task runs independently
  of the Uruk's `select!` loop, which means the reported
  `UrukState` may be slightly stale (e.g., the Uruk transitions
  from `WAITING` to `EXECUTING` between heartbeat intervals). This
  is acceptable for distributed failure detection but means
  fleet status queries (FR-016) show eventually-consistent state.

**Contracts affected:**

- **`uruk_task.proto` `AssignTask` RPC**: This is the entry point
  for the Uruk execution model. The `AssignTaskRequest` message
  carries everything the Uruk needs to begin or resume execution:
  task definition, scoped context, capability grade, error
  strategy, step timeout, and optional `TaskCheckpointState` for
  resumed tasks.
- **`uruk_observability.proto` `Heartbeat` RPC**: The
  `HeartbeatRequest` reports the Uruk's `UrukState` and
  `ResourceUsage` during execution and suspension. The
  `HeartbeatResponse` may carry directives (`DIRECTIVE_CANCEL_TASK`,
  `DIRECTIVE_DRAIN_NODE`) that translate into `UrukSignal` variants
  or root token cancellation.
- **`uruk_observability.proto` `ReportEvent` / `StreamEvents`
  RPCs**: Each Uruk lifecycle transition (spawn, execute, suspend,
  complete, fail, cancel) emits a `UrukEvent` with the appropriate
  `UrukEventType` (FR-026). In particular,
  `EVENT_TYPE_WAITING_FOR_RESULT` is emitted when an Uruk suspends
  (awaiting an AI response or child result), and
  `EVENT_TYPE_RESUMED_FROM_SIGNAL` is emitted when the Uruk wakes
  on signal delivery. Events carry `TraceContext` for distributed
  tracing (FR-027) and `step_sequence` for step-level correlation.
  High-frequency events (e.g., streaming AI chunks) use the
  `StreamEvents` bidirectional RPC; discrete lifecycle events use
  the unary `ReportEvent` RPC.
- **`uruk_observability.proto` `GetNodeStatus` /
  `GetFleetStatus` / `SubscribeFleetStatus` RPCs**: The
  `UrukState` enum reported via heartbeats feeds into fleet-level
  status queries (FR-016). `GetNodeStatus` returns per-node Uruk
  snapshots with `ResourceUsage` and available capacity.
  `GetFleetStatus` aggregates across nodes with optional filters
  (role, state, root task). `SubscribeFleetStatus` streams
  real-time `FleetStatusUpdate` events to dashboards.

## Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Actix actors | Rejected | Actix runs its own runtime on top of Tokio, adding unnecessary layering. Its supervision model assumes local restart of failed actors, which contradicts Orthanc's redistribution model where failed tasks are sent to a different node, not restarted locally. The actor abstraction also implies persistent actor identity, conflicting with the stateless Uruk principle. |
| Ractor / Kameo / Coerce | Rejected | These lightweight Rust actor frameworks provide supervision trees, typed mailboxes, and lifecycle hooks. However, the Uruk's needs are simple: one channel, one cancellation token, one select loop. Adopting a framework for approximately 50 lines of channel code introduces a dependency with its own upgrade cadence, API surface, and learning curve. This is premature abstraction per Constitution Principle I -- extract shared code only when three or more concrete uses exist. If future Orthanc components need actor semantics, a framework adoption can be reconsidered. |
| Bare OS threads + crossbeam | Rejected | AI provider calls are I/O-bound (seconds to minutes of network latency). A thread-per-Uruk model would limit concurrency to the OS thread count (typically hundreds, not thousands). At 50 concurrent tasks, 50 blocked threads consume significant memory (default 8 MB stack per thread on Linux = 400 MB just for stacks). Tokio's cooperative scheduling allows thousands of concurrent tasks on a small thread pool (typically equal to CPU core count), with suspended tasks consuming only their heap-allocated state. The crossbeam channel library is excellent but does not provide async/await integration, requiring manual thread-to-async bridging. |

## Constitution Compliance

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | The execution model uses four standard Tokio primitives (`spawn`, `mpsc`, `CancellationToken`, `Semaphore`) and one coordinator (`TaskTracker`). No framework, no custom runtime, no abstraction beyond what the immediate requirements demand. The `UrukSignal` enum has five variants -- the minimum needed for the specified interactions. |
| II. Contract-First Design | PASS | The execution model is bounded by explicit contracts: `AssignTaskRequest` defines task delivery, `HeartbeatRequest` defines health reporting, `UrukSignal` defines the internal signal protocol. The `select!` loop's three branches map directly to these contracts. |
| III. Security by Default | PASS | Fencing tokens (`AssignTaskRequest.fencing_token`) prevent split-brain execution. Heartbeats are authenticated via the gRPC channel (TLS + node identity). The `CancellationToken` hierarchy ensures that cancellation cannot be spoofed -- only the token holder can cancel. Scoped context (ADR-0011) limits what each Uruk can see. |
| IV. Technology Agnosticism | PASS | The execution model describes async patterns (channels, cancellation, semaphores) that are implementable in any async runtime. The Tokio-specific types are implementation choices within the Rust node agent; the control plane interacts only through gRPC contracts. AI provider calls go through the adapter trait (ADR-0009), not provider-specific APIs. |
| V. Distributed Resilience | PASS | Stateless Uruks with centralized persistence mean any node can resume any task. `CancellationToken` hierarchy enables structured shutdown. `TaskTracker` prevents work loss on node exit. Heartbeat-based failure detection triggers redistribution. The `select!` loop's cancellation branch ensures prompt response to failure signals. |
