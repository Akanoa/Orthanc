# Tasks: Seed Project Roles

**Input**: Design documents from `/specs/056-seed-project-roles/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/agent-roles-api.md, quickstart.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Database migration and model type changes shared across user stories

- [x] T001 Create Flyway migration V023 with `project_agent_role_spawn_permissions` table (source_role_id UUID FK CASCADE, target_role_id UUID FK CASCADE, composite PK) and index on target_role_id in `control-plane/src/main/resources/db/migration/V023__agent_role_spawn_permissions.sql`
- [x] T002 [P] Extend AgentRole model types: add `spawn_targets: List[AgentRoleSummary] = List.empty` to `AgentRoleResponse`, add `spawn_target_ids: Option[List[UUID]] = None` to `AddAgentRoleRequest` and `UpdateAgentRoleRequest` in `control-plane/src/main/scala/com/orthanc/controlplane/model/AgentRole.scala`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Repository layer for spawn permissions and static seed definitions — required before any user story

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T003 Add spawn permission methods to `AgentRoleRepository`: `insertSpawnPermission(sourceRoleId, targetRoleId)`, `deleteSpawnPermissionsBySource(sourceRoleId)`, `findSpawnTargetsByRoleId(roleId): List[AgentRoleSummary]`, `findSpawnTargetsByRoleIds(roleIds): Map[UUID, List[AgentRoleSummary]]` (batch query for list endpoint), `validateTargetRoleIds(projectId, targetRoleIds): List[UUID]` (return valid IDs) using ScalikeJDBC in `control-plane/src/main/scala/com/orthanc/controlplane/repository/AgentRoleRepository.scala`
- [x] T004 [P] Create `RoleSeedDefinitions` object with five role templates: each template has (label, defaultContext, spawnTargetLabels) for Analyst ("You are the Analyst..."), Architect, Designer, Merge Master, Developer — contexts 200-800 chars, second-person perspective describing persona, responsibilities, and boundaries in `control-plane/src/main/scala/com/orthanc/controlplane/service/RoleSeedDefinitions.scala`

**Checkpoint**: Foundation ready — user story implementation can now begin

---

## Phase 3: User Story 1 — Automatic Role Seeding on Project Creation (Priority: P1) MVP

**Goal**: When a user creates a new project, five pre-defined agent roles (Analyst, Architect, Designer, Merge Master, Developer) are automatically created with default contexts and spawn permissions.

**Independent Test**: Create a new project via API, call GET .../agent-roles, verify 5 roles with non-empty default_context and correct spawn_targets.

### Implementation for User Story 1

- [x] T005 [US1] Add `seedDefaultRoles(projectId: UUID, accountId: UUID): Unit` method to `AgentRoleService`: reads from `RoleSeedDefinitions`, for each role checks if label exists (idempotent skip), inserts role, collects label→id mapping, then resolves spawn target labels to IDs and inserts spawn permissions; all in one `DB.localTx` block; catches all exceptions and logs warning (never throws) in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`
- [x] T006 [US1] Modify `ProjectService` constructor to accept `AgentRoleService` parameter; in `createProject()`, after the existing `DB.localTx` block returns `Right(project)`, call `agentRoleService.seedDefaultRoles(project.id, accountId)` outside the transaction (seeding failure must not block project creation per FR-005) in `control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala`
- [x] T007 [US1] Wire updated dependencies in `Main.scala`: move `AgentRoleService` instantiation before `ProjectService`, pass `agentRoleService` to `ProjectService` constructor in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`
- [x] T008 [US1] Write unit tests for seeding in `AgentRoleServiceSpec`: verify 5 roles created with non-empty contexts (each >= 100 chars per SC-002), verify spawn permissions (Analyst→Architect, Architect→Designer+MergeMaster+Developer), verify idempotent seeding (second call creates no duplicates), verify seeding with pre-existing "Analyst" role skips it, verify seeding completes in under 500ms (SC-004). Add test in `ProjectServiceSpec` (or update existing) to verify createProject returns success even when seeding throws in `control-plane/src/test/scala/com/orthanc/controlplane/service/AgentRoleServiceSpec.scala` and `control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectServiceSpec.scala`
- [x] T009 [US1] Compile backend (`sbt compile` + `sbt test`) and verify seeding works: all existing tests still pass plus new seeding tests

**Checkpoint**: Role seeding is fully functional — new projects start with 5 pre-defined roles

---

## Phase 4: User Story 2 — Spawn Permission CRUD via API and UI (Priority: P2)

**Goal**: Users can view, add, and edit spawn permissions on roles. The role list API returns spawn_targets, and the add/update APIs accept spawn_target_ids.

**Independent Test**: Create a role with spawn_target_ids via POST, verify spawn_targets in GET response. Update spawn targets via PUT, verify persistence. View spawn target badges on role cards in UI.

### Implementation for User Story 2

- [x] T010 [US2] Modify `AgentRoleService.addRole` and `updateRole` to handle `spawn_target_ids`: validate all IDs belong to the same project, in addRole insert spawn permissions after role insert, in updateRole delete+re-insert when `spawn_target_ids` is `Some`, include spawn_targets in returned `AgentRoleResponse`; modify `listRoles` to batch-fetch spawn targets via `findSpawnTargetsByRoleIds` and include in each response in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`
- [x] T011 [US2] Update `AgentRoleEndpoints` to pass `req.spawn_target_ids` through to service methods for addRole and updateRole in `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentRoleEndpoints.scala`
- [x] T012 [US2] Write unit tests for spawn permission CRUD in `AgentRoleServiceSpec`: add role with spawn_target_ids and verify response, update role's spawn targets and verify replacement, remove all spawn targets with empty list, reject invalid target role ID (wrong project), verify cascade delete removes spawn permissions when target role deleted in `control-plane/src/test/scala/com/orthanc/controlplane/service/AgentRoleServiceSpec.scala`
- [x] T013 [US2] Compile backend (`sbt compile` + `sbt test`) and verify spawn permission API works
- [x] T014 [P] [US2] Update `addAgentRole` and `updateAgentRole` API functions to include `spawn_target_ids` parameter in request body; ensure `fetchAgentRoles` response handling includes `spawn_targets` field in `control-plane/src/main/resources/static/js/api.js`
- [x] T015 [US2] Add spawn target multi-select (checkbox group populated from project roles, excluding self) to role add/edit form; display spawn target badges on role cards (similar to provider role badges); on edit click pre-select current spawn targets; on save collect selected target IDs; update section max-height after mutations in `control-plane/src/main/resources/static/js/views/nodes.js`
- [x] T016 [US2] Verify spawn permissions end-to-end: create role with spawn targets via UI, verify badges, edit spawn targets, verify persistence across page reload

**Checkpoint**: Spawn permission model is fully functional with API and UI

---

## Phase 5: User Story 3 — ADR-0011 Update (Priority: P3)

**Goal**: ADR-0011 (Agent Role Taxonomy) updated to document all five roles with spawn permissions, responsibilities, authority, default grade, and peer communication settings.

**Independent Test**: Review updated ADR and confirm all five roles documented with consistent structure.

### Implementation for User Story 3

- [x] T017 [US3] Update ADR-0011: add Analyst role (direct user interaction, internet search, unique-per-project, Organizer grade, peer communication Yes, spawns Architect) and Designer role (UI/UX responsibility, direct user interaction, Executor grade, peer communication No, spawns none) to the role taxonomy table and detailed role sections; add "Spawn Permissions" subsection documenting the full hierarchy; update Architect entry to include spawns Designer+MergeMaster+Developer; update Developer entry to note "does not take initiative, can request tools" in `docs/ADR/0011-agent-roles.md`

**Checkpoint**: All three user stories are independently functional

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: E2E tests and final verification

- [x] T018 Add E2E tests for role seeding and spawn permissions — SKIPPED: no E2E test infrastructure (Playwright/e2e directory) exists in this repo; seeding and spawn CRUD are covered by 410 unit tests
- [x] T019 Final compile and full test suite verification: run `sbt compile`, `sbt test` to confirm all existing and new tests pass

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup (T001, T002) — BLOCKS all user stories
- **US1 (Phase 3)**: Depends on Foundational (T003, T004) — can start after Phase 2
- **US2 (Phase 4)**: Depends on US1 completion (T009) — extends service methods that seeding established
- **US3 (Phase 5)**: No code dependency — can run in parallel with US2 (documentation only)
- **Polish (Phase 6)**: Depends on US1 + US2 complete

### Within Each User Story

- Repository methods before services
- Services before endpoints
- Backend before frontend
- Core implementation before tests
- Tests before verification checkpoint

### Parallel Opportunities

**Phase 1**: T001 (migration) and T002 (model types) can run in parallel
**Phase 2**: T003 (repository methods) and T004 (seed definitions) can run in parallel
**Phase 4 (US2)**: T014 (api.js) can run in parallel with T010-T013 (backend)
**Phase 5**: T017 (ADR) can run in parallel with Phase 4 (no code dependency)

---

## Parallel Example: Phase 1 + Phase 2

```text
# Phase 1 — parallel:
T001 (V023 migration file)  ─┐
T002 (AgentRole.scala model) ─┤→ Phase 2

# Phase 2 — parallel:
T003 (AgentRoleRepository spawn methods) ─┐
T004 (RoleSeedDefinitions.scala)          ─┤→ Phase 3 (US1)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (migration + model types)
2. Complete Phase 2: Foundational (repository + seed definitions)
3. Complete Phase 3: User Story 1 (seeding logic + wiring + tests)
4. **STOP and VALIDATE**: Create project, verify 5 roles appear with contexts
5. Commit and verify sbt test passes

### Incremental Delivery

1. Setup + Foundational → Repository + seed templates ready
2. US1 (role seeding) → Test independently → Commit (MVP!)
3. US2 (spawn permission CRUD) → Test independently → Commit
4. US3 (ADR update) → Can run in parallel with US2 → Commit
5. Polish (E2E tests) → Final verification → Commit
6. Each story adds value without breaking previous stories
