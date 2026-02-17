# Tasks: Control-Plane gRPC Endpoints for Node Enrollment & Heartbeat

**Input**: Design documents from `/specs/026-node-agent-enroll-heartbeat/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4)
- Include exact file paths in descriptions

## Phase 1: Setup (Build & gRPC Infrastructure)

**Purpose**: Add Pekko gRPC plugin, dependencies, and proto codegen to the build

- [ ] T001 Replace sbt-protoc with pekko-grpc-sbt-plugin 1.1.1 in `control-plane/project/plugins.sbt` — remove `sbt-protoc` and `compilerplugin` lines, add `pekko-grpc-sbt-plugin`
- [ ] T002 Enable PekkoGrpcPlugin and add Bouncy Castle dependencies in `control-plane/build.sbt` — add `.enablePlugins(PekkoGrpcPlugin)`, add `bcpkix-jdk18on` + `bcprov-jdk18on` 1.83, remove manual `PB.targets` / `PB.generate := Seq.empty`, configure `pekkoGrpcGeneratedSources` and `PB.protoSources`
- [ ] T003 Verify proto codegen compiles by running `sbt compile` — confirm generated ScalaPB message classes and Pekko gRPC service handler traits appear in `target/scala-3.3.4/src_managed/`
- [ ] T004 [P] Add gRPC config section to `control-plane/src/main/resources/application.conf` — add `orthanc.grpc.host`, `orthanc.grpc.port` (default 9090), `orthanc.ca.key-path`, `orthanc.ca.cert-path` with env var overrides
- [ ] T005 [P] Extend `AppConfig` with `GrpcConfig` and `CaConfig` case classes in `control-plane/src/main/scala/com/orthanc/controlplane/config/AppConfig.scala`

---

## Phase 2: Foundational (Database & Domain Models)

**Purpose**: Create enrollment database tables and domain models that ALL user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [ ] T006 Create `V011__create_enrollment_tables.sql` migration in `control-plane/src/main/resources/db/migration/` — full `enrollment_tokens` table (with `secret_hash`, `usage_mode`, `max_uses`, `usage_count`, `status`, resource envelope columns, `expires_at`, scope columns), full `node_registrations` table (with resource reservation, `last_heartbeat_at`, `hostname`, `agent_version`, `enrollment_token_id`), `node_credentials` table (with `certificate_serial`, `certificate_fingerprint`, `status`, lifecycle timestamps), all indices from data-model.md
- [ ] T007 [P] Create `EnrollmentToken` domain model in `control-plane/src/main/scala/com/orthanc/controlplane/model/EnrollmentToken.scala` — case class with all fields from data-model.md, `TokenStatus` enum (Active/Expired/Revoked/Exhausted), `TokenUsageMode` enum (SingleUse/MultiUse)
- [ ] T008 [P] Create `NodeRegistration` domain model in `control-plane/src/main/scala/com/orthanc/controlplane/model/NodeRegistration.scala` — case class with all fields, `RegistrationStatus` enum (Active/Draining/Decommissioned)
- [ ] T009 [P] Create `NodeCredential` domain model in `control-plane/src/main/scala/com/orthanc/controlplane/model/NodeCredential.scala` — case class with all fields, `CredentialStatus` enum (Active/GracePeriod/Revoked)
- [ ] T010 [P] Add new `AuditAction` values (`EnrollmentTokenRevoked`, `NodeEnrolled`, `NodeUnenrolled`, `NodeDecommissioned`, `NodeCredentialIssued`) in `control-plane/src/main/scala/com/orthanc/controlplane/model/AuditEntry.scala`
- [ ] T011 [P] Create `EnrollmentTokenRepository` in `control-plane/src/main/scala/com/orthanc/controlplane/repository/EnrollmentTokenRepository.scala` — `insert(token)`, `findBySecretHash(hash): Option[EnrollmentToken]`, `listByProjectId(projectId, statusFilter)`, `updateStatus(id, status)`, `incrementUsageCount(id): Boolean` (atomic UPDATE WHERE usage_count < max_uses)
- [ ] T012 [P] Create `NodeRegistrationRepository` in `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala` — `insert(registration)`, `findById(id): Option[NodeRegistration]`, `findByIdAndProject(nodeId, projectId)`, `listByProjectId(projectId, statusFilter)`, `updateStatus(id, status)`, `updateLastHeartbeat(id, timestamp)`
- [ ] T013 [P] Create `NodeCredentialRepository` in `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeCredentialRepository.scala` — `insert(credential)`, `findActiveByRegistrationId(registrationId)`, `findBySerial(serial)`
- [ ] T014 Update `PostgresSpec` test base in `control-plane/src/test/scala/com/orthanc/controlplane/test/PostgresSpec.scala` — remove manual enrollment_tokens/node_registrations CREATE TABLE from `beforeAll()` (V011 migration now creates them), add `node_credentials` to TRUNCATE list
- [ ] T015 Add enrollment test helpers to `TestDataFactory` in `control-plane/src/test/scala/com/orthanc/controlplane/test/TestDataFactory.scala` — `createEnrollmentToken(projectId, createdBy, secretHash, ...)`, `createNodeRegistration(projectId, tokenId, ...)`, `createNodeCredential(registrationId, ...)`
- [ ] T016 Verify foundational phase by running `sbt compile test` — all existing tests must still pass with the new migration and updated PostgresSpec

**Checkpoint**: Database schema, domain models, and repositories ready — user story implementation can begin

---

## Phase 3: User Story 3 — gRPC Token Management (Priority: P1)

**Goal**: Project owners can create, list, and revoke enrollment tokens via gRPC RPCs with full ADR-0017 token model (hashed secrets, resource envelopes, expiration, usage modes)

**Independent Test**: Call `CreateEnrollmentToken`, verify response contains `token_secret`. Call `ListEnrollmentTokens`, verify the token appears. Call `RevokeEnrollmentToken`, verify token status is REVOKED.

**Why US3 first**: Token management is a prerequisite for US1 (EnrollNode needs a token to exist). Implementing token CRUD first enables testing enrollment in isolation.

### Implementation

- [ ] T017 [US3] Create `GrpcSessionInterceptor` in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcSessionInterceptor.scala` — extract `session-token` from gRPC request metadata, validate via `SessionManager.validate()`, inject authenticated `accountId` into call context. Return `UNAUTHENTICATED` gRPC status if token is missing or invalid. Used by management RPCs (CreateEnrollmentToken, ListEnrollmentTokens, RevokeEnrollmentToken, UnenrollNode, ListEnrolledNodes). NOT applied to EnrollNode (uses token-in-body) or Heartbeat (uses mTLS).
- [ ] T018 [US3] Implement `EnrollmentService.createToken(projectId, createdBy, resourceEnvelope, usageMode, maxUses, expiresAt)` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala` — generate 256-bit random secret, compute SHA-256 hash, store hash in DB via repository, return raw base64url secret + token ID (FR-005), audit log token creation (FR-011)
- [ ] T019 [US3] Implement `EnrollmentService.listTokens(projectId, statusFilter)` in same file — delegate to repository, map to proto `EnrollmentTokenInfo` shape
- [ ] T020 [US3] Implement `EnrollmentService.revokeToken(tokenId, reason)` in same file — update status to REVOKED via repository (FR-008), audit log revocation (FR-011)
- [ ] T021 [US3] Implement `CreateEnrollmentToken`, `ListEnrollmentTokens`, `RevokeEnrollmentToken` RPC handlers in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala` — translate proto requests to service calls using authenticated accountId from `GrpcSessionInterceptor`, translate service results to proto responses, ensure token secret never logged (FR-009)
- [ ] T022 [US3] Write `EnrollmentServiceSpec` tests for token management in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — test create (secret returned, hash stored), list (metadata returned, no secret), revoke (status changes), expired token detection, usage mode validation

**Checkpoint**: Token management RPCs functional. Can create, list, and revoke tokens via gRPC.

---

## Phase 4: User Story 1 — Node Enrolls via gRPC (Priority: P1) MVP

**Goal**: A node agent presents an enrollment token to `EnrollNode` and receives a node ID, project ID, and mTLS certificates in a single atomic transaction

**Independent Test**: Call `EnrollNode` with a valid token, verify response contains `node_id`, `project_id`, PEM-encoded certificates. Call with expired/revoked token, verify rejection.

### Implementation

- [ ] T023 [US1] Implement `CertificateService` in `control-plane/src/main/scala/com/orthanc/controlplane/service/CertificateService.scala` — load or generate self-signed CA key pair from configured path (Bouncy Castle `JcaX509v3CertificateBuilder`), `issueCertificate(nodeId, projectId): (certPem, keyPem, caCertPem)` method that generates RSA key pair, builds X.509 cert with node_id/project_id in subject DN, signs with CA key, returns PEM-encoded bytes (FR-010)
- [ ] T024 [US1] Implement `EnrollmentService.enrollNode(tokenSecret, nodeCapacity, hostname, os, agentVersion)` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala` — single DB transaction: hash secret → find token → validate (status, expiration, usage count) → validate capacity (FR-004) → insert node registration → increment token usage (atomic, FR-003) → call CertificateService → insert node credential → return enrollment result. Audit log enrollment (FR-011).
- [ ] T025 [US1] Implement `EnrollNode` RPC handler in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala` — translate proto `EnrollNodeRequest` to service call, map result to `EnrollNodeResponse` with `accepted`, `rejection_reason`, certificates. No session auth required (token-in-body authentication).
- [ ] T026 [US1] Write `CertificateServiceSpec` tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/CertificateServiceSpec.scala` — test CA key generation, certificate issuance (valid X.509, correct subject DN), PEM encoding/decoding round-trip, missing CA key path error handling
- [ ] T027 [US1] Write `EnrollmentServiceSpec` tests for enrollment in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — test successful enrollment (token consumed, registration created, credential stored), expired token rejection, revoked token rejection, exhausted token rejection, capacity validation failure, concurrent enrollment atomicity (SC-003)

**Checkpoint**: Full enrollment flow works — create token → enroll node → receive certificates.

---

## Phase 5: User Story 2 — Node Sends Heartbeat via gRPC (Priority: P1)

**Goal**: An enrolled node sends heartbeats to the control plane, which acknowledges them, updates `last_heartbeat_at`, and returns directives for DRAINING nodes

**Independent Test**: Enroll a node, call `Heartbeat` with valid data, verify `acknowledged=true` and `last_heartbeat_at` updated in DB.

### Implementation

- [ ] T028 [US2] Implement `HeartbeatService` in `control-plane/src/main/scala/com/orthanc/controlplane/service/HeartbeatService.scala` — `processHeartbeat(nodeId, projectId, resourceUsage): HeartbeatResult` that validates registration exists and project matches, updates `last_heartbeat_at`, returns acknowledged + directives (DIRECTIVE_UNENROLL_PROJECT if status is DRAINING, FR-007)
- [ ] T029 [US2] Implement `Heartbeat` RPC handler in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/HeartbeatServiceImpl.scala` — implement `ObservabilityService.Heartbeat` trait method, translate proto request to service call, map result to `HeartbeatResponse` with acknowledged flag and directives list. Return UNIMPLEMENTED for all other ObservabilityService RPCs. No session auth required (mTLS authentication).
- [ ] T030 [US2] Write `HeartbeatServiceSpec` tests in `control-plane/src/test/scala/com/orthanc/controlplane/service/HeartbeatServiceSpec.scala` — test successful heartbeat (acknowledged, timestamp updated), unknown node rejection, project mismatch rejection, DRAINING node returns unenroll directive, DECOMMISSIONED node rejected

**Checkpoint**: Heartbeat flow works — enrolled node sends heartbeat, receives acknowledgement and directives.

---

## Phase 6: User Story 4 — Node Lifecycle Management (Priority: P2)

**Goal**: Project owners can list enrolled nodes and initiate unenrollment, which causes the next heartbeat to return an unenroll directive

**Independent Test**: Enroll a node, call `ListEnrolledNodes`, verify it appears. Call `UnenrollNode`, call `Heartbeat`, verify unenroll directive is present.

### Implementation

- [ ] T031 [US4] Implement `EnrollmentService.listEnrolledNodes(projectId, statusFilter)` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala` — delegate to repository, map to proto `EnrolledNodeInfo` shape
- [ ] T032 [US4] Implement `EnrollmentService.unenrollNode(nodeId, projectId, reason)` in same file — validate registration exists and is ACTIVE, transition to DRAINING status, audit log unenrollment (FR-011)
- [ ] T033 [US4] Implement `ListEnrolledNodes` and `UnenrollNode` RPC handlers in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala` — translate proto requests to service calls using authenticated accountId from `GrpcSessionInterceptor`, map results to proto responses
- [ ] T034 [US4] Write `EnrollmentServiceSpec` tests for node lifecycle in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala` — test list nodes (filters by project and status), unenroll active node (transitions to DRAINING), unenroll decommissioned node (rejected), integration with heartbeat (unenrolled node gets directive)

**Checkpoint**: Full node lifecycle works — create token → enroll → heartbeat → unenroll → heartbeat returns directive.

---

## Phase 7: gRPC Server Wiring & REST Migration

**Purpose**: Wire gRPC services into a server binding alongside the existing REST API, and migrate existing REST enrollment endpoints to use the new hashed-token schema

- [ ] T035 Create `GrpcServer` in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcServer.scala` — bind Pekko HTTP server on gRPC port with HTTP/2 enabled, combine `NodeEnrollmentServiceHandler` and `ObservabilityServiceHandler` via `ServiceHandler.concatOrNotFound`, apply `GrpcSessionInterceptor` to management RPCs, register with `CoordinatedShutdown` for graceful drain
- [ ] T036 Wire gRPC server in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — instantiate `CertificateService`, `EnrollmentService`, `HeartbeatService`, `NodeEnrollmentServiceImpl`, `HeartbeatServiceImpl`, create `GrpcServer`, start alongside HTTP server, coordinate shutdown of both
- [ ] T037 Migrate `EnrollmentScopeService` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentScopeService.scala` to use the new `enrollment_tokens` schema — update `createTenantScopedToken` and `createProjectScopedToken` to generate 256-bit random secret, compute SHA-256 hash, store hash + default usage_mode/max_uses/status/expires_at in the V011 table schema. Return token ID (REST endpoints don't expose the raw secret). Update `EnrollmentEndpoints` response if needed.
- [ ] T038 Update `EnrollmentScopeServiceSpec` in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentScopeServiceSpec.scala` — verify existing tests still pass with the new hashed-token schema, add test that `secret_hash` is populated and non-null after token creation
- [ ] T039 Verify full integration by running `sbt compile test` — all existing and new tests pass, both HTTP and gRPC servers start correctly

**Checkpoint**: Both REST and gRPC servers running, all RPCs accessible, REST endpoints compatible with new schema.

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: CI pipeline update, final verification, cleanup

- [ ] T040 [P] Update `.gitlab-ci.yml` to add Bouncy Castle and gRPC-related setup if needed — ensure CI pipeline handles proto codegen, verify unit and integration test jobs include the new tests
- [ ] T041 [P] Verify log sanitization (SC-005) — search all new source files for any logging of token secrets or private keys, ensure only token IDs and certificate serials appear in logs
- [ ] T042 [P] Verify audit trail completeness (SC-006) — check all service methods that mutate enrollment state include audit repository calls
- [ ] T043 Run full test suite and compile — `sbt compile test` must pass with zero failures

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1 (build must compile with gRPC plugin)
- **Phase 3 (US3 Token Management)**: Depends on Phase 2 (needs repositories + models)
- **Phase 4 (US1 Enrollment)**: Depends on Phase 3 (EnrollNode needs tokens to exist)
- **Phase 5 (US2 Heartbeat)**: Depends on Phase 2 (needs NodeRegistrationRepository). Can run in parallel with Phase 4 if test data is inserted directly.
- **Phase 6 (US4 Node Lifecycle)**: Depends on Phase 2 (needs repositories). Can run in parallel with Phase 4/5.
- **Phase 7 (Wiring + REST Migration)**: Depends on Phases 3–6 (all service implementations must exist). REST migration (T037–T038) depends on V011 schema from Phase 2.
- **Phase 8 (Polish)**: Depends on Phase 7

### User Story Dependencies

- **US3 (Token Management)**: Can start after Phase 2 — no dependencies on other stories
- **US1 (Enrollment)**: Depends on US3 (needs token creation to test enrollment)
- **US2 (Heartbeat)**: Can start after Phase 2 — needs enrolled nodes for testing (can use TestDataFactory)
- **US4 (Node Lifecycle)**: Can start after Phase 2 — independent of other stories

### Critical Path

```
Phase 1 → Phase 2 → Phase 3 (US3) → Phase 4 (US1) → Phase 7 (Wiring + REST Migration) → Phase 8
                   ↘ Phase 5 (US2) ↗
                   ↘ Phase 6 (US4) ↗
```

### Within Each User Story

- Service logic before gRPC handlers
- gRPC handlers before tests (tests call service layer directly)
- All tests must pass before moving to next phase

### Parallel Opportunities

**Phase 2 (Foundational)**: T007, T008, T009, T010, T011, T012, T013 can all run in parallel (different files)

**After Phase 2**: US2 (Heartbeat) and US4 (Node Lifecycle) can run in parallel with US3/US1 if test data is inserted via TestDataFactory

**Phase 7**: REST migration (T037–T038) can run in parallel with gRPC server wiring (T035–T036)

---

## Implementation Strategy

### MVP First (US3 + US1)

1. Complete Phase 1: Setup (build infrastructure)
2. Complete Phase 2: Foundational (DB + models + repos)
3. Complete Phase 3: US3 Token Management (create/list/revoke tokens)
4. Complete Phase 4: US1 Enrollment (enroll node, receive certificates)
5. **STOP and VALIDATE**: Token creation → enrollment → certificate issuance works end-to-end
6. Continue to US2 (Heartbeat) and US4 (Node Lifecycle)

### Incremental Delivery

1. Setup + Foundational → Build compiles with gRPC stubs
2. Add US3 → Token management works via gRPC
3. Add US1 → Full enrollment flow works (MVP!)
4. Add US2 → Heartbeat loop works
5. Add US4 → Node lifecycle management works
6. Wire + Polish → Full production-ready feature

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- US3 is implemented before US1 because enrollment requires tokens to exist
- Existing `EnrollmentScopeService` is migrated (T037) to use hashed tokens for V011 schema compatibility. `EnrollmentEndpoints` (REST) continue to serve scope-narrowing but now create proper hashed tokens
- gRPC management RPCs use `GrpcSessionInterceptor` (T017) for session-based auth; `EnrollNode` uses token-in-body; `Heartbeat` uses mTLS (deferred to future)
- Proto files are NOT modified — all contracts are pre-existing
- The `PB.generate := Seq.empty` override is removed; if Windows proto codegen fails, address in T003
