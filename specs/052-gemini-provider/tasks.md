# Tasks: Gemini AI Provider

**Input**: Design documents from `/specs/052-gemini-provider/`
**Prerequisites**: plan.md, spec.md, research.md, quickstart.md

**Tests**: Included — spec explicitly lists "Unit and E2E tests for the Gemini provider" in scope.

**Organization**: Tasks grouped by user story. This is a small feature (4 files modified, 0 new files) so phases are lightweight.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: No Setup Required

No project initialization needed. This feature modifies existing files only. No new dependencies, no database migrations, no new project structure.

---

## Phase 2: No Foundational Phase Required

All infrastructure (provider adapter pattern, CRUD endpoints, frontend form, encryption) already exists from features 050/051. User story work can begin immediately.

---

## Phase 3: User Story 1 - Add a Gemini Provider to a Project (Priority: P1) MVP

**Goal**: Users can select "Gemini" in the provider dropdown, enter a label and API key (no URL), save, and see the provider card without a URL row.

**Independent Test**: Select "Gemini" in the dropdown, verify URL field hidden. Enter label + API key, save, verify card appears with correct details and no URL row. Edit the provider, verify URL field stays hidden.

### Implementation for User Story 1

- [x] T001 [US1] Add Gemini frontend support in `control-plane/src/main/resources/static/js/views/nodes.js` — (a) add `gemini` entry to `AI_PROVIDER_CONFIG` object with `showUrl: false`, `defaultUrl: "https://generativelanguage.googleapis.com"`, `keyLabel: "API Key"`, `keyPlaceholder: "AIzaSy..."`, `keyRequired: true`; (b) add `<option value="gemini">Gemini</option>` to the provider type `<select>` dropdown after the Azure OpenAI option
- [x] T002 [US1] Add `"https://generativelanguage.googleapis.com"` to the `cloudUrls` array in the `applyProviderFormConfig()` function in `control-plane/src/main/resources/static/js/views/nodes.js` so switching away from Gemini clears the stale auto-filled URL

**Checkpoint**: Gemini appears in the dropdown, URL field hides when selected, provider can be saved and displayed without URL row. All existing providers still work.

---

## Phase 4: User Story 2 - Gemini Provider Connectivity Test (Priority: P2)

**Goal**: Connectivity test queries Gemini's `/v1beta/models` endpoint with `x-goog-api-key` header, parses the Gemini-specific response format (`{ "models": [{ "name": "models/..." }] }`), strips the `models/` prefix, and returns clean model names. Auth failures (HTTP 400/403) produce clear error messages.

**Independent Test**: Add a Gemini provider with a valid API key, trigger connectivity test, verify models returned with clean names (e.g., `gemini-2.0-flash` not `models/gemini-2.0-flash`). Also test with invalid key — verify auth failure message.

### Implementation for User Story 2

- [x] T003 [US2] Add `"gemini"` case to the `providerType match` in `queryProviderModels()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala` — URL: `s"$baseUrl/v1beta/models"`, headers: `List("x-goog-api-key" -> key)`. Also add HTTP 400 to the auth failure status code check (existing code only handles 401/403, but Gemini returns 400 for invalid API keys).
- [x] T004 [US2] Add Gemini-specific response parsing in `queryProviderModels()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala` — branch on `providerType` after HTTP 200: for `"gemini"`, parse `"models"` array → extract `"name"` field → strip `"models/"` prefix. Keep existing `"data"[].id` parsing for all other providers.

**Checkpoint**: Connectivity test works for Gemini. Model names are clean. Auth failures (including HTTP 400) produce clear messages. All existing provider tests still pass.

---

## Phase 5: User Story 3 - Select a Default Model from Gemini (Priority: P3)

**Goal**: The "Fetch models" button populates the dropdown with Gemini model names, and the user can select one as the default.

**Independent Test**: Add Gemini provider with valid API key, click "Fetch models", verify dropdown populated with model names. Select one, save, verify it persists on the card.

### Implementation for User Story 3

No additional implementation tasks needed. The model listing endpoint (`/models`) and the frontend model dropdown already work generically from feature 050. The Gemini-specific response parsing added in T004 ensures model names are returned correctly. The frontend model selection logic is provider-agnostic.

**Checkpoint**: Model dropdown works for Gemini. Selected model persists. Free-text fallback works when provider is unreachable.

---

## Phase 6: Tests

**Purpose**: Unit tests for the Gemini adapter and E2E tests for the full flow.

### Unit Tests

- [x] T005 [P] [US1] Add unit test in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala` — test adding a Gemini provider with `provider_type: "gemini"` and auto-filled URL `https://generativelanguage.googleapis.com`, verify `has_api_key: true`
- [x] T006 [P] [US1] Add unit test in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala` — test adding a Gemini provider without an API key, verify provider is saved successfully with `has_api_key: false`
- [x] T007 [P] [US2] Add unit test in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala` — test Gemini connectivity test response parsing: mock a 200 response with `{ "models": [{ "name": "models/gemini-2.0-flash" }, { "name": "models/gemini-1.5-pro" }] }`, verify returned model names are `["gemini-2.0-flash", "gemini-1.5-pro"]` (prefix stripped)
- [x] T008 [P] [US2] Add unit test in `control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala` — test Gemini auth failure: mock both HTTP 400 and HTTP 403 responses, verify "Authentication failed" message returned for both. Verify API key does not appear in error message.

### E2E Tests

- [x] T009 [P] [US1] Add E2E test in `e2e/ai-providers.spec.ts` — test adding a Gemini provider via API with `provider_type: "gemini"`, `endpoint_url: "https://generativelanguage.googleapis.com"`, `api_key: "test-key"`. Verify response: `provider_type === "gemini"`, `has_api_key === true`, `api_key` field absent.
- [x] T010 [P] [US1] Add E2E test in `e2e/ai-providers.spec.ts` — test frontend: select "Gemini" in dropdown, verify URL field is hidden. Add provider, verify card shows without URL row.
- [x] T011 [P] [US3] Add E2E test in `e2e/ai-providers.spec.ts` — test Gemini model selection flow: add Gemini provider with API key, call the models endpoint, verify response contains model names without `models/` prefix. Update the provider with a `default_model`, verify it persists in a subsequent GET.

---

## Phase 7: Polish & Cross-Cutting Concerns

- [ ] T012 Run `quickstart.md` validation (manual — requires live Gemini API key) — execute all scenarios manually and check off the validation checklist
- [x] T013 Verify all existing provider types (Ollama, OpenAI, Anthropic, Azure OpenAI) still work after changes — run existing unit and E2E tests

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1-2**: Skipped (no setup or foundation needed)
- **Phase 3 (US1)**: Can start immediately — frontend-only changes
- **Phase 4 (US2)**: Can start immediately — backend-only changes, parallel with Phase 3
- **Phase 5 (US3)**: Depends on Phase 4 (needs Gemini response parsing from T004)
- **Phase 6 (Tests)**: Unit tests (T005-T008) can start after T003-T004. E2E tests (T009-T011) can start after T001-T002 + T003-T004.
- **Phase 7 (Polish)**: Depends on all previous phases

### Parallel Opportunities

Frontend (T001-T002) and backend (T003-T004) can be done in parallel since they touch different files:

```
Parallel group A (frontend):     T001 → T002
Parallel group B (backend):      T003 → T004
                                    ↓
                    Tests: T005, T006, T007, T008, T009, T010, T011 (all parallel)
                                    ↓
                    Polish: T012, T013
```

### Within Each Story

- T001 and T002 are sequential (T002 modifies same file, depends on config existing)
- T003 and T004 are sequential (T004 modifies the same method section as T003)

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete T001-T002 (frontend: config + dropdown + cloud URLs)
2. **STOP and VALIDATE**: Gemini appears in dropdown, URL field hidden, provider saveable
3. This is a useful increment even without connectivity test

### Incremental Delivery

1. T001-T002 → Frontend works (MVP!)
2. T003-T004 → Backend connectivity + model listing works
3. T005-T011 → Tests pass
4. T012-T013 → Full validation complete

### Fastest Path (Single Developer)

Since frontend and backend touch different files:
1. Do T001, then T002
2. Do T003, then T004
3. Do T005+T006+T007+T008+T009+T010+T011 in parallel
4. Do T012+T013

---

## Notes

- Total tasks: **13**
- Tasks per user story: US1=2 implementation + 3 tests, US2=2 implementation + 2 tests, US3=0 implementation + 1 test
- Parallel opportunities: Frontend/backend fully parallel. All 7 test tasks parallel.
- Zero new files — all modifications to existing files
- Zero database migrations
- The key technical challenge is T004 (Gemini response parsing) — it's the only task that introduces new logic rather than adding a case to existing patterns
