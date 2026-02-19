# Feature Specification: Node Unenroll from Project

**Feature Branch**: `037-node-unenroll`
**Created**: 2026-02-19
**Status**: Draft
**Input**: User description: "A user should be able to unenroll a node from a project"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Unenroll a node from the project node list (Priority: P1)

As a project operator (OWNER or ADMIN), I want to remove a node from my project through the UI so that the node stops receiving work and releases its reserved resources.

Today, the unenroll operation exists only as a gRPC call with no REST endpoint and no UI action. A project operator who wants to remove a misbehaving or decommissioned node has no way to do so without directly calling the gRPC API. This makes routine fleet management impossible for non-technical users.

**Why this priority**: This is the core user-facing capability. Without a REST endpoint and a UI action, the unenroll feature is inaccessible to operators.

**Independent Test**: Can be tested by enrolling a node, viewing the project node list in the UI, clicking the unenroll action on the node card, confirming the action, and verifying the node transitions to DRAINING status.

**Acceptance Scenarios**:

1. **Given** a project with an ACTIVE node and the user has OWNER or ADMIN role, **When** the user clicks the unenroll action on the node card and confirms, **Then** the node's status transitions to DRAINING and the node card updates to reflect the new status.
2. **Given** a project with a STALE node and the user has OWNER or ADMIN role, **When** the user clicks the unenroll action, **Then** the unenroll succeeds (STALE nodes are eligible for unenrolling).
3. **Given** a project where the user has MEMBER role (not OWNER or ADMIN), **When** the user views the node list, **Then** the unenroll action is not displayed.
4. **Given** a node that is already DRAINING or DECOMMISSIONED, **When** the user views the node list, **Then** the unenroll action is not displayed for that node.

---

### User Story 2 - Confirmation dialog prevents accidental unenrollment (Priority: P2)

As a project operator, I want to confirm before unenrolling a node so that I do not accidentally remove a healthy node from the project.

Unenrolling is a disruptive action: the node stops heartbeating, deletes its credentials, and cannot rejoin without a new enrollment token. A single misclick should not trigger this.

**Why this priority**: Without confirmation, operators risk accidentally removing healthy nodes. This is a safety net that should ship alongside the unenroll action.

**Independent Test**: Can be tested by clicking the unenroll action and verifying a confirmation dialog appears. Dismissing the dialog should cancel the operation; confirming should proceed.

**Acceptance Scenarios**:

1. **Given** the user clicks the unenroll action on a node card, **When** the confirmation dialog appears, **Then** it displays the node hostname (or node ID if hostname is empty), the project name, and a warning that the action is irreversible.
2. **Given** the confirmation dialog is displayed, **When** the user dismisses or cancels the dialog, **Then** no unenroll request is sent and the node remains in its current status.
3. **Given** the confirmation dialog is displayed, **When** the user confirms, **Then** the unenroll request is sent and the node transitions to DRAINING.

---

### User Story 3 - Feedback on unenroll success or failure (Priority: P2)

As a project operator, I want clear feedback after triggering an unenroll so that I know whether the operation succeeded or failed.

**Why this priority**: Without feedback, the operator cannot tell if the unenroll was accepted or if something went wrong (e.g., the node was already decommissioned, the session expired, a network error occurred).

**Independent Test**: Can be tested by unenrolling a node and checking that a success message appears. Can also be tested by simulating an error (e.g., unenrolling an already-decommissioned node via direct API call first) and verifying the error message is displayed.

**Acceptance Scenarios**:

1. **Given** the unenroll request succeeds, **When** the control plane responds, **Then** the UI displays a success notification (e.g., "Node [hostname] is being drained") and the node card status updates to DRAINING.
2. **Given** the unenroll request fails (e.g., node already decommissioned, permission denied), **When** the control plane responds with an error, **Then** the UI displays the error message and the node card remains unchanged.
3. **Given** a network error occurs during the unenroll request, **When** the request times out or fails, **Then** the UI displays an error notification and the node card remains unchanged.

---

### Edge Cases

- What happens if two operators unenroll the same node simultaneously? The second request should fail gracefully with "Cannot unenroll node in status DRAINING".
- What happens if the user's session expires between clicking unenroll and confirming? The request should fail with an authentication error, and the UI should redirect to the login page.
- What happens if a node transitions from ACTIVE to STALE (via the sweep) between the user loading the node list and clicking unenroll? The unenroll should still succeed because STALE nodes are eligible.
- What happens if the node list is refreshed while the confirmation dialog is open? The dialog should remain open; the unenroll should use the node ID captured when the dialog was opened, not the refreshed list.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST expose a REST endpoint `DELETE /api/v1/projects/{projectId}/nodes/{nodeId}` that initiates the unenroll process for a node in a project. The endpoint MUST require an authenticated session with OWNER or ADMIN role on the project.
- **FR-002**: The REST endpoint MUST accept an optional `reason` field in the request body (JSON) to document why the node is being unenrolled. If omitted, the reason defaults to an empty string.
- **FR-003**: The REST endpoint MUST return a success response when the node transitions to DRAINING, and an error response with a descriptive message when the operation is rejected (node not found, wrong status, insufficient permissions).
- **FR-004**: The project node list UI MUST display an unenroll action (e.g., button or icon) on each node card whose status is ACTIVE or STALE, visible only to users with OWNER or ADMIN role.
- **FR-005**: The UI MUST display a confirmation dialog before sending the unenroll request. The dialog MUST identify the node being unenrolled (hostname or node ID) and warn that the action initiates draining.
- **FR-006**: The UI MUST display a success or error notification after the unenroll request completes, and update the node card status to reflect the change without requiring a full page reload.
- **FR-007**: The UI MUST NOT display the unenroll action for nodes in DRAINING or DECOMMISSIONED status.

### Key Entities

- **Node Registration**: Existing entity. The unenroll operation transitions its status from ACTIVE or STALE to DRAINING. No new fields are needed.
- **Audit Entry**: Existing entity. The unenroll operation already writes an audit entry with action `NodeUnenrolled` containing `project_id` and `reason`.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A project operator can unenroll a node from the UI in under 10 seconds (from clicking the action to seeing the status update).
- **SC-002**: The unenroll action is only visible to users with sufficient permissions (OWNER or ADMIN), verified by viewing the same project as a MEMBER and confirming the action is absent.
- **SC-003**: Accidental unenrollment is prevented by a confirmation step — no single click can trigger the operation.
- **SC-004**: After a successful unenroll, the node agent stops heartbeating and removes its credentials within one heartbeat interval (default: 10 seconds).

## Security Considerations

No new attack surface. The REST endpoint reuses the existing session-cookie authentication and RBAC (OWNER/ADMIN check) already used by other project management endpoints. The unenroll operation is idempotent in the sense that calling it on an already-DRAINING node returns an error rather than causing harm.

## Out of Scope

- Automatic transition from DRAINING to DECOMMISSIONED (requires a separate cleanup sweep or agent notification — deferred to a future feature).
- Bulk unenroll (selecting and unenrolling multiple nodes at once).
- Unenroll via CLI tool (the REST endpoint enables this but a dedicated CLI command is not part of this feature).
- Re-enrollment of a previously unenrolled node (requires a new enrollment token, which is an existing capability).

## Assumptions

- The existing gRPC `UnenrollNode` RPC and `EnrollmentService.unenrollNode` method are correct and do not need changes. This feature adds a REST endpoint and UI that delegate to the same service method.
- The node-agent heartbeat loop already handles the `DIRECTIVE_UNENROLL_PROJECT` directive correctly (removes credentials and stops heartbeating). No node-agent changes are needed.
- The current PoC frontend uses vanilla JavaScript with `api.js` for API calls and `views/nodes.js` for the node list. The UI changes follow this existing pattern.
- The `DELETE` HTTP method is appropriate for the unenroll action because it represents the removal of a node from the project's active fleet (even though the database record is not deleted — it transitions to DRAINING).
- RBAC checks for OWNER/ADMIN role on the project use the existing `AuthorizationService` pattern already used by other project endpoints.
