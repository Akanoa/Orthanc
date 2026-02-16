# Tasks: WebAuthn Feasibility PoC

**Input**: Design documents from `specs/021-webauthn-multitenancy/`
**Prerequisites**: plan.md, spec.md, data-model.md, contracts/webauthn-api.yaml, research.md, quickstart.md

**Tests**: Not explicitly requested in the spec. Unit tests for SessionManager and ChallengeStore are included as they're trivial and validate in-memory logic. No contract tests or integration tests generated.

**Organization**: Tasks grouped by user story. Both stories are P1 but US2 (authentication) depends on US1 (registration) being functional first.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Path Conventions

All paths relative to `control-plane/` (existing sbt project).

---

## Phase 1: Setup (Dependencies & Configuration)

**Purpose**: Add new dependencies and configuration sections to the existing control-plane project.

- [x] T001 Add WebAuthn, ScalikeJDBC, Flyway, and PostgreSQL dependencies to `control-plane/build.sbt` (webauthn-server-core 2.8.1, scalikejdbc 4.3.2, scalikejdbc-config 4.3.2, postgresql 42.7.5, flyway-core 11.3.0, flyway-database-postgresql 11.3.0)
- [x] T002 Add `db` and `webauthn` configuration sections to `control-plane/src/main/resources/application.conf` with env var overrides (`ORTHANC_DB_URL`, `ORTHANC_DB_USER`, `ORTHANC_DB_PASSWORD`, `ORTHANC_WEBAUTHN_RP_ID`, `ORTHANC_WEBAUTHN_RP_NAME`, `ORTHANC_WEBAUTHN_ORIGIN`)
- [x] T003 Add `DbConfig` and `WebAuthnConfig` case classes to `control-plane/src/main/scala/com/orthanc/controlplane/config/AppConfig.scala`

---

## Phase 2: Foundational (Database & Shared Infrastructure)

**Purpose**: Database layer and shared auth infrastructure that both user stories depend on.

**CRITICAL**: No user story work can begin until this phase is complete.

- [x] T004 Create Flyway migration `control-plane/src/main/resources/db/migration/V001__create_identities.sql` with the `identities` table schema from data-model.md
- [x] T005 Implement `IdentityRepository` in `control-plane/src/main/scala/com/orthanc/controlplane/auth/IdentityRepository.scala` — implements Yubico `CredentialRepositoryV2[CredentialRecord]` interface backed by ScalikeJDBC against the `identities` table. Methods: `getCredentialDescriptorsForUserHandle`, `lookup`, `lookupAll`, `credentialIdExists`, plus `insert` and `updateSignCount` for persistence
- [x] T006 [P] Implement `SessionManager` in `control-plane/src/main/scala/com/orthanc/controlplane/auth/SessionManager.scala` — `ConcurrentHashMap[String, SessionData]` with 256-bit random token generation, 24-hour expiry, `create`/`validate`/`invalidate` methods, and periodic cleanup of expired entries
- [x] T007 [P] Implement `ChallengeStore` in `control-plane/src/main/scala/com/orthanc/controlplane/auth/ChallengeStore.scala` — `ConcurrentHashMap[String, ChallengeData]` with 5-minute TTL, `store`/`consume` (single-use) methods, and periodic cleanup
- [x] T008 Wire database initialization in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — init ScalikeJDBC connection pool from `DbConfig`, run Flyway migrations on startup (before HTTP bind), register shutdown hook to close pool

**Checkpoint**: Database ready, session and challenge stores ready, identity persistence ready.

---

## Phase 3: User Story 1 — Register a New Identity via Passkey (Priority: P1) MVP

**Goal**: A user can create a passkey via the browser and receive a session cookie. A new row is inserted in the `identities` table.

**Independent Test**: Open `http://localhost:8080/` in a browser, click Register, complete the WebAuthn ceremony, verify the session cookie is set and the identity exists in PostgreSQL.

### Implementation for User Story 1

- [x] T009 Implement `WebAuthnService` in `control-plane/src/main/scala/com/orthanc/controlplane/auth/WebAuthnService.scala` — wraps Yubico `RelyingParty` (configured from `WebAuthnConfig`), exposes `beginRegistration(displayName: Option[String])` returning `(challengeId, creationOptionsJson)` and `finishRegistration(challengeId, credentialJson)` returning the new identity ID. Uses `ChallengeStore` for challenge lifecycle and `IdentityRepository` for persistence
- [x] T010 Define Tapir endpoint declarations for registration in `control-plane/src/main/scala/com/orthanc/controlplane/api/WebAuthnEndpoints.scala` — `POST /webauthn/register/begin` (optional `BeginRegistrationRequest` body → `BeginRegistrationResponse`) and `POST /webauthn/register/finish` (`FinishRegistrationRequest` → `RegistrationSuccessResponse` with `Set-Cookie` header). Use Circe JSON codecs. Error responses per contract
- [x] T011 Wire registration endpoint server logic in `control-plane/src/main/scala/com/orthanc/controlplane/api/ApiRoutes.scala` — connect Tapir endpoint declarations to `WebAuthnService` and `SessionManager`, set session cookie on successful registration
- [x] T012 Create static HTML test page at `control-plane/src/main/resources/static/index.html` — vanilla JS with "Register" button that calls `/webauthn/register/begin`, invokes `navigator.credentials.create()`, calls `/webauthn/register/finish`, displays identity ID on success and errors on failure. Include WebAuthn feature detection
- [x] T013 Serve static files in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — add Pekko HTTP `getFromResourceDirectory("static")` route for the PoC HTML page, combine with existing Tapir/Swagger routes

**Checkpoint**: Registration ceremony works end-to-end. User can create a passkey and receive a session.

---

## Phase 4: User Story 2 — Authenticate with an Existing Passkey (Priority: P1)

**Goal**: A returning user can sign in with an existing passkey and receive a session cookie bound to their existing identity.

**Independent Test**: After registering (US1), clear the session cookie, click Sign in, complete the WebAuthn ceremony, verify the session is bound to the same identity.

### Implementation for User Story 2

- [x] T014 Add authentication methods to `WebAuthnService` in `control-plane/src/main/scala/com/orthanc/controlplane/auth/WebAuthnService.scala` — `beginAuthentication()` returning `(challengeId, assertionRequestJson)` and `finishAuthentication(challengeId, credentialJson)` returning the matched identity ID. Updates `sign_count` on success via `IdentityRepository`
- [x] T015 Add Tapir endpoint declarations for authentication in `control-plane/src/main/scala/com/orthanc/controlplane/api/WebAuthnEndpoints.scala` — `POST /webauthn/authenticate/begin` (no body → `BeginAuthenticationResponse`) and `POST /webauthn/authenticate/finish` (`FinishAuthenticationRequest` → `AuthenticationSuccessResponse` with `Set-Cookie`). 401 for unrecognized credentials
- [x] T016 Define session endpoints in `control-plane/src/main/scala/com/orthanc/controlplane/api/SessionEndpoints.scala` — `GET /session` (requires session cookie → `SessionInfo`) and `POST /session/logout` (invalidate session, clear cookie → `LogoutResponse`). Both return 401 if not authenticated
- [x] T017 Wire authentication and session endpoint server logic in `control-plane/src/main/scala/com/orthanc/controlplane/api/ApiRoutes.scala` — connect authentication and session Tapir endpoints to `WebAuthnService` and `SessionManager`
- [x] T018 Update static HTML page `control-plane/src/main/resources/static/index.html` — add "Sign in" button (calls `/webauthn/authenticate/begin`, invokes `navigator.credentials.get()`, calls `/webauthn/authenticate/finish`), "Sign out" button (calls `/session/logout`), session status display (fetches `GET /session` to show identity ID or "not authenticated")

**Checkpoint**: Full round-trip works: register → sign out → sign in → same identity. Both ceremonies validated.

---

## Phase 5: Polish & Cross-Cutting Concerns

**Purpose**: Cleanup, error handling, and validation of the complete PoC.

- [x] T019 Add error handling for WebAuthn ceremony failures in `WebAuthnService` — catch Yubico library exceptions (`RegistrationFailedException`, `AssertionFailedException`) and map to meaningful error responses (400 for invalid ceremony, 401 for unrecognized credential)
- [x] T020 Verify existing tests still pass and add `SessionManagerSpec` in `control-plane/src/test/scala/com/orthanc/controlplane/auth/SessionManagerSpec.scala` — test create/validate/invalidate/expiry lifecycle
- [x] T021 Run quickstart.md validation — start the server, execute the manual test flow (register, sign out, sign in), verify all steps work as documented

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (T001-T003) — BLOCKS all user stories
- **US1 Registration (Phase 3)**: Depends on Phase 2 (T004-T008)
- **US2 Authentication (Phase 4)**: Depends on Phase 3 (T009-T013) — authentication requires at least one registered identity
- **Polish (Phase 5)**: Depends on Phase 4 (T014-T018)

### User Story Dependencies

- **US1 (Registration)**: Can start after Foundational — no dependency on US2
- **US2 (Authentication)**: Depends on US1 — needs `WebAuthnService` and `IdentityRepository` from US1 to exist. Authentication is meaningless without registration

### Within Each Phase

- Tasks marked [P] can run in parallel (T006 and T007 write to different files)
- All other tasks are sequential within their phase

### Parallel Opportunities

```text
Phase 2 parallel:
  T006 (SessionManager)  ←──┐
                             ├── both can start after T005
  T007 (ChallengeStore)  ←──┘
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T003)
2. Complete Phase 2: Foundational (T004-T008)
3. Complete Phase 3: User Story 1 — Registration (T009-T013)
4. **STOP and VALIDATE**: Open browser, register a passkey, verify session cookie and DB row
5. This alone proves: Yubico lib + Pekko HTTP + Tapir + PostgreSQL work together

### Full PoC (Both Stories)

1. Complete MVP above
2. Complete Phase 4: User Story 2 — Authentication (T014-T018)
3. Complete Phase 5: Polish (T019-T021)
4. **VALIDATE**: Full round-trip — register, sign out, sign in, same identity

---

## Notes

- All new source files go under `control-plane/src/main/scala/com/orthanc/controlplane/auth/` (new package)
- Endpoint files go under existing `control-plane/src/main/scala/com/orthanc/controlplane/api/`
- The `identities` table is a temporary PoC artifact — do not design for production use
- WebAuthn ceremonies cannot be automated in tests without a virtual authenticator; manual browser testing is the primary validation method
- Database name is configurable via `ORTHANC_DB_URL` environment variable
- Commit after each task or logical group
