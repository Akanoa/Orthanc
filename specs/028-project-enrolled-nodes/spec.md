# Feature Specification: Project Enrolled Nodes Display

**Feature Branch**: `028-project-enrolled-nodes`
**Created**: 2026-02-17
**Status**: Draft
**Input**: User description: "In the web interface start the node-agent display enrolled to project"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - View enrolled nodes for a project (Priority: P1)

As a project owner or tenant admin, I want to see a list of node agents enrolled to my project so that I can monitor fleet status and understand resource allocation.

When I navigate to a project from the tenant's project list, I see a project detail page showing all enrolled nodes with their hostname, status (Active, Draining, Decommissioned), resource reservations, and enrollment date. If no nodes are enrolled, an empty state message is shown.

**Why this priority**: This is the core feature. Without a way to see enrolled nodes, project owners have no visibility into their compute fleet from the web UI.

**Independent Test**: Navigate to a project that has enrolled nodes and verify the node list displays with correct hostnames, statuses, and resource information.

**Acceptance Scenarios**:

1. **Given** a project with 3 enrolled nodes (2 Active, 1 Draining), **When** the user navigates to the project detail page, **Then** all 3 nodes are displayed as cards showing hostname, status badge, CPU/RAM reservations, and enrollment date.
2. **Given** a project with no enrolled nodes, **When** the user navigates to the project detail page, **Then** an empty state message is displayed (e.g., "No nodes enrolled yet").
3. **Given** the user is viewing the project list, **When** they click on a project card, **Then** they are navigated to the project detail page showing the enrolled nodes.

---

### User Story 2 - Node status indicators (Priority: P2)

As a project owner, I want to see clear visual status indicators for each node so that I can quickly identify which nodes are healthy and which need attention.

Each node card displays a color-coded status badge: green for Active, amber for Draining, gray for Decommissioned. The last heartbeat timestamp is shown to indicate recency of communication.

**Why this priority**: Status visibility is essential for operational awareness, but the node list (P1) is a prerequisite.

**Independent Test**: Enroll nodes in different states and verify each displays the correct color-coded badge and last heartbeat time.

**Acceptance Scenarios**:

1. **Given** a node with status "Active" and a recent heartbeat, **When** the node list is rendered, **Then** the node card shows a green "Active" badge and the last heartbeat time.
2. **Given** a node with status "Draining", **When** the node list is rendered, **Then** the node card shows an amber "Draining" badge.
3. **Given** a node with status "Decommissioned", **When** the node list is rendered, **Then** the node card shows a gray "Decommissioned" badge and the decommissioned date.
4. **Given** a node that has never sent a heartbeat, **When** the node list is rendered, **Then** the last heartbeat field shows "Never" or a dash.

---

### User Story 3 - Navigate back from project detail (Priority: P2)

As a user viewing a project's enrolled nodes, I want to navigate back to the project list so that I can switch between projects.

A back button on the project detail page returns the user to the tenant's project list.

**Why this priority**: Navigation is essential for usability but is a straightforward addition following existing patterns.

**Independent Test**: Click back from the project detail page and verify return to the project list.

**Acceptance Scenarios**:

1. **Given** the user is on a project detail page, **When** they click the back button, **Then** they are navigated to the tenant's project list.
2. **Given** the user navigated from tenant "Acme Corp" to project "ML Pipeline", **When** they click back, **Then** they see the project list for "Acme Corp" with the correct tenant name in the heading.

---

### Edge Cases

- What happens when a node's hostname is very long (100+ characters)? It should be truncated with an ellipsis.
- What happens when the enrolled nodes list fails to load (network error, server error)? An error message is displayed with a retry option.
- What happens when the user does not have permission to view the project's nodes? A "not found" or "access denied" response is shown.
- What happens when nodes are enrolled/unenrolled while the user is viewing the page? The list reflects the state at load time; the user can refresh to see updates.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST provide a REST endpoint to list enrolled nodes for a given project, returning node ID, hostname, status, reserved resources, agent version, enrollment date, and last heartbeat time.
- **FR-002**: System MUST enforce authorization on the node listing endpoint: only authenticated users with membership in the project's tenant may access it.
- **FR-003**: The web UI MUST display a project detail page accessible by clicking on a project card in the project list.
- **FR-004**: The project detail page MUST show the project name as a heading and list all enrolled nodes as cards.
- **FR-005**: Each node card MUST display: hostname, status (with color-coded badge), reserved CPU cores, reserved RAM (MB), enrollment date, and last heartbeat time.
- **FR-006**: The project detail page MUST show an empty state when no nodes are enrolled in the project.
- **FR-007**: The project detail page MUST include a back button that navigates to the tenant's project list.
- **FR-008**: Node status badges MUST use distinct visual styles: Active (green), Draining (amber), Decommissioned (gray).
- **FR-009**: The node listing MUST be sorted by enrollment date (most recent first).

### Key Entities

- **NodeRegistration**: Represents an enrolled node agent. Key attributes: ID, hostname, status (Active/Draining/Decommissioned), reserved resources (CPU, RAM, disk I/O), agent version, OS, enrollment date, last heartbeat time, decommissioned date.
- **Project**: The parent entity to which nodes are enrolled. Identified by project ID.
- **Tenant**: The organizational unit that owns projects. Authorization is checked at the tenant membership level.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can view enrolled nodes for any project within 2 seconds of navigating to the project detail page.
- **SC-002**: All enrolled nodes for a project are displayed with correct status, hostname, and resource information matching the backend data.
- **SC-003**: Users can navigate from the project list to a project's enrolled nodes and back in under 3 clicks.
- **SC-004**: The project detail page correctly handles projects with 0, 1, or 50+ enrolled nodes without layout issues.

## Assumptions

- The existing `EnrollmentService.listEnrolledNodes` backend method and `NodeRegistrationRepository` are reused; no new database schema is needed.
- Authorization for the node listing endpoint follows the same tenant membership check pattern used by other project-scoped endpoints (ViewNodes permission).
- The web UI follows the existing vanilla JavaScript + hash routing architecture (no frontend framework).
- Node agent version and OS are displayed if available but are not required fields (they may be null for older enrollments).
