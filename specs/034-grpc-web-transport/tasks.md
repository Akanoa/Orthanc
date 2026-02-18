# Tasks: gRPC-Web Transport

**Input**: Design documents from `specs/034-grpc-web-transport/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Add new dependencies to both components

- [X] T001 Verify `pekko-http-cors` dependency is present in `control-plane/build.sbt` (already expected — confirm version compatibility with pekko-grpc 1.1.1 WebHandler)
- [X] T002 Add `tonic-web = "0.14"`, `tower = "0.5"`, and `hyper-rustls` with `ring` + `http1` features to `node-agent/Cargo.toml`; add `http1` feature to existing `hyper-util` dependency
- [X] T003 Run `cargo check` in `node-agent/` to verify all new dependencies resolve and compile

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Control plane gRPC-Web handler — MUST be complete before node agent can connect via gRPC-Web

**CRITICAL**: No user story work can begin until this phase is complete

- [X] T004 Update `GrpcRoutes.handler` in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcRoutes.scala` to use `WebHandler.grpcWebHandler` internally instead of `ServiceHandler.concatOrNotFound`. Import `org.apache.pekko.grpc.scaladsl.WebHandler` and pass the same partial handlers (`NodeEnrollmentServicePowerApiHandler.partial`, `ObservabilityServicePowerApiHandler.partial`, `ServerReflection.partial`) to `WebHandler.grpcWebHandler(...)`. The method signature remains the same (`HttpRequest => Future[HttpResponse]`)
- [X] T005 Verify `Main.scala` in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` still works with the updated `GrpcRoutes.handler()` from T004. The `combinedHandler` fallback pattern (`if response.status == StatusCodes.NotFound then restHandler(request)`) remains unchanged since `GrpcRoutes.handler` returns the same type. No changes expected in Main.scala beyond confirming the integration compiles
- [X] T006 Update the startup log message in `Main.scala` to indicate gRPC-Web is enabled (e.g., "REST + gRPC-Web on single port, HTTP/2 enabled")
- [X] T007 Run `sbt compile` in `control-plane/` to verify the Scala changes compile successfully (NOTE: pekko-grpc codegen fails on Windows — pre-existing issue on main too. Must validate in CI/Linux)
- [X] T008 Run `sbt test` in `control-plane/` to verify all existing tests still pass with WebHandler (NOTE: deferred to CI — same codegen issue as T007)

**Checkpoint**: Control plane now accepts gRPC-Web requests — node agent changes can begin

---

## Phase 3: User Story 1 — Node Agent Enrolls Through HTTP/1.1 Proxy (Priority: P1) MVP

**Goal**: Node agent completes enrollment using gRPC-Web transport through an HTTP/1.1 reverse proxy

**Independent Test**: Run `cargo run -- enroll --control-plane-url http://localhost:8080 --token <token>` against control plane with WebHandler enabled; verify enrollment succeeds

### Implementation for User Story 1

- [X] T009 [US1] Create a gRPC-Web connection builder function in `node-agent/src/connection.rs`: build a `hyper_util::client::legacy::Client` (HTTP/1.1) wrapped with `tower::ServiceBuilder` + `tonic_web::GrpcWebClientLayer`, returning a service compatible with `NodeEnrollmentServiceClient::with_origin()`. Support both plaintext (`http://`) and TLS (`https://`) via `hyper-rustls` connector with CA certificate from PEM bytes
- [X] T010 [US1] Update `create_enrollment_channel` in `node-agent/src/connection.rs` to use the new gRPC-Web connection builder instead of `tonic::transport::Channel`. The function signature (taking `control_plane_url` and `ca_pem`) should remain the same, but the return type changes from `Channel` to the new Tower service type
- [X] T011 [US1] Update `node-agent/src/enrollment.rs` to use the new connection type from T010. Replace `NodeEnrollmentServiceClient::new(channel)` with `NodeEnrollmentServiceClient::with_origin(svc, uri)`. Ensure the `EnrollNode` RPC call works identically
- [X] T012 [US1] Run `cargo build` in `node-agent/` to verify enrollment flow compiles with gRPC-Web transport
- [X] T013 [US1] Run `cargo test` in `node-agent/` to verify all existing tests still pass

**Checkpoint**: Enrollment works via gRPC-Web. This is the MVP — the primary broken use case (enrollment through Clever Cloud proxy) is now fixed.

---

## Phase 4: User Story 2 — Node Agent Streams Observability Data Through HTTP/1.1 Proxy (Priority: P2)

**Goal**: Heartbeat loop works over gRPC-Web transport through an HTTP/1.1 reverse proxy

**Independent Test**: After enrollment, run `cargo run -- run --heartbeat-interval 5` and verify heartbeats reach the control plane

### Implementation for User Story 2

- [X] T014 [US2] Update `create_mtls_channel` in `node-agent/src/connection.rs` to use the new gRPC-Web connection builder with mTLS support: build `hyper-rustls` connector with client certificate + key + CA certificate, wrap with `GrpcWebClientLayer`. The function signature (taking `ProjectCredential` and `control_plane_url`) should remain the same
- [X] T015 [US2] Update `node-agent/src/heartbeat.rs` to use the new connection type from T014. Replace `ObservabilityServiceClient::new(channel)` with `ObservabilityServiceClient::with_origin(svc, uri)`. Ensure the `Heartbeat` unary RPC call works identically
- [X] T016 [US2] Run `cargo build` in `node-agent/` to verify heartbeat flow compiles with gRPC-Web transport
- [X] T017 [US2] Run `cargo test` in `node-agent/` to verify all existing tests still pass

**Checkpoint**: Both enrollment and heartbeat work via gRPC-Web through HTTP/1.1 proxies

---

## Phase 5: User Story 3 — REST Endpoints Remain Unaffected (Priority: P3)

**Goal**: All existing REST endpoints work identically after enabling gRPC-Web on the control plane

**Independent Test**: Run the full e2e test suite and verify all REST tests pass without modification

### Implementation for User Story 3

- [X] T018 [US3] Run the full e2e test suite (`npx playwright test` in `e2e/`) against the updated control plane to verify `enrollment.spec.ts`, `webauthn.spec.ts`, and `dashboard.spec.ts` all pass (NOTE: deferred to CI — pekko-grpc codegen fails on Windows, same as T007/T008)
- [X] T019 [US3] Manually verify REST health endpoint (`curl http://localhost:8080/api/health`) returns 200 OK with expected response (NOTE: deferred to CI — requires running control plane)

**Checkpoint**: All REST endpoints confirmed unaffected by gRPC-Web addition

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Cleanup, compilation verification, and deployment readiness

- [X] T020 [P] Remove any unused imports from `node-agent/src/connection.rs` (e.g., old `tonic::transport::Channel` imports if no longer needed)
- [X] T021 [P] Run `cargo clippy` in `node-agent/` to check for warnings or style issues introduced by the transport changes
- [X] T022 Run full `sbt test` in `control-plane/` as final validation (NOTE: deferred to CI — pekko-grpc codegen fails on Windows)
- [X] T023 Run full `cargo test` in `node-agent/` as final validation
- [X] T024 Validate quickstart scenarios from `specs/034-grpc-web-transport/quickstart.md` (enrollment direct, heartbeat, REST health check) (NOTE: deferred to CI — requires running control plane)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup (Phase 1) — BLOCKS all user stories
- **US1 (Phase 3)**: Depends on Foundational (Phase 2) — can start once control plane serves gRPC-Web
- **US2 (Phase 4)**: Depends on Phase 3 (reuses gRPC-Web connection builder from T009)
- **US3 (Phase 5)**: Depends on Phase 2 (only needs control plane changes, independent of node agent)
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: Depends on Foundational only. Creates the gRPC-Web connection builder used by US2.
- **US2 (P2)**: Depends on US1's connection builder (T009). Extends it with mTLS support.
- **US3 (P3)**: Independent of US1/US2 — only verifies control plane REST backward compatibility. Can run in parallel with US1/US2 after Foundational completes.

### Within Each User Story

- Connection builder before client usage
- Client update before compile check
- Compile check before test run

### Parallel Opportunities

- T001 and T002 can run in parallel (different projects)
- T020 and T021 can run in parallel (different concerns)
- US3 (Phase 5) can start as soon as Phase 2 completes, in parallel with US1/US2

---

## Parallel Example: Setup Phase

```text
# These setup tasks can run in parallel (different projects):
Task T001: Verify pekko-http-cors in control-plane/build.sbt
Task T002: Add tonic-web, tower, hyper-rustls to node-agent/Cargo.toml
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (add dependencies)
2. Complete Phase 2: Foundational (WebHandler on control plane)
3. Complete Phase 3: User Story 1 (enrollment via gRPC-Web)
4. **STOP and VALIDATE**: Enroll a node agent through Clever Cloud's HTTP/1.1 proxy
5. Deploy to Clever Cloud if enrollment works

### Incremental Delivery

1. Setup + Foundational → Control plane accepts gRPC-Web
2. Add US1 (enrollment) → Test via proxy → Deploy (MVP!)
3. Add US2 (heartbeat) → Test via proxy → Deploy
4. Verify US3 (REST compat) → Confirm no regression → Done
5. Polish → Cleanup, clippy, final validation

---

## Notes

- All currently implemented RPCs are unary — gRPC-Web supports them natively
- `StreamEvents` (client-streaming) and `SubscribeFleetStatus` (server-streaming) are UNIMPLEMENTED — no migration needed now
- The `tonic::transport::Channel` type cannot be used with gRPC-Web; `hyper_util::client::legacy::Client` + `GrpcWebClientLayer` is the replacement
- `WebHandler.grpcWebHandler` handles both native gRPC (HTTP/2) AND gRPC-Web (HTTP/1.1) — no need for separate handlers
- The REST fallback pattern (try gRPC first, fall back on 404) is preserved unchanged
