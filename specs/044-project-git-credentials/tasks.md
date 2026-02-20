# Tasks: Project Git Repository Credentials

**Input**: Design documents from `/specs/044-project-git-credentials/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/

**Tests**: Unit tests for EncryptionService (mandatory per constitution). E2e tests for API and UI.

**Organization**: Tasks grouped by user story (US1: repository CRUD API, US2: credential delivery, US3: UI).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Database schema and configuration infrastructure

- [X] T001 Create Flyway migration V019__project_repositories.sql with `project_repositories` table (id, project_id FK, label, repository_url, credential_type, encrypted_username, encrypted_token, encrypted_private_key, encrypted_passphrase, updated_by FK, created_at, updated_at) and `system_settings` table (key PK, value, updated_at) per data-model.md in control-plane/src/main/resources/db/migration/V019__project_repositories.sql
- [X] T002 [P] Add `orthanc.encryption.key` config entry (with `${?ORTHANC_ENCRYPTION_KEY}` env override) to control-plane/src/main/resources/application.conf and add `EncryptionConfig(key: String)` to control-plane/src/main/scala/com/orthanc/controlplane/config/AppConfig.scala

**Checkpoint**: Schema and config ready for service implementation

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Encryption infrastructure that MUST be complete before any user story

**⚠️ CRITICAL**: All credential operations depend on EncryptionService and startup validation

- [X] T003 Implement EncryptionService with `encrypt(plaintext: Array[Byte]): Array[Byte]` and `decrypt(ciphertext: Array[Byte]): Array[Byte]` methods using AES-256-GCM (12-byte random IV, 128-bit auth tag), loading the 256-bit key from Base64-encoded config value, in control-plane/src/main/scala/com/orthanc/controlplane/service/EncryptionService.scala
- [X] T004 [P] Implement SystemSettingsRepository with `get(key: String): Option[String]` and `upsert(key: String, value: String): Unit` methods using ScalikeJDBC in control-plane/src/main/scala/com/orthanc/controlplane/repository/SystemSettingsRepository.scala
- [X] T005 Add startup validation to control-plane/src/main/scala/com/orthanc/controlplane/Main.scala: fail-fast if `ORTHANC_ENCRYPTION_KEY` is not set; compute SHA-256 fingerprint of the key; on first startup store fingerprint via SystemSettingsRepository; on subsequent startups compare against stored fingerprint and abort with clear error on mismatch
- [X] T006 [P] Write EncryptionServiceSpec with tests for: encrypt/decrypt round-trip, different plaintexts produce different ciphertexts (random IV), decryption with wrong key fails, tampered ciphertext fails (GCM auth), empty input handling, in control-plane/src/test/scala/com/orthanc/controlplane/service/EncryptionServiceSpec.scala

**Checkpoint**: Encryption infrastructure operational, startup validates key integrity

---

## Phase 3: User Story 1 - Configure Git Repository on a Project (Priority: P1) 🎯 MVP

**Goal**: Project owners can register, list, update, and remove labeled git repositories with encrypted credentials via the REST API

**Independent Test**: Create a project via API, add an HTTPS repository, list it (verify token is masked), update it, remove it. Verify audit entries are created for each operation.

### Implementation for User Story 1

- [X] T007 [US1] Create ProjectRepository model: `ProjectRepository` case class (id, projectId, label, repositoryUrl, credentialType, updatedBy, createdAt, updatedAt), request types (`AddHttpsRepositoryRequest`, `AddSshRepositoryRequest`, `UpdateHttpsRepositoryRequest`, `UpdateSshRepositoryRequest`), response types (`ProjectRepositoryResponse`, `TestConnectionResponse`), and Circe JSON codecs in control-plane/src/main/scala/com/orthanc/controlplane/model/ProjectRepository.scala
- [X] T008 [US1] Implement ProjectRepositoryRepository with methods: `insert(repo, encryptedFields)`, `findByProjectId(projectId)`, `findById(id)`, `update(id, repo, encryptedFields)`, `delete(id)`, `findByProjectIdAndLabel(projectId, label)` — reading/writing encrypted BYTEA columns alongside the ProjectRepository model — using ScalikeJDBC in control-plane/src/main/scala/com/orthanc/controlplane/repository/ProjectRepositoryRepository.scala
- [X] T009 [US1] Implement ProjectRepositoryService with methods: `addRepository` (validate URL, check duplicate label, encrypt credentials, insert, audit), `listRepositories` (decrypt username for HTTPS, compute SSH fingerprint), `updateRepository` (ownership check, encrypt new credentials, update, audit), `removeRepository` (ownership check, delete, audit), `testConnection` (decrypt credentials, run `git ls-remote` subprocess, return result) in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectRepositoryService.scala
- [X] T010 [US1] Implement ProjectRepositoryEndpoints with 5 Tapir endpoints: POST `/api/v1/projects/{project_id}/repositories` (add), GET `/api/v1/projects/{project_id}/repositories` (list), PUT `/api/v1/projects/{project_id}/repositories/{repository_id}` (update), DELETE `/api/v1/projects/{project_id}/repositories/{repository_id}` (remove), POST `.../test-connection` (test). Include .summary(), .description(), .tag("Project Repositories") for OpenAPI compliance. Reuse AuthEndpointSecurity for session/auth. Check ownership or Admin/Owner role. In control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectRepositoryEndpoints.scala
- [X] T011 [US1] Wire ProjectRepositoryRepository, EncryptionService, ProjectRepositoryService, and ProjectRepositoryEndpoints into Main.scala: instantiate after Flyway migration, pass to endpoint constructor, add routes to HTTP handler via ServiceHandler.concatOrNotFound in control-plane/src/main/scala/com/orthanc/controlplane/Main.scala
- [X] T012 [US1] Add repository API functions to control-plane/src/main/resources/static/js/api.js: `addRepository(projectId, data)`, `listRepositories(projectId)`, `updateRepository(projectId, repoId, data)`, `removeRepository(projectId, repoId)`, `testRepositoryConnection(projectId, repoId)`

- [X] T013 [US1] Write ProjectRepositoryServiceSpec with tests for: addRepository (URL validation accepts https:// and git@, rejects http:// and file://; duplicate label returns error; credentials are encrypted before insert; audit entry created), listRepositories (tokens masked, SSH fingerprint computed), updateRepository (ownership check, old credentials replaced), removeRepository (ownership check, audit entry), in control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectRepositoryServiceSpec.scala

**Checkpoint**: Full CRUD + test-connection via API. Credentials encrypted at rest. Audit entries for all operations. Unit tests pass. Ready for e2e testing.

---

## Phase 4: User Story 2 - Credential Distribution to Agents (Priority: P2)

**Goal**: Control plane can decrypt and deliver project repository credentials to agents during task assignment

**Independent Test**: Store HTTPS and SSH credentials via US1 API, then call the delivery method and verify plaintext credentials are returned in the correct proto-compatible format. Verify non-ACTIVE projects return no credentials.

### Implementation for User Story 2

- [X] T014 [US2] Add `getDecryptedCredentials(projectId: UUID): List[DecryptedProjectRepository]` method to ProjectRepositoryService that looks up all repositories for a project, verifies the project is ACTIVE (FR-012), decrypts credential fields, and returns them in a structure compatible with CredentialService proto types (GitHttpsCredential / GitSshCredential). Define `DecryptedProjectRepository` case class (label, repositoryUrl, credentialType, plus either username+token or privateKey+passphrase) in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectRepositoryService.scala
- [X] T015 [US2] Add unit tests for getDecryptedCredentials to ProjectRepositoryServiceSpec: HTTPS credentials decrypted correctly, SSH credentials decrypted correctly, non-ACTIVE project returns empty list, project with no repos returns empty list, in control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectRepositoryServiceSpec.scala

**Checkpoint**: Credential decryption for agent delivery is ready. Unit tests pass. Integration with CredentialService gRPC will happen when task assignment is implemented (future feature).

---

## Phase 5: User Story 3 - Manage Git Credentials via UI (Priority: P3)

**Goal**: Project owners can manage git repositories through the web UI with add/edit/remove/test-connection actions

**Independent Test**: Navigate to a project page, add an HTTPS repository via the form, verify it appears in the list with masked token, edit it, test connection, remove it.

### Implementation for User Story 3

- [X] T016 [US3] Add "Git Repositories" section to the project detail page in control-plane/src/main/resources/static/js/views/projects.js: render repository list (label, URL, credential type badge, masked info), "Add repository" button that shows a form (label input, URL input, credential type radio HTTPS/SSH, conditional credential fields), edit/remove/test-connection action buttons per entry (visible only to owner/Admin/Owner), success/error feedback messages

**Checkpoint**: Full UI for repository management. API + UI both functional.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: End-to-end validation and test coverage

- [X] T017 Write e2e Playwright test for repository CRUD via API: add HTTPS repo, add SSH repo, list repos, update repo, remove repo, duplicate label rejection, permission check (non-owner gets 404), invalid URL rejection, test-connection endpoint, in e2e/project-repositories.spec.ts
- [X] T018 Write e2e Playwright test for repository management UI: add repository via form, verify list rendering with masked credentials, edit repository, test connection button, remove with confirmation dialog, empty state rendering, in e2e/project-repositories.spec.ts
- [X] T019 Verify the complete feature: `sbt compile` + `sbt test` pass, push branch, confirm CI pipeline succeeds (both e2e:webauthn and e2e:enrollment still pass with the new migration and env var)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — create schema and config
- **Foundational (Phase 2)**: Depends on Phase 1 — encryption service needs config, startup validation needs migration
- **User Story 1 (Phase 3)**: Depends on Phase 2 — CRUD operations need encryption service
- **User Story 2 (Phase 4)**: Depends on Phase 3 — delivery method reuses repository + encryption infrastructure
- **User Story 3 (Phase 5)**: Depends on Phase 3 — UI calls API endpoints created in US1
- **Polish (Phase 6)**: Depends on Phases 3, 4, and 5

### User Story Dependencies

- **User Story 1 (P1)**: Depends on Foundational (Phase 2). No dependency on other stories. **This is the MVP.**
- **User Story 2 (P2)**: Depends on US1 (reuses ProjectRepositoryService + EncryptionService).
- **User Story 3 (P3)**: Depends on US1 (UI calls API endpoints). Can run in parallel with US2.

### Parallel Opportunities

- T002 and T001 modify different files and can be done in parallel
- T003 and T004 modify different files and can be done in parallel
- T005 depends on T003 and T004
- T006 depends on T003 but can be written alongside T004
- US2 (T014–T015) and US3 (T016) can be done in parallel after US1 completes
- T017 and T018 (e2e tests) can be written in the same file but test different aspects

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Schema + config (T001, T002)
2. Complete Phase 2: Encryption service + startup validation (T003–T006)
3. Complete Phase 3: Repository CRUD API + unit tests (T007–T013)
4. **STOP and VALIDATE**: Push branch, verify `sbt test` passes, manually test API via curl
5. Proceed to US2 and US3 for delivery and UI

### Incremental Delivery

1. T001–T002 → Schema and config exist
2. T003–T006 → Encryption infrastructure operational, key validated at startup
3. T007–T013 → Repository CRUD API works, unit tests pass → **MVP complete**
4. T014–T015 → Credential delivery ready for agent integration
5. T016 → UI for repository management
6. T017–T019 → E2e tests and final validation

---

## Notes

- The `ORTHANC_ENCRYPTION_KEY` env var must be set for the application to start. For local dev, add it to the run configuration. For CI, add it as a CI/CD variable. For Clever Cloud, add it as an environment variable.
- The `test-connection` endpoint executes `git ls-remote` as a subprocess. This requires `git` to be available on the server (already installed on Clever Cloud and the e2e Docker image).
- US2 (credential delivery) creates the service method but does NOT wire it into the task assignment flow — that integration happens when the task assignment feature (007-human-workflow-interaction) is implemented.
- SSH key fingerprint computation: derive public key from private key PEM, then SHA-256 hash. BouncyCastle can parse PEM and extract the public key.
- Existing e2e tests must still pass — the new `ORTHANC_ENCRYPTION_KEY` env var must be set in CI environment.
