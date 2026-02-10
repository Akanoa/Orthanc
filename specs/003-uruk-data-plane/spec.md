# Feature Specification: Uruk Data-Plane — Asynchronous Task Execution Architecture

**Feature Branch**: `003-uruk-data-plane`  
**Created**: 2026-02-10  
**Status**: Draft  
**Input**: User description: "ADRs redaction on node agents handling AGCs. Data-plane architecture for Uruks — asynchronous, signal-driven AI task execution workers with flexible, extensible data manipulation capabilities."

## Clarifications

### Session 2026-02-10

- Q: How are task workflows defined — predefined DAG, AI-driven dynamic, or hybrid? → A: Hybrid with Uruk-initiated sub-task spawning. Organizer provides a structural template (e.g., "1 analyst, 1 architect, 1 developer") but an intelligent Uruk can dynamically request additional Uruks to share work. Sub-task spawning is subject to quota enforcement by the control plane to prevent resource exhaustion.
- Q: What triggers a checkpoint — time-based, step-based, or hybrid? → A: Step-based. Checkpoint after every completed capability step. Recovery model is redistribution: failed tasks are handed off from the last checkpoint to a new Uruk on any available node, not rewound on the same Uruk.
- Q: What telemetry does an Uruk emit beyond heartbeat and status? → A: Structured logs + distributed trace spans. Each capability step emits a trace span with parent/child correlation across the task tree. Key events (step start/complete, error, spawn request, checkpoint) produce structured log entries. Full numeric metrics pipeline (dashboards, alerting) is planned for a future iteration when the project is mature enough to justify the operational dependency.
- Q: Where are checkpoints and working memory persisted — node-local, centralized, or cached? → A: Centralized only. All checkpoints and working memory stored in the control plane's database (structured data) and a centralized object store (large blobs like raw AI responses). Any node can resume any task without local state dependencies. A local-cache optimization (centralized source of truth with local read cache) may be added later if metrics reveal performance issues — invalidation is trivial given the append-only, single-writer model.

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Architect dispatches a task to an Uruk (Priority: P1)

An Architect agent submits a task order (e.g., "implement the login form component") through the text channel. The control plane assigns the task to an available node agent. A new Uruk is spawned on that node to execute the task. The Uruk receives the task definition along with a scoped context (relevant source files, spec excerpts, ADR references). The Uruk calls the configured AI provider, collects the result, and reports completion back through the text channel with a reference to its work output.

**Why this priority**: This is the fundamental execution loop — without it, no AI-driven work happens. Every other capability builds on this.

**Independent Test**: Can be fully tested by dispatching a single task to a single node and verifying the Uruk produces a result and reports completion. Delivers the core value of executing AI agent work.

**Acceptance Scenarios**:

1. **Given** a registered node with an idle Uruk capacity, **When** the control plane dispatches a task order, **Then** a new Uruk is created on the node, receives the task context, and begins execution within 5 seconds of assignment under normal load (SC-001).
2. **Given** an Uruk executing a task, **When** the AI provider returns a result, **Then** the Uruk captures the result, transitions the task to a completed state, and sends a response message on the text channel with a reference to the output.
3. **Given** an Uruk executing a task, **When** the AI provider returns an error, **Then** the Uruk transitions the task to a failed state, records the error details, and sends an escalation message to the dispatching organizer.

---

### User Story 2 — Uruk survives failures and enables task recovery (Priority: P1)

An Uruk crashes mid-task (process panic, out of memory, network partition). The control plane detects the failure via heartbeat timeout. The persisted task state — including accumulated context, intermediate results, and progress markers — is available for recovery. The control plane can reassign the task to a new Uruk on the same or different node, which resumes from the last persisted checkpoint rather than starting from scratch.

**Why this priority**: Distributed resilience is a constitutional principle (Principle V). Without crash recovery, any node failure loses in-flight work and erodes trust in the system.

**Independent Test**: Can be tested by killing an Uruk process mid-task and verifying that the control plane detects the failure, reassigns the task, and the new Uruk resumes from persisted state.

**Acceptance Scenarios**:

1. **Given** an Uruk executing a task, **When** the Uruk process crashes, **Then** the control plane detects the failure within the configured heartbeat timeout and marks the task as recoverable.
2. **Given** a recoverable task with persisted checkpoints, **When** a new Uruk is assigned the task, **Then** it loads the last checkpoint and resumes execution without replaying already-completed steps.
3. **Given** a task that has failed the maximum number of recovery attempts, **When** the final attempt fails, **Then** the task transitions to a permanently failed state and the system sends an escalation to the dispatching organizer with the full failure history.

---

### User Story 3 — Uruk manages evolving task context (Priority: P1)

During task execution, an Uruk accumulates context: the AI provider's responses, intermediate artifacts (code diffs, analysis notes), and decisions made. This accumulated context forms the task's "working memory" — a structured, append-only log that grows as the Uruk progresses through multi-step work. The Uruk can reference earlier context entries when making subsequent AI calls, enabling multi-turn interactions without losing prior results.

**Why this priority**: Most AI tasks are multi-step (write code, run tests, fix errors, iterate). Without working memory, each step would start from zero context, producing poor results and wasting tokens.

**Independent Test**: Can be tested by dispatching a multi-step task and verifying that later steps reference outputs from earlier steps, and that the accumulated context is available for inspection.

**Acceptance Scenarios**:

1. **Given** an Uruk executing a multi-step task, **When** the first step completes and produces output, **Then** the output is appended to the task's working memory and is available as input context for subsequent steps.
2. **Given** a task with accumulated working memory entries, **When** the Uruk prepares a prompt for the AI provider, **Then** it includes relevant working memory entries (filtered by recency and relevance) within the provider's context window limits.
3. **Given** a task's working memory, **When** an organizer requests the task's progress, **Then** the system returns a summary of all working memory entries with timestamps and step identifiers.

---

### User Story 4 — Uruk executes extensible operations beyond AI calls (Priority: P2)

An Uruk's task may involve more than calling an AI provider. During execution, the Uruk may need to: commit code to a git branch, read files from the workspace, run tests, analyze output, or perform other operations. The Uruk's execution model supports a pluggable set of operations ("capabilities") that can be composed into task workflows. New capability types can be added without modifying the core Uruk execution engine.

**Why this priority**: Real-world agent tasks involve diverse operations (file I/O, git, shell commands, HTTP calls). A rigid AI-only model would require workarounds for every non-AI operation, creating fragility.

**Independent Test**: Can be tested by dispatching a task that requires at least two different capability types (e.g., AI call + git commit) and verifying both execute correctly within the same task workflow.

**Acceptance Scenarios**:

1. **Given** a task workflow requiring an AI call followed by a git commit, **When** the Uruk executes the workflow, **Then** it invokes the AI capability, captures the result, then invokes the git capability with the AI output as input, and both operations complete successfully.
2. **Given** a new capability type registered with the Uruk runtime, **When** a task workflow references the new capability, **Then** the Uruk dispatches to the new capability handler without requiring changes to the execution engine.
3. **Given** a capability that fails during execution, **When** the error occurs, **Then** the Uruk records the failure in working memory, transitions the current step to a failed state, and follows the task's error handling strategy (retry, skip, or abort).

---

### User Story 5 — Signal-driven wake-up for asynchronous results (Priority: P2)

When an Uruk dispatches work to an AI provider (or any long-running operation), it does not block a thread waiting for the result. Instead, the Uruk suspends and is woken by a signal when the result arrives. This allows a single node to host many Uruks concurrently without exhausting system resources. The signaling mechanism supports both push-based (provider callbacks, streaming completions) and poll-based (periodic status checks for providers that don't support callbacks) patterns.

**Why this priority**: AI calls can take seconds to minutes. Blocking threads would severely limit concurrency — a node that could run 100 concurrent tasks would be limited to its thread count.

**Independent Test**: Can be tested by dispatching multiple concurrent tasks to a single node and verifying that all tasks make progress simultaneously, with resource usage (threads, memory) growing sub-linearly relative to task count.

**Acceptance Scenarios**:

1. **Given** a node with 10 concurrent Uruks waiting for AI provider responses, **When** one provider responds, **Then** only the corresponding Uruk is woken and resumes execution, while the others remain suspended.
2. **Given** an Uruk waiting for a long-running operation, **When** the operation exceeds the configured timeout, **Then** the Uruk is woken with a timeout signal and follows the task's timeout handling strategy.
3. **Given** a node under high concurrency load, **When** 50 tasks are executing simultaneously, **Then** the node's thread count remains bounded and memory usage grows proportionally to the number of active task contexts, not to the number of waiting Uruks.

---

### User Story 6 — Organizer observes Uruk fleet status in real time (Priority: P3)

An organizer (Architect or Merge Master) can query the current state of all Uruks across all nodes: which tasks are executing, which are waiting for results, which have failed. This status is available both on-demand (pull) and as a real-time stream (push via gRPC server-streaming from the control plane). The status includes task identity, current step, elapsed time, and last working memory entry.

**Why this priority**: Observability is essential for an organizer to make informed decisions about task reassignment, priority changes, and bottleneck identification, but the system can function without it initially.

**Independent Test**: Can be tested by dispatching several tasks across nodes and verifying that the status query returns accurate, up-to-date information for all active Uruks.

**Acceptance Scenarios**:

1. **Given** multiple Uruks executing tasks across several nodes, **When** an organizer queries fleet status, **Then** the system returns a list of all active Uruks with their current task, step, state, and elapsed time.
2. **Given** an organizer subscribed to the real-time status stream, **When** an Uruk changes state (starts, completes a step, fails, finishes), **Then** the organizer receives a status update event within 2 seconds (consistent with SC-007 query latency; streaming latency is best-effort in MVP).

---

### User Story 7 — Uruk spawns child Uruks to share work (Priority: P2)

An organizer-grade Uruk (e.g., an Architect) receives a complex task that would benefit from parallel execution. The Uruk analyzes the work, decides it needs two additional Developer Uruks to implement separate modules concurrently, and sends spawn requests to the control plane. The control plane validates the requests against the task's quota (max Uruks, token budget, compute time), approves or rejects each request, and dispatches the child Uruks. The parent Uruk coordinates the children's results, merging their outputs into its own working memory. When all children complete, the parent synthesizes the final result.

**Why this priority**: Enables intelligent parallelism — the AI itself decides when to scale out. This is what distinguishes a "virtual company" from a sequential pipeline. However, the core single-Uruk execution loop (P1) must work first.

**Independent Test**: Can be tested by dispatching a task to an organizer-grade Uruk, verifying it spawns child Uruks, the children execute independently, and the parent merges their results into a coherent output.

**Acceptance Scenarios**:

1. **Given** an organizer-grade Uruk executing a complex task, **When** it determines that parallel work would be beneficial, **Then** it sends spawn requests to the control plane specifying the requested role, sub-task definition, and context for each child Uruk.
2. **Given** a spawn request within the task's quota limits, **When** the control plane receives it, **Then** it approves the request, assigns child Uruks to available nodes, and notifies the parent Uruk of the assignments.
3. **Given** a spawn request that would exceed the task's quota, **When** the control plane receives it, **Then** it rejects the request with a reason (quota exceeded) and the parent Uruk adapts its strategy (e.g., executes sequentially instead).
4. **Given** child Uruks executing sub-tasks, **When** a child completes, **Then** its results are delivered to the parent Uruk's working memory, and the parent is woken via signal to process the child's output.
5. **Given** a child Uruk that fails, **When** the failure is detected, **Then** the parent Uruk is notified and decides whether to retry, reassign, or absorb the failed sub-task into its own work.

---

### Edge Cases

- What happens when a node loses network connectivity mid-task? The Uruk continues executing locally if possible; once connectivity is restored, it synchronizes accumulated results with the control plane. If the control plane has already reassigned the task (due to heartbeat timeout), the late-arriving results are stored but marked as superseded.
- What happens when an AI provider's response exceeds the working memory size limit? The Uruk truncates or summarizes the response before appending to working memory, following a configurable truncation strategy. The full raw response is stored separately in blob storage for audit purposes.
- What happens when two Uruks are accidentally assigned the same task (split-brain)? The control plane uses task-level fencing tokens. Only the Uruk holding the current valid token can commit results. The other Uruk's work is discarded and the duplicate is terminated.
- What happens when a task's working memory grows too large for the AI provider's context window? The Uruk applies a context windowing strategy: summarize older entries, keep recent entries in full, and always include the original task definition. The windowing strategy is configurable per capability grade.
- What happens when a node runs out of resources (memory, disk) while hosting Uruks? The node's resource monitor signals the control plane to stop assigning new tasks. Existing Uruks complete or checkpoint their current step before the node is drained.
- What happens when a parent Uruk crashes while children are still executing? The children continue executing independently. On recovery, the new parent Uruk discovers its children via the task tree and collects their results. If the parent is not recovered, the control plane escalates the orphaned children to the original dispatching organizer.
- What happens when a child Uruk attempts to spawn its own children (nested spawning)? Spawn depth is limited by a configurable maximum (default: 2 levels). Requests exceeding the depth limit are rejected. This prevents runaway recursive spawning.
- What happens when the total quota for a task tree is exhausted mid-execution? Running Uruks continue to completion but no new spawn requests are approved. The parent Uruk is notified of the quota exhaustion and must complete remaining work within existing resources.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST allow the control plane to dispatch task orders to specific nodes, which spawn Uruks to execute those tasks.
- **FR-002**: Each Uruk MUST execute tasks asynchronously, suspending when waiting for external results and resuming via signal-based wake-up.
- **FR-003**: Each task MUST maintain a working memory — a structured, append-only context log that accumulates AI responses, intermediate artifacts, and execution decisions across multiple steps.
- **FR-004**: Working memory MUST be checkpointed after every completed capability step. At most one in-progress step of work is lost on failure.
- **FR-005**: The system MUST detect Uruk failures (crash, timeout, unresponsive) and redistribute the task to a new Uruk on any available node, resuming from the last step-level checkpoint — not rewound on the same Uruk.
- **FR-006**: Task execution MUST support a pluggable capability model where different operation types (AI calls, git operations, file I/O, shell commands) are registered as capabilities and composed into workflows.
- **FR-007**: New capabilities MUST be addable without modifying the Uruk core execution engine.
- **FR-008**: Each task MUST have a well-defined lifecycle with states: `pending`, `assigned`, `running`, `waiting`, `checkpointed`, `completed`, `failed`, `cancelled`.
- **FR-009**: State transitions MUST be validated — only permitted transitions are allowed (e.g., a `completed` task cannot transition to `running`).
- **FR-010**: The Uruk MUST respect the scoped context model defined in ADR-0011: executor-grade Uruks receive only task-scoped context (assigned task + immediate dependencies), never full project context.
- **FR-011**: The Uruk MUST communicate results back to the control plane via the text channel (responses, escalations) and git channel (commits, branch operations) as defined in ADR-0012.
- **FR-012**: The system MUST support concurrent Uruk execution on a single node, with resource usage bounded by configurable limits (max concurrent Uruks via Semaphore, aggregate memory ceiling per node, disk quota per node).
- **FR-013**: Each Uruk MUST report periodic heartbeat/status signals to the control plane to enable failure detection.
- **FR-014**: The system MUST support task cancellation — an organizer can cancel an in-flight task, causing the Uruk to stop execution, persist current state, and release resources.
- **FR-015**: The system MUST use fencing tokens for task assignment to prevent split-brain scenarios where two Uruks execute the same task.
- **FR-016**: The system MUST provide a query interface for organizers to observe the status of all active Uruks across all nodes.
- **FR-017**: Working memory entries MUST include metadata: timestamp, step identifier, capability type, and payload size (in bytes, used for context windowing budget calculations).
- **FR-018**: The Uruk MUST apply context windowing strategies when working memory exceeds the AI provider's context window limits, following configurable summarization and truncation rules.
- **FR-019**: Task workflows MUST follow a hybrid model: the organizer provides a structural template defining the initial team composition and high-level steps, while the AI agent driving each Uruk dynamically decides which capabilities to invoke, in what order, and whether to request additional Uruks.
- **FR-020**: An organizer-grade Uruk MUST be able to send spawn requests to the control plane to create child Uruks for parallel sub-task execution. Executor-grade Uruks MUST NOT spawn children.
- **FR-021**: Every task (or task tree) MUST have an associated quota defining the maximum number of spawned Uruks, total compute time, and total AI token budget. The control plane MUST enforce quotas and reject spawn requests that would exceed them.
- **FR-022**: Child Uruk results MUST be delivered to the parent Uruk's working memory upon completion, triggering a signal-based wake-up of the parent.
- **FR-023**: The system MUST maintain a task tree structure linking parent and child tasks, enabling the control plane to track the full hierarchy for quota enforcement, failure propagation, and observability.
- **FR-024**: Spawn depth MUST be limited to a configurable maximum (default: 2 levels) to prevent runaway recursive spawning.
- **FR-025**: When a parent Uruk fails, its children MUST continue executing. On parent recovery, the parent MUST discover and collect children's results. If the parent is not recovered, orphaned children MUST be escalated to the original dispatching organizer.
- **FR-026**: Each Uruk MUST emit structured log entries for key lifecycle events including but not limited to: step start, step complete, step failed, spawn request, spawn approved/rejected, checkpoint persisted, task complete, task failed, task cancelled, child result received.
- **FR-027**: Each capability invocation MUST emit a distributed trace span. Trace spans MUST propagate parent/child correlation IDs across the task tree so that a parent Uruk's trace includes its children's spans.
- **FR-028**: The observability contract MUST be designed to allow future addition of numeric metrics (counters, histograms, gauges) without requiring changes to the Uruk execution engine or existing trace/log instrumentation.

### Key Entities

- **Uruk**: A worker process on a node agent responsible for executing a single task. It has a lifecycle, holds working memory, invokes capabilities, and communicates results. Named to distinguish from the AI agent concept (the "agent" is the role; the Uruk is the execution process).
- **Task**: A unit of work assigned by an organizer. It has a lifecycle (pending → assigned → running → completed/failed), a definition (what to do), scoped context (what the Uruk can see), working memory (what the Uruk has learned), a correlation ID linking to the communication channels, and a configurable error strategy (`retry`, `skip`, or `abort`) that governs how capability step failures are handled (see data-model.md for step-level timeout and retry fields).
- **Working Memory**: A structured, append-only log attached to a task. Contains typed entries for each execution step: prompts sent, AI responses, artifacts, decisions, tool calls, tool results, child results, errors, and status updates (9 entry types — see data-model.md `EntryType` enum). Persisted for crash recovery and audit. Subject to context windowing when size exceeds provider limits.
- **Capability**: A pluggable operation type that an Uruk can invoke during task execution. Examples: AI provider call, git commit, file read/write, test execution, shell command. Each capability has a defined input/output contract and error handling behavior.
- **Checkpoint**: A snapshot of task state (current step, working memory, capability state) persisted after every completed capability step. Enables crash recovery via redistribution: a new Uruk on any available node loads the checkpoint and continues forward. At most one step of work is lost on failure.
- **Fencing Token**: A monotonically increasing token associated with each task assignment. Ensures that only the Uruk holding the current valid token can commit results, preventing split-brain conflicts.
- **Task Workflow**: A hybrid execution plan. The organizer provides a structural template (e.g., "1 analyst, 1 architect, 2 developers") that defines the initial team composition and high-level steps. Within this template, the AI agent driving each Uruk decides dynamically which capabilities to invoke, in what order, and whether to request additional Uruks. The template serves as guidance and quota baseline, not a rigid script. Workflows may include conditional branches and loops as determined by the AI's reasoning.
- **Spawn Request**: A request from an Uruk to the control plane to create one or more child Uruks to share work on a task. Contains the requested role, a sub-task definition, and context to pass to the child. Subject to quota validation before approval.
- **Task Quota**: A resource budget attached to a task (or task tree). Defines the maximum number of Uruks that can be spawned, the total compute time allowed, and the token budget across all AI calls. Enforced by the control plane. Prevents a single task from exhausting cluster resources.
- **Node Resource Envelope**: The configurable resource limits for a node: maximum concurrent Uruks, memory ceiling, disk quota. The control plane uses this to make scheduling decisions.
- **Step**: Throughout this spec, "step" always refers to a single capability invocation indexed by `step_sequence` in the data model. A task's workflow may involve multiple steps, but there is no separate "workflow step" or "phase" concept — each step is one capability execution producing one checkpoint and one working memory entry.

## Assumptions

- The control plane's task dispatching and scheduling logic (which node to assign, load balancing, priority queuing) is outside the scope of this feature. This spec covers what happens **on the node** once a task arrives and the **contracts** between node and control plane.
- AI provider integration follows the adapter trait pattern established in ADR-0009. The Uruk invokes capabilities through these adapters, not directly.
- The communication channels (text and git) defined in ADR-0012 are the sole interfaces for Uruk-to-control-plane result reporting. No new channels are introduced.
- Working memory persistence is centralized: structured data (checkpoints, working memory entries, metadata) in the control plane's PostgreSQL (per ADR-0005), and large blobs (raw AI responses) in a centralized object store. No node-local persistence — any node can resume any task. Uruks are stateless between tasks.
- The Uruk runtime runs within the existing Rust node agent binary (per ADR-0001). No separate process or container is introduced.

## Security Considerations

- Working memory may contain sensitive content (API keys referenced in prompts, proprietary code, user data). Working memory MUST be encrypted at rest and access-controlled per task ownership.
- Fencing tokens MUST be cryptographically unforgeable to prevent a rogue Uruk from claiming another's task.
- Capability execution (especially shell commands and file I/O) MUST be sandboxed to the task's permitted scope. An Uruk executing a Developer task MUST NOT access files outside its assigned workspace.
- AI provider credentials MUST be injected into the Uruk at runtime and MUST NOT be persisted in working memory or task state. Credentials are held in memory only for the duration of the AI call.
- Heartbeat and status messages MUST be authenticated to prevent spoofing (a malicious process cannot impersonate a healthy Uruk).

## Failure Modes and Recovery Strategies

- **Uruk process crash**: Detected via heartbeat timeout. Task redistributed to a new Uruk on any available node, resuming from the last step-level checkpoint. Maximum redistribution count configurable.
- **AI provider timeout**: Uruk receives timeout signal. Retries with exponential backoff up to configurable limit, then fails the step and follows the task's error strategy.
- **AI provider rate limit**: Uruk receives rate-limit signal. Suspends and retries after the provider's specified cooldown period.
- **Network partition (node isolated)**: Uruk continues local execution if possible. On reconnection, synchronizes results. Control plane may have reassigned; fencing token resolves conflict.
- **Node resource exhaustion**: Node resource monitor prevents new task assignment. Existing Uruks checkpoint and drain gracefully.
- **Corrupted checkpoint**: Detected via checksum validation. Task falls back to the previous valid checkpoint or restarts from the beginning if no valid checkpoint exists.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A dispatched task is picked up by an Uruk and begins execution within 5 seconds of assignment under normal load.
- **SC-002**: A single node can execute at least 50 concurrent tasks with sub-linear resource growth (less than 2x memory for 2x tasks).
- **SC-003**: After an Uruk crash, the replacement Uruk resumes the task from a checkpoint within 10 seconds, without replaying completed steps.
- **SC-004**: A checkpoint is persisted after every completed capability step. On crash, at most 1 in-progress step of work is lost, and the task is redistributed to a new Uruk on any available node.
- **SC-005**: 99% of task state transitions are validated and recorded accurately in the audit log.
- **SC-006**: New capability types can be added and used in task workflows without modifying the Uruk execution engine code.
- **SC-007**: An organizer can retrieve the current status of all active Uruks across all nodes within 2 seconds.
- **SC-008**: Split-brain scenarios (duplicate task execution) are detected and resolved via fencing tokens with zero data corruption.
- **SC-009**: An organizer-grade Uruk can spawn child Uruks and receive their results, with the total spawned Uruks never exceeding the task's configured quota.
- **SC-010**: A task tree with parent and children is fully observable — an organizer can see the complete hierarchy, individual statuses, and aggregate quota consumption.
