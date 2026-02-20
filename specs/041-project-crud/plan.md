# Implementation Plan: Project CRUD Operations

**Branch**: `041-project-crud` | **Date**: 2026-02-20 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/041-project-crud/spec.md`

## Summary

Add project lifecycle management to the control plane: rename projects (with validation), and delete projects with graceful node draining and soft-delete. When a project with enrolled nodes is deleted, nodes transition to DRAINING (not immediate DECOMMISSIONED), the project enters PENDING_DELETION, and the existing staleness sweep auto-finalizes the soft-deletion once all nodes are decommissioned. Deletion can be cancelled while nodes are still draining. Soft-deleted projects can be restored. Enrollment tokens are suspended during pending deletion and reactivated on cancellation.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane only — no Rust changes needed)
**Primary Dependencies**: Pekko 1.1.3 (actor-typed, http), ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1
**Storage**: PostgreSQL (existing `projects`, `enrollment_tokens`, `node_registrations` tables; new Flyway migration V018)
**Testing**: sbt test (ScalaTest + PostgresSpec integration tests)
**Target Platform**: Linux server (Clever Cloud JVM deployment)
**Project Type**: single (control-plane module)
**Performance Goals**: Standard web app expectations — project operations complete in <500ms
**Constraints**: Staleness sweep interval determines finalization latency (typically 30-60s)
**Scale/Scope**: Existing project/node scale; no new tables, only column additions and new queries

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained increment. Modifies existing delete flow, adds status column, extends sweep. No dependency on unimplemented features. |
| II. Contract-First Design | PASS | API contract defined in `contracts/project-api.yaml`. OpenAPI spec includes all endpoints with schemas, error responses, and security requirements. |
| III. Security by Default | PASS | All endpoints authenticated via session cookie. Permission checks preserved (owner or ManageAnyProject). No new unauthenticated surfaces. Cancel-deletion and restore use same authorization as delete. See spec.md § Security Considerations. |
| IV. Technology Agnosticism | PASS | Technology already decided per ADRs. No new tech choices. |
| V. Distributed Resilience | PASS | Pending-deletion and deleted states persisted in DB. Staleness sweep resumes on restart. No single-point-of-failure. Idempotent deletion and atomic SQL transitions handle concurrent requests. |
| VI. Formal Verification | PASS (de minimis) | Does not alter distributed protocol state transitions. DRAINING→DECOMMISSIONED lifecycle already exists. Project status is a simple three-state machine with no distributed coordination. |

**Post-Phase 1 re-check**: All gates still pass. Contract defined, data model documented, no new architectural concerns.

## Project Structure

### Documentation (this feature)

```text
specs/041-project-crud/
├── plan.md              # This file
├── spec.md              # Feature specification
├── research.md          # Phase 0: research decisions
├── data-model.md        # Phase 1: entity changes and queries
├── quickstart.md        # Phase 1: implementation guide
├── contracts/
│   └── project-api.yaml # Phase 1: OpenAPI contract
├── checklists/
│   └── requirements.md  # Spec quality checklist
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── src/main/
│   ├── resources/db/migration/
│   │   └── V018__project_status_and_token_suspension.sql  # New migration
│   └── scala/com/orthanc/controlplane/
│       ├── model/
│       │   ├── Project.scala              # Add status, deletionRequestedAt, deletionRequestedBy, deletedAt
│       │   └── AuditAction.scala          # Add ProjectDeletionRequested, ProjectDeletionCancelled, ProjectRestored, ProjectSoftDeleted
│       ├── repository/
│       │   ├── ProjectRepository.scala    # Add requestDeletion, cancelDeletion, softDelete, softDeleteImmediate, restore, findByTenantIdIncludeDeleted
│       │   ├── EnrollmentTokenRepository.scala  # Add suspendByProjectId, reactivateByProjectId
│       │   └── NodeRegistrationRepository.scala # Add drainProjectScopedNodes, restoreDrainingToActive, countNonDecommissionedByProject
│       ├── service/
│       │   ├── ProjectService.scala       # Rewrite deleteProject, add cancelDeletion, restoreProject
│       │   └── StalenessService.scala     # Add sweepPendingDeletionProjects
│       ├── actor/
│       │   └── StalenessSweepActor.scala  # Call sweepPendingDeletionProjects on tick
│       └── api/
│           └── ProjectEndpoints.scala     # Modify DELETE, add cancel-deletion + restore endpoints, extend ProjectResponse, add include_deleted filter
└── src/test/scala/com/orthanc/controlplane/
    ├── service/
    │   ├── ProjectServiceSpec.scala       # New tests for pending deletion lifecycle, soft-delete, restore
    │   └── StalenessServiceSpec.scala     # New/extended tests for project finalization sweep
    └── api/
        └── ProjectEndpointsSpec.scala     # HTTP-level tests for modified/new endpoints
```

**Structure Decision**: All changes are in the existing `control-plane` module. No new modules or projects needed. This follows the established pattern of the codebase.

## Complexity Tracking

No constitution violations to justify. All changes follow existing patterns (status columns, partial unique indexes, repository queries, sweep extensions, Tapir endpoints).
