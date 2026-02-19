# Tasks: Prevent Duplicate Node Enrollment

**Input**: Design documents from `/specs/040-prevent-duplicate-enrollment/`
**Prerequisites**: plan.md, spec.md, data-model.md

**Tests**: Included — constitution mandates unit tests for all business logic and integration tests for database-touching features.

**Organization**: Tasks grouped by user story. US2 (re-enrollment after unenroll) depends on US1 (duplicate rejection) being complete.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Phase 1: Setup

**Purpose**: Database migration for the uniqueness constraint

- [X] T001 Create Flyway migration `control-plane/src/main/resources/db/migration/V017__unique_active_node_per_project.sql` adding a partial unique index on `node_registrations(project_id, node_hostname) WHERE status NOT IN ('DECOMMISSIONED')`

**Checkpoint**: Migration ready. Existing data must not violate the constraint (no current duplicates expected).

---

## Phase 2: Foundational

**Purpose**: Repository query method shared by both user stories

- [X] T002 Add `findActiveByProjectAndHostname(projectId: UUID, hostname: String)(using DBSession): Option[NodeRegistration]` method to `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala` — query `node_registrations` WHERE `project_id = ? AND node_hostname = ? AND status IN ('ACTIVE', 'STALE', 'DRAINING')` returning first match

**Checkpoint**: Repository method available for service-layer duplicate check.

---

## Phase 3: User Story 1 — Reject Duplicate Active Enrollment (Priority: P1)

**Goal**: Prevent a node from being enrolled twice on the same project when an active/stale/draining registration already exists.

**Independent Test**: Enroll a node on a project, attempt to enroll the same hostname again on the same project → second attempt rejected with descriptive error.

### Implementation for User Story 1

- [X] T003 [US1] Add duplicate check in `EnrollmentService.validateAndEnroll` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala` — after capacity validation and before `incrementUsageCount`, call `registrationRepository.findActiveByProjectAndHostname(projectId, hostname)` and return `Left(s"Node '${hostname}' is already enrolled on project ${projectId} (status: ${existing.status})")` if found

### Tests for User Story 1

- [X] T004 [P] [US1] Add test "reject enrollment when same hostname is already ACTIVE on the project" in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — enroll hostname, attempt again with new token for same project → Left containing "already enrolled"
- [X] T005 [P] [US1] Add test "reject enrollment when same hostname is STALE on the project" in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — enroll hostname, update status to STALE via repository, attempt again → Left containing "already enrolled"
- [X] T006 [P] [US1] Add test "reject enrollment when same hostname is DRAINING on the project" in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — enroll hostname, unenroll (DRAINING), attempt again → Left containing "already enrolled"
- [X] T007 [P] [US1] Add test "allow same hostname on different projects" in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — enroll hostname on project P, enroll same hostname on project Q → both Right (success)

**Checkpoint**: Duplicate enrollments are rejected. Same hostname on different projects still works.

---

## Phase 4: User Story 2 — Allow Re-Enrollment After Unenroll (Priority: P2)

**Goal**: Ensure a node that was fully unenrolled (DECOMMISSIONED) can be re-enrolled on the same project.

**Independent Test**: Enroll a node, unenroll it (status → DECOMMISSIONED), re-enroll the same hostname on the same project → succeeds.

### Tests for User Story 2

- [X] T008 [US2] Add test "allow re-enrollment after DECOMMISSIONED" in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — enroll hostname, update status to DECOMMISSIONED via repository, re-enroll same hostname on same project → Right (success, new node ID)

**Checkpoint**: Re-enrollment after full unenroll cycle works. No implementation change needed — the Phase 2 query already excludes DECOMMISSIONED.

---

## Phase 5: Polish & Verification

**Purpose**: Compile, test, verify

- [X] T009 Compile main and test sources: `sbt compile && sbt Test/compile` in `control-plane/`
- [X] T010 Verify all existing tests still pass (no regressions): `sbt test` in `control-plane/` (CI only — requires PostgreSQL)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (migration must exist before repo queries the index)
- **US1 (Phase 3)**: Depends on Phase 2 (needs repository method)
- **US2 (Phase 4)**: Depends on Phase 3 (tests verify the inverse of US1's behavior)
- **Polish (Phase 5)**: Depends on all phases complete

### Parallel Opportunities

- T004, T005, T006, T007 can all run in parallel (same file but independent test cases)
- T001 and T002 touch different files but T002 logically depends on T001

---

## Implementation Strategy

### MVP (US1 Only)

1. T001 → T002 → T003 → T004-T007 (parallel)
2. **STOP and VALIDATE**: Duplicate enrollment is rejected
3. This delivers the core protection value

### Full Delivery

1. MVP above
2. T008 (US2 test confirming re-enrollment works)
3. T009-T010 (compile + verify)

---

## Notes

- Total tasks: **10**
- US1 tasks: **5** (1 impl + 4 tests)
- US2 tasks: **1** (test only — no implementation needed, the query naturally excludes DECOMMISSIONED)
- Foundational: **2** (migration + repository method)
- Polish: **2** (compile + test)
- No new REST/gRPC endpoints — error flows through existing `rejection_reason` field
