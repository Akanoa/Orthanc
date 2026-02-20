# Research: Project CRUD Operations

**Feature**: 041-project-crud
**Date**: 2026-02-20

## Research Tasks

### R1: Adding a status column to the projects table

**Decision**: Add a `status` VARCHAR(20) column to the `projects` table with CHECK constraint `IN ('ACTIVE', 'PENDING_DELETION', 'DELETED')`, defaulting to `'ACTIVE'`. Use soft-delete: the project row is retained with `DELETED` status so it can be restored.

**Rationale**: The spec requires persisting a "pending deletion" state (FR-006) and supporting restoration of accidentally deleted projects (FR-013). A three-state lifecycle (ACTIVE → PENDING_DELETION → DELETED) with soft-delete provides both the draining window and recoverability. The existing `node_registrations` table uses the same pattern (status as VARCHAR with CHECK constraint), keeping the schema consistent.

**Alternatives considered**:
- Hard delete after draining: Simpler but no recovery from accidental deletion. Rejected because humans make mistakes and should be able to undo a delete.
- Separate `project_deletions` table with timestamps: More normalized but adds join complexity for every project query. Rejected for over-engineering.
- `deleted_at` timestamp instead of status: Would require nullable-timestamp checks everywhere. A status column is more explicit and consistent with the rest of the schema.

### R2: Name uniqueness with soft-delete

**Decision**: Replace the existing `UNIQUE (tenant_id, name)` constraint with a partial unique index: `UNIQUE (tenant_id, name) WHERE status != 'DELETED'`. This allows new projects to reuse names of deleted projects while preventing duplicates among active/pending-deletion projects.

**Rationale**: Without this change, a deleted project would permanently "reserve" its name, preventing users from creating a new project with the same name. The partial unique index is a well-supported PostgreSQL feature.

**Alternatives considered**:
- Append a suffix to the name on deletion (e.g., `_deleted_<timestamp>`): Hacky, makes restoration harder (must strip the suffix), and pollutes the name field.
- Remove the unique constraint entirely: Would allow duplicate names among active projects, which is undesirable.

### R3: Enrollment token deactivation during pending deletion

**Decision**: Reuse the existing `status` column on `enrollment_tokens` to mark tokens as `'SUSPENDED'` when the project enters pending deletion. Add `'SUSPENDED'` to the CHECK constraint. Reactivate to `'ACTIVE'` if deletion is cancelled.

**Rationale**: The existing enrollment flow already checks `token.status == "ACTIVE"` before allowing enrollment. By changing token status to `SUSPENDED`, we automatically block enrollments without modifying the enrollment code path. A new status value (vs reusing `REVOKED`) preserves the semantic difference: `REVOKED` is permanent (user-initiated), `SUSPENDED` is temporary (system-initiated, reversible).

**Alternatives considered**:
- Check project status at enrollment time: Requires modifying the enrollment hot path and adding a project lookup. Less clean separation of concerns.
- Use existing `REVOKED` status: Not reversible — we'd lose the distinction between user-revoked and system-suspended tokens. Cancelling deletion would require knowing which tokens were revoked by the user vs suspended by the system.

### R4: Finalization mechanism — extending the staleness sweep

**Decision**: Add a new method `sweepPendingDeletionProjects()` to `StalenessService` and call it from `StalenessSweepActor` on every tick, after the existing sweeps. This method queries for projects with `status = 'PENDING_DELETION'` that have zero non-DECOMMISSIONED project-scoped nodes, and transitions them to `DELETED`.

**Rationale**: The staleness sweep already runs on a periodic timer and handles DRAINING→DECOMMISSIONED transitions. Adding project finalization to the same actor avoids creating a separate scheduled job. The sweep interval is configurable and fires immediately on startup, ensuring pending deletions are detected promptly after a restart.

**Alternatives considered**:
- Dedicated actor: Separate concerns but adds operational complexity (another timer, another config). The finalization check is a single SQL query and fits naturally in the existing sweep.
- Event-driven (trigger on each DECOMMISSIONED transition): More responsive but requires pub/sub or callback plumbing. The sweep interval provides acceptable latency (typically 30s-60s).

### R5: Cancel deletion — restoring draining nodes

**Decision**: When cancelling a project deletion, transition all DRAINING project-scoped nodes back to ACTIVE and reactivate SUSPENDED enrollment tokens. Nodes that have already reached DECOMMISSIONED are not restored (they are genuinely gone).

**Rationale**: DRAINING nodes haven't yet been removed — they're still registered and potentially running. Restoring them to ACTIVE is a safe operation. DECOMMISSIONED nodes have already been cleaned up by the sweep and their certificates may have been invalidated; restoring them would be unreliable.

**Alternatives considered**:
- Restore all nodes including DECOMMISSIONED: Would require re-issuing certificates and re-establishing heartbeats. Too complex for a cancellation flow.
- Don't restore any nodes (leave them DRAINING): Would cause unnecessary node loss even though the project is being kept. Poor user experience.

### R6: Restoring a deleted project

**Decision**: Add a `POST /api/v1/projects/{project_id}/restore` endpoint that transitions a DELETED project back to ACTIVE. The restore checks that no name conflict exists with another non-deleted project in the same tenant before proceeding.

**Rationale**: Since the project row is retained (soft-delete), restoration is a simple status update. The name conflict check is necessary because another project may have been created with the same name after the original was deleted (allowed by the partial unique index).

**Alternatives considered**:
- Restore with automatic rename on conflict: Adds complexity and may confuse users. Better to reject and let the user resolve the conflict explicitly.
- Restore only within a time window: Adds arbitrary complexity. If the row exists, it can be restored.

### R7: Concurrency — idempotent deletion and cancellation race

**Decision**: Use `UPDATE projects SET status = 'PENDING_DELETION' WHERE id = ? AND status = 'ACTIVE' RETURNING id` for the deletion request. If zero rows returned and the project exists with `PENDING_DELETION`, return success (idempotent). For cancellation, use `UPDATE projects SET status = 'ACTIVE' WHERE id = ? AND status = 'PENDING_DELETION' RETURNING id`. If zero rows returned (project already soft-deleted by sweep), return error.

**Rationale**: Row-level SQL updates are inherently atomic in PostgreSQL. Using `RETURNING` to detect whether the transition happened eliminates the need for optimistic locking or version counters. The finalization sweep also uses an atomic `UPDATE ... SET status = 'DELETED' WHERE status = 'PENDING_DELETION'`, so there's no TOCTOU race between the cancellation check and the sweep's transition.

**Alternatives considered**:
- Optimistic locking with version counter: Adds a column and retry logic. Unnecessary when the state machine has only three states and transitions are single-row atomic UPDATEs.
- Application-level mutex: Would not work in a clustered deployment where multiple control-plane instances run the sweep.

### R8: Impact on existing endpoints and API responses

**Decision**: Extend `ProjectResponse` to include `status: String` and contextual fields (`drainingNodeCount` for PENDING_DELETION, `deletedAt` for DELETED). The existing PUT (rename) endpoint will reject requests when status is not ACTIVE. The existing DELETE endpoint will be modified to transition to PENDING_DELETION (or directly to DELETED if no nodes). New endpoints: `POST .../cancel-deletion` and `POST .../restore`.

**Rationale**: Extending the existing response type (rather than creating a new one) keeps the API surface minimal. Cancel-deletion and restore are separate POST actions (not PUTs on the project) because they have distinct semantics.

**Alternatives considered**:
- PUT with `status: "ACTIVE"` to cancel/restore: Conflates rename and lifecycle management. A user could accidentally cancel deletion while trying to rename.
- Separate `/api/v1/projects/{project_id}/status` endpoint: Over-engineered for simple state transitions.
