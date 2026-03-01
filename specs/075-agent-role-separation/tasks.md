# Tasks: Agent-Role Separation

**Input**: Design documents from `specs/075-agent-role-separation/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Database Migration)

**Purpose**: Create the `project_agents` table, migrate existing data, update conversations, and remove obsolete structures

- [x] T001 Create Flyway migration V030 in `control-plane/src/main/resources/db/migration/V030__agent_role_separation.sql` (follows data-model.md 11-step plan): (1) CREATE `project_agents` table with id, project_id, role_id (CASCADE), provider_id (RESTRICT), persona_name, created_by, created_at, updated_at, UNIQUE(project_id, persona_name); (2) ADD indexes on project_id, role_id, provider_id; (3) INSERT agents from `project_ai_provider_roles` JOIN `project_agent_roles` using role's persona_name for first provider per role, auto-assign sequential names for additional providers; (4) ADD nullable `agent_id` column to `project_conversations`; (5) UPDATE conversations SET agent_id from matching agent (same role_id, same project); (6) DELETE orphaned conversations whose role has no agents (no provider was linked); (7) ALTER agent_id SET NOT NULL; (8) DROP constraint uq_conversation_project_role; (9) DROP column role_id from `project_conversations`, ADD constraint uq_conversation_project_agent; (10) DROP persona_name, uq_project_agent_roles_persona_name, chk_persona_name_not_empty from `project_agent_roles`; (11) DROP TABLE `project_ai_provider_roles`

---

## Phase 2: Foundational (Backend Model & Repository)

**Purpose**: Core backend entities and data access that ALL user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T002 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/Agent.scala`: define `AgentEntity(id, projectId, roleId, providerId, personaName, createdBy, createdAt, updatedAt)`, `AgentResponse(id, project_id, role_id, role_label, provider_id, provider_label, persona_name, created_at, updated_at)`, `CreateAgentRequest(role_id, provider_id, persona_name: Option[String])`, `UpdateAgentRequest(persona_name: String)`; add Circe codecs and Tapir schemas
- [x] T003 [P] Update `control-plane/src/main/scala/com/orthanc/controlplane/repository/AgentRoleRepository.scala`: remove `personaName` parameter from `insert()` and `update()` methods; remove `persona_name` from all SELECT queries and `toEntity()` mapping; remove `findByProjectIdAndPersonaName()` method
- [x] T004 [P] Update `control-plane/src/main/scala/com/orthanc/controlplane/repository/AiProviderRepository.scala`: remove `findByRoleId()`, `findByRoleIdAndProviderId()`, `findAllByRoleId()` methods; add `findAgentLabelsByProviderId(providerId): List[String]` that queries `project_agents` for agents referencing this provider
- [x] T005 [P] Update `control-plane/src/main/scala/com/orthanc/controlplane/repository/ConversationRepository.scala`: rename `findByProjectAndRole(projectId, roleId)` to `findByProjectAndAgent(projectId, agentId)`; update `findOrCreate(projectId, roleId, accountId)` signature to `findOrCreate(projectId, agentId, accountId)`; update all SQL to use `agent_id` instead of `role_id`
- [x] T006 Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/AgentRepository.scala`: implement `insert(projectId, roleId, providerId, personaName, createdBy)`, `findByProjectId(projectId): List[AgentEntity]`, `findById(id): Option[AgentEntity]`, `findByProjectIdAndPersonaName(projectId, personaName): Option[AgentEntity]`, `findByRoleId(roleId): List[AgentEntity]`, `findByProviderId(providerId): List[AgentEntity]`, `update(id, personaName): Int`, `delete(id): Int`; include `toEntity()` helper

**Checkpoint**: Data layer supports agents. Compile check: `sbt compile`

---

## Phase 3: User Story 1 — Chat with Agents Instead of Roles (Priority: P1)

**Goal**: Chat dropdown lists agents (not roles), SSE streams key on agentId, conversations belong to agents

**Independent Test**: Open chat → dropdown shows agents as "Firstname (Role)" → selecting one loads conversation → sending message works through agent's provider

### Implementation for User Story 1

- [x] T007 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentService.scala`: implement `createAgent(accountId, projectId, roleId, providerId, personaName: Option[String])` with persona name validation (1-50 chars, unique per project, auto-assign from pool if omitted), `listAgents(projectId): List[AgentResponse]` joining role and provider labels, `getAgent(agentId): Option[AgentResponse]`, `updateAgent(accountId, projectId, agentId, personaName)` with uniqueness check, `deleteAgent(accountId, projectId, agentId)` with authorization check
- [x] T008 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatService.scala`: change `sendMessage(accountId, displayName, projectId, roleId, content, providerId)` to `sendMessage(accountId, displayName, projectId, agentId, content)`; resolve role, provider, and permissions from agent entity via `AgentRepository.findById` + `AgentRoleRepository.findById` + `AiProviderRepository.findById`; remove `providerId` parameter; change `getMessages(projectId, roleId, ...)` to `getMessages(projectId, agentId, ...)`; update `roleName` to use agent's personaName + role label; update all `chatStreamManager.publish` calls from roleId to agentId; update `routeThroughNode` and `routeDirectly` signatures
- [x] T009 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatNodeManager.scala`: rename `ActiveTask.roleId` field to `agentId`; rename `ActiveTask.roleName` to `agentName`; update `assignTask` signature from `(projectId, roleId, roleName, taskId, assignment)` to `(projectId, agentId, agentName, taskId, assignment)`; update all internal references
- [x] T010 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatStreamManager.scala`: change subscriber key comment and log messages from `role` to `agent`; parameter names from `roleId` to `agentId` in `subscribe()`, `publish()`, `unsubscribe()`
- [x] T011 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/grpc/ChatExecutionServiceImpl.scala`: update all `task.roleId` references to `task.agentId` in `handleToken`, `handleComplete`, `handleError`, and orphaned task cleanup; update `task.roleName` to `task.agentName`
- [x] T012 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentEndpoints.scala`: define Tapir endpoints and routes for POST /agents (create), GET /agents (list), PUT /agents/{agentId} (update), DELETE /agents/{agentId} (delete); use session cookie auth + project ownership check; wire to AgentService; handle 400/404/409 errors
- [x] T013 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/api/ChatEndpoints.scala`: change URL paths from `/chat/{roleId}/messages` and `/chat/{roleId}/events` to `/chat/{agentId}/messages` and `/chat/{agentId}/events`; rename path parameter bindings; remove `provider_id` query parameter from sendMessage; update route handler to pass agentId
- [x] T014 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentRoleEndpoints.scala`: remove `listRoleProvidersEndpoint` and `listRoleProvidersRoute`; remove `aiProviderRepository` constructor parameter; remove `RoleProviderSummary` import; update `addRoleRoute` and `updateRoleRoute` to remove `persona_name` handling
- [x] T015 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/RoleSeedDefinitions.scala`: remove `personaName` field from `RoleSeed` case class; remove persona names from seed definitions; keep `personaNamePool` and `nextAvailableName()` in RoleSeedDefinitions (AgentService imports and calls these for agent auto-naming)
- [x] T016 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/model/AgentRole.scala`: remove `personaName` from `AgentRoleEntity`; remove `persona_name` from `AgentRoleResponse`, `AddAgentRoleRequest`, `UpdateAgentRoleRequest`; remove `RoleProviderSummary` case class and its codecs
- [x] T017 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`: wire `AgentEndpoints` with dependencies (agentService, projectService, sessionManager, authorizationService); add routes to the route composition; remove `aiProviderRepository` from `AgentRoleEndpoints` constructor
- [x] T018 [US1] Update `control-plane/src/main/resources/static/js/api.js`: add `listAgents(projectId)`, `createAgent(projectId, roleId, providerId, personaName)`, `updateAgent(projectId, agentId, personaName)`, `deleteAgent(projectId, agentId)`; update `sendMessage(projectId, agentId, content)` to use agentId URL (remove providerId param); update `getMessages(projectId, agentId, ...)` to use agentId URL; remove `listProvidersForRole()`
- [x] T019 [US1] Update `control-plane/src/main/resources/static/js/views/chat.js`: replace `loadAgentRoles()` with `loadAgents()` calling `listAgents(projectId)`; dropdown options use agent data (`persona_name (role_label)`); remove provider selector HTML, CSS references, and `loadProviders()` function; remove `currentProviderId` state; update `handleSend()` to use `sendMessage(projectId, currentAgent, content)`; update SSE subscription to use agentId; update streaming bubble to use agent persona name
- [x] T020 [US1] Create `control-plane/src/test/scala/com/orthanc/controlplane/repository/AgentRepositorySpec.scala`: test `insert`, `findByProjectId`, `findById`, `findByProjectIdAndPersonaName`, `findByRoleId`, `findByProviderId`, `update`, `delete`; verify uniqueness constraint on (project_id, persona_name); verify cascade on role deletion and restrict on provider deletion
- [x] T021 [US1] Create `control-plane/src/test/scala/com/orthanc/controlplane/service/AgentServiceSpec.scala`: test `createAgent` (with/without persona name, auto-assign from pool, uniqueness violation, invalid name length), `listAgents` (joins role+provider labels), `getAgent`, `updateAgent` (uniqueness check), `deleteAgent` (authorization check); mock AgentRepository, AgentRoleRepository, AiProviderRepository
- [x] T022 [US1] Create `control-plane/src/test/scala/com/orthanc/controlplane/api/AgentEndpointsSpec.scala`: test POST /agents (201, 400, 404, 409), GET /agents (200), PUT /agents/{id} (200, 400, 404, 409), DELETE /agents/{id} (204, 404); verify session auth required; verify project ownership check
- [x] T023 [US1] Update all test files for roleId → agentId changes: `AgentRoleServiceSpec.scala` (remove persona_name from addRole/updateRole calls), `AiProviderServiceSpec.scala` (remove persona from role inserts), `ChatServiceSpec.scala` (agentId params, create agent fixtures), `ChatEndpointsSpec.scala` (agentId URLs, agent fixtures), `ChatExecutionServiceSpec.scala` (agentId in ActiveTask/assignTask), `ConversationRepositorySpec.scala` (agentId), `ConversationMessageRepositorySpec.scala` (agentId); update all `agentRoleRepository.insert()` calls to remove persona_name parameter
- [x] T024 [US1] Compile and run tests: `sbt compile` then `sbt test` to verify no regressions

**Checkpoint**: Chat view shows agents, SSE streams work, conversations belong to agents. Migration preserves data.

---

## Phase 4: User Story 2 — Create Agent from Chat (Priority: P2)

**Goal**: "+ Create Agent" option in chat dropdown opens dialog to spawn agents on-the-fly

**Independent Test**: Chat dropdown → select "+ Create Agent" → pick role + provider → submit → agent created and selected

### Implementation for User Story 2

- [x] T025 [US2] Add "+ Create Agent" option to chat dropdown in `control-plane/src/main/resources/static/js/views/chat.js`: append a special `<option value="__create__">+ Create Agent...</option>` as the last dropdown item; add change handler that opens create dialog when selected (revert dropdown to previous selection)
- [x] T026 [US2] Create agent creation dialog in `control-plane/src/main/resources/static/js/views/chat.js`: add modal overlay HTML with role selector (populated from `listAgentRoles`), provider selector (populated from `listAiProviders`), optional persona name input, Create/Cancel buttons; on submit call `createAgent()` API; on success reload agent list and select new agent; on error show validation message; handle empty state (no roles or no providers → show guidance message)
- [x] T027 [US2] Add CSS for create agent dialog in `control-plane/src/main/resources/static/css/app.css`: modal overlay, dialog card, form layout, button styles consistent with existing wizard styling
- [x] T028 [US2] Compile and verify: `sbt compile` then manual browser test of dialog flow

**Checkpoint**: Users can create agents from chat view without navigating to settings.

---

## Phase 5: User Story 3 — Manage Agents in Project Settings (Priority: P3)

**Goal**: View, edit, and delete agents in project settings; cascade role deletion; block provider deletion

**Independent Test**: Settings → agents section shows list → edit persona name → delete agent → role cascade delete with confirmation

### Implementation for User Story 3

- [x] T029 [US3] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`: modify `deleteRole()` to check for dependent agents via `AgentRepository.findByRoleId()`; if agents exist and `confirm=false`, return `Right` with dependents list; if `confirm=true`, delete role (CASCADE handles agents+conversations); add `confirm: Boolean = false` parameter
- [x] T030 [US3] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: modify `deleteProvider()` to check for dependent agents via `AiProviderRepository.findAgentLabelsByProviderId()`; if agents exist, return `Left` with error listing agent names
- [x] T031 [US3] Update `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentRoleEndpoints.scala`: add optional `confirm` query parameter to delete endpoint; return 200 with dependents JSON when confirm is needed; return 204 when deletion completes
- [x] T032 [US3] Add agents management section to `control-plane/src/main/resources/static/js/views/nodes.js`: add "Agents" section below roles listing agent cards with persona name, role label, provider label, Edit/Delete buttons; Edit opens inline form for persona name; Delete calls `deleteAgent()` with confirmation; role card remove button shows cascade confirmation when agents exist
- [x] T033 [US3] Update provider deletion in `control-plane/src/main/resources/static/js/views/nodes.js`: handle 409 error from provider deletion showing dependent agents list in error message
- [x] T034 [US3] Compile and run tests: `sbt compile` then `sbt test`

**Checkpoint**: Full agent lifecycle manageable from settings. Role/provider deletion properly guarded.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final verification and cleanup

- [x] T035 Run `cargo fmt` on any Rust files modified (no-op for this feature — Scala/JS only)
- [x] T036 Run full test suite: `sbt test` for backend, verify all existing tests pass
- [x] T037 Manual verification against quickstart.md scenarios (10 verification scenarios)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (migration must exist before entity changes)
- **User Story 1 (Phase 3)**: Depends on Phase 2 (model/repository must support agents)
- **User Story 2 (Phase 4)**: Depends on Phase 3 (US1 must land — agent CRUD and chat must work before create dialog)
- **User Story 3 (Phase 5)**: Depends on Phase 3 (US1 must land — agent entity must exist before settings management)
- **Polish (Phase 6)**: Depends on all desired user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Can start after Foundational (Phase 2) — foundational model change
- **User Story 2 (P2)**: Depends on US1 — create dialog needs agent CRUD endpoints and chat integration
- **User Story 3 (P3)**: Depends on US1 — settings management needs agent entity and endpoints; can run in parallel with US2

### Within Each User Story

- Models/repository before services
- Services before endpoints
- Backend before frontend
- Core implementation before integration

### Parallel Opportunities

- T002, T003, T004, T005 can run in parallel (different files: model, role repo, provider repo, conversation repo)
- US2 and US3 can proceed in parallel after US1 (independent functionality)
- Frontend tasks within each story depend on backend being complete

---

## Parallel Example: Phase 2 (Foundational)

```
# These can run in parallel (different files):
T002: Create Agent.scala model
T003: Update AgentRoleRepository (remove persona)
T004: Update AiProviderRepository (remove role queries)
T005: Update ConversationRepository (role_id → agent_id)

# Then sequentially:
T006: Create AgentRepository (depends on T002 — imports AgentEntity)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Migration (T001)
2. Complete Phase 2: Model + Repository (T002-T006)
3. Complete Phase 3: US1 — Agents in Chat (T007-T024)
4. **STOP and VALIDATE**: Dropdown shows agents, messages work, SSE streams work
5. Deploy/demo if ready

### Incremental Delivery

1. Phase 1 + 2 → Foundation ready
2. Add US1 (agents in chat) → Test → Deploy (MVP!)
3. Add US2 (create dialog) → Test → Deploy
4. Add US3 (settings management) → Test → Deploy
5. Each story adds value without breaking previous stories

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- No Rust changes in this feature — purely Scala backend + JS frontend
- T035 (cargo fmt) is a no-op for this feature but included per constitution
- This feature supersedes parts of 074-chat-agent-persona (persona_name moves from role to agent, provider selector removed)
- Existing `personaNamePool` and `nextAvailableName()` in RoleSeedDefinitions.scala are reused by AgentService for auto-naming
