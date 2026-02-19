# Feature Specification: Prevent Duplicate Node Enrollment

**Feature Branch**: `040-prevent-duplicate-enrollment`
**Created**: 2026-02-19
**Status**: Draft
**Input**: User description: "Prevent a node to be enrolled twice on a project. The node may has been unenrolled then enrolled that's fine. We just don't want two active same node on a project"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Reject Duplicate Active Enrollment (Priority: P1)

An operator attempts to enroll a node on a project where that same node (identified by hostname) already has an ACTIVE or STALE registration. The system rejects the enrollment with a clear error message explaining that the node is already enrolled on this project, rather than silently creating a duplicate registration.

**Why this priority**: This is the core protection. Without it, a node can accumulate duplicate registrations on the same project, leading to incorrect resource accounting, confusing node listings, and potential scheduling conflicts.

**Independent Test**: Can be fully tested by enrolling a node on a project, then attempting to enroll the same hostname again with a new token for the same project. The second attempt must be rejected.

**Acceptance Scenarios**:

1. **Given** a node with hostname "worker-1" is ACTIVE on project P, **When** an enrollment request arrives for hostname "worker-1" on project P, **Then** the system rejects the enrollment with a message indicating the node is already enrolled on this project.
2. **Given** a node with hostname "worker-1" is STALE on project P, **When** an enrollment request arrives for hostname "worker-1" on project P, **Then** the system rejects the enrollment with a message indicating the node is already enrolled on this project.
3. **Given** a node with hostname "worker-1" is ACTIVE on project P, **When** an enrollment request arrives for hostname "worker-1" on a different project Q, **Then** the system accepts the enrollment (different project, no conflict).

---

### User Story 2 - Allow Re-Enrollment After Unenroll (Priority: P2)

An operator unenrolls a node from a project (status transitions to DRAINING then DECOMMISSIONED). Later, the operator re-enrolls the same node on the same project using a new enrollment token. The system accepts the enrollment because the previous registration is no longer active.

**Why this priority**: Operators need the ability to cycle nodes — remove them for maintenance and re-add them. The duplicate check must not block legitimate re-enrollment after a full unenroll cycle.

**Independent Test**: Can be tested by enrolling a node, unenrolling it (waiting for DECOMMISSIONED status), then enrolling the same hostname again on the same project. The re-enrollment must succeed.

**Acceptance Scenarios**:

1. **Given** a node with hostname "worker-1" was previously enrolled on project P and is now DECOMMISSIONED, **When** an enrollment request arrives for hostname "worker-1" on project P, **Then** the system accepts the enrollment and creates a new registration.
2. **Given** a node with hostname "worker-1" is DRAINING on project P, **When** an enrollment request arrives for hostname "worker-1" on project P, **Then** the system rejects the enrollment (DRAINING is still considered an active lifecycle state that has not completed).

---

### Edge Cases

- What happens when two enrollment requests for the same hostname and project arrive simultaneously? The system must ensure only one succeeds (first-writer-wins).
- What happens when a node is enrolled on project P with hostname "worker-1" and someone tries to enroll hostname "WORKER-1" (different casing)? Hostname comparison is case-sensitive, matching the OS-reported hostname as-is.
- What happens when a node has multiple registrations across different projects? Each project is checked independently — a node can be active on multiple distinct projects simultaneously.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST reject an enrollment request when a registration with the same hostname already exists on the target project in ACTIVE, STALE, or DRAINING status.
- **FR-002**: System MUST return a clear error message on rejection that includes the hostname and project, e.g., "Node 'worker-1' is already enrolled on project <project-id> (status: ACTIVE)".
- **FR-003**: System MUST allow enrollment when all existing registrations for the same hostname on the same project are in DECOMMISSIONED status.
- **FR-004**: System MUST NOT restrict enrollment of the same hostname on different projects (multi-project enrollment is valid).
- **FR-005**: System MUST handle concurrent duplicate enrollment attempts safely, ensuring at most one registration becomes ACTIVE per hostname per project.

### Key Entities

- **Node Registration**: Existing entity. The uniqueness constraint applies to the combination of (hostname, project_id) where status is one of ACTIVE, STALE, or DRAINING.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100% of duplicate enrollment attempts for the same hostname on the same project are rejected when an active registration exists.
- **SC-002**: Re-enrollment after unenroll succeeds on the first attempt without manual intervention.
- **SC-003**: Error messages on duplicate rejection clearly identify the hostname and current status, enabling operators to diagnose the issue without further investigation.
- **SC-004**: No regression in enrollment latency — the duplicate check adds negligible overhead to the enrollment flow.

## Assumptions

- "Same node" is identified by hostname, which is the value reported by the node agent during enrollment. Hostname is the existing identifier used across the system.
- The statuses ACTIVE, STALE, and DRAINING are considered "live" states where a node is occupying resources on the project. DECOMMISSIONED is the only terminal state that frees the slot.
- Hostname comparison is case-sensitive, consistent with how hostnames are stored and displayed throughout the system.
