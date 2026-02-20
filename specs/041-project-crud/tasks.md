# Tasks: Project CRUD Operations

**Input**: Design documents from `/specs/041-project-crud/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/project-api.yaml

**Tests**: Included per constitution requirement (testing discipline: unit tests MANDATORY for all business logic, integration tests MANDATORY for database state changes).

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4)
- All paths relative to repository root

---

## Phase 1: Setup (Database & Model Foundation)

**Purpose**: Migration and model changes that all user stories depend on

- [x] T001 Create Flyway migration V018 in control-plane/src/main/resources/db/migration/V018__project_status_and_token_suspension.sql — add `status`, `deletion_requested_at`, `deletion_requested_by`, `deleted_at` columns to `projects`; drop `projects_tenant_id_name_key` and create partial unique index `uq_projects_tenant_name_active`; add `SUSPENDED` to `enrollment_tokens` status CHECK constraint (see data-model.md for exact SQL)
- [x] T002 Update `Project` case class in control-plane/src/main/scala/com/orthanc/controlplane/model/Project.scala — add `status: String`, `deletionRequestedAt: Option[Instant]`, `deletionRequestedBy: Option[UUID]`, `deletedAt: Option[Instant]` fields; update `toProject` row mapper to read new columns
- [x] T003 [P] Add new audit actions in control-plane/src/main/scala/com/orthanc/controlplane/model/AuditAction.scala — add `ProjectDeletionRequested`, `ProjectDeletionCancelled`, `ProjectSoftDeleted`, `ProjectRestored`

---

## Phase 2: Foundational (Repository Layer)

**Purpose**: All repository methods that user story services depend on. MUST complete before any user story phase.

- [x] T004 Update existing `ProjectRepository` queries in control-plane/src/main/scala/com/orthanc/controlplane/repository/ProjectRepository.scala — update `findById` and `findByTenantId` SELECT statements to include `status`, `deletion_requested_at`, `deletion_requested_by`, `deleted_at`; modify `findByTenantId` to filter `WHERE status != 'DELETED'`; add `findByTenantIdIncludeDeleted` method
- [x] T005 Add project lifecycle repository methods in control-plane/src/main/scala/com/orthanc/controlplane/repository/ProjectRepository.scala — add `requestDeletion(id, requestedBy)`, `cancelDeletion(id)`, `softDelete(id)`, `softDeleteImmediate(id, requestedBy)`, `restore(id)` using atomic `UPDATE ... RETURNING` pattern (see data-model.md for exact SQL)
- [x] T006 [P] Add token suspension methods in control-plane/src/main/scala/com/orthanc/controlplane/repository/EnrollmentTokenRepository.scala — add `suspendByProjectId(projectId)` and `reactivateByProjectId(projectId)` methods
- [x] T007 [P] Add node draining repository methods in control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala — add `drainProjectScopedNodes(projectId)` returning list of drained node IDs, `restoreDrainingToActive(projectId)`, `countNonDecommissionedByProject(projectId)`

**Checkpoint**: Repository layer complete — all data access methods available for service layer

---

## Phase 3: User Story 1 — Rename a Project (Priority: P1)

**Goal**: Project owners and Admin/Owner can rename a project with validation (non-empty, unique among non-deleted, rejected if project not ACTIVE)

**Independent Test**: Create a project, rename it, verify new name in listing. Try duplicate name, empty name, non-owner — all rejected.

### Implementation for User Story 1

- [x] T008 [US1] Modify `updateProject` in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala — add guard: reject rename if `project.status != "ACTIVE"` with error "Cannot rename a project that is pending deletion or deleted"; add name validation (non-empty, trimmed, max 255 chars)
- [x] T009 [US1] Update `PUT /api/v1/projects/{project_id}` in control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala — extend `ProjectResponse` to include `status`, `deletionRequestedAt`, `deletedAt` fields; map 409 for status-rejection error
- [x] T010 [US1] Add rename tests in control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectServiceSpec.scala — test cases: successful rename updates name and updatedAt; duplicate name rejected; empty/whitespace name rejected; non-owner without ManageAnyProject rejected; rename of PENDING_DELETION project rejected; rename of DELETED project rejected

**Checkpoint**: Rename fully functional and tested. ProjectResponse now includes status field.

---

## Phase 4: User Story 2 — Delete a Project with Graceful Node Draining (Priority: P1)

**Goal**: Deletion request transitions project-scoped nodes to DRAINING and project to PENDING_DELETION; projects without nodes go directly to DELETED; staleness sweep auto-finalizes; cancel-deletion restores ACTIVE state

**Independent Test**: Create project with nodes, request deletion, verify PENDING_DELETION status and DRAINING nodes. Wait for sweep, verify DELETED. Also test immediate deletion (no nodes) and cancellation.

### Implementation for User Story 2

- [x] T011 [US2] Rewrite `deleteProject` in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala — replace current decommission-then-hard-delete with: check project status (reject if DELETED, idempotent if PENDING_DELETION); count non-decommissioned project-scoped nodes; if zero: `softDeleteImmediate` + audit; if nonzero: `requestDeletion` + `drainProjectScopedNodes` + `suspendByProjectId` + audit; return outcome (deleted/pending_deletion/already_pending) and draining count
- [x] T012 [US2] Add `cancelDeletion` method in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala — check project status is PENDING_DELETION (reject otherwise); atomically: `cancelDeletion` on repo + `restoreDrainingToActive` + `reactivateByProjectId` + audit; return updated project
- [x] T013 [US2] Add `sweepPendingDeletionProjects` in control-plane/src/main/scala/com/orthanc/controlplane/service/StalenessService.scala — inject `ProjectRepository`; query and soft-delete all PENDING_DELETION projects with no non-DECOMMISSIONED project-scoped nodes; write audit entry for each (actor = system UUID, action = ProjectSoftDeleted); return count
- [x] T014 [US2] Extend `StalenessSweepActor` in control-plane/src/main/scala/com/orthanc/controlplane/actor/StalenessSweepActor.scala — call `stalenessService.sweepPendingDeletionProjects()` after existing `sweepDrainingNodes` call in the `Tick` handler; log count at INFO level
- [x] T015 [US2] Modify `DELETE /api/v1/projects/{project_id}` endpoint in control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala — change response type from Unit to `DeleteProjectResponse(outcome, drainingNodeCount)`; add `DeleteProjectResponse` case class; map service result to appropriate outcome
- [x] T016 [US2] Add `POST /api/v1/projects/{project_id}/cancel-deletion` endpoint in control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala — same auth pattern as delete (requireMembership + ManageAnyProject check); call `projectService.cancelDeletion`; return `ProjectResponse`; map 409 for not-pending error
- [x] T017 [US2] Add deletion lifecycle tests in control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectServiceSpec.scala — test cases: delete project with nodes → PENDING_DELETION + nodes DRAINING + tokens SUSPENDED; delete project without nodes → immediate DELETED; idempotent delete on PENDING_DELETION; delete on DELETED → error; non-owner without ManageAnyProject → rejected; only project-scoped nodes drained (tenant-scoped unaffected); cancel restores ACTIVE + nodes ACTIVE + tokens ACTIVE; cancel on non-PENDING_DELETION → error
- [x] T018 [US2] Add sweep finalization tests in control-plane/src/test/scala/com/orthanc/controlplane/service/StalenessServiceSpec.scala — test cases: PENDING_DELETION project with all nodes DECOMMISSIONED → soft-deleted; PENDING_DELETION project with remaining DRAINING nodes → not touched; multiple PENDING_DELETION projects finalized in one sweep; audit entries created for each finalized project

**Checkpoint**: Full deletion lifecycle working: request → drain → auto-finalize, plus cancellation. Tested end-to-end.

---

## Phase 5: User Story 3 — Restore a Deleted Project (Priority: P1)

**Goal**: Owner or Admin/Owner can restore a soft-deleted project to ACTIVE, provided no name conflict exists

**Independent Test**: Delete a project (no nodes for speed), restore it, verify ACTIVE in listing. Try restoring when name conflicts — rejected.

### Implementation for User Story 3

- [x] T019 [US3] Add `restoreProject` method in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala — check project exists and status is DELETED; check no name conflict with non-deleted project in same tenant (use partial unique index — attempt restore and catch unique violation, or pre-check); call `projectRepository.restore`; write audit entry (ProjectRestored); return updated project
- [x] T020 [US3] Add `POST /api/v1/projects/{project_id}/restore` endpoint in control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala — same auth pattern as delete (requireMembership + ManageAnyProject check); call `projectService.restoreProject`; return `ProjectResponse`; map 409 for not-deleted or name-conflict errors
- [x] T021 [US3] Add restore tests in control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectServiceSpec.scala — test cases: restore DELETED project → ACTIVE, deletedAt/deletionRequestedAt cleared; restore with name conflict → rejected; restore non-DELETED project → error; non-owner without ManageAnyProject → rejected; audit entry created

**Checkpoint**: Restore fully functional. All three P1 stories complete.

---

## Phase 6: User Story 4 — List and View Projects with Status (Priority: P2)

**Goal**: Project listing hides DELETED by default, supports include_deleted filter, pending-deletion projects show draining node count

**Independent Test**: Create projects in various states, verify default listing excludes DELETED, verify include_deleted shows all, verify draining count on PENDING_DELETION project detail.

### Implementation for User Story 4

- [x] T022 [US4] Update `listProjects` in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala — add `includeDeleted: Boolean = false` parameter; call `findByTenantIdIncludeDeleted` or `findByTenantId` accordingly
- [x] T023 [US4] Enhance `GET /api/v1/projects/{project_id}` in control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala — for PENDING_DELETION projects, query `countNonDecommissionedByProject` and include as `drainingNodeCount` in response; for DELETED projects, include `deletedAt`
- [x] T024 [US4] Add `include_deleted` query parameter to `GET /api/v1/tenants/{tenant_id}/projects` in control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala — parse boolean query param; pass to `projectService.listProjects`; for each PENDING_DELETION project in list, include draining node count
- [x] T025 [US4] Add listing/viewing tests in control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectServiceSpec.scala — test cases: default list excludes DELETED; include_deleted returns all; getProject returns status for all states; PENDING_DELETION detail includes draining count

**Checkpoint**: All 4 user stories complete and independently testable.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Fix existing tests broken by model changes, run full suite, ensure consistency

- [x] T026 Update existing `ProjectServiceSpec` tests in control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectServiceSpec.scala — existing `deleteProject` tests reference old hard-delete behavior; update to expect soft-delete outcomes; fix any assertions that assume `Project` case class without `status` field
- [x] T027 Update any existing `EnrollmentServiceSpec` tests in control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala — if tests create projects directly, they now need to account for the `status` column default; verify enrollment rejection for SUSPENDED tokens works (should pass naturally since enrollment checks `status == 'ACTIVE'`)
- [x] T028 Run full test suite (`sbt test`) and fix any compilation or assertion failures caused by the `Project` model changes across the codebase in control-plane/
- [x] T029 Verify OpenAPI contract compliance — ensure all endpoint responses match the contract defined in specs/041-project-crud/contracts/project-api.yaml

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1 (model and migration must exist)
- **Phase 3 (US1 Rename)**: Depends on Phase 2 (needs updated repo queries)
- **Phase 4 (US2 Delete)**: Depends on Phase 2 (needs all new repo methods)
- **Phase 5 (US3 Restore)**: Depends on Phase 2 (needs restore repo method). Can run in parallel with US1 and US2.
- **Phase 6 (US4 List/View)**: Depends on Phase 2 (needs `findByTenantIdIncludeDeleted`). Can run in parallel with US1-US3. Best done after US2 since listing tests benefit from pending-deletion state.
- **Phase 7 (Polish)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (Rename)**: Independent after Phase 2. No dependencies on other stories.
- **US2 (Delete)**: Independent after Phase 2. No dependencies on other stories.
- **US3 (Restore)**: Independent after Phase 2. Logically follows US2 but can be implemented standalone.
- **US4 (List/View)**: Independent after Phase 2. Best done last since it enhances all other story endpoints.

### Within Each User Story

- Service layer before endpoints (service methods must exist for endpoints to call)
- Endpoints before integration-level tests
- Core implementation before edge cases

### Parallel Opportunities

- T002 and T003 can run in parallel (different files)
- T006 and T007 can run in parallel (different repository files)
- US1 (Phase 3) and US2 (Phase 4) can run in parallel after Phase 2
- US3 (Phase 5) can run in parallel with US1 and US2
- T026 and T027 can run in parallel (different test files)

---

## Implementation Strategy

### MVP First (US1 + US2)

1. Complete Phase 1: Migration + model changes
2. Complete Phase 2: Repository methods
3. Complete Phase 3: Rename (US1) — quick win, low risk
4. Complete Phase 4: Delete with draining (US2) — core feature
5. **STOP and VALIDATE**: Test rename and delete independently
6. Deploy if ready — users can rename and delete projects

### Incremental Delivery

1. Phase 1 + 2 → Foundation ready
2. Add US1 (Rename) → Test → Commit
3. Add US2 (Delete + Cancel) → Test → Commit
4. Add US3 (Restore) → Test → Commit
5. Add US4 (List/View enhancements) → Test → Commit
6. Phase 7 (Polish) → Full suite green → Commit

---

## Notes

- [P] tasks = different files, no dependencies on incomplete tasks
- [Story] label maps task to specific user story for traceability
- All SQL queries are documented in data-model.md — reference exact SQL from there
- The `Project` model change (T002) will break existing tests — T026-T028 handle this
- The `ProjectResponse` extension in T009 is reused by all subsequent user stories
- Commit after each completed phase or user story
