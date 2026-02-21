# Tasks: AI Provider Credentials

**Input**: Design documents from `/specs/050-ai-provider-credentials/`
**Prerequisites**: plan.md (required), spec.md (required), data-model.md, contracts/, research.md, quickstart.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4, US5)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Database schema and Scala model definitions

- [x] T001 Create Flyway migration `control-plane/src/main/resources/db/migration/V020__project_ai_providers.sql` with `project_ai_providers` table per data-model.md: columns (id UUID PK, project_id UUID FK CASCADE, label VARCHAR(100), provider_type VARCHAR(50), endpoint_url VARCHAR(2048), encrypted_api_key BYTEA, default_model VARCHAR(255), updated_by UUID FK, created_at TIMESTAMPTZ, updated_at TIMESTAMPTZ), unique constraint on (project_id, label), CHECK constraints on provider_type and endpoint_url not empty, index on project_id.
- [x] T002 Create model file `control-plane/src/main/scala/com/orthanc/controlplane/model/AiProvider.scala` with all case classes from data-model.md: `AiProviderEntity`, `AiProviderRow`, `AiProviderResponse`, `AddAiProviderRequest`, `UpdateAiProviderRequest`, `TestConnectionResponse`, `ListModelsResponse`. Include Circe JSON codecs (encoder/decoder) for all request/response types. Follow the exact pattern from `ProjectRepository.scala`.

**Checkpoint**: Migration and models ready. `sbt compile` passes.

---

## Phase 2: Foundational

**Purpose**: Database access layer, service skeleton, endpoint registration, and API client — blocks all user stories

- [x] T003 Create repository `control-plane/src/main/scala/com/orthanc/controlplane/repository/AiProviderRepository.scala` with ScalikeJDBC methods: `insert(projectId, label, providerType, endpointUrl, encryptedApiKey, defaultModel, updatedBy)`, `findByProjectId(projectId)`, `findById(id)`, `findByProjectIdAndLabel(projectId, label)`, `update(id, label, endpointUrl, encryptedApiKey, defaultModel, updatedBy)`, `delete(id)`. Follow the `ProjectRepositoryRepository.scala` pattern with `EncryptedCredentials` wrapper for the API key.
- [x] T004 Create service `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala` with constructor taking `AiProviderRepository`, `EncryptionService`, `ProjectRepository`, `AuditRepository`, and a `sttp` backend. Define method signatures for: `addProvider`, `listProviders`, `updateProvider`, `deleteProvider`, `testConnection`, `listModels`. Each returns `Either[String, T]`. Implement only the constructor and helper methods (`rowToResponse`, `mergeApiKey`, `validateUrl`, `validateLabel`) — story-specific bodies filled in subsequent phases.
- [x] T005 Create endpoints `control-plane/src/main/scala/com/orthanc/controlplane/api/AiProviderEndpoints.scala` with all 6 Tapir endpoint definitions from contracts/ai-provider-api.md: POST (add), GET (list), PUT (update), DELETE, POST test-connection, POST models. Include OpenAPI annotations (summary, description, request/response schemas, error responses, security). Register endpoints in the server route composition (where `ProjectRepositoryEndpoints` is registered). Wire `serverLogic` to call `AiProviderService` methods with auth checks following the `ProjectRepositoryEndpoints` pattern.
- [x] T006 Add AI provider API functions to `control-plane/src/main/resources/static/js/api.js`: `listAiProviders(projectId)`, `addAiProvider(projectId, data)`, `updateAiProvider(projectId, providerId, data)`, `removeAiProvider(projectId, providerId)`, `testAiProviderConnection(projectId, providerId)`, `fetchAiProviderModels(projectId, providerId)`. Follow the exact pattern of the existing `listRepositories`/`addRepository`/etc. functions.

**Checkpoint**: Backend compiles (`sbt compile`). API client ready. All endpoint routes registered (returning 501 for unimplemented service methods).

---

## Phase 3: User Story 1 — Add an AI Provider (Priority: P1)

**Goal**: Users can add an Ollama AI provider to a project and see it in the list.

**Independent Test**: Add a provider via the frontend form, verify it appears in the card list with label, type badge, URL, and API key status.

### Implementation for User Story 1

- [x] T007 [US1] Implement `AiProviderService.addProvider` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: validate label (not empty, ≤100 chars), validate URL (well-formed with scheme), validate provider_type (not empty), check project ownership or ManageAnyProject permission, check label uniqueness within project, encrypt API key if provided using `EncryptionService`, insert via repository, audit log the action, return masked `AiProviderResponse`.
- [x] T008 [US1] Implement `AiProviderService.listProviders` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: load all rows for project via repository, convert each to `AiProviderResponse` using `rowToResponse` (set `has_api_key` = `encryptedApiKey.isDefined`, never include raw key).
- [x] T009 [US1] Wire POST and GET endpoint logic in `control-plane/src/main/scala/com/orthanc/controlplane/api/AiProviderEndpoints.scala`: POST calls `addProvider`, maps errors (409 for duplicate label, 400 for validation, 404 for project not found); GET calls `listProviders`.
- [x] T010 [US1] Implement AI provider section in `control-plane/src/main/resources/static/js/views/nodes.js`: add "AI Providers" section below the git repositories section in the project detail view. Include: (1) provider card list matching git repo card style — card shows label, provider type badge, endpoint URL, API key status ("Key: configured" or "No API key"), default model if set; (2) "Add AI Provider" button that shows inline form with fields: label, provider type dropdown (Ollama selected by default), endpoint URL, API key (password field, optional), default model (text, optional); (3) form submission calls `api.addAiProvider()` and refreshes the list on success; (4) empty state message when no providers configured.
- [x] T011 [US1] Write unit tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test addProvider with valid input, test duplicate label returns error, test invalid URL returns error (FR-010), test empty label returns error, test listProviders returns masked responses (has_api_key but no raw key), test cascade delete when parent project is deleted (FR-007), test URL validation rejects malformed URLs (no scheme, empty string). Follow `ProjectRepositoryServiceSpec` test patterns.

**Checkpoint**: Users can add Ollama providers and see them in the list. API keys encrypted. Duplicate labels rejected. Frontend shows provider cards.

---

## Phase 4: User Story 2 — View and Update AI Provider (Priority: P2)

**Goal**: Users can update an existing provider configuration with credential preservation.

**Independent Test**: Update a provider's URL, verify URL changed and API key preserved. Update API key, verify new key accepted.

### Implementation for User Story 2

- [x] T012 [US2] Implement `AiProviderService.updateProvider` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: load existing row, validate new fields if provided, check label uniqueness if label changed, merge API key (keep existing encrypted key if new key not provided, encrypt new key if provided, clear if explicit null), update via repository, audit log, return masked response.
- [x] T013 [US2] Wire PUT endpoint logic in `control-plane/src/main/scala/com/orthanc/controlplane/api/AiProviderEndpoints.scala`: calls `updateProvider`, maps errors (409 for duplicate label, 400 for validation, 404 for not found).
- [x] T014 [US2] Add edit functionality to AI provider cards in `control-plane/src/main/resources/static/js/views/nodes.js`: "Edit" button on each card reveals inline form pre-filled with current values (label, endpoint URL, default model). API key field shows placeholder "Leave blank to keep current". Form submission calls `api.updateAiProvider()`. Cancel button hides form. On save success, refresh the card with updated values.
- [x] T015 [US2] Add update tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test update URL preserves API key, test update API key replaces old, test update label uniqueness check, test update non-existent provider returns error.

**Checkpoint**: Users can edit providers with credential preservation. Partial updates work correctly.

---

## Phase 5: User Story 3 — Remove an AI Provider (Priority: P3)

**Goal**: Users can delete a provider configuration with confirmation.

**Independent Test**: Delete a provider, verify it disappears from the list. Verify other providers unaffected.

### Implementation for User Story 3

- [x] T016 [US3] Implement `AiProviderService.deleteProvider` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: verify provider exists and belongs to project, check ownership permission, delete via repository, audit log, return success.
- [x] T017 [US3] Wire DELETE endpoint logic in `control-plane/src/main/scala/com/orthanc/controlplane/api/AiProviderEndpoints.scala`: calls `deleteProvider`, returns 204 No Content on success, 404 if not found.
- [x] T018 [US3] Add delete functionality to AI provider cards in `control-plane/src/main/resources/static/js/views/nodes.js`: "Remove" button on each card shows browser confirm dialog. On confirm, calls `api.removeAiProvider()` and removes the card from the DOM. Show success message.
- [x] T019 [US3] Add delete tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test successful delete, test delete non-existent returns error, test delete audit logged.

**Checkpoint**: Full CRUD operational. Users can add, view, edit, and delete AI providers.

---

## Phase 6: User Story 4 — Test AI Provider Connectivity (Priority: P4)

**Goal**: Users can test if their configured AI provider is reachable and see available models.

**Independent Test**: Test with running Ollama → success + model list. Test with unreachable endpoint → failure message.

### Implementation for User Story 4

- [x] T020 [US4] Implement `AiProviderService.testConnection` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: load provider row, decrypt API key if present, use sttp HTTP client to `GET {endpoint_url}/api/tags` with `Authorization: Bearer {key}` header (if key configured), 10-second timeout. On success: parse Ollama response `{ "models": [{ "name": "..." }] }`, extract model names, return `TestConnectionResponse(success=true, message, models)`. On failure (timeout, connection refused, auth error): return `TestConnectionResponse(success=false, message, models=None)`. Never log or include API key in error messages.
- [x] T021 [US4] Wire POST test-connection endpoint logic in `control-plane/src/main/scala/com/orthanc/controlplane/api/AiProviderEndpoints.scala`: calls `testConnection`, always returns 200 OK with `TestConnectionResponse` body (success/failure is in the response payload, not the HTTP status).
- [x] T022 [US4] Add test connectivity button to AI provider cards in `control-plane/src/main/resources/static/js/views/nodes.js`: "Test" button on each card. On click: show "Testing..." message, call `api.testAiProviderConnection()`, display success (green) with model count or failure (red) with error message. Message auto-dismisses after 5 seconds. Follow the same pattern as git repo test-connection.
- [x] T023 [US4] Add connectivity test tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test successful connection (mock sttp response), test connection refused, test timeout, test auth failure, test API key forwarded as Bearer header, test API key never in error messages, test API key never appears in log output (capture log appender and assert no key substring present).

**Checkpoint**: Connectivity testing works end-to-end. Model lists returned on success.

---

## Phase 7: User Story 5 — Select Default Model from Available Models (Priority: P5)

**Goal**: Users can fetch available models and select a default from a dropdown.

**Independent Test**: Fetch models from running Ollama, select one, verify it persists on the provider card.

### Implementation for User Story 5

- [x] T024 [US5] Implement `AiProviderService.listModels` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: reuse the sttp call from `testConnection` to query `GET {endpoint_url}/api/tags`, extract model names. Return `ListModelsResponse(models)`. On failure, return empty list (no error — the dropdown falls back to free text). Implementation note: extract the shared sttp call into a private `queryProviderModels` method used by both `testConnection` and `listModels` to avoid duplication. If the separate `/models` endpoint adds no value beyond `test-connection`, it may be omitted and the frontend can use test-connection's `models` field directly.
- [x] T025 [US5] Wire POST models endpoint logic in `control-plane/src/main/scala/com/orthanc/controlplane/api/AiProviderEndpoints.scala`: calls `listModels`, returns `ListModelsResponse`. If merged with test-connection during implementation, skip this task and use the `models` field from `TestConnectionResponse` instead.
- [x] T026 [US5] Add model selection UI to AI provider cards in `control-plane/src/main/resources/static/js/views/nodes.js`: on each provider card, show current default model (or "None selected"). Add "Fetch models" button next to model field. On click: call `api.fetchAiProviderModels()`. If models returned: replace text field with `<select>` dropdown populated with model names, preselect current model if it exists in the list. If fetch fails or returns empty: show warning message ("No models available" or "Provider unreachable"), keep free-text input. On model selection change: call `api.updateAiProvider()` with the new `default_model` value.
- [x] T027 [US5] Add model listing tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test successful model listing, test empty model list, test unreachable provider returns empty list, test model listing uses stored credentials.

**Checkpoint**: Full model selection workflow operational. Dropdown populated from live provider data.

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: E2E testing, OpenAPI compliance, final validation

- [x] T028 Write E2E Playwright tests in `e2e/ai-providers.spec.ts`: test add provider via UI (fill form, submit, verify card appears), test edit provider (change URL, verify updated), test delete provider (click remove, confirm, verify gone), test duplicate label error. Include contract-level assertions: verify API response schemas match `AiProviderResponse` structure (all expected fields present, `has_api_key` is boolean, no raw API key in response body). Follow the pattern from `e2e/project-repositories.spec.ts`. Note: connectivity test and model selection cannot be e2e tested without a running Ollama instance — skip those or mark as manual.
- [x] T029 Verify OpenAPI compliance: ensure all 6 AI provider endpoints have complete OpenAPI annotations (summary, description, request/response schemas, error responses, security requirements). Run OpenAPI validation if available.
- [x] T030 Run quickstart.md validation: execute scenarios 1-7 (backend) manually or via script to confirm all API operations work as documented.

**Checkpoint**: Feature complete, tested end-to-end, OpenAPI compliant.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — create migration + models
- **Foundational (Phase 2)**: Depends on Phase 1 — repository, service skeleton, endpoints, API client
- **User Stories (Phases 3–7)**: All depend on Phase 2 completion
  - US1 (P1): Independent — foundational CRUD
  - US2 (P2): Depends on US1 (needs existing provider to update)
  - US3 (P3): Depends on US1 (needs existing provider to delete)
  - US4 (P4): Depends on US1 (needs existing provider to test)
  - US5 (P5): Depends on US4 (reuses connectivity logic for model listing)
- **Polish (Phase 8)**: Depends on all user stories

### User Story Dependencies

- **US1 (Add)**: Gateway story — all others depend on it
- **US2 (Update)**: Depends on US1
- **US3 (Delete)**: Depends on US1, can run parallel with US2
- **US4 (Test Connection)**: Depends on US1, can run parallel with US2/US3
- **US5 (Model Selection)**: Depends on US4 (reuses sttp connectivity logic)

### Parallel Opportunities

**After Phase 2 + US1 completion**:
- T012–T015 (US2: Update) can run parallel with T016–T019 (US3: Delete) and T020–T023 (US4: Connectivity)
- T024–T027 (US5: Model Selection) must wait for US4

---

## Implementation Strategy

### MVP First (US1 Only)

1. Complete Phase 1: Setup (migration + models)
2. Complete Phase 2: Foundational (repository + service + endpoints + API client)
3. Complete Phase 3: US1 — Add + List providers
4. **STOP and VALIDATE**: Providers can be added and listed via UI

### Full Delivery

1. Phases 1–2: Setup + Foundational
2. Phase 3: US1 — Add + List (MVP)
3. Phase 4: US2 — Update (credential rotation)
4. Phase 5: US3 — Delete (cleanup)
5. Phase 6: US4 — Connectivity test (validation)
6. Phase 7: US5 — Model selection (UX polish)
7. Phase 8: E2E tests + OpenAPI + quickstart validation

---

## Notes

- All backend files follow the `ProjectRepository*` pattern exactly
- Frontend card layout must match git repository card style (FR-009)
- API keys never in logs, responses, or error messages
- `provider_type` is TEXT not ENUM — adding Anthropic/Gemini later requires no migration
- Connectivity test and model listing share the same sttp call to Ollama's `/api/tags`
- Commit after each phase for incremental progress
