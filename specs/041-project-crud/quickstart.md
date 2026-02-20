# Quickstart: Project CRUD Operations

**Feature**: 041-project-crud
**Branch**: `041-project-crud`

## What This Feature Does

Adds project lifecycle management: renaming projects and deleting them with graceful node draining and soft-delete. When a project with enrolled nodes is deleted, nodes are transitioned to DRAINING (rather than immediately DECOMMISSIONED), giving them time to finish in-flight work. The project is automatically soft-deleted once all nodes are decommissioned. Deleted projects can be restored.

## Key Changes

1. **New `status` column on `projects` table** — `ACTIVE`, `PENDING_DELETION`, or `DELETED`
2. **Partial unique index** — name uniqueness only applies to non-deleted projects
3. **New `SUSPENDED` status for enrollment tokens** — reversible system-initiated deactivation
4. **Modified DELETE endpoint** — transitions to `PENDING_DELETION` or `DELETED` (soft-delete) instead of hard delete
5. **New cancel-deletion endpoint** — `POST /api/v1/projects/{project_id}/cancel-deletion`
6. **New restore endpoint** — `POST /api/v1/projects/{project_id}/restore`
7. **Extended staleness sweep** — auto-finalizes pending-deletion projects to DELETED when all nodes decommissioned
8. **Enhanced API responses** — `ProjectResponse` includes `status`, `draining_node_count`, `deleted_at`
9. **List with filter** — `GET .../projects?include_deleted=true` to show soft-deleted projects

## Files to Modify

### Database Migration
- `control-plane/src/main/resources/db/migration/V018__project_status_and_token_suspension.sql` (new)

### Models
- `control-plane/src/main/scala/com/orthanc/controlplane/model/Project.scala` — add `status`, `deletionRequestedAt`, `deletionRequestedBy`, `deletedAt` fields
- `control-plane/src/main/scala/com/orthanc/controlplane/model/AuditAction.scala` — add `ProjectDeletionRequested`, `ProjectDeletionCancelled`, `ProjectRestored`, `ProjectSoftDeleted` actions

### Repositories
- `control-plane/src/main/scala/com/orthanc/controlplane/repository/ProjectRepository.scala` — add `requestDeletion`, `cancelDeletion`, `softDelete`, `softDeleteImmediate`, `restore`, `findByTenantIdIncludeDeleted`; update SELECT queries for new columns
- `control-plane/src/main/scala/com/orthanc/controlplane/repository/EnrollmentTokenRepository.scala` — add `suspendByProjectId`, `reactivateByProjectId`
- `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala` — add `drainProjectScopedNodes`, `restoreDrainingToActive`, `countNonDecommissionedByProject`

### Services
- `control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala` — rewrite `deleteProject` (drain-then-pending or immediate soft-delete); add `cancelDeletion`, `restoreProject`; modify `updateProject` to reject non-ACTIVE; modify `listProjects` to accept `includeDeleted` param
- `control-plane/src/main/scala/com/orthanc/controlplane/service/StalenessService.scala` — add `sweepPendingDeletionProjects`

### Actors
- `control-plane/src/main/scala/com/orthanc/controlplane/actor/StalenessSweepActor.scala` — call `sweepPendingDeletionProjects` on each tick

### API
- `control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala` — modify DELETE response, add cancel-deletion and restore endpoints, extend `ProjectResponse` with status fields, add `include_deleted` query param to list endpoint

### Tests
- `control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectServiceSpec.scala` — new tests for pending deletion, cancellation, soft-delete, restore, name conflict on restore
- `control-plane/src/test/scala/com/orthanc/controlplane/service/StalenessServiceSpec.scala` — new tests for project finalization sweep (new file or extend existing)
- `control-plane/src/test/scala/com/orthanc/controlplane/api/ProjectEndpointsSpec.scala` — HTTP-level tests for cancel-deletion, restore, modified DELETE, include_deleted listing

## How to Test Locally

```bash
# Run all tests (compiles main + test)
pushd control-plane && sbt test

# Run only project-related tests
pushd control-plane && sbt "testOnly *ProjectServiceSpec*"

# Run staleness sweep tests
pushd control-plane && sbt "testOnly *StalenessServiceSpec*"
```

## Flow Summary

```
User requests DELETE /api/v1/projects/{id}
  ├── Already PENDING_DELETION? → Return idempotent → 200 {outcome: "already_pending"}
  ├── Already DELETED? → 404
  ├── No project-scoped nodes? → Soft-delete immediately → 200 {outcome: "deleted"}
  └── Has project-scoped nodes?
       ├── Set project status = PENDING_DELETION
       ├── Set all ACTIVE/STALE project-scoped nodes → DRAINING
       ├── Set all ACTIVE enrollment tokens → SUSPENDED
       └── Return 200 {outcome: "pending_deletion", draining_node_count: N}

StalenessSweepActor tick (periodic):
  ├── sweepStaleNodes (existing)
  ├── sweepDrainingNodes (existing) — eventually moves DRAINING → DECOMMISSIONED
  └── sweepPendingDeletionProjects (new)
       └── For each PENDING_DELETION project with no non-DECOMMISSIONED project-scoped nodes:
            └── UPDATE project SET status = 'DELETED', deleted_at = now()

User requests POST /api/v1/projects/{id}/cancel-deletion
  ├── Project not PENDING_DELETION? → 409
  └── Project is PENDING_DELETION?
       ├── Set project status = ACTIVE
       ├── Restore DRAINING project-scoped nodes → ACTIVE
       ├── Restore SUSPENDED tokens → ACTIVE
       └── Return 200 with updated ProjectResponse

User requests POST /api/v1/projects/{id}/restore
  ├── Project not DELETED? → 409
  ├── Name conflicts with non-deleted project? → 409
  └── OK?
       ├── Set project status = ACTIVE, clear deleted_at
       ├── (Tokens remain SUSPENDED — user manages them separately)
       └── Return 200 with updated ProjectResponse
```
