# Feature Specification: Node-to-Control-Plane Communication

**Feature Branch**: `005-node-comms`
**Created**: 2026-02-10
**Status**: Draft
**Input**: User description: "ADR on node communication with the control-plane. I'd like to define how the node communicate with the control-plane. A node can handle multiple project with multiple Uruks. We need to specify how the control-plane send the message to the node and how the node route the message to the right Uruk."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Control Plane Dispatches a Task to a Specific Uruk (Priority: P1)

A platform operator has a multi-project node running several Uruks across two projects. The control plane needs to assign a new task to the node and ensure the task reaches the correct Uruk within the correct project context. The control plane selects the target node based on enrollment, available capacity, and project affiliation, then sends the task assignment. The node receives the message, identifies which project it belongs to via the credential used, and routes it to a newly spawned or existing Uruk.

**Why this priority**: This is the foundational communication path. Without reliable message delivery from control plane to a specific Uruk, no work can be executed.

**Independent Test**: Can be fully tested by assigning a task from the control plane to a node enrolled in two projects, verifying the task is routed to an Uruk in the correct project and does not leak to the other project's Uruks.

**Acceptance Scenarios**:

1. **Given** a node enrolled in Project A and Project B with available capacity in both, **When** the control plane assigns a task scoped to Project A, **Then** the node spawns an Uruk under Project A's context and the task does not affect Project B's Uruks.
2. **Given** a node with three active Uruks across two projects, **When** the control plane sends a cancellation for a specific task, **Then** only the targeted Uruk receives the cancellation signal; other Uruks continue unaffected.
3. **Given** a node enrolled in Project A, **When** the control plane attempts to assign a task scoped to Project B (which the node is not enrolled in), **Then** the node rejects the assignment with an authentication error.

---

### User Story 2 - Uruk Reports Progress Back to Control Plane (Priority: P1)

An Uruk executing a multi-step task needs to persist checkpoints, report step completions, and eventually deliver its final result back to the control plane. Each message from the Uruk must carry enough routing context (project, task, fencing token) for the control plane to attribute it to the correct task tree and quota ledger.

**Why this priority**: Bidirectional communication is essential -- the control plane cannot manage task state, quotas, or parent-child relationships without receiving structured messages from Uruks.

**Independent Test**: Can be tested by running a single Uruk through a multi-step task and verifying that each checkpoint and the final result arrive at the control plane with correct project and task attribution.

**Acceptance Scenarios**:

1. **Given** an Uruk executing a 3-step task in Project A, **When** each step completes, **Then** the Uruk sends a checkpoint message and a step-completion message, both tagged with the correct project ID and task ID.
2. **Given** an organizer Uruk that spawned a child executor, **When** the child completes, **Then** the child's result is delivered to the parent organizer via the control plane with correct correlation.
3. **Given** an Uruk holding a stale fencing token, **When** it attempts to persist a checkpoint, **Then** the control plane rejects the write and the Uruk enters a terminal state.

---

### User Story 3 - Node Multiplexes Heartbeats Across Projects (Priority: P2)

A node enrolled in three projects maintains independent heartbeat streams for each. Each heartbeat carries project-specific resource usage and Uruk status. The control plane can send back per-project directives (e.g., drain a specific project, cancel a specific task) through the heartbeat response without affecting other projects on the same node.

**Why this priority**: Heartbeats are the liveness and directive channel. Per-project isolation ensures that draining one project does not disrupt others sharing the same node.

**Independent Test**: Can be tested by enrolling a node in three projects, verifying three independent heartbeat streams exist, and sending a drain directive on one stream while confirming the other two remain active.

**Acceptance Scenarios**:

1. **Given** a node enrolled in Projects A, B, and C, **When** the node sends heartbeats, **Then** three independent heartbeat streams exist, each authenticated with the respective project's mTLS certificate.
2. **Given** an active heartbeat stream for Project B, **When** the control plane sends DIRECTIVE_UNENROLL_PROJECT on Project B's stream, **Then** only Project B's Uruks begin graceful shutdown; Projects A and C continue normally.
3. **Given** a heartbeat stream for Project A stops (node-side network partition), **When** the heartbeat timeout elapses, **Then** only Project A's registration transitions to DRAINING and its tasks are redistributed; Projects B and C remain ACTIVE.

---

### User Story 4 - Node-Side Message Routing Under Load (Priority: P2)

A node is running at near-capacity with 8 Uruks across 3 projects. The control plane sends a burst of messages (task assignments, cancellations, child result deliveries) targeting different Uruks. The node must route each message to the correct Uruk without head-of-line blocking, message loss, or cross-project contamination.

**Why this priority**: Real-world nodes will handle concurrent messages. Correct routing under load is essential for system reliability.

**Independent Test**: Can be tested by simulating concurrent message delivery to a fully loaded node and verifying each message reaches the intended Uruk within acceptable latency.

**Acceptance Scenarios**:

1. **Given** a node running 8 Uruks across 3 projects, **When** the control plane sends 8 concurrent messages targeting different Uruks, **Then** each Uruk receives exactly its intended message within the expected latency bound.
2. **Given** a long-running Uruk consuming significant resources, **When** a new task assignment arrives for a different Uruk on the same node, **Then** the new assignment is not delayed by the long-running Uruk's activity.
3. **Given** a message targeting a Uruk that has already terminated, **When** the node receives the message, **Then** the node responds with a rejection indicating the Uruk is no longer active.

---

### User Story 5 - Organizer Spawns Child Uruks via Control Plane (Priority: P3)

An organizer Uruk determines it needs to spawn two child executor Uruks to parallelize a task. It sends spawn requests to the control plane, which validates quotas, selects nodes (potentially different from the organizer's node), assigns the child tasks, and eventually delivers the children's results back to the organizer's node and Uruk.

**Why this priority**: The spawn-and-collect flow is the most complex multi-hop communication pattern. It builds on P1 and P2 foundations.

**Independent Test**: Can be tested by running an organizer that spawns two children, verifying spawn requests, child assignments, and result deliveries all flow through the control plane with correct routing.

**Acceptance Scenarios**:

1. **Given** an organizer Uruk on Node-1, **When** it sends a spawn request for 2 child executors, **Then** the control plane validates the project quota, assigns children (possibly to Node-1 or Node-2), and the organizer eventually receives both child results.
2. **Given** a spawn request that would exceed the project's Uruk quota, **When** the control plane evaluates the request, **Then** it rejects the spawn with a quota-exceeded error and the organizer can handle the rejection gracefully.
3. **Given** a child Uruk assigned to a different node than its parent, **When** the child completes, **Then** the control plane delivers the child's result to the parent organizer's node and routes it to the correct parent Uruk.

---

### Failure Modes and Recovery

- **Node receives a message for an unknown task ID**: Node responds with a NOT_FOUND error; control plane marks the task as needing redistribution.
- **Control plane sends a message using a revoked project certificate**: Node rejects at the TLS handshake level; control plane logs the authentication failure.
- **Heartbeat stream interrupted mid-directive**: The directive is retried on the next heartbeat cycle; directives are idempotent.
- **Node crashes while routing a message to a Uruk**: Message delivery is at-most-once at the routing layer. The control plane receives a transport error (no gRPC response) and may retry the assignment. The fencing token mechanism makes retried assignments idempotent. The Uruk's in-progress step is lost; control plane detects heartbeat timeout and redistributes from the last checkpoint.
- **Fencing token mismatch on an incoming message**: Node rejects the message; the Uruk associated with the stale token enters a terminal state.
- **Message delivered to a Uruk that is currently checkpointing**: The message is queued in the Uruk's signal channel and processed after the checkpoint completes.
- **Network partition isolates one project's heartbeat but not another's**: Only the partitioned project's registration degrades; the node continues serving other projects normally.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The control plane MUST address every message to a specific node using the node's per-project mTLS credential as the transport authentication.
- **FR-002**: Every message from the control plane to a node MUST carry a project ID and a task ID, enabling the node to route the message to the correct Uruk.
- **FR-003**: The node MUST reject any inbound message whose project ID does not match an active enrollment for the credential used on the connection.
- **FR-004**: The node MUST maintain a local routing table mapping (project_id, task_id) pairs to active Uruk instances.
- **FR-005**: When a message arrives for a task ID not present in the routing table, the node MUST return an error indicating the task is unknown on this node.
- **FR-006**: Every message from a Uruk to the control plane MUST include the project ID, task ID, and current fencing token.
- **FR-007**: The control plane MUST validate the fencing token on every message received from a Uruk and reject messages with stale tokens.
- **FR-008**: The node MUST support concurrent message delivery to multiple Uruks without head-of-line blocking between Uruks.
- **FR-009**: The node MUST route incoming cancellation messages to the specific targeted Uruk without affecting other Uruks on the same node.
- **FR-010**: Per-project heartbeat streams MUST operate independently; failure or disruption of one project's heartbeat MUST NOT affect other projects' heartbeat streams on the same node.
- **FR-011**: Directives delivered via heartbeat responses (e.g., DIRECTIVE_CANCEL_TASK, DIRECTIVE_UNENROLL_PROJECT) MUST be idempotent -- redelivery of the same directive MUST produce no additional effect.
- **FR-012**: When the control plane delivers a child Uruk's result to a parent organizer, the delivery message MUST include sufficient routing context (parent task ID, child task ID, correlation ID) for the node to route it to the correct parent Uruk.
- **FR-013**: The node MUST enforce project isolation at the message routing layer -- a message authenticated under Project A's credential MUST NOT be routable to a Uruk belonging to Project B.
- **FR-014**: The control plane MUST be able to send messages to any enrolled node without requiring knowledge of the node's internal Uruk topology; the node is responsible for internal routing.
- **FR-015**: The node MUST support graceful draining per project: upon receiving a drain directive, the node stops accepting new tasks for that project while allowing in-flight Uruks to continue executing to natural completion (completed, failed, or cancelled). The node does not force checkpoint or early termination during draining; faster eviction requires separate DIRECTIVE_CANCEL_TASK directives per Uruk.
- **FR-016**: All messages exchanged between node and control plane MUST be attributable to a specific project for audit and quota accounting purposes.
- **FR-017**: The node MUST deliver external signals (cancellation, child results, provider responses) to a Uruk's signal channel without interrupting the Uruk's current step execution.
- **FR-018**: When a Uruk terminates (normally or abnormally), the node MUST remove it from the routing table and reject any subsequent messages for that task ID.

### Key Entities

*(see data-model.md for full schema, field types, and constraints)*

- **Node Routing Table**: A per-node in-memory structure mapping (project_id, task_id) to active signal channel handles. Used to dispatch inbound messages to the correct Uruk. Entries are added on task assignment and removed on Uruk termination.
- **Message Envelope**: Conceptual model (not a wire type) for the routing fields the node extracts from every inbound message: project_id (from mTLS cert), task_id (from proto field), fencing_token (from proto field), message_type (from gRPC method). Used for authentication validation, routing lookup, and fencing token verification.
- **Signal Channel**: A per-Uruk asynchronous queue that receives external signals (cancellations, child results, provider responses) without blocking the Uruk's current step execution. The routing table maps to signal channel handles for dispatch.
- **Heartbeat Stream**: A per-project bidirectional streaming connection between a node and the control plane. Carries resource usage reports (node-to-control-plane) and directives (control-plane-to-node). Authenticated with the project's mTLS certificate.
- **Directive**: A command carried in a heartbeat response from the control plane to the node. Types include task cancellation, project drain, and project unenrollment. Directives are idempotent and tracked via directive_id for deduplication.

## Assumptions

- Nodes are already enrolled and hold valid per-project mTLS certificates (as defined in ADR-0017 / feature 004).
- The Uruk execution model (async task with multiplexed signal handling, semaphore-bounded concurrency) is as defined in ADR-0013.
- The task state machine (8 states, fencing tokens, checkpoint-based recovery) is as defined in ADR-0014.
- The organizer/executor tier model and spawn flow are as defined in ADR-0010 and ADR-0013.
- The control plane selects which node to assign a task to; this spec covers what happens after that scheduling decision is made.
- The heartbeat interval and timeout values are configurable and will be defined during implementation.
- Message delivery between control plane and node is at-most-once at the routing layer. If the node crashes after receiving a gRPC request but before returning a response, the control plane observes a transport error and may retry the assignment. The fencing token mechanism prevents duplicate assignment: a retried AssignTask with the same fencing token is idempotent at the routing table level.

## Measurement Definitions

For the purpose of Success Criteria:

- **"Normal load"** (SC-001): Node running at 50% of max_uruks capacity with network RTT < 100ms between control plane and node.
- **Routing latency** (SC-002): Measured from gRPC request deserialization complete on the node to signal channel `send()` return. Excludes network transit time.
- **Child result delivery** (SC-007): Measured from child's task status persisted as COMPLETED in the control plane database to parent Uruk's signal channel receiving the ChildCompleted signal.

## Security Considerations

- **Project isolation**: The mTLS credential binding ensures that a compromised credential for Project A cannot be used to send messages to Uruks in Project B. The node enforces this at the routing layer (FR-003, FR-013).
- **Fencing token validation**: Prevents split-brain scenarios where a stale assignment could inject messages into a reassigned task (FR-006, FR-007).
- **No credential in message payload**: Authentication is handled at the transport layer (mTLS); message payloads do not carry secrets.
- **Audit attribution**: Every message is attributable to a project (FR-016), supporting the audit trail requirements from ADR-0017.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A task assignment from the control plane reaches the correct Uruk on a multi-project node within 1 second under normal load.
- **SC-002**: A node running at maximum Uruk capacity (as defined by its semaphore) routes concurrent messages to different Uruks without any message being delayed by more than 500ms due to head-of-line blocking.
- **SC-003**: Per-project heartbeat isolation is maintained: disruption of one project's heartbeat stream has zero observable effect on other projects' heartbeat streams on the same node.
- **SC-004**: 100% of messages with mismatched project credentials are rejected before reaching the routing layer.
- **SC-005**: 100% of messages with stale fencing tokens are rejected at the validation layer.
- **SC-006**: A Uruk's checkpoint and step-completion messages reach the control plane with correct project and task attribution in 100% of cases.
- **SC-007**: An organizer Uruk receives child results within 2 seconds of child completion, regardless of whether the child ran on the same node or a different node.
- **SC-008**: A per-project drain directive results in no new task assignments for that project within 1 heartbeat cycle, while in-flight Uruks continue to completion.
