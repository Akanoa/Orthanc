# Tasks: Platform Permission Catalog for Agent Roles

**Input**: Design documents from `/specs/057-role-permissions/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Tests**: Unit tests are MANDATORY per constitution (testing discipline). E2E tests extend existing ai-providers.spec.ts.

**Organization**: Tasks grouped by user story (US1=P1, US2=P2, US3=P3).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Database migration and static permission catalog definition

- [X] T001 Create Flyway migration V024 with `platform_permissions` table (28 seed rows) and `project_agent_role_permissions` join table in `control-plane/src/main/resources/db/migration/V024__role_permissions.sql`
- [X] T002 Create `PermissionCatalog` object with static permission definitions (28 entries with id, label, description, category) and per-role default permission maps in `control-plane/src/main/scala/com/orthanc/controlplane/service/PermissionCatalog.scala`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Model extensions and repository methods that ALL user stories depend on

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

- [X] T003 Add `PlatformPermissionResponse` case class (id, label, description, category) with Circe codecs and Tapir schema to `control-plane/src/main/scala/com/orthanc/controlplane/model/AgentRole.scala`
- [X] T004 Add `permissions: List[String]` field to `AgentRoleResponse`, add `permission_ids: Option[List[String]]` field to `AddAgentRoleRequest` and `UpdateAgentRoleRequest` in `control-plane/src/main/scala/com/orthanc/controlplane/model/AgentRole.scala`
- [X] T005 Add permission repository methods to `AgentRoleRepository`: `findAllPermissions()`, `findPermissionsByRoleId(roleId)`, `findPermissionsByRoleIds(roleIds)` (batch), `insertRolePermission(roleId, permissionId)`, `deleteRolePermissions(roleId)`, `validatePermissionIds(permissionIds)` in `control-plane/src/main/scala/com/orthanc/controlplane/repository/AgentRoleRepository.scala`

**Checkpoint**: Foundation ready — models, repository methods, and migration in place

---

## Phase 3: User Story 1 — Platform Permission Catalog + Seeding (Priority: P1) 🎯 MVP

**Goal**: Ship a fixed permission catalog and auto-seed permissions when roles are seeded on project creation.

**Independent Test**: Create a new project via API, then GET `/api/v1/projects/{pid}/agent-roles` — each seeded role includes its expected `permissions` list. GET `/api/v1/permissions` returns all 28 entries.

### Tests for User Story 1

- [X] T006 [P] [US1] Add unit tests to `PermissionCatalogSpec` verifying: catalog has 28 entries, no duplicate IDs, all seed role defaults reference valid catalog IDs, each category has at least one entry, in `control-plane/src/test/scala/com/orthanc/controlplane/service/PermissionCatalogSpec.scala`
- [X] T007 [P] [US1] Add unit tests to `AgentRoleServiceSpec` for permission seeding: after `seedDefaultRoles()`, each role has its expected permissions from `PermissionCatalog.defaultPermissionsForRole`, in `control-plane/src/test/scala/com/orthanc/controlplane/service/AgentRoleServiceSpec.scala`

### Implementation for User Story 1

- [X] T008 [US1] Add `defaultPermissionIds: List[String]` field to `RoleSeedDefinitions.RoleSeed` and populate each of the 5 roles with their default permissions from research.md in `control-plane/src/main/scala/com/orthanc/controlplane/service/RoleSeedDefinitions.scala`
- [X] T009 [US1] Extend `AgentRoleService.seedDefaultRoles()` to insert permission associations for each seeded role using the new `defaultPermissionIds` from `RoleSeedDefinitions` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`
- [X] T010 [US1] Extend `AgentRoleService.listRoles()` to batch-fetch permissions via `findPermissionsByRoleIds()` and include them in `AgentRoleResponse` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`
- [X] T011 [US1] Create `PermissionEndpoints` class with `GET /api/v1/permissions` endpoint (authenticated, returns `List[PlatformPermissionResponse]` from `AgentRoleRepository.findAllPermissions()`) in `control-plane/src/main/scala/com/orthanc/controlplane/api/PermissionEndpoints.scala`
- [X] T012 [US1] Wire `PermissionEndpoints` into `Main.scala`: instantiate, add to `coreEndpoints`, add to `allRoutes` in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`
- [X] T013 [US1] Run `sbt compile` and `sbt test` to verify all backend compiles and existing + new tests pass

**Checkpoint**: Permission catalog queryable via API, seeded roles have default permissions, all tests pass

---

## Phase 4: User Story 2 — Assign and Remove Permissions on Roles (Priority: P2)

**Goal**: Allow project owners to set permissions when creating or updating roles via the API.

**Independent Test**: POST a new role with `permission_ids: ["git_commit", "git_read"]`, verify response contains matching `permissions`. PUT to change permissions, verify they are replaced. POST with invalid ID, verify 400 error.

### Tests for User Story 2

- [X] T014 [P] [US2] Add unit tests to `AgentRoleServiceSpec` for permission assignment: `addRole` with `permission_ids` stores and returns them, `updateRole` with `permission_ids` replaces all, invalid permission IDs return error, omitted `permission_ids` leaves permissions unchanged, in `control-plane/src/test/scala/com/orthanc/controlplane/service/AgentRoleServiceSpec.scala`

### Implementation for User Story 2

- [X] T015 [US2] Extend `AgentRoleService.addRole()` to accept `permissionIds: Option[List[String]]`, validate via `validatePermissionIds()`, insert associations, and include permissions in the response in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`
- [X] T016 [US2] Extend `AgentRoleService.updateRole()` to accept `permissionIds: Option[List[String]]`, delete+re-insert when provided (replace-all semantics), include permissions in the response in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`
- [X] T017 [US2] Update `AgentRoleEndpoints` to pass `permission_ids` from request to service for both `addRoleRoute` and `updateRoleRoute` in `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentRoleEndpoints.scala`
- [X] T018 [US2] Run `sbt compile` and `sbt test` to verify all backend compiles and existing + new tests pass

**Checkpoint**: Full permission CRUD via role API, validation of invalid IDs, all tests pass

---

## Phase 5: User Story 3 — Permission Display in UI (Priority: P3)

**Goal**: Display permission badges on role cards and provide a multi-select control in the role add/edit form.

**Independent Test**: Navigate to project detail page, expand Agent Roles — each seeded role card shows permission badges. Click Edit on a role, verify permission checkboxes appear with current permissions pre-checked. Toggle permissions, save, verify card updates.

### Implementation for User Story 3

- [X] T019 [P] [US3] Add `fetchPermissions(projectId)` function to `control-plane/src/main/resources/static/js/api.js` that calls `GET /api/v1/permissions`
- [X] T020 [US3] Extend `renderRoleCard()` to display permission badges (small colored badges below spawn targets, grouped by category) in `control-plane/src/main/resources/static/js/views/nodes.js`
- [X] T021 [US3] Add `populatePermissionCheckboxes(app, allPermissions, selectedPermissionIds)` function that renders grouped checkboxes for all 28 permissions (grouped by category) in `control-plane/src/main/resources/static/js/views/nodes.js`
- [X] T022 [US3] Extend `setupRoleForm()` and role save/edit handlers to include `permission_ids` in the add/update API calls, pre-select current permissions when editing, and collect selected checkboxes on save in `control-plane/src/main/resources/static/js/views/nodes.js`
- [X] T023 [US3] Fetch permission catalog once during `loadAiProviders()` init and pass to role rendering/form functions, update collapsible section max-height after permission badges are rendered in `control-plane/src/main/resources/static/js/views/nodes.js`
- [X] T024 [US3] Manual verification: navigate to project detail, verify permission badges on seeded role cards, edit a role to toggle permissions, verify card updates without page reload

**Checkpoint**: UI fully functional — permission badges visible, multi-select works, no page reload needed

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: E2E tests, compilation verification, cleanup

- [X] T025 [P] Add E2E test to `e2e/ai-providers.spec.ts`: verify `GET /api/v1/permissions` returns 28 entries, verify seeded role has expected permissions in response, verify creating a role with `permission_ids` works, verify invalid permission ID returns 400
- [X] T026 Run full `sbt test` and `npx playwright test e2e/ai-providers.spec.ts` to verify everything passes end-to-end
- [X] T027 Run quickstart.md validation scenarios manually or via script

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (migration must exist before repository methods)
- **US1 (Phase 3)**: Depends on Phase 2 — needs models + repository methods
- **US2 (Phase 4)**: Depends on Phase 3 — needs seeding + list logic in place
- **US3 (Phase 5)**: Depends on Phase 4 — needs full API (CRUD + permissions) before UI
- **Polish (Phase 6)**: Depends on all user stories complete

### Within Each User Story

- Tests written before implementation (TDD)
- Repository methods before service logic
- Service logic before endpoints
- Backend before frontend
- Compile + test verification at each checkpoint

### Parallel Opportunities

**Phase 1**: T001 and T002 are [P] — different files, no dependency
**Phase 2**: T003 and T005 are on different files and can partially overlap
**Phase 3**: T006 and T007 are [P] — different test files
**Phase 5**: T019 is [P] with T020 — different files (api.js vs nodes.js)
**Phase 6**: T025 is [P] — independent E2E test file

---

## Parallel Example: Phase 1

```bash
# These can run in parallel (different files):
Task T001: "Create Flyway migration V024__role_permissions.sql"
Task T002: "Create PermissionCatalog.scala"
```

## Parallel Example: Phase 3 Tests

```bash
# These can run in parallel (different test files):
Task T006: "PermissionCatalogSpec.scala"
Task T007: "AgentRoleServiceSpec permission seeding tests"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (migration + catalog object)
2. Complete Phase 2: Foundational (models + repository)
3. Complete Phase 3: User Story 1 (seeding + list + catalog endpoint)
4. **STOP and VALIDATE**: `sbt test` passes, API returns permissions
5. This alone delivers SC-001, SC-002, SC-005

### Incremental Delivery

1. Phase 1+2 → Foundation ready
2. Phase 3 (US1) → Catalog + seeding → Test → Deploy (MVP!)
3. Phase 4 (US2) → Permission assignment CRUD → Test → Deploy
4. Phase 5 (US3) → UI badges + form → Test → Deploy
5. Phase 6 → E2E + polish → Final deploy

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- The migration (T001) seeds the `platform_permissions` rows — application code only reads them
- Permission seeding in `seedDefaultRoles()` follows the existing spawn permission pattern (delete+re-insert, idempotent)
- UI permission checkboxes follow the exact same pattern as spawn target checkboxes
- `AgentRoleResponse.permissions` is `List[String]` (just IDs), not full objects — UI resolves display labels from the cached catalog
