# Feature Specification: Draining-to-Decommissioned Transition

**Feature Branch**: `038-draining-decommission`
**Created**: 2026-02-19
**Status**: Draft
**Input**: User description: "Once a node has been unenrolled and the node-agent is fully drained from tasks running for project, the DRAINING state should transit to DECOMMISSIONED and doesn't show up in the UI"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Node agent confirms drain completion (Priority: P1)

When a node agent has been unenrolled and enters the DRAINING state, it continues running any in-progress tasks for the project. Once all tasks complete (or the node has no tasks), the node agent reports drain completion to the control plane via its heartbeat. The control plane transitions the node registration from DRAINING to DECOMMISSIONED.

**Why this priority**: This is the core state transition that the entire feature depends on. Without it, nodes remain stuck in DRAINING forever.

**Independent Test**: Can be tested by unenrolling a node, having the agent report drain-complete on the next heartbeat, and verifying the node transitions to DECOMMISSIONED.

**Acceptance Scenarios**:

1. **Given** a node in DRAINING state with no running tasks, **When** the node agent sends its next heartbeat with a drain-complete signal, **Then** the control plane transitions the node to DECOMMISSIONED and records a decommissioned timestamp.
2. **Given** a node in DRAINING state with running tasks, **When** the node agent sends a heartbeat without a drain-complete signal, **Then** the node remains in DRAINING state.
3. **Given** a node in DECOMMISSIONED state, **When** the node agent sends any further heartbeats, **Then** the control plane responds with a directive instructing the agent to remove its credentials and stop heartbeating.

---

### User Story 2 - Decommissioned nodes are hidden from the UI (Priority: P2)

When a platform user views the enrolled nodes for a project, nodes in the DECOMMISSIONED state are no longer displayed in the default node list. This keeps the UI focused on active, operational nodes.

**Why this priority**: The UI cleanliness is important for usability but secondary to the actual state transition logic.

**Independent Test**: Can be tested by navigating to a project's node list after a node has been decommissioned and verifying it does not appear.

**Acceptance Scenarios**:

1. **Given** a project with one ACTIVE node and one DECOMMISSIONED node, **When** a user views the project's node list, **Then** only the ACTIVE node is displayed.
2. **Given** a project where all nodes are DECOMMISSIONED, **When** a user views the project's node list, **Then** the empty state message is shown ("No nodes enrolled yet").

---

### User Story 3 - Node agent cleans up credentials after decommission (Priority: P3)

After the control plane confirms DECOMMISSIONED status, the node agent removes its stored credentials for that project and stops sending heartbeats for it. This ensures the agent does not retain stale credentials on disk.

**Why this priority**: Credential cleanup is a security hygiene concern that follows after the transition is confirmed.

**Independent Test**: Can be tested by verifying the agent deletes the project credential directory after receiving a decommission confirmation directive.

**Acceptance Scenarios**:

1. **Given** a node agent that received a decommission confirmation directive, **When** the agent processes the directive, **Then** it deletes the credential directory for that project.
2. **Given** a node agent enrolled in two projects where one is decommissioned, **When** the agent processes the decommission directive for project A, **Then** only project A's credentials are removed; project B's credentials remain intact.

---

### Edge Cases

- What happens if the node agent goes offline permanently during DRAINING (never sends a drain-complete heartbeat)? The node remains in DRAINING state indefinitely (the staleness sweep only targets ACTIVE nodes). Decommissioning requires an explicit drain-complete signal; a permanently offline draining node stays DRAINING until an operator intervenes manually.
- What happens if the control plane restarts while a node is DRAINING? The DRAINING state is persisted in the database; on restart, the control plane continues to accept drain-complete heartbeats and will transition the node normally.
- What happens if the node agent crashes mid-task during DRAINING? When the agent restarts, it re-evaluates whether it has remaining tasks and sends the appropriate heartbeat signal (drain-in-progress or drain-complete).
- What happens if a DECOMMISSIONED node's credentials are manually re-used to heartbeat? The control plane responds with a "remove credentials" directive, rejecting the heartbeat.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST transition a node registration from DRAINING to DECOMMISSIONED when the node agent reports drain completion via heartbeat.
- **FR-002**: System MUST record a `decommissioned_at` timestamp when a node transitions to DECOMMISSIONED.
- **FR-003**: System MUST respond to heartbeats from DECOMMISSIONED nodes with a directive instructing the agent to remove credentials and stop heartbeating.
- **FR-004**: The node list in the UI MUST exclude nodes in DECOMMISSIONED state by default.
- **FR-005**: The node agent MUST send a drain-complete signal in its heartbeat once all tasks for the project have finished or when it has no tasks running.
- **FR-006**: The node agent MUST delete the credential directory for a project upon receiving a decommission confirmation directive.
- **FR-007**: The node agent MUST stop heartbeating for a project after processing the decommission confirmation.
- **FR-008**: System MUST generate an audit entry when a node transitions to DECOMMISSIONED.

### Key Entities

- **Node Registration**: Existing entity representing an enrolled node agent. The `status` field transitions through ACTIVE → DRAINING → DECOMMISSIONED. The `decommissioned_at` timestamp records when decommission occurred.
- **Heartbeat Signal**: Extended to include a drain-complete flag indicating the agent has finished all work for the project.
- **Directive**: Extended to include a decommission-confirmed directive type sent to DECOMMISSIONED node agents.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A node that has been unenrolled and has no running tasks transitions to DECOMMISSIONED within one heartbeat cycle (default 30 seconds) of reporting drain completion.
- **SC-002**: 100% of DECOMMISSIONED nodes are hidden from the default project node list in the UI.
- **SC-003**: Node agent credentials for decommissioned projects are removed from disk within one heartbeat cycle of receiving the decommission confirmation directive.
- **SC-004**: Every DRAINING-to-DECOMMISSIONED transition produces an audit entry visible to tenant owners.

## Assumptions

- The heartbeat protocol already exists and supports directives (DIRECTIVE_UNENROLL_PROJECT was added in feature 037).
- The staleness sweep (feature 036) handles marking unresponsive ACTIVE nodes as STALE. DRAINING nodes that stop heartbeating remain in DRAINING state (the sweep only targets ACTIVE nodes).
- The `decommissioned_at` column already exists in the `node_registrations` table (it was included in the original schema).
- Tasks are tracked at the node-agent level; the agent knows when it has finished all work for a given project.
- The current UI already displays a `decommissionedAt` field if present; this feature changes the default filter to hide such nodes.

## Security Considerations

No new attack surface. Heartbeats remain mTLS-authenticated. Credential cleanup (FR-006) is a security improvement — it ensures stale credentials are removed from disk after decommission.

## Dependencies

- Feature 036 (node heartbeat expiry / staleness sweep) - for handling draining nodes that go offline.
- Feature 037 (node unenroll) - for the DRAINING state transition that precedes this feature.
- Heartbeat protocol (protobuf) - needs extension for drain-complete signaling and decommission-confirmed directive.
