# Tasks: OpenAPI Endpoint

**Input**: Design documents from `/specs/024-openapi-endpoint/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Tests**: Included — constitution v1.2.0 mandates testing for all features.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

- **Control-plane**: `control-plane/src/main/scala/com/orthanc/controlplane/`
- **Tests**: `control-plane/src/test/scala/com/orthanc/controlplane/`
- **Build**: `control-plane/build.sbt`

---

## Phase 1: Setup

**Purpose**: Add dependency and create shared security infrastructure

- [ ] T001 Add `pekko-http-cors` dependency to `control-plane/build.sbt` (`"org.apache.pekko" %% "pekko-http-cors" % PekkoHttpVersion`)
- [ ] T002 Create `AuthContext` case class and shared `PartialServerEndpoint` with `serverSecurityLogic` using `auth.apiKey(cookie[String]("session"))` in `control-plane/src/main/scala/com/orthanc/controlplane/api/auth/AuthEndpointSecurity.scala`. Integrate with existing `SessionManager.validate` and `AuthDirectives` logic. The security logic must return `AuthContext(accountId: UUID)` on success or `ErrorResponse(401, ...)` on failure.
- [ ] T003 Verify project compiles after T001+T002 by running `sbt compile`

**Checkpoint**: Shared security base endpoint available; CORS dependency resolved.

---

## Phase 2: Foundational (securityIn Migration)

**Purpose**: Migrate all 34 authenticated endpoints from plain `.in(cookie[...])` to `.securityIn(auth.apiKey(...))` using the shared `PartialServerEndpoint` from T002. This is blocking — the OpenAPI document quality depends on correct security annotations.

**CRITICAL**: No user story work can begin until this phase is complete. Each task below modifies both the endpoint definitions (replacing cookie input with securityIn base) and the serverLogic signatures (from `(maybeCookie, input) => ...` to `(ctx: AuthContext) => (input) => ...`). Existing runtime behavior must be preserved.

- [ ] T004 [P] Migrate `SessionEndpoints.scala` (2 endpoints: getSession, logout) to use shared `PartialServerEndpoint` from `AuthEndpointSecurity`. Replace `cookie[Option[String]]("session")` input with the securityIn base. Update `serverLogic` to receive `AuthContext` as first parameter. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/SessionEndpoints.scala`
- [ ] T005 [P] Migrate `AccountEndpoints.scala` (7 endpoints) to use shared `PartialServerEndpoint`. Replace `sessionCookieInput` with securityIn base. Update all 7 `serverLogic` handlers. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/AccountEndpoints.scala`
- [ ] T006 [P] Migrate `TenantEndpoints.scala` (5 endpoints) to use shared `PartialServerEndpoint`. Replace `sessionCookieInput` with securityIn base. Update all 5 `serverLogic` handlers. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/TenantEndpoints.scala`
- [ ] T007 [P] Migrate `InvitationEndpoints.scala` (6 endpoints) to use shared `PartialServerEndpoint`. Replace `sessionCookieInput` with securityIn base. Update all 6 `serverLogic` handlers. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/InvitationEndpoints.scala`
- [ ] T008 [P] Migrate `MembershipEndpoints.scala` (5 endpoints) to use shared `PartialServerEndpoint`. Replace `sessionCookieInput` with securityIn base. Update all 5 `serverLogic` handlers. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/MembershipEndpoints.scala`
- [ ] T009 [P] Migrate `ProjectEndpoints.scala` (5 endpoints) to use shared `PartialServerEndpoint`. Replace `sessionCookieInput` with securityIn base. Update all 5 `serverLogic` handlers. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/ProjectEndpoints.scala`
- [ ] T010 [P] Migrate `EnrollmentEndpoints.scala` (3 endpoints) to use shared `PartialServerEndpoint`. Replace `sessionCookieInput` with securityIn base. Update all 3 `serverLogic` handlers. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/EnrollmentEndpoints.scala`
- [ ] T011 [P] Migrate `AuditEndpoints.scala` (1 endpoint) to use shared `PartialServerEndpoint`. Replace `sessionCookieInput` with securityIn base. Update `serverLogic` handler. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/AuditEndpoints.scala`
- [ ] T012 Verify all endpoint migrations compile and existing tests pass by running `sbt test`

**Checkpoint**: All 34 authenticated endpoints use `securityIn`; OpenAPI doc now shows `securitySchemes` and per-operation `security` requirements. Existing tests still pass.

---

## Phase 3: User Story 1 — Download the OpenAPI Specification (Priority: P1) MVP

**Goal**: Expose GET /openapi.json and GET /openapi.yaml endpoints that serve the complete, valid OpenAPI 3.x document with CORS headers.

**Independent Test**: Request the endpoint, validate the returned document against OpenAPI 3.x JSON Schema, confirm all endpoints are present and security schemes are declared.

### Tests for User Story 1

- [ ] T013 [P] [US1] Create `OpenApiSpec.scala` with tests: (1) generated OpenAPI doc is valid OpenAPI 3.x, (2) all 38+ endpoints are present in the doc paths, (3) authenticated endpoints have security requirements, (4) public endpoints (health, version, webauthn, openapi) have no security requirements, (5) every endpoint has a non-empty description, (6) CORS headers are present on GET /openapi.json and GET /openapi.yaml responses (Access-Control-Allow-Origin: *). File: `control-plane/src/test/scala/com/orthanc/controlplane/api/OpenApiSpec.scala`

### Implementation for User Story 1

- [ ] T014 [US1] Create `OpenApiEndpoints.scala` with: (1) generate OpenAPI doc once at startup using `OpenAPIDocsInterpreter().toOpenAPI(allEndpoints, ...)`, (2) serialize to JSON via `Printer.spaces2.print(openApiDocs.asJson)` and YAML via `openApiDocs.toYaml`, (3) define `GET /openapi.json` endpoint returning the cached JSON string with `application/json` content type, (4) define `GET /openapi.yaml` endpoint returning the cached YAML string with `application/x-yaml` content type. Both endpoints are public (no securityIn). File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/OpenApiEndpoints.scala`
- [ ] T015 [US1] Update `ApiRoutes.scala`: (1) wrap the OpenAPI doc routes with `cors()` directive from `pekko-http-cors` using `CorsSettings` that allows all origins and GET+OPTIONS methods, (2) customize `SwaggerInterpreter` with enriched `Info` (add description field), (3) rename `yamlName` to `"openapi.yaml"` in `SwaggerUIOptions`. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/ApiRoutes.scala`
- [ ] T016 [US1] Update `Main.scala`: (1) add `OpenApiEndpoints` to `allEndpoints` list (so the openapi endpoints themselves appear in the doc), (2) add `OpenApiEndpoints` routes to `allRoutes` list, (3) pass the CORS-wrapped OpenAPI routes to `ApiRoutes.create`. File: `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`
- [ ] T017 [US1] Run `sbt test` to verify all tests pass including the new `OpenApiSpec`

**Checkpoint**: `GET /openapi.json` and `GET /openapi.yaml` return valid, complete OpenAPI documents with CORS headers. Swagger UI at `/docs` uses the improved spec.

---

## Phase 4: User Story 2 — Browse Interactive API Documentation (Priority: P2)

**Goal**: Ensure every endpoint in the Swagger UI has a human-readable description, proper tag grouping, and visible security indicators (padlock icons on authenticated endpoints).

**Independent Test**: Open `/docs` in a browser; verify every endpoint shows a description, endpoints are grouped by tag, and authenticated endpoints show padlock icons.

### Implementation for User Story 2

- [ ] T018 [P] [US2] Add `.description("...")` to all 4 endpoints in `WebAuthnEndpoints.scala`. Each description must explain what the endpoint does, that it is public, and notable behavior (e.g., "Sets a session cookie on success"). File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/WebAuthnEndpoints.scala`
- [ ] T019 [P] [US2] Add `.description("...")` to the 2 endpoints in `SessionEndpoints.scala`. Describe session retrieval and logout behavior. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/SessionEndpoints.scala`
- [ ] T020 [P] [US2] Add `.description("...")` to all 7 endpoints in `AccountEndpoints.scala`. Describe each operation, required auth, and notable behavior (e.g., "Last credential cannot be deleted"). File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/AccountEndpoints.scala`
- [ ] T021 [P] [US2] Add `.description("...")` to all 5 endpoints in `TenantEndpoints.scala`. Describe each operation, required role (Owner/Admin/Member), and notable behavior (e.g., "Soft-deletes the tenant"). File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/TenantEndpoints.scala`
- [ ] T022 [P] [US2] Add `.description("...")` to all 6 endpoints in `InvitationEndpoints.scala`. Describe each operation and required role. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/InvitationEndpoints.scala`
- [ ] T023 [P] [US2] Add `.description("...")` to all 5 endpoints in `MembershipEndpoints.scala`. Describe each operation and required role. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/MembershipEndpoints.scala`
- [ ] T024 [P] [US2] Add `.description("...")` to all 5 endpoints in `ProjectEndpoints.scala`. Describe each operation and required role. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/ProjectEndpoints.scala`
- [ ] T025 [P] [US2] Add `.description("...")` to all 3 endpoints in `EnrollmentEndpoints.scala`. Describe each operation and required role. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/EnrollmentEndpoints.scala`
- [ ] T026 [P] [US2] Add `.description("...")` to the 1 endpoint in `AuditEndpoints.scala`. Describe the operation, required permission (ViewAudit), and query parameters. File: `control-plane/src/main/scala/com/orthanc/controlplane/api/endpoints/AuditEndpoints.scala`
- [ ] T027 [US2] Run `sbt test` to verify all tests pass (including the OpenApiSpec description coverage test from T013)

**Checkpoint**: Every endpoint in Swagger UI has a description. Authenticated endpoints show padlock icons. Tags group endpoints by domain.

---

## Phase 5: User Story 3 — Generate a Typed API Client (Priority: P3)

**Goal**: Validate that the OpenAPI document is accurate enough for standard code generators to produce compilable client libraries.

**Independent Test**: Download the OpenAPI JSON, run openapi-generator-cli against it, verify the generated client compiles.

### Tests for User Story 3

- [ ] T028 [US3] Add a test to `OpenApiSpec.scala` that serializes the generated OpenAPI document to JSON, writes it to a temp file, and validates it can be parsed back as a valid OpenAPI model (round-trip validation). File: `control-plane/src/test/scala/com/orthanc/controlplane/api/OpenApiSpec.scala`

### Implementation for User Story 3

- [ ] T029 [US3] Review the generated OpenAPI JSON for code-generation readiness: (1) verify all request/response body schemas have named types (no anonymous inline schemas that produce `InlineObject1` names in generators), (2) verify path parameter names are consistent and descriptive, (3) verify operation IDs are present and unique (Tapir generates them from method+path by default). Fix any issues found in endpoint definitions. Files: any endpoint file that needs adjustment
- [ ] T030 [US3] Run `sbt test` to confirm all tests pass after any adjustments

**Checkpoint**: OpenAPI document is code-generation ready. A standard generator can consume it without errors.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation and cleanup

- [ ] T031 Run full `sbt test` suite to verify no regressions across all phases
- [ ] T032 Verify CORS is covered by automated tests in `OpenApiSpec.scala` (T013 test 6). If the test does not exercise the full HTTP route (only the Tapir model), add a Pekko HTTP `TestKit` route test for `OPTIONS /openapi.json` preflight handling in `control-plane/src/test/scala/com/orthanc/controlplane/api/OpenApiSpec.scala`
- [ ] T033 Run quickstart.md validation: start the server and confirm all verification steps pass (`GET /openapi.json`, `GET /openapi.yaml`, `GET /docs`, CORS headers)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 completion — BLOCKS all user stories
- **US1 (Phase 3)**: Depends on Phase 2 completion
- **US2 (Phase 4)**: Depends on Phase 2 completion — can run in parallel with US1
- **US3 (Phase 5)**: Depends on Phase 3 (US1) completion (needs the OpenAPI doc endpoints)
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Depends on Foundational (Phase 2) — no dependencies on other stories
- **User Story 2 (P2)**: Depends on Foundational (Phase 2) — can run in parallel with US1 (touches different parts of the same files but only adds `.description()`, no structural conflicts)
- **User Story 3 (P3)**: Depends on US1 (needs the generated OpenAPI document to validate)

### Within Each User Story

- Tests written first (T013 before T014-T016)
- Models/infrastructure before endpoints
- Core implementation before integration/wiring
- `sbt test` at each checkpoint

### Parallel Opportunities

- **Phase 2**: All migration tasks T004–T011 can run in parallel (each touches a different file)
- **Phase 4**: All description tasks T018–T026 can run in parallel (each touches a different file)
- **Phase 3 + Phase 4**: US1 and US2 can proceed in parallel after Phase 2

---

## Parallel Example: Phase 2 (securityIn Migration)

```bash
# All 8 endpoint files can be migrated simultaneously:
Task: "Migrate SessionEndpoints.scala to securityIn"
Task: "Migrate AccountEndpoints.scala to securityIn"
Task: "Migrate TenantEndpoints.scala to securityIn"
Task: "Migrate InvitationEndpoints.scala to securityIn"
Task: "Migrate MembershipEndpoints.scala to securityIn"
Task: "Migrate ProjectEndpoints.scala to securityIn"
Task: "Migrate EnrollmentEndpoints.scala to securityIn"
Task: "Migrate AuditEndpoints.scala to securityIn"

# Then compile check:
Task: "Verify all endpoint migrations compile and tests pass"
```

## Parallel Example: Phase 4 (Endpoint Descriptions)

```bash
# All 9 endpoint files can have descriptions added simultaneously:
Task: "Add descriptions to WebAuthnEndpoints.scala"
Task: "Add descriptions to SessionEndpoints.scala"
Task: "Add descriptions to AccountEndpoints.scala"
Task: "Add descriptions to TenantEndpoints.scala"
Task: "Add descriptions to InvitationEndpoints.scala"
Task: "Add descriptions to MembershipEndpoints.scala"
Task: "Add descriptions to ProjectEndpoints.scala"
Task: "Add descriptions to EnrollmentEndpoints.scala"
Task: "Add descriptions to AuditEndpoints.scala"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001–T003)
2. Complete Phase 2: Foundational securityIn migration (T004–T012)
3. Complete Phase 3: User Story 1 — OpenAPI endpoints (T013–T017)
4. **STOP and VALIDATE**: `GET /openapi.json` returns valid, complete OpenAPI doc
5. Deploy/demo if ready — developers can already generate clients

### Incremental Delivery

1. Setup + Foundational → Security annotations in place
2. Add US1 → Downloadable OpenAPI doc available (MVP!)
3. Add US2 → Rich descriptions in Swagger UI
4. Add US3 → Code-generation validated
5. Polish → CORS verified, full regression pass

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- Each user story is independently completable and testable
- Commit after each task or logical group — use `--no-gpg-sign`
- The securityIn migration (Phase 2) is the riskiest phase — it changes endpoint type signatures across 8 files and all their serverLogic handlers. Run `sbt test` after completion.
- Descriptions (Phase 4) are low-risk — additive-only annotations with no behavioral changes
