# Tasks: AI Provider Adapters (Anthropic, OpenAI, Azure OpenAI)

**Input**: Design documents from `/specs/051-anthropic-openai-providers/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, quickstart.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4, US5)
- Include exact file paths in descriptions

---

## Phase 1: Foundational — Provider Adapter Pattern

**Purpose**: Refactor `queryProviderModels()` into a provider-dispatched adapter pattern and update the frontend form to be provider-aware.

- [x] T001 Refactor `queryProviderModels()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: extract the current Ollama-specific HTTP call into a `match` on `providerType` string. Create four branches: `"ollama"`, `"openai"`, `"anthropic"`, `"azure_openai"`. For now, all four branches can call the same logic (to be specialized per story). Add a default branch that returns `(false, "Unsupported provider type: {type}", Nil)`. The method signature gains a `providerType: String` parameter (passed from the caller's `row.entity.providerType`).
- [x] T002 Update the frontend provider type dropdown in `control-plane/src/main/resources/static/js/views/nodes.js`: add "OpenAI", "Anthropic", and "Azure OpenAI" options to the `<select id="aiProviderTypeSelect">`. Values: `ollama`, `openai`, `anthropic`, `azure_openai`. Display names: "Ollama", "OpenAI", "Anthropic", "Azure OpenAI".
- [x] T003 Implement adaptive form behavior in `control-plane/src/main/resources/static/js/views/nodes.js`: when the provider type dropdown changes, show/hide the endpoint URL field and update placeholders. For `ollama`: URL visible, placeholder `http://localhost:11434`. For `openai`: URL hidden, auto-value `https://api.openai.com`. For `anthropic`: URL hidden, auto-value `https://api.anthropic.com`. For `azure_openai`: URL visible, placeholder `https://{resource}.openai.azure.com`. Also adjust the API key label: "API Key (optional)" for Ollama, "API Key" for the others. Wire the `change` event on the dropdown to trigger this behavior on both add and edit forms.
- [x] T004 Update the add provider form submission in `control-plane/src/main/resources/static/js/views/nodes.js`: when submitting, if the provider type is `openai` or `anthropic` and the endpoint URL field is empty/hidden, auto-fill the standard URL in the submitted data (`https://api.openai.com` or `https://api.anthropic.com`). This ensures the backend always receives an endpoint URL regardless of whether the field was visible.

**Checkpoint**: Backend compiles with adapter skeleton. Frontend shows 4 provider types with adaptive form. Ollama still works as before.

---

## Phase 2: User Story 1 — Anthropic Provider (Priority: P1)

**Goal**: Users can add an Anthropic provider (label + API key only) and test connectivity.

**Independent Test**: Add Anthropic provider, run connectivity test with valid API key, verify Claude models returned.

### Implementation for User Story 1

- [x] T005 [US1] Implement the `"anthropic"` branch in `queryProviderModels()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: build the request URL as `{endpointUrl}/v1/models`. Set headers: `x-api-key: {decryptedApiKey}` and `anthropic-version: 2023-06-01`. Parse the response body as `{ "data": [{ "id": "model-name", ... }] }`, extracting the `id` field from each entry in the `data` array. Handle auth failures (401/403) and return a clear error message.
- [x] T006 [US1] Add Anthropic unit tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test that an Anthropic provider with an unreachable endpoint returns failure, test that the error message does not contain the API key, test that adding an Anthropic provider with auto-filled URL works (add with `endpoint_url: "https://api.anthropic.com"`).

**Checkpoint**: Anthropic provider fully functional — add, test connectivity, list models.

---

## Phase 3: User Story 2 — OpenAI Provider (Priority: P2)

**Goal**: Users can add an OpenAI provider (label + API key only) and test connectivity.

**Independent Test**: Add OpenAI provider, run connectivity test with valid API key, verify GPT models returned.

### Implementation for User Story 2

- [x] T007 [US2] Implement the `"openai"` branch in `queryProviderModels()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: build the request URL as `{endpointUrl}/v1/models`. Set header: `Authorization: Bearer {decryptedApiKey}`. Parse the response body as `{ "data": [{ "id": "model-name", ... }] }`. Handle auth failures (401/403).
- [x] T008 [US2] Add OpenAI unit tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test that an OpenAI provider with an unreachable endpoint returns failure, test that the error message does not contain the API key.

**Checkpoint**: OpenAI provider fully functional.

---

## Phase 4: User Story 3 — Azure OpenAI Provider (Priority: P3) [P — can run parallel with US2]

**Goal**: Users can add an Azure OpenAI provider (label + resource URL + API key) and test connectivity.

**Independent Test**: Add Azure OpenAI provider, run connectivity test with valid credentials, verify models returned.

### Implementation for User Story 3 [P]

- [x] T009 [P] [US3] Implement the `"azure_openai"` branch in `queryProviderModels()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: build the request URL as `{endpointUrl}/openai/models?api-version=2024-06-01`. Set header: `api-key: {decryptedApiKey}`. Parse the response body as `{ "data": [{ "id": "model-name", ... }] }`. Handle auth failures (401/403).
- [x] T010 [P] [US3] Add Azure OpenAI unit tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: test that an Azure OpenAI provider with an unreachable endpoint returns failure, test that the error message does not contain the API key.

**Checkpoint**: Azure OpenAI provider fully functional.

---

## Phase 5: User Story 4 — Migrate Ollama to /v1/models (Priority: P4) [P — can run parallel with US2/US3]

**Goal**: Ollama connectivity test uses `/v1/models` instead of `/api/tags`.

**Independent Test**: Existing Ollama providers still return models after the endpoint migration.

### Implementation for User Story 4 [P]

- [x] T011 [P] [US4] Update the `"ollama"` branch in `queryProviderModels()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala`: change the model listing URL from `{endpointUrl}/api/tags` to `{endpointUrl}/v1/models`. Update the response parsing from Ollama's native format (`{ "models": [{ "name": "..." }] }`) to the OpenAI-compatible format (`{ "data": [{ "id": "..." }] }`). Keep the `Authorization: Bearer {key}` header for Ollama instances behind auth proxies.
- [x] T012 [P] [US4] Update existing Ollama tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala`: verify that Ollama connectivity test still passes with the new `/v1/models` endpoint (the unreachable-endpoint test should still work regardless of path).

**Checkpoint**: Ollama fully migrated to unified protocol.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: E2E tests, final validation

- [x] T013 Update E2E Playwright tests in `e2e/ai-providers.spec.ts`: add API-level tests for adding Anthropic and OpenAI providers (create with auto-filled URL, verify response includes correct `provider_type` and `endpoint_url`). Add a test for Azure OpenAI with custom URL. Add a UI test that switches provider types and verifies form field visibility (URL hidden for Anthropic/OpenAI, visible for Ollama/Azure).
- [x] T014 Run quickstart.md validation: execute scenarios 1-7 to confirm all four provider types work as documented.

**Checkpoint**: Feature complete, all provider types tested.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Foundational (Phase 1)**: No dependencies — refactor adapter skeleton + frontend form
- **US1-US4 (Phases 2–5)**: All depend on Phase 1
  - US1 (Anthropic): Independent
  - US2 (OpenAI): Independent, can run parallel with US1
  - US3 (Azure OpenAI): Independent, can run parallel with US1/US2
  - US4 (Ollama migration): Independent, can run parallel with US1/US2/US3
- **Polish (Phase 6)**: Depends on all user stories

### Parallel Opportunities

**After Phase 1 completion, all 4 user stories can run in parallel** — they modify different branches of the same `match` expression but don't conflict (each touches a distinct `case` branch).

---

## Implementation Strategy

### MVP First (US1 Only)

1. Complete Phase 1: Adapter skeleton + frontend form
2. Complete Phase 2: Anthropic provider
3. **STOP and VALIDATE**: Anthropic works end-to-end

### Full Delivery

1. Phase 1: Foundational (adapter + form)
2. Phases 2–5: All four provider branches (high parallelism)
3. Phase 6: E2E tests + quickstart validation

---

## Notes

- No new files — all changes are modifications to existing files from feature 050
- No database migrations — `provider_type` is already TEXT
- The `match` in `queryProviderModels()` is the only backend change point
- Frontend changes are in the form setup/submission logic in `nodes.js`
- Commit after each phase for incremental progress
