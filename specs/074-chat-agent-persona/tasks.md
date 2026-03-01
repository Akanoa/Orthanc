# Tasks: Chat Agent Personas

**Input**: Design documents from `specs/074-chat-agent-persona/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Database Migration)

**Purpose**: Add persona_name column to the database and define the persona name pool constant

- [X] T001 Create Flyway migration V029 adding persona_name column with backfill in `control-plane/src/main/resources/db/migration/V029__agent_role_persona_name.sql`: add nullable VARCHAR(50) column, backfill known labels (Analyst→Alice, Architect→Bruno, Designer→Diana, Merge Master→Marcus, Developer→Devon), set NOT NULL, add CHECK and UNIQUE(project_id, persona_name) constraints
- [X] T002 Define PersonaNames constant pool (26 names A-Z) in `control-plane/src/main/scala/com/orthanc/controlplane/service/RoleSeedDefinitions.scala`: add a `val personaNamePool: List[String]` with Alice through Zara, and a helper `def nextAvailableName(usedNames: Set[String]): Option[String]` that returns the first unused name from the pool

---

## Phase 2: Foundational (Backend Model & Repository)

**Purpose**: Core backend changes that ALL user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [X] T003 [P] Add `persona_name: String` field to `AgentRoleEntity` case class and `persona_name: String` to `AgentRoleResponse` in `control-plane/src/main/scala/com/orthanc/controlplane/model/AgentRole.scala`; add `persona_name: Option[String]` to `AddAgentRoleRequest` and `UpdateAgentRoleRequest`
- [X] T004 [P] Update all SQL queries in `control-plane/src/main/scala/com/orthanc/controlplane/repository/AgentRoleRepository.scala` to include persona_name: SELECT (findByProjectId, findById, findByProjectIdAndLabel), INSERT, UPDATE; add `findByProjectIdAndPersonaName(projectId, personaName)` method for uniqueness checks
- [X] T005 Update `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentRoleEndpoints.scala` to include persona_name in Tapir endpoint schemas for AddAgentRoleRequest, UpdateAgentRoleRequest, and AgentRoleResponse JSON codecs

**Checkpoint**: Backend model layer supports persona_name. Compile check: `sbt compile`

---

## Phase 3: User Story 1 — Agent Personas with Firstnames (Priority: P1)

**Goal**: Display agents as "Firstname (Role)" in the chat dropdown and messages, auto-assign persona names on role creation

**Independent Test**: Open chat view → dropdown shows "Alice (Analyst)" format; send message → agent response sender shows "Alice (Analyst)"

### Implementation for User Story 1

- [X] T006 [US1] Update `seedDefaultRoles()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/RoleSeedDefinitions.scala` to include persona_name for each seed role definition (Alice, Bruno, Diana, Marcus, Devon) and pass it through the insert call
- [X] T007 [US1] Update `addRole()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`: if persona_name provided in request, validate (non-empty, ≤50 chars, unique in project via findByProjectIdAndPersonaName); if omitted, call `nextAvailableName()` with existing project persona names; pass persona_name to repository insert
- [X] T008 [US1] Update `listRoles()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala` to include persona_name in AgentRoleResponse construction (already flows from entity if T003/T004 done)
- [X] T009 [US1] Update `sendMessage()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatService.scala` to use `s"${role.personaName} (${role.label})"` as sender_name for agent messages instead of just role.label
- [X] T010 [US1] Update chat dropdown rendering in `control-plane/src/main/resources/static/js/views/chat.js`: change `loadAgentRoles()` to display `${r.persona_name} (${r.label})` in option text; update avatar to use first 2 letters of persona_name; update agent select change handler to use persona format
- [X] T011 [US1] Update `appendMessage()` in `control-plane/src/main/resources/static/js/views/chat.js`: agent messages already display `sender_name` from server — verify no hardcoded role label references remain; update the streaming message accumulation to use persona format from the role data
- [X] T012 [US1] Compile and run tests: `sbt compile` then `sbt test` to verify no regressions

**Checkpoint**: Chat dropdown and messages show "Firstname (Role)" format. Seeded defaults work.

---

## Phase 4: User Story 2 — Provider Selector (Priority: P2)

**Goal**: Allow users to select a specific AI provider for a role that has multiple providers linked

**Independent Test**: Link 2 providers to a role → provider selector dropdown appears → select non-default → message routed through selected provider

### Implementation for User Story 2

- [X] T013 [P] [US2] Add `findAllByRoleId(projectId, roleId)` method to `control-plane/src/main/scala/com/orthanc/controlplane/repository/AiProviderRepository.scala`: query project_ai_providers JOIN project_ai_provider_roles WHERE role_id = roleId, returning List of (id, label, provider_type, default_model)
- [X] T014 [P] [US2] Create response case class `RoleProviderSummary(id: UUID, label: String, provider_type: String, default_model: String)` in `control-plane/src/main/scala/com/orthanc/controlplane/model/AgentRole.scala`
- [X] T015 [US2] Add endpoint `GET /api/v1/projects/{project_id}/agent-roles/{role_id}/providers` in `control-plane/src/main/scala/com/orthanc/controlplane/api/AgentRoleEndpoints.scala` returning List[RoleProviderSummary]; implement handler in AgentRoleService that calls the new repository method
- [X] T016 [US2] Add optional `provider_id` query parameter to the sendMessage endpoint in `control-plane/src/main/scala/com/orthanc/controlplane/api/ChatEndpoints.scala`; pass through to ChatService.sendMessage
- [X] T017 [US2] Update `sendMessage()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatService.scala`: when provider_id is Some, query `findByRoleId` with that specific provider instead of the default; validate provider is linked to the role (return 400 if not)
- [X] T018 [US2] Add `listProvidersForRole(projectId, roleId)` API function in `control-plane/src/main/resources/static/js/api.js`: `GET /api/v1/projects/${projectId}/agent-roles/${roleId}/providers`; update `sendMessage()` to accept optional `providerId` and append as query parameter
- [X] T019 [US2] Add provider selector dropdown to chat view in `control-plane/src/main/resources/static/js/views/chat.js`: insert secondary `<select>` below agent select; populate on role change by calling `listProvidersForRole()`; show only when provider_count >= 2; first option "Default"; store selection in localStorage key `orthanc_provider_${projectId}_${roleId}`; pass selected provider_id to sendMessage()
- [X] T020 [US2] Add provider indicator label in `control-plane/src/main/resources/static/js/views/chat.js`: when non-default provider selected, display small label showing provider name below agent select (FR-012)
- [X] T021 [US2] Compile and run tests: `sbt compile` then `sbt test`

**Checkpoint**: Provider selector appears for multi-provider roles, selection routes messages correctly, persists in localStorage

---

## Phase 5: User Story 3 — Editable Persona Names (Priority: P3)

**Goal**: Allow users to rename agent persona firstnames via role editing

**Independent Test**: Edit role → change persona name → chat dropdown shows updated name; try duplicate → error

### Implementation for User Story 3

- [X] T022 [US3] Update `updateRole()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AgentRoleService.scala`: handle persona_name in update request — if provided, validate (non-empty, ≤50 chars, unique in project excluding current role); pass to repository update
- [X] T023 [US3] Update role edit form in the frontend (agent roles management view) to include a persona name input field; pre-populate with current persona_name from the role data; submit persona_name in the PUT request body
- [X] T024 [US3] Display validation errors for persona name conflicts (409 response) and invalid names (400 response) in the role edit form

**Checkpoint**: Persona names editable from role management, uniqueness enforced, changes reflected in chat

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final verification and cleanup

- [X] T025 Run `cargo fmt` on any Rust files modified (if applicable)
- [X] T026 Run full test suite: `sbt test` for backend, verify all existing tests pass
- [X] T027 Manual verification against quickstart.md scenarios (5 verification scenarios)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (migration must exist before entity changes)
- **User Story 1 (Phase 3)**: Depends on Phase 2 (model/repository must support persona_name)
- **User Story 2 (Phase 4)**: Depends on Phase 2 only — can run in parallel with US1
- **User Story 3 (Phase 5)**: Depends on Phase 3 (US1 must land first — persona names must exist before editing)
- **Polish (Phase 6)**: Depends on all desired user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Can start after Foundational (Phase 2) — No dependencies on other stories
- **User Story 2 (P2)**: Can start after Foundational (Phase 2) — Independent of US1 (provider selector doesn't depend on persona names)
- **User Story 3 (P3)**: Depends on US1 completion — editing persona names requires they exist first

### Within Each User Story

- Models/repository before services
- Services before endpoints
- Backend before frontend
- Core implementation before integration

### Parallel Opportunities

- T003 and T004 can run in parallel (different files: model vs repository)
- T013 and T014 can run in parallel (different files: repository vs model)
- US1 and US2 can proceed in parallel after Phase 2 (independent functionality)
- Frontend tasks within each story depend on backend being complete

---

## Parallel Example: User Story 2

```
# These can run in parallel (different files):
T013: Add findAllByRoleId to AiProviderRepository.scala
T014: Create RoleProviderSummary in AgentRole.scala

# Then sequentially:
T015: Add endpoint (depends on T013 + T014)
T016: Add provider_id param to ChatEndpoints (independent of T015)
T017: Update ChatService (depends on T016)
T018: Update api.js (depends on T15 backend being deployed)
T19-T20: Update chat.js (depends on T018)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Migration (T001-T002)
2. Complete Phase 2: Model + Repository (T003-T005)
3. Complete Phase 3: US1 — Personas (T006-T012)
4. **STOP and VALIDATE**: Dropdown shows "Alice (Analyst)", messages show persona sender
5. Deploy/demo if ready

### Incremental Delivery

1. Phase 1 + 2 → Foundation ready
2. Add US1 (personas) → Test → Deploy (MVP!)
3. Add US2 (provider selector) → Test → Deploy
4. Add US3 (editable names) → Test → Deploy
5. Each story adds value without breaking previous stories

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- No Rust changes in this feature — purely Scala backend + JS frontend
- T025 (cargo fmt) is a no-op for this feature but included per constitution
- Existing sbt tests in AgentRoleServiceSpec should be updated if persona_name causes compilation failures
