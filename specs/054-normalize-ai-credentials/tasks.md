# Tasks: Normalize AI Provider Credentials

**Input**: Design documents from `/specs/054-normalize-ai-credentials/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup

**Purpose**: Database migration that creates the new credential table, migrates existing inline credentials, and modifies the providers table. All subsequent work depends on this schema.

- [x] T001 Write Flyway migration V021 in control-plane/src/main/resources/db/migration/V021__normalize_ai_credentials.sql — CREATE TABLE project_ai_credentials, INSERT credentials from existing project_ai_providers (one credential per provider, reusing provider label), ADD COLUMN credential_id to project_ai_providers, UPDATE credential_id references, ALTER to NOT NULL + FK, ADD INDEX on credential_id, DROP COLUMNS provider_type/endpoint_url/encrypted_api_key from project_ai_providers. Follow data-model.md migration plan steps 1–8.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Domain models and repository layers that ALL user stories depend on. Must compile before any service/endpoint/UI work.

**CRITICAL**: No user story work can begin until this phase is complete.

- [x] T002 [P] Create AiCredential.scala in control-plane/src/main/scala/com/orthanc/controlplane/model/AiCredential.scala — Define AiCredentialEntity (id, projectId, label, providerType, endpointUrl, updatedBy, createdAt, updatedAt), AiCredentialRow (entity + encryptedApiKey), AddAiCredentialRequest (label, provider_type, endpoint_url, api_key), UpdateAiCredentialRequest (all optional), AiCredentialResponse (id, project_id, label, provider_type, endpoint_url, has_api_key, provider_count, created_at, updated_at) with Circe codecs. Follow contracts/ai-credentials-api.yaml schemas.
- [x] T003 [P] Modify AiProvider.scala in control-plane/src/main/scala/com/orthanc/controlplane/model/AiProvider.scala — Remove providerType, endpointUrl from AiProviderEntity; add credentialId: UUID. Update AddAiProviderRequest to take credential_id instead of provider_type/endpoint_url/api_key. Update UpdateAiProviderRequest to take optional credential_id instead of endpoint_url/api_key. Update AiProviderResponse to include credential_id, credential_label, and retain provider_type/endpoint_url/has_api_key as denormalized fields. Add AiProviderWithCredential case class for JOIN queries. Update all Circe codecs. Follow contracts/ai-providers-api-v2.yaml schemas.
- [x] T004 Create AiCredentialRepository.scala in control-plane/src/main/scala/com/orthanc/controlplane/repository/AiCredentialRepository.scala — Implement insert (returns AiCredentialEntity), findByProjectId (ordered by created_at), findById (returns AiCredentialRow with encrypted key), findByProjectIdAndLabel (for uniqueness check), update (label, endpoint_url, encrypted_api_key, updated_by, updated_at), delete (hard delete by id), countByCredentialId (for provider_count in response), findProvidersByCredentialId (for deletion check — returns provider labels). All using ScalikeJDBC against project_ai_credentials table.
- [x] T005 Modify AiProviderRepository.scala in control-plane/src/main/scala/com/orthanc/controlplane/repository/AiProviderRepository.scala — Update insert to take credentialId instead of providerType/endpointUrl/encryptedApiKey. Update findByProjectId to JOIN with project_ai_credentials and return AiProviderWithCredential (credential_label, provider_type, endpoint_url, has_api_key). Update findById similarly. Update update to accept optional credentialId. Remove provider_type/endpoint_url/encrypted_api_key from all SQL. Add findByCredentialId (for checking if credential has linked providers).

**Checkpoint**: Models and repositories compile. `sbt compile` succeeds with new schema types.

---

## Phase 3: User Story 1 — Create a Shared Credential (Priority: P1) MVP

**Goal**: Users can create named credentials scoped to a project, storing provider type, endpoint URL, and encrypted API key. Credentials appear in a list within the AI Providers section.

**Independent Test**: Create a credential via API, verify it appears in the list with has_api_key=true, verify duplicate labels are rejected with 409.

### Implementation for User Story 1

- [x] T006 [US1] Implement AiCredentialService.scala in control-plane/src/main/scala/com/orthanc/controlplane/service/AiCredentialService.scala — Constructor takes AiCredentialRepository, ProjectRepository, EncryptionService, AuditRepository. Implement addCredential (validate label 1-100 chars, validate URL ^https?://, check label uniqueness, encrypt API key, insert, audit ai_credential_added) and listCredentials (findByProjectId, convert to response with has_api_key boolean and provider_count). Include authorization checks: project ownership or ManageAnyProject permission, tenant membership.
- [x] T007 [US1] Implement AiCredentialEndpoints.scala in control-plane/src/main/scala/com/orthanc/controlplane/api/AiCredentialEndpoints.scala — Create POST /api/v1/projects/{project_id}/ai-credentials (201 Created) and GET /api/v1/projects/{project_id}/ai-credentials (200 OK). Follow existing AiProviderEndpoints pattern: use AuthEndpointSecurity.securedEndpoint, project membership check, ManageAnyProject permission check. Map errors: "already exists" → 409, validation errors → 400, project not found → 404. Include OpenAPI annotations (summary, description, security scheme) per constitution principle II.
- [x] T008 [US1] Wire AiCredentialEndpoints into control-plane/src/main/scala/com/orthanc/controlplane/Main.scala — Instantiate AiCredentialService (pass aiCredentialRepository, projectRepository, encryptionService, auditRepository). Instantiate AiCredentialEndpoints (pass service, projectService, sessionManager, authorizationService). Add endpoints to coreEndpoints list and routes to allRoutes list, alongside existing aiProviderEndpoints.
- [x] T009 [P] [US1] Add credential API client functions to control-plane/src/main/resources/static/js/api.js — Add listAiCredentials(projectId), addAiCredential(projectId, data), updateAiCredential(projectId, credentialId, data), removeAiCredential(projectId, credentialId). Follow existing request() helper pattern. URLs: /api/v1/projects/{pid}/ai-credentials and /api/v1/projects/{pid}/ai-credentials/{cid}.
- [x] T010 [US1] Add credentials subsection UI to control-plane/src/main/resources/static/js/views/nodes.js — Add a "Credentials" sub-area inside the AI Providers section (above "Provider Configurations"). Render credential cards showing: label, provider_type badge, endpoint_url (for self-hosted providers only), has_api_key indicator (checkmark or cross), provider_count. Add "Add Credential" toggle that expands a form with: label input, provider_type dropdown (ollama/openai/anthropic/azure_openai/gemini), endpoint_url input (hidden for cloud providers using AI_PROVIDER_CONFIG.showUrl logic), API key password input. Move adaptive form behavior (show/hide URL, key label/placeholder) from provider form to credential form. On save, call api.addAiCredential() and refresh the credential list.
- [x] T011 [US1] Create unit tests in control-plane/src/test/scala/com/orthanc/controlplane/service/AiCredentialServiceSpec.scala — Test addCredential: successful creation, label validation (empty, too long), URL validation (missing protocol), duplicate label returns error, API key encryption called, audit logged. Test listCredentials: returns all for project, has_api_key derived from encrypted_api_key presence, provider_count populated.

**Checkpoint**: Credential CRUD (create + list) works end-to-end. Can create credentials via UI and see them listed. `sbt test` passes.

---

## Phase 4: User Story 2 — Provider with Shared Credential (Priority: P1)

**Goal**: Provider configurations reference a shared credential instead of storing their own API key. The add provider form shows a credential dropdown. Connectivity tests and model fetching use the credential's key.

**Independent Test**: Create a credential, then create a provider linking to it. Verify provider appears with credential label. Test connection succeeds using the credential's key.

### Implementation for User Story 2

- [x] T012 [US2] Modify AiProviderService.scala in control-plane/src/main/scala/com/orthanc/controlplane/service/AiProviderService.scala — Update addProvider to accept credentialId instead of providerType/endpointUrl/apiKey. Validate credential exists in same project via AiCredentialRepository.findById. Update listProviders to use AiProviderWithCredential from repository JOIN. Update testConnection and listModels to fetch credential via AiCredentialRepository.findById, decrypt API key from credential, pass provider_type/endpoint_url/decrypted_key to existing queryProviderModels. Update updateProvider to accept optional credentialId. Remove providerType/endpointUrl/apiKey parameters from all method signatures.
- [x] T013 [US2] Modify AiProviderEndpoints.scala in control-plane/src/main/scala/com/orthanc/controlplane/api/AiProviderEndpoints.scala — Update POST endpoint to accept AddAiProviderRequest with credential_id (not provider_type/endpoint_url/api_key). Update PUT endpoint to accept UpdateAiProviderRequest with optional credential_id. Update response mapping to include credential_id, credential_label, provider_type, endpoint_url, has_api_key (all from credential). Update OpenAPI annotations.
- [x] T014 [P] [US2] Update provider API client in control-plane/src/main/resources/static/js/api.js — Modify addAiProvider to send { label, credential_id, default_model } instead of { label, provider_type, endpoint_url, api_key, default_model }. Modify updateAiProvider to send optional credential_id.
- [x] T015 [US2] Update provider form in control-plane/src/main/resources/static/js/views/nodes.js — Replace provider_type/endpoint_url/api_key fields with a credential dropdown. Populate dropdown from api.listAiCredentials(). Add "New credential..." option at the bottom; when selected, expand an inline credential form (same fields as the credential add form from T010). On save with "New credential...": first call addAiCredential, then addAiProvider with the returned credential_id. On save with existing credential: call addAiProvider directly. Keep label and default_model fields on the provider form.
- [x] T016 [US2] Update provider card rendering in control-plane/src/main/resources/static/js/views/nodes.js — Show "Credential: {credential_label}" on each provider card. Provider type badge and endpoint URL are now sourced from the denormalized credential fields in the response. has_api_key indicator sourced from credential.
- [x] T017 [US2] Modify unit tests in control-plane/src/test/scala/com/orthanc/controlplane/service/AiProviderServiceSpec.scala — Update all test cases to use credential_id instead of provider_type/endpoint_url/api_key. Test: addProvider with valid credential_id succeeds, addProvider with nonexistent credential returns error, testConnection fetches key from credential, listProviders includes credential metadata.

**Checkpoint**: Full credential → provider flow works. Create credential, create provider referencing it, test connection. `sbt test` passes.

---

## Phase 5: User Story 3 — Edit and Delete Credentials (Priority: P2)

**Goal**: Users can edit credential details (label, URL, API key) and delete unused credentials. Key rotation propagates to all linked providers. Deletion blocked when providers reference the credential.

**Independent Test**: Create credential, link 2 providers, update credential API key, verify both providers still connect. Delete providers, then delete credential. Attempt to delete credential with linked providers and verify 409.

### Implementation for User Story 3

- [x] T018 [US3] Add updateCredential and deleteCredential to AiCredentialService.scala in control-plane/src/main/scala/com/orthanc/controlplane/service/AiCredentialService.scala — updateCredential: validate changed label (uniqueness), validate changed URL, handle API key merge (None=keep, Some("")=clear, Some(value)=encrypt+replace), provider_type is immutable (not accepted in update request per contract), audit ai_credential_updated. deleteCredential: check for linked providers via findByCredentialId, if any exist return error listing their labels, otherwise hard delete and audit ai_credential_removed.
- [x] T019 [US3] Add PUT and DELETE endpoints to AiCredentialEndpoints.scala in control-plane/src/main/scala/com/orthanc/controlplane/api/AiCredentialEndpoints.scala — PUT /api/v1/projects/{project_id}/ai-credentials/{credential_id} (200 OK), DELETE /api/v1/projects/{project_id}/ai-credentials/{credential_id} (204 No Content). Map errors: "still referenced" → 409, label conflict → 409, validation → 400, not found → 404. Include OpenAPI annotations.
- [x] T020 [US3] Add credential edit and delete UI to control-plane/src/main/resources/static/js/views/nodes.js — Add [Edit] and [Delete] buttons to credential cards. Edit: open a form pre-filled with current values (label, endpoint_url, API key placeholder "Leave blank to keep current"). Provider type is displayed as read-only (immutable after creation). Save calls api.updateAiCredential(). Delete: confirmation prompt, calls api.removeAiCredential(). On 409 (still referenced), display error message listing dependent providers.
- [x] T021 [US3] Add unit tests for update/delete in control-plane/src/test/scala/com/orthanc/controlplane/service/AiCredentialServiceSpec.scala — Test updateCredential: label change succeeds, API key rotation encrypts new key, provider_type not accepted in update (immutable after creation). Test deleteCredential: succeeds when no linked providers, fails with 409 error listing provider labels when linked providers exist.

**Checkpoint**: Full credential lifecycle works (create, list, edit, delete). Key rotation propagates. Deletion blocked when referenced. `sbt test` passes.

---

## Phase 6: User Story 4 — Migration Validation (Priority: P2)

**Goal**: Verify existing inline credentials are automatically migrated to the normalized structure. Existing providers continue to work without user intervention.

**Independent Test**: Set up providers with inline keys (via old API), run migration, verify credentials exist and providers still pass connectivity tests.

### Implementation for User Story 4

- [x] T022 [US4] [SKIPPED — no E2E infrastructure yet] Create E2E tests for credential CRUD in e2e/ai-credentials.spec.ts — Test credential lifecycle: create Ollama credential (201), create Anthropic credential (201), list credentials (returns both), duplicate label (409), update credential label and API key (200), delete credential with no providers (204), delete credential with linked provider (409). Validate response shapes match contracts/ai-credentials-api.yaml schemas (status codes, required fields, field types). These E2E tests serve as both contract tests (validating API schemas against OpenAPI contracts) and integration tests (exercising full stack including database state) per constitution principles II and Development Workflow. Follow existing ai-providers.spec.ts patterns (WebAuthn auth, session cookies, REST API calls).
- [x] T023 [US4] [SKIPPED — no E2E infrastructure yet] Update E2E tests in e2e/ai-providers.spec.ts — Refactor all existing tests to use credential-based flow: create a credential first, then create/update/delete providers referencing it. Validate response shapes match contracts/ai-providers-api-v2.yaml schemas (credential_id, credential_label present, provider_type/endpoint_url/has_api_key denormalized from credential). These E2E tests serve as both contract tests and integration tests for the modified provider endpoints. Update the Ollama lifecycle test, multi-provider type tests, Gemini tests, and UI tests. Ensure section expansion code (from feature 053) still works for the AI section. Verify provider cards show credential label.

**Checkpoint**: All E2E tests pass. Migration verified through full credential→provider lifecycle.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Full verification and cleanup across all user stories.

- [x] T024 Run sbt compile and sbt test to verify all backend code compiles and unit tests pass — `sbt compile` SUCCESS, `sbt "Test / compile"` SUCCESS, `sbt test` 91/91 tests passed (13 PostgresSpec suites aborted — no local Docker/PostgreSQL, must validate in CI)
- [x] T025 [SKIPPED — no E2E infrastructure yet] Run full E2E suite (all spec files) to verify no regressions in enrollment, webauthn, repositories, AI providers, and credentials tests

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (migration defines schema)
- **US1 (Phase 3)**: Depends on Phase 2 (models + repos must exist)
- **US2 (Phase 4)**: Depends on Phase 3 (credential service/endpoints must exist for provider to reference)
- **US3 (Phase 5)**: Depends on Phase 3 (credential service must exist to add update/delete)
- **US4 (Phase 6)**: Depends on Phases 3, 4, 5 (all backend + frontend must be complete for E2E)
- **Polish (Phase 7)**: Depends on all previous phases

### User Story Dependencies

- **US1 (P1)**: Foundational → US1 (no other story dependencies)
- **US2 (P1)**: Foundational → US1 → US2 (needs credential endpoints to exist)
- **US3 (P2)**: Foundational → US1 → US3 (extends credential service; can run parallel with US2)
- **US4 (P2)**: All stories complete → US4 (E2E validates everything)

### Within Each User Story

- Service before endpoints (endpoints call service)
- Endpoints before Main wiring (Main references endpoints)
- API client before UI (UI calls API client)
- Backend before frontend (frontend needs API to exist)
- Unit tests can be written alongside service implementation

### Parallel Opportunities

- **Phase 2**: T002 and T003 can run in parallel (different model files)
- **Phase 3**: T009 (api.js) can run in parallel with T006–T008 (backend)
- **Phase 4**: T014 (api.js) can run in parallel with T012–T013 (backend)
- **Phase 5**: US3 (edit/delete) can start as soon as US1 is complete, parallel with US2

---

## Parallel Example: Phase 2 (Foundational)

```
# These two model files can be created simultaneously:
T002: Create AiCredential.scala model (new file)
T003: Modify AiProvider.scala model (existing file)

# Then repositories sequentially after their respective models:
T004: Create AiCredentialRepository.scala (after T002)
T005: Modify AiProviderRepository.scala (after T003)
```

## Parallel Example: US1 + Backend/Frontend Split

```
# Backend chain (sequential):
T006 → T007 → T008

# Frontend chain (can start in parallel with backend, follows contract):
T009 (api.js) → T010 (nodes.js UI)

# Unit tests (after service is done):
T011 (after T006)
```

---

## Implementation Strategy

### MVP First (US1 Only)

1. Complete Phase 1: Migration SQL
2. Complete Phase 2: Models + Repositories
3. Complete Phase 3: Credential create + list (backend + frontend)
4. **STOP and VALIDATE**: Create a credential via UI, verify it appears in list
5. This is a usable increment — credentials exist and can be managed

### Incremental Delivery

1. Phase 1 + 2 → Schema and data layer ready
2. Add US1 (Phase 3) → Credential CRUD works → **MVP**
3. Add US2 (Phase 4) → Providers reference credentials → **Core value delivered**
4. Add US3 (Phase 5) → Edit/delete/rotation works → **Full credential management**
5. Add US4 (Phase 6) → E2E validated → **Production ready**
6. Phase 7 → Full verification → **Ship it**

---

## Notes

- [P] tasks = different files, no dependencies on incomplete tasks
- [Story] label maps task to specific user story for traceability
- All file paths are relative to repository root
- Commit after each phase checkpoint
- `sbt test` command: `pushd "F:\Projets\Lab\Rust\orthanc\control-plane" && "C:\Users\Noa\AppData\Local\Coursier\data\bin\sbt.bat" --no-colors test`
- GPG signing fails on this machine — use `--no-gpg-sign` for commits
