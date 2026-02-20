# Feature Specification: Project CRUD Operations

**Feature Branch**: `041-project-crud`
**Created**: 2026-02-20
**Status**: Draft
**Input**: User description: "We need to implement CRUD operations on projects. Editing its name and deleting it. Deleting it drains all nodes bound to it."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Rename a Project (Priority: P1)

As a project owner or tenant administrator, I want to rename a project so that its name reflects its current purpose as the team's focus evolves.

**Why this priority**: Renaming is the most common project management operation and has no destructive side effects. It delivers immediate value with minimal risk.

**Independent Test**: Can be fully tested by creating a project, renaming it, and verifying the new name appears in project listings.

**Acceptance Scenarios**:

1. **Given** a project exists with name "Alpha", **When** the owner submits a rename to "Beta", **Then** the project name is updated to "Beta" and the last-modified timestamp is refreshed.
2. **Given** a project exists within a tenant, **When** the owner submits a rename to a name already used by another active project in the same tenant, **Then** the system rejects the rename with a clear duplicate-name error.
3. **Given** a project exists, **When** a tenant member who is neither the owner nor an Admin/Owner role attempts to rename it, **Then** the system denies the request with a permission error.
4. **Given** a project exists, **When** the owner submits an empty or whitespace-only name, **Then** the system rejects the rename with a validation error.

---

### User Story 2 - Delete a Project with Graceful Node Draining (Priority: P1)

As a project owner or tenant administrator, I want to delete a project so that its resources are reclaimed. Before the project is marked as deleted, all nodes enrolled in the project must be drained gracefully so that in-flight work can complete rather than being abruptly terminated. The project is soft-deleted (retained in the database) so it can be restored if the deletion was accidental.

**Why this priority**: Project deletion is the other core operation requested. Graceful draining is critical to avoid data loss or interrupted agent tasks, making it essential rather than optional.

**Independent Test**: Can be fully tested by creating a project, enrolling nodes, requesting project deletion, observing that nodes transition to DRAINING status, and verifying that the project reaches DELETED status after all nodes are decommissioned.

**Acceptance Scenarios**:

1. **Given** a project with 3 active nodes, **When** the owner requests deletion, **Then** all project-scoped nodes transition to DRAINING status and the project enters a "pending deletion" state.
2. **Given** a project in "pending deletion" state whose nodes have all reached DECOMMISSIONED status, **When** the system checks the project's readiness, **Then** the project transitions to DELETED status (soft-delete — the row is retained).
3. **Given** a project with no enrolled nodes, **When** the owner requests deletion, **Then** the project transitions directly to DELETED status.
4. **Given** a project in "pending deletion" state, **When** the owner views the project, **Then** the project displays its pending-deletion status and the count of nodes still draining.
5. **Given** a project in "pending deletion" state, **When** a user attempts to enroll new nodes or create new enrollment tokens for it, **Then** the system rejects the request.
6. **Given** a project with both project-scoped and tenant-scoped nodes, **When** the owner deletes the project, **Then** only project-scoped nodes are drained; tenant-scoped nodes are unaffected.
7. **Given** a project in "pending deletion" state, **When** a tenant administrator decides to cancel the deletion, **Then** the project returns to active status and draining nodes are restored to ACTIVE.

---

### User Story 3 - Restore a Deleted Project (Priority: P1)

As a project owner or tenant administrator, I want to restore a project that was deleted by mistake so that no work is permanently lost due to an accidental click.

**Why this priority**: Soft-delete is only valuable if restoration is possible. This is a safety-critical feature that justifies the soft-delete approach.

**Independent Test**: Can be fully tested by deleting a project, restoring it, and verifying it reappears in project listings as active.

**Acceptance Scenarios**:

1. **Given** a project in DELETED state, **When** the owner or Admin/Owner requests restoration, **Then** the project returns to ACTIVE status and becomes visible in project listings.
2. **Given** a project in DELETED state whose name now conflicts with another active project in the same tenant, **When** the owner requests restoration, **Then** the system rejects the restoration with a name-conflict error (the user must rename the conflicting project first or provide a new name).
3. **Given** a project in DELETED state, **When** a tenant member without Admin/Owner role or ownership attempts to restore it, **Then** the system denies the request with a permission error.

---

### User Story 4 - List and View Projects with Status (Priority: P2)

As a tenant member, I want to view the list of projects in my tenant and see details of a specific project — including whether it is being deleted — so that I can understand which projects are available.

**Why this priority**: Listing and viewing already exist in the system and only need minor enhancements to surface the new statuses. Lower priority because they are incremental improvements rather than new capabilities.

**Independent Test**: Can be fully tested by creating projects (some active, some pending deletion, some deleted) and verifying the list and detail views return correct data including project status.

**Acceptance Scenarios**:

1. **Given** a tenant with projects in various states (active, pending deletion, deleted), **When** a member requests the project list without filters, **Then** only ACTIVE and PENDING_DELETION projects are returned (DELETED projects are hidden by default).
2. **Given** a tenant with deleted projects, **When** a member requests the project list with a "include deleted" filter, **Then** all projects including DELETED ones are returned.
3. **Given** a project in pending-deletion state, **When** a member views its details, **Then** the response includes the deletion status and the number of nodes still draining.
4. **Given** a project in DELETED state, **When** a member views its details by ID, **Then** the response includes the DELETED status and the deletion timestamp.

---

### Edge Cases

- What happens when a project deletion is requested but a node is stuck in DRAINING for an extended period? The existing staleness sweep eventually transitions it to DECOMMISSIONED, and the user should be informed of the expected timeline.
- What happens if the project owner's account is deleted or removed from the tenant while a project is pending deletion? The deletion process continues independently of the owner's account status.
- What happens if the system restarts while a project is in pending-deletion state? The process resumes automatically — the pending-deletion state is persisted, not held only in memory.
- What happens if a user tries to rename a project that is in pending-deletion or deleted state? The system rejects the rename.
- What happens if two users simultaneously request deletion of the same project? The deletion request is idempotent — the second request is a no-op if the project is already pending deletion.
- What happens if a cancellation arrives while the finalization sweep is actively transitioning the project to DELETED? Cancellation is rejected once finalization has begun; the soft-delete completes.
- What happens if a user creates a new project with the same name as a deleted project? This is allowed — the name uniqueness constraint only applies to non-deleted projects.
- What happens if a user tries to restore a deleted project but the name is now taken by another active project? The restoration is rejected with a name-conflict error.
- What happens if some project-scoped nodes are already DRAINING (from the staleness sweep) when deletion is requested? They remain DRAINING — the deletion only transitions ACTIVE and STALE nodes. The already-draining nodes are counted toward the draining total and the project still enters PENDING_DELETION.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST allow the project owner or a user with Admin/Owner role to rename a project within the same tenant.
- **FR-002**: System MUST reject project renames that would create a duplicate name among non-deleted projects within the same tenant.
- **FR-003**: System MUST validate that the new project name is non-empty, non-whitespace, and at most 255 characters.
- **FR-004**: System MUST allow the project owner or a user with Admin/Owner role to request project deletion. Repeated deletion requests on an already pending-deletion project are idempotent (no-op).
- **FR-005**: When a project deletion is requested and project-scoped nodes exist, the system MUST transition all project-scoped nodes in ACTIVE or STALE status to DRAINING before marking the project as pending deletion. Nodes already in DRAINING or DECOMMISSIONED status are not affected.
- **FR-006**: System MUST persist a "pending deletion" status on the project so the draining process survives system restarts.
- **FR-007**: System MUST automatically finalize project deletion (transition to DELETED status via soft-delete) once all project-scoped nodes have reached DECOMMISSIONED status. The finalization check runs as part of the existing periodic staleness sweep. The project row is retained in the database.
- **FR-008**: System MUST prevent new node enrollments and new enrollment token creation for projects in pending-deletion or deleted status. All existing unused enrollment tokens for the project MUST be deactivated (marked unusable) when the project enters pending deletion, and reactivated if the deletion is cancelled.
- **FR-009**: System MUST allow cancellation of a pending project deletion by the owner or Admin/Owner, restoring the project to active status. Cancellation is rejected if the project has already been finalized (status is no longer PENDING_DELETION).
- **FR-010**: When listing projects, the system MUST hide DELETED projects by default but allow them to be included via an optional filter. For pending-deletion projects, the response MUST include the count of nodes still draining.
- **FR-011**: Tenant-scoped nodes assigned to a project being deleted MUST NOT be affected by the deletion process.
- **FR-012**: System MUST reject rename attempts on projects that are in pending-deletion or deleted status.
- **FR-013**: System MUST allow the project owner or Admin/Owner to restore a DELETED project to ACTIVE status, provided no name conflict exists with another non-deleted project in the same tenant. Restoring a project does NOT reactivate SUSPENDED enrollment tokens — users must manage tokens separately.
- **FR-014**: Project name uniqueness MUST only apply to non-deleted projects (ACTIVE and PENDING_DELETION). A new project can reuse the name of a DELETED project.

### Key Entities

- **Project**: Represents a workspace within a tenant. Key attributes: unique identifier, name (unique per tenant among non-deleted projects), owner, tenant association, status (active, pending deletion, deleted), deletion metadata (who requested, when), creation and update timestamps.
- **Node Registration**: Represents an enrolled node. Relevant attributes: project association, enrollment scope (project or tenant), status (active, draining, decommissioned, stale).
- **Enrollment Token**: Represents a token for enrolling new nodes. Relevant attributes: project association, active/deactivated status. Existing tokens are deactivated when the project enters pending deletion and reactivated if deletion is cancelled.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Project owners can rename a project in a single action and see the updated name reflected immediately in all views.
- **SC-002**: Project deletion with active nodes completes the full drain-then-soft-delete lifecycle without manual intervention.
- **SC-003**: No in-flight agent work is lost due to project deletion — all nodes receive a draining signal and have time to complete their current tasks before being decommissioned.
- **SC-004**: Projects in pending-deletion and deleted states are clearly distinguishable from active projects in all user-facing views.
- **SC-005**: Users cannot accidentally enroll new nodes into a project that is being deleted or is already deleted.
- **SC-006**: A pending deletion can be cancelled, fully restoring the project to active status with no data loss.
- **SC-007**: A deleted project can be restored to active status, recovering all project metadata.

## Clarifications

### Session 2026-02-20

- Q: What happens to existing unused enrollment tokens when a project enters pending deletion? → A: Existing tokens are deactivated (marked unusable) when the project enters pending deletion, and reactivated if deletion is cancelled.
- Q: What triggers the automatic finalization of pending-deletion projects? → A: Piggyback on the existing staleness sweep — the same periodic actor that transitions DRAINING → DECOMMISSIONED also checks if pending-deletion projects are ready for removal.
- Q: How are concurrent deletion requests and cancellation-during-finalization handled? → A: Deletion requests are idempotent (second request is a no-op). Cancellation is rejected once finalization has begun.
- Q: Hard delete or soft delete? → A: Soft delete. The project row is retained with DELETED status so it can be restored if the deletion was accidental. Name uniqueness only applies to non-deleted projects.

## Security Considerations

This feature introduces no new attack surface. All new and modified endpoints are authenticated via session cookie (passkey-based identity). Authorization reuses the existing permission model: only the project owner or a user with Admin/Owner role (ManageAnyProject permission) can rename, delete, cancel deletion, or restore a project. No new unauthenticated surfaces are added. No secrets are introduced or exposed. The soft-delete approach retains project rows — no sensitive data is added to the new columns (status, timestamps, and a reference to the requesting account's UUID).

## Failure Modes and Recovery

- **Database failure during status transition**: All status transitions use atomic SQL (`UPDATE ... RETURNING`). A DB failure mid-transaction results in a rollback — no partial state. The caller receives an error and can retry.
- **System restart during pending deletion**: The `PENDING_DELETION` status is persisted in the database. On restart, the staleness sweep actor resumes its periodic tick and picks up pending-deletion projects for finalization. No in-memory state is required.
- **Sweep crash mid-batch**: The finalization sweep soft-deletes all eligible projects in a single SQL statement. If the sweep crashes before committing, no projects are transitioned. The next tick retries. If it crashes after committing, the transition is complete. No inconsistent intermediate state is possible.
- **Concurrent cancel vs. sweep race**: Both cancellation and finalization use atomic SQL with `WHERE status = 'PENDING_DELETION'`. Only one can succeed — the other gets zero rows affected and reports accordingly. No TOCTOU race exists.

## Assumptions

- The existing staleness sweep mechanism (which transitions DRAINING nodes to DECOMMISSIONED after a configurable threshold) will serve as the timeout mechanism for stuck draining nodes. No separate timeout is needed for pending-deletion projects.
- The existing permission model (owner or Admin/Owner role via ManageAnyProject) is sufficient for all CRUD operations including restore. No new permission types are needed.
- Project creation already exists and does not need changes.
- Soft deletion retains the project row indefinitely. No automatic purge of old DELETED projects is included in this feature (can be a follow-up if needed).
- Node registrations associated with a soft-deleted project remain in the database (DECOMMISSIONED status). They are not cascade-deleted since the project row persists.
