# Tasks: Agent Role Management

**Input**: Design documents from `/specs/055-agent-roles/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/agent-roles-api.md, quickstart.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Database migration and shared model types

- [x] T001 Create Flyway migration V022 with `project_agent_roles` table (UUID PK, project_id FK CASCADE, label VARCHAR(100) UNIQUE per project, default_context TEXT CHECK <= 5000, updated_by FK, timestamps) and `project_ai_provider_roles` join table (provider_id FK CASCADE, role_id FK RESTRICT, composite PK) with indexes in `control-plane/src/main/resources/db/migration/V022__agent_roles.sql`
- [x] T002 [P] Create AgentRole model types: `AgentRoleEntity`, `AgentRoleResponse` (with provider_count), `AgentRoleSummary` (id + label), `AddAgentRoleRequest`, `UpdateAgentRoleRequest` with Circe encoders/decoders and Tapir schemas in `control-plane/src/main/scala/com/orthanc/controlplane/model/AgentRole.scala`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Repository layer for role CRUD — required before any user story

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T003 Create `AgentRoleRepository` with methods: `insert(projectId, label, defaultContext, updatedBy)`, `findByProjectId(projectId)` (sorted by label), `findById(id)`, `findByProjectIdAndLabel(projectId, label)`, `update(id, label, defaultContext, updatedBy)`, `delete(id)`, `countProvidersByRoleId(roleId)`, `findProviderLabelsByRoleId(roleId)` using ScalikeJDBC string-interpolated SQL in `control-plane/src/main/scala/com/orthanc/controlplane/repository/AgentRoleRepository.scala`

**Checkpoint**: Foundation ready — user story implementation can now begin

---

## Phase 3: User Story 1 — Define Agent Roles for a Project (Priority: P1) MVP

**Goal**: Users can create, list, edit, and delete project-scoped roles with optional default context. Deletion blocked when role is assigned to providers.

**Independent Test**: Create roles via UI and API, verify list/edit/delete, confirm duplicate label rejection and deletion protection.

### Implementation for User Story 1

- [x] T004 [US1] Implement `AgentRoleService` with methods: `addRole(accountId, projectId, tenantId, label, defaultContext, hasManageAnyProject)`, `listRoles(projectId, tenantId)`, `updateRole(accountId, projectId, roleId, tenantId, label, defaultContext, hasManageAnyProject)`, `deleteRole(accountId, projectId, roleId, tenantId, hasManageAnyProject)` — all returning `Either[String, ...]`, with validation (empty label, 100-char limit, 5000-char context limit, duplicate label), project ownership check, and audit entries (`agent_role_added`, `agent_role_updated`, `agent_role_removed`) in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`
- [x] T005 [US1] Implement `AgentRoleEndpoints` with Tapir endpoints: `POST /api/v1/projects/{pid}/agent-roles` (201), `GET .../agent-roles` (200), `PUT .../agent-roles/{rid}` (200), `DELETE .../agent-roles/{rid}` (204) — using `AuthEndpointSecurity.securedEndpoint`, project membership + ManageAnyProject authorization (same pattern as AiCredentialEndpoints), OpenAPI summary/tags in `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentRoleEndpoints.scala`
- [x] T006 [US1] Wire `AgentRoleService` and `AgentRoleEndpoints` in Main.scala: instantiate `AgentRoleService(agentRoleRepository, projectRepository, auditRepository)`, `AgentRoleEndpoints(agentRoleService, projectService, sessionManager, authorizationService)`, add endpoints and routes to the combined lists in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`
- [x] T007 [US1] Write `AgentRoleServiceSpec` with tests: create role, create with context, reject empty label, reject label > 100 chars, reject context > 5000 chars, reject duplicate label, list roles sorted alphabetically, update label, update context, clear context with empty string, reject duplicate label on update, delete unassigned role, reject delete of assigned role (listing provider names), audit entry on add/update/delete, cascade delete on project deletion in `control-plane/src/test/scala/com/orthanc/controlplane/service/AgentRoleServiceSpec.scala`
- [x] T008 [P] [US1] Add role CRUD API functions in `control-plane/src/main/resources/static/js/api.js`: `fetchAgentRoles(projectId)`, `addAgentRole(projectId, label, defaultContext)`, `updateAgentRole(projectId, roleId, label, defaultContext)`, `deleteAgentRole(projectId, roleId)` — following existing `fetchAiCredentials`/`addAiCredential` patterns
- [x] T009 [P] [US1] Add role badge and form CSS styles in `control-plane/src/main/resources/static/css/app.css`: `.role-badge` (small rounded pill with background), `.role-badge-list` (flex wrap container), `.role-context-preview` (truncated text), role form input styles consistent with existing `.repo-form-grid`
- [x] T010 [US1] Add Roles collapsible subsection to the AI Providers section in `control-plane/src/main/resources/static/js/views/nodes.js`: render between Credentials and Provider Configurations subsections; include role list (cards with label, truncated context, provider count, edit/delete buttons), add-role form (label input + context textarea + Save/Cancel), edit-role inline form, delete with confirmation, collapsed by default with `data-subsection="roles"` and localStorage persistence, update section max-height after mutations
- [x] T011 [US1] Compile backend (`sbt compile` + `sbt test`) and verify role CRUD works end-to-end: create/list/edit/delete roles via the new subsection

**Checkpoint**: Role CRUD is fully functional and independently testable

---

## Phase 4: User Story 2 — Assign Roles to AI Providers (Priority: P2)

**Goal**: Users can assign/remove roles to/from providers via multi-select on the provider add/edit form. Assignments persist and sync atomically.

**Independent Test**: Edit a provider, select roles from multi-select, save, verify badges appear and assignments persist across page reload.

### Implementation for User Story 2

- [x] T012 [US2] Add role assignment methods to `AgentRoleRepository`: `insertAssignment(providerId, roleId)`, `deleteAssignmentsByProvider(providerId)`, `findRolesByProviderId(providerId): List[AgentRoleSummary]`, `findRolesByProviderIds(providerIds): Map[UUID, List[AgentRoleSummary]]` (batch query for list endpoint efficiency), `validateRoleIds(projectId, roleIds): List[UUID]` (return valid IDs to check all exist) in `control-plane/src/main/scala/com/orthanc/controlplane/repository/AgentRoleRepository.scala`
- [x] T013 [P] [US2] Modify `AiProvider.scala` model types: add `role_ids: List[UUID] = List.empty` to `AddAiProviderRequest`, add `role_ids: Option[List[UUID]] = None` to `UpdateAiProviderRequest`, add `roles: List[AgentRoleSummary] = List.empty` to `AiProviderResponse`, add import for `AgentRoleSummary` in `control-plane/src/main/scala/com/orthanc/controlplane/model/AiProvider.scala`
- [x] T014 [US2] Modify `AiProviderRepository` to include roles in provider queries: update `findByProjectId` and `findById` to return roles via subquery or post-fetch from `AgentRoleRepository`; add `AiProviderWithCredentialAndRoles` or enrich existing `AiProviderWithCredential` with roles field in `control-plane/src/main/scala/com/orthanc/controlplane/repository/AiProviderRepository.scala`
- [x] T015 [US2] Modify `AiProviderService` to sync role assignments on add/update: in `addProvider` — after insert, insert assignments from `role_ids` within same transaction, validate all role IDs belong to project, create `agent_role_assignment_changed` audit entry; in `updateProvider` — if `role_ids` is `Some`, delete existing and re-insert, audit; update response construction to include roles in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`
- [x] T016 [US2] Add multi-select role picker to provider add/edit form in `control-plane/src/main/resources/static/js/views/nodes.js`: add a checkbox group or tag-picker populated from `fetchAgentRoles`, place after default model field in the provider form; on provider save, collect selected role IDs and include in add/update API call; on edit click, pre-select currently assigned roles; on "New provider" form, show available roles (empty selection by default)
- [x] T017 [US2] Update `AiProviderServiceSpec` to test role assignment: add provider with role_ids, verify roles in response; update provider roles, verify replacement; add provider with invalid role_id (wrong project), verify rejection; update provider with empty role_ids removes all assignments; assign same role to two different providers and verify both show it (FR-007); verify cascade delete of assignments when provider deleted in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`
- [x] T018 [US2] Compile backend (`sbt compile` + `sbt test`) and verify role assignment works end-to-end: assign roles via provider form, verify persistence and display

**Checkpoint**: Role assignment via provider form is fully functional

---

## Phase 5: User Story 3 — View Role Context on Provider Cards (Priority: P3)

**Goal**: Provider cards display assigned role badges with accessible context (expandable detail).

**Independent Test**: Assign a role with context to a provider, view the provider card, verify role badge is visible and context is accessible.

### Implementation for User Story 3

- [x] T019 [US3] Display role badges on provider cards in `renderAiCard` function: show `roles` from provider response as `.role-badge` pills; if roles list from the Roles subsection has context for a role, add expandable/tooltip detail showing the context text; handle empty roles gracefully (no badge area shown) in `control-plane/src/main/resources/static/js/views/nodes.js`

**Checkpoint**: All three user stories are independently functional

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: E2E tests and final verification

- [x] T020 Add E2E tests for agent roles in `e2e/ai-providers.spec.ts`: test role CRUD (create, list, edit, delete via API), test duplicate label rejection, test deletion blocked when assigned, test role assignment via provider add/update, test role badges visible on provider cards, test cascade delete (provider deletion preserves roles)
- [x] T021 Final compile and full test suite verification: run `sbt compile`, `sbt test`, and `npx playwright test` to confirm all existing and new tests pass

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup (T001, T002) — BLOCKS all user stories
- **US1 (Phase 3)**: Depends on Foundational (T003) — can start after Phase 2
- **US2 (Phase 4)**: Depends on US1 completion (T011) — extends repository, modifies provider model/service
- **US3 (Phase 5)**: Depends on US2 completion (T018) — needs role data on provider cards
- **Polish (Phase 6)**: Depends on all user stories complete

### Within Each User Story

- Models/repository before services
- Services before endpoints
- Backend before frontend
- Core implementation before integration/verification

### Parallel Opportunities

**Phase 1**: T001 and T002 can run in parallel (migration file vs. Scala model file)
**Phase 3 (US1)**: T008 (api.js) and T009 (app.css) can run in parallel with each other and with backend tasks
**Phase 4 (US2)**: T012 (repo assignment methods) and T013 (model type changes) can run in parallel

---

## Parallel Example: User Story 1

```text
# Sequential backend chain:
T004 (AgentRoleService) → T005 (AgentRoleEndpoints) → T006 (Main.scala wiring) → T007 (tests)

# Parallel frontend tasks (can start alongside backend):
T008 (api.js role CRUD functions)  ─┐
T009 (app.css role badge styles)   ─┤→ T010 (nodes.js Roles subsection UI)
                                      → T011 (compile + verify)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (migration + model types)
2. Complete Phase 2: Foundational (repository)
3. Complete Phase 3: User Story 1 (role CRUD backend + frontend)
4. **STOP and VALIDATE**: Test role CRUD independently
5. Commit and verify sbt test passes

### Incremental Delivery

1. Setup + Foundational → Repository ready
2. US1 (role CRUD) → Test independently → Commit (MVP!)
3. US2 (role assignment) → Test independently → Commit
4. US3 (role display) → Test independently → Commit
5. Polish (E2E tests) → Final verification → Commit
6. Each story adds value without breaking previous stories
