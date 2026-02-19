# Feature Specification: Node Heartbeat Expiry

**Feature Branch**: `036-node-heartbeat-expiry`
**Created**: 2026-02-18
**Status**: Draft
**Input**: User description: "Nodes in project are always active even if heartbeat is way past due"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Stale nodes automatically reflect their true health (Priority: P1)

As a project operator, I want nodes that have stopped sending heartbeats to automatically transition away from the "ACTIVE" status so that the node list accurately reflects which nodes are actually alive and communicating.

Today, a node enrolled months ago with its last heartbeat 8 hours overdue still displays as "ACTIVE" with a green badge. The system never re-evaluates a node's health based on heartbeat freshness. This makes the node list unreliable for operational decisions.

**Why this priority**: Without this, the entire node list is misleading. Operators cannot distinguish between healthy nodes and dead ones, making this the core of the specification.

**Independent Test**: Can be fully tested by enrolling a node, letting it send heartbeats, then stopping it and waiting for the expiry threshold to pass. The node's status should change from ACTIVE to STALE without any manual intervention.

**Acceptance Scenarios**:

1. **Given** a node with status ACTIVE and last heartbeat older than the staleness threshold, **When** the system evaluates node health, **Then** the node's status transitions to STALE.
2. **Given** a node with status ACTIVE and last heartbeat within the staleness threshold, **When** the system evaluates node health, **Then** the node remains ACTIVE.
3. **Given** a node with status DRAINING or DECOMMISSIONED, **When** the staleness threshold passes, **Then** the node's status does NOT change (staleness logic only applies to ACTIVE nodes).
4. **Given** a node that has never sent a heartbeat (NULL last heartbeat), **When** the system evaluates node health, **Then** the node is treated as stale if it was enrolled longer ago than the staleness threshold.

---

### User Story 2 - Node list visually distinguishes stale nodes (Priority: P2)

As a project operator viewing the node list, I want stale nodes to be visually distinct from active nodes so that I can immediately identify which nodes need attention.

**Why this priority**: The status transition (P1) is useless if the UI does not communicate it clearly. This story ensures operators can act on the information.

**Independent Test**: Can be tested by querying the node list API when at least one node is STALE and verifying the response includes `"status": "STALE"` distinct from other statuses.

**Acceptance Scenarios**:

1. **Given** a node with status STALE, **When** the operator queries the project node list via REST or gRPC, **Then** the response includes the node with status `"STALE"` / `REGISTRATION_STATUS_STALE`, distinguishable from ACTIVE, DRAINING, and DECOMMISSIONED.
2. **Given** a mix of ACTIVE, STALE, DRAINING, and DECOMMISSIONED nodes, **When** the operator queries the node list, **Then** each node's status field reflects its actual status (dedicated frontend visual styling deferred to frontend feature).

---

### User Story 3 - Stale node recovers automatically on heartbeat resumption (Priority: P2)

As a project operator, I want a node that resumes sending heartbeats after being marked stale to automatically return to ACTIVE status, so that I do not need to manually intervene when transient network issues resolve.

**Why this priority**: Automatic recovery reduces operational burden and prevents stale nodes from requiring manual status resets after temporary outages.

**Independent Test**: Can be tested by stopping a node's heartbeats until it becomes STALE, then restarting the node and verifying it returns to ACTIVE after the next successful heartbeat.

**Acceptance Scenarios**:

1. **Given** a node with status STALE, **When** the node sends a successful heartbeat, **Then** the node's status transitions to ACTIVE immediately (not deferred to the next sweep).
2. **Given** a node with status STALE, **When** the node sends a heartbeat and the control plane acknowledges it, **Then** the heartbeat response returns `acknowledged = true` with no directives (the node resumes normal operation without needing to know it was stale).

---

### Edge Cases

- What happens when the control plane restarts? The staleness evaluation must resume based on persisted timestamps, not in-memory state.
- What happens when many nodes go stale simultaneously (e.g., network partition)? The sweep must handle bulk transitions without degrading other operations.
- What if the staleness threshold is changed while nodes are running? Nodes should be re-evaluated against the new threshold on the next sweep cycle.
- What happens to a node that was ACTIVE, went STALE, and then an operator explicitly set it to DRAINING? The DRAINING status takes precedence and must not be overwritten by staleness or recovery logic.
- What happens when a STALE node is explicitly decommissioned by an operator? The decommission must succeed normally; the STALE status does not block administrative actions.

## Clarifications

### Session 2026-02-18

- Q: Where should the staleness sweep run in a multi-node control plane cluster? → A: Cluster Singleton — exactly one control plane node runs the sweep at any time (Pekko Cluster Singleton).
- Q: Should the staleness sweep operate globally or per-project? → A: Global sweep — single query updates all stale ACTIVE nodes across all projects in one pass.
- Q: Should the system emit observability signals when nodes transition to/from STALE? → A: Structured log lines on each transition (ACTIVE→STALE, STALE→ACTIVE) with node ID, project ID, and duration.
- Q: What should be explicitly out of scope for this feature? → A: Auto-decommission of long-stale nodes, alerting/notifications, and multi-tier staleness (e.g., STALE→DEAD). Deferred to future features.
- Q: Should User Story 2 (UI visual distinction) be implemented now or deferred? → A: Backend-only — REST and gRPC APIs must return STALE status so existing UI reflects it. Dedicated frontend styling deferred to frontend feature, but the status value must appear in current API responses.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST periodically evaluate heartbeat freshness for all nodes with ACTIVE status across all projects in a single global sweep and transition them to STALE when their last heartbeat exceeds the staleness threshold.
- **FR-002**: System MUST define a configurable staleness threshold that determines how long after the last heartbeat a node is considered stale. The default threshold MUST be 5 minutes (tolerating approximately 30 missed heartbeats at the 10-second heartbeat interval).
- **FR-003**: System MUST automatically transition a STALE node back to ACTIVE when it receives a valid heartbeat from that node, immediately during heartbeat processing.
- **FR-004**: Staleness evaluation MUST only apply to nodes with ACTIVE status. Nodes with DRAINING, DECOMMISSIONED, or STALE status MUST NOT be re-evaluated by the sweep.
- **FR-005**: System MUST treat nodes that have never sent a heartbeat (NULL last heartbeat) as stale if they were enrolled longer ago than the staleness threshold.
- **FR-006**: System MUST persist the STALE status in the database so that it survives control plane restarts.
- **FR-007**: The REST API (`GET /api/v1/projects/{id}/nodes`) and gRPC `ListEnrolledNodes` response MUST return `"STALE"` / `REGISTRATION_STATUS_STALE` for stale nodes. Dedicated frontend visual styling is deferred to the frontend feature but the status value MUST be present in API responses so any existing UI reflects it.
- **FR-008**: The staleness sweep MUST run at a configurable interval. The default sweep interval MUST be 1 minute. The sweep MUST run as a Pekko Cluster Singleton to ensure exactly one control plane node executes it at any time.
- **FR-009**: Heartbeat processing for a STALE node MUST still update the last heartbeat timestamp AND transition the status to ACTIVE in a single operation.
- **FR-010**: System MUST emit structured log lines for every staleness transition (ACTIVE→STALE and STALE→ACTIVE) including node ID, project ID, and time since last heartbeat.

### Key Entities

- **Node Registration**: Extended with a new status value (STALE) representing a node that was previously active but has stopped communicating. The existing `last_heartbeat_at` timestamp drives the transition logic.
- **Staleness Configuration**: Defines the threshold duration (default 5 minutes) after which an ACTIVE node without heartbeats is considered stale, and the sweep interval (default 1 minute) for periodic evaluation.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A node that stops sending heartbeats is marked as stale within one sweep cycle after the staleness threshold is exceeded (default: within 6 minutes of the node going silent).
- **SC-002**: A stale node that resumes heartbeats returns to active status within the heartbeat round-trip time (under 2 seconds).
- **SC-003**: The node list API response includes a distinct `STALE` status value, allowing any consumer (UI or CLI) to distinguish healthy nodes from stale nodes without inspecting heartbeat timestamps.
- **SC-004**: The staleness sweep handles at least 10,000 nodes per project without adding noticeable delay to other system operations.

## Security Considerations

No new attack surface. The staleness sweep is an internal-only background task with no external trigger. The heartbeat path already uses mTLS for node authentication. Structured log lines (FR-010) emit only node IDs, project IDs, and timestamps — no secrets or credentials.

## Out of Scope

- Automatic decommissioning of nodes that remain STALE beyond a second threshold.
- Alerting or notifications (email, webhook, Slack) when nodes go stale.
- Multi-tier staleness escalation (e.g., STALE → DEAD → auto-decommission).
- Prometheus/OpenTelemetry metrics export (structured logs only for now).

## Assumptions

- The existing heartbeat interval is 10 seconds. A 5-minute staleness threshold (30 missed heartbeats) is a reasonable default that tolerates transient network issues without leaving dead nodes as ACTIVE for too long.
- A 1-minute sweep interval provides timely detection without excessive load.
- The STALE status is a new value in the existing status enum, alongside ACTIVE, DRAINING, and DECOMMISSIONED.
- Staleness configuration uses the same configuration mechanism already in use by the control plane.
- The frontend stack is undecided (RFC-0008 not ratified). This feature ensures the STALE status is surfaced in API responses; dedicated visual styling will be added when the frontend is built.
- Administrative actions (unenroll, decommission) work the same way on STALE nodes as on ACTIVE nodes.
