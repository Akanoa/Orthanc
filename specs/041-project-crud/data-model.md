# Data Model: Project CRUD Operations

**Feature**: 041-project-crud
**Date**: 2026-02-20

## Entity Changes

### Project (modified)

**Current state**: No `status` column. Projects are either present or hard-deleted. Name uniqueness enforced by `UNIQUE (tenant_id, name)`.

**New state**: Add `status` column with three-state lifecycle. Soft-delete: row is retained with `DELETED` status. Name uniqueness is scoped to non-deleted projects.

| Field | Type | Constraints | Change |
|-------|------|-------------|--------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Unchanged |
| tenant_id | UUID | NOT NULL, FK → tenants(id) ON DELETE RESTRICT | Unchanged |
| name | VARCHAR(255) | NOT NULL | Unchanged (unique constraint replaced — see below) |
| owner_id | UUID | NOT NULL, FK → accounts(id) | Unchanged |
| **status** | **VARCHAR(20)** | **NOT NULL, DEFAULT 'ACTIVE', CHECK IN ('ACTIVE', 'PENDING_DELETION', 'DELETED')** | **New** |
| **deletion_requested_at** | **TIMESTAMPTZ** | **NULL** | **New** |
| **deletion_requested_by** | **UUID** | **NULL, FK → accounts(id)** | **New** |
| **deleted_at** | **TIMESTAMPTZ** | **NULL** | **New** |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Unchanged |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Unchanged |

**Migration** (V018):
```sql
-- Add status and deletion metadata columns
ALTER TABLE projects
  ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
  ADD CONSTRAINT projects_status_check CHECK (status IN ('ACTIVE', 'PENDING_DELETION', 'DELETED')),
  ADD COLUMN deletion_requested_at TIMESTAMPTZ,
  ADD COLUMN deletion_requested_by UUID REFERENCES accounts(id),
  ADD COLUMN deleted_at TIMESTAMPTZ;

-- Replace absolute unique constraint with partial unique index
-- (allows reuse of names from DELETED projects)
ALTER TABLE projects DROP CONSTRAINT projects_tenant_id_name_key;
CREATE UNIQUE INDEX uq_projects_tenant_name_active
  ON projects (tenant_id, name)
  WHERE status != 'DELETED';
```

**Validation rules**:
- `status` transitions: `ACTIVE` → `PENDING_DELETION` (deletion request with nodes), `ACTIVE` → `DELETED` (deletion request without nodes — immediate soft-delete), `PENDING_DELETION` → `ACTIVE` (cancellation), `PENDING_DELETION` → `DELETED` (finalization sweep), `DELETED` → `ACTIVE` (restore).
- `deletion_requested_at` and `deletion_requested_by` are set when entering `PENDING_DELETION`, retained when transitioning to `DELETED`, cleared when returning to `ACTIVE`.
- `deleted_at` is set when entering `DELETED`, cleared when restoring to `ACTIVE`.
- `name` updates are rejected when `status != 'ACTIVE'`.
- Name uniqueness only applies among non-deleted projects (`WHERE status != 'DELETED'`).

### Enrollment Token (modified)

**Current state**: `status` CHECK IN ('ACTIVE', 'EXPIRED', 'REVOKED', 'EXHAUSTED').

**New state**: Add `'SUSPENDED'` to status CHECK constraint.

| Field | Type | Change |
|-------|------|--------|
| status | VARCHAR(15) | Add 'SUSPENDED' to CHECK constraint |

**Migration** (V018, same file):
```sql
ALTER TABLE enrollment_tokens
  DROP CONSTRAINT enrollment_tokens_status_check,
  ADD CONSTRAINT enrollment_tokens_status_check
    CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED', 'EXHAUSTED', 'SUSPENDED'));
```

**Validation rules**:
- `ACTIVE` → `SUSPENDED`: System-initiated when parent project enters `PENDING_DELETION`. Only tokens with `status = 'ACTIVE'` are suspended.
- `SUSPENDED` → `ACTIVE`: System-initiated when project deletion is cancelled. Only tokens with `status = 'SUSPENDED'` are reactivated.
- `SUSPENDED` tokens behave like `REVOKED` from the enrollment perspective: the enrollment flow already rejects anything not `'ACTIVE'`.
- When a project reaches `DELETED` status, SUSPENDED tokens remain SUSPENDED (they are not further modified). Restoring the project does NOT reactivate tokens — the restore only affects the project and node statuses.

### Node Registration (unchanged)

No schema changes. The existing `status` lifecycle (`ACTIVE` → `DRAINING` → `DECOMMISSIONED`, `ACTIVE` → `STALE` → `DRAINING` → `DECOMMISSIONED`) is used as-is. The project deletion flow transitions nodes to `DRAINING` using existing repository methods. Node rows associated with soft-deleted projects remain in the database with DECOMMISSIONED status.

## State Machine: Project Lifecycle

```
                ┌─────────────────────┐
                │       ACTIVE        │
                │  (normal state)     │
                └────────┬────────────┘
                         │
                    DELETE request
                    (has nodes?)
                         │
              ┌──────────┴──────────┐
              │ yes                  │ no
              ▼                     ▼
   ┌──────────────────┐      ┌──────────┐
   │ PENDING_DELETION │      │ DELETED  │
   │ (nodes draining) │      │ (soft)   │◄──────────┐
   └────────┬─────────┘      └─────┬────┘           │
            │                      │                 │
     ┌──────┴──────┐           RESTORE           All nodes
     │              │           request          DECOMMISSIONED
  CANCEL        All nodes        │              (sweep detects)
  request       DECOMMISSIONED   ▼                   │
     │          (sweep detects) ┌────────┐           │
     ▼              │           │ ACTIVE │           │
  ┌────────┐        ▼          │(restored)│          │
  │ ACTIVE │   ┌──────────┐    └────────┘           │
  │(restored)│ │ DELETED  │─────────────────────────┘
  └────────┘   │ (soft)   │
               └──────────┘
```

## State Machine: Token Suspension

```
  ACTIVE ──(project enters PENDING_DELETION)──► SUSPENDED
  SUSPENDED ──(project deletion cancelled)──► ACTIVE
  SUSPENDED ──(project reaches DELETED)──► remains SUSPENDED (no further change)
  SUSPENDED ──(project restored)──► remains SUSPENDED (user must manually manage tokens)
```

Note: Only `ACTIVE` tokens become `SUSPENDED`. Tokens already in `EXPIRED`, `REVOKED`, or `EXHAUSTED` state are unaffected. On project restore, tokens are NOT automatically reactivated — this is intentional because the project may have been deleted for a while and tokens may have semantically expired.

## Indexes

**New partial unique index** (replaces the existing `UNIQUE (tenant_id, name)` constraint):
```sql
CREATE UNIQUE INDEX uq_projects_tenant_name_active
  ON projects (tenant_id, name)
  WHERE status != 'DELETED';
```

No other new indexes required. The existing `idx_projects_tenant_id` covers listing by tenant. The `status` column cardinality is too low for a standalone index. The staleness sweep queries `projects` by `status = 'PENDING_DELETION'` infrequently (once per sweep interval), so a sequential scan on the small `projects` table is acceptable.

## Affected Queries

### ProjectRepository — new/modified queries

| Method | SQL | Change |
|--------|-----|--------|
| `findById` | `SELECT ... FROM projects WHERE id = ?` | Add `status, deletion_requested_at, deletion_requested_by, deleted_at` to SELECT |
| `findByTenantId` | `SELECT ... FROM projects WHERE tenant_id = ? AND status != 'DELETED' ORDER BY name` | Add new columns to SELECT; filter out DELETED by default |
| `findByTenantIdIncludeDeleted` | `SELECT ... FROM projects WHERE tenant_id = ? ORDER BY name` | **New** — returns all projects including DELETED |
| `requestDeletion(id, requestedBy)` | `UPDATE projects SET status = 'PENDING_DELETION', deletion_requested_at = now(), deletion_requested_by = ?, updated_at = now() WHERE id = ? AND status = 'ACTIVE' RETURNING id` | **New** |
| `cancelDeletion(id)` | `UPDATE projects SET status = 'ACTIVE', deletion_requested_at = NULL, deletion_requested_by = NULL, updated_at = now() WHERE id = ? AND status = 'PENDING_DELETION' RETURNING id` | **New** |
| `softDelete(id)` | `UPDATE projects SET status = 'DELETED', deleted_at = now(), updated_at = now() WHERE id = ? AND status = 'PENDING_DELETION' RETURNING id, tenant_id` | **New** — used by sweep |
| `softDeleteImmediate(id)` | `UPDATE projects SET status = 'DELETED', deleted_at = now(), deletion_requested_at = now(), deletion_requested_by = ?, updated_at = now() WHERE id = ? AND status = 'ACTIVE' RETURNING id` | **New** — for no-node case |
| `restore(id)` | `UPDATE projects SET status = 'ACTIVE', deleted_at = NULL, deletion_requested_at = NULL, deletion_requested_by = NULL, updated_at = now() WHERE id = ? AND status = 'DELETED' RETURNING id` | **New** |

### StalenessService — new query

`sweepPendingDeletionProjects`:
```sql
UPDATE projects SET status = 'DELETED', deleted_at = now(), updated_at = now()
WHERE status = 'PENDING_DELETION'
  AND id NOT IN (
    SELECT DISTINCT project_id FROM node_registrations
    WHERE enrollment_scope = 'PROJECT'
      AND status != 'DECOMMISSIONED'
  )
RETURNING id, tenant_id
```

This soft-deletes all pending-deletion projects that have no remaining non-decommissioned project-scoped nodes.

### EnrollmentTokenRepository — new queries

| Method | SQL | Change |
|--------|-----|--------|
| `suspendByProjectId(projectId)` | `UPDATE enrollment_tokens SET status = 'SUSPENDED' WHERE project_id = ? AND status = 'ACTIVE'` | **New** |
| `reactivateByProjectId(projectId)` | `UPDATE enrollment_tokens SET status = 'ACTIVE' WHERE project_id = ? AND status = 'SUSPENDED'` | **New** |

### NodeRegistrationRepository — new queries

| Method | SQL | Change |
|--------|-----|--------|
| `drainProjectScopedNodes(projectId)` | `UPDATE node_registrations SET status = 'DRAINING' WHERE project_id = ? AND enrollment_scope = 'PROJECT' AND status IN ('ACTIVE', 'STALE') RETURNING id` | **New** (replaces the inline SQL in `ProjectService.decommissionProjectScopedNodes`) |
| `restoreDrainingToActive(projectId)` | `UPDATE node_registrations SET status = 'ACTIVE' WHERE project_id = ? AND enrollment_scope = 'PROJECT' AND status = 'DRAINING'` | **New** |
| `countNonDecommissionedByProject(projectId)` | `SELECT COUNT(*) FROM node_registrations WHERE project_id = ? AND enrollment_scope = 'PROJECT' AND status != 'DECOMMISSIONED'` | **New** (used by project detail view for draining count) |
