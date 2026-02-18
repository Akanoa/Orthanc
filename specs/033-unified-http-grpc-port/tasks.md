# Tasks: Unified HTTP/gRPC Port

**Input**: Design documents from `/specs/033-unified-http-grpc-port/`
**Prerequisites**: plan.md, spec.md, research.md, quickstart.md

**Tests**: Not explicitly requested. Existing tests must continue to pass after migration.

**Organization**: Tasks grouped by user story. US1 (single-port serving) is the core migration. US2 (simplified config) removes the separate gRPC config. US3 (graceful shutdown) verifies shutdown works with the unified server.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Replace build tooling — sbt plugins and dependencies

- [X] T001 Replace `sbt-protoc` and `scalapb.compilerplugin` with `pekko-grpc-sbt-plugin` (1.2.0) in `control-plane/project/plugins.sbt`. Remove the `libraryDependencies += "com.thesamet.scalapb" %% "compilerplugin"` line. Add `addSbtPlugin("org.apache.pekko" % "pekko-grpc-sbt-plugin" % "1.2.0")`
- [X] T002 Update `control-plane/build.sbt`: (a) Add `.enablePlugins(PekkoGrpcPlugin)` to the project. (b) Remove `grpc-netty-shaded`, `grpc-services`, and `scalapb-runtime-grpc` dependencies. (c) Remove the `scalapb-runtime` dependency with `"compile;protobuf"` config (pekko-grpc bundles ScalaPB). (d) Add `pekkoGrpcGeneratedSources := Seq(PekkoGrpc.Server)`, `pekkoGrpcGeneratedLanguages := Seq(PekkoGrpc.Scala)`, and `pekkoGrpcCodeGeneratorSettings += "server_power_apis"`. (e) Replace the existing `Compile / PB.targets` and `Compile / PB.protoSources` with pekko-grpc equivalents pointing to `proto/` directory. (f) Keep the Windows skip logic for codegen
- [X] T003 Regenerate protobuf/gRPC code by running sbt compile (on Linux/Docker if on Windows). Verify that pekko-grpc generates `NodeEnrollmentServiceHandler`, `ObservabilityServiceHandler`, and Power API service traits in `control-plane/src/main/scala-protobuf/` (or target directory)

**Checkpoint**: Build tooling migrated. sbt compiles with pekko-grpc plugin. Generated code available.

---

## Phase 2: Foundational

**Purpose**: Rewrite gRPC service implementations to use pekko-grpc generated traits. These must compile before the server can be unified.

**CRITICAL**: No user story work can begin until this phase is complete.

- [X] T004 Rewrite `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala` to implement the pekko-grpc generated `NodeEnrollmentService` trait (Power API variant) instead of `NodeEnrollmentServiceGrpc.NodeEnrollmentService`. Unary RPCs keep `Future` return types. Update imports from ScalaPB grpc-java types to pekko-grpc types. For Power API methods, extract session-token from the `Metadata` parameter using a shared helper (see T006)
- [X] T005 Rewrite `control-plane/src/main/scala/com/orthanc/controlplane/grpc/HeartbeatServiceImpl.scala` to implement the pekko-grpc generated `ObservabilityService` trait (Power API variant) instead of `ObservabilityServiceGrpc.ObservabilityService`. Convert streaming RPC stubs from `StreamObserver` to `Source.failed(...)` pattern. Unary heartbeat RPC keeps `Future` return type
- [X] T006 Rewrite `control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcSessionInterceptor.scala`: replace the `io.grpc.ServerInterceptor` with a helper object/method that extracts and validates `session-token` from pekko-grpc `Metadata`. Provide a method like `validateSession(metadata: Metadata): UUID` that throws `StatusException(UNAUTHENTICATED)` if invalid, used by service impl methods that need auth. Keep the `EnrollNode` bypass (no session check in that method)

**Checkpoint**: All gRPC service implementations compile against pekko-grpc traits. No server wiring yet.

---

## Phase 3: User Story 1 — Single-Port Deployment (Priority: P1)

**Goal**: Serve both REST and gRPC on a single Pekko HTTP server port.

**Independent Test**: Start the control plane, verify `curl http://localhost:8080/health` returns 200 AND `grpcurl -plaintext localhost:8080 list` returns service names.

### Implementation for User Story 1

- [X] T007 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcRoutes.scala`: compose gRPC handlers using `ServiceHandler.concatOrNotFound(NodeEnrollmentServiceHandler.partial(enrollmentImpl), ObservabilityServiceHandler.partial(heartbeatImpl), ServerReflection.partial(...))`. Return the composed handler as a `HttpRequest => Future[HttpResponse]`
- [X] T008 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/api/ApiRoutes.scala`: add a parameter to accept the gRPC handler (`HttpRequest => Future[HttpResponse]`). Use `handle(grpcHandler)` to convert it to a `Route` and include it in the `concat(...)` call after the REST routes
- [X] T009 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`: (a) Remove `GrpcServer` instantiation, `grpcServer.start()`, and the `stop-grpc-server` shutdown task. (b) Create `GrpcRoutes` with the service impls. (c) Pass the gRPC handler to `ApiRoutes.create()`. (d) The single `Http().newServerAt(...).bind(routes)` now serves both REST and gRPC
- [X] T010 [US1] Delete `control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcServer.scala` — the standalone gRPC server is no longer needed

**Checkpoint**: Both REST and gRPC are served on port 8080. `GrpcServer.scala` is gone.

---

## Phase 4: User Story 2 — Simplified Configuration (Priority: P2)

**Goal**: Remove the separate gRPC port configuration. Log a deprecation warning if old config is present.

**Independent Test**: Start with `ORTHANC_GRPC_PORT=9090` set and verify a warning is logged but the app starts and serves gRPC on the HTTP port.

### Implementation for User Story 2

- [X] T011 [US2] Update `control-plane/src/main/resources/application.conf`: remove the `orthanc.grpc` section entirely (host and port)
- [X] T012 [US2] Update `control-plane/src/main/scala/com/orthanc/controlplane/config/AppConfig.scala`: (a) Remove `GrpcConfig` case class. (b) Remove `grpc: GrpcConfig` field from `AppConfig`. (c) In `AppConfig.load()`, add a check: if `orthanc.hasPath("grpc")` then log a warning "Deprecated config 'orthanc.grpc' detected; gRPC is now served on the HTTP port. Remove ORTHANC_GRPC_HOST/ORTHANC_GRPC_PORT from your configuration." (d) Update all call sites that reference `config.grpc`

**Checkpoint**: Single port config. Deprecated settings produce a warning but don't crash.

---

## Phase 5: User Story 3 — Graceful Shutdown (Priority: P3)

**Goal**: Verify graceful shutdown drains both REST and gRPC in the unified server.

**Independent Test**: Send SIGTERM while the control plane is running and verify clean exit with no error logs.

### Implementation for User Story 3

- [X] T013 [US3] Verify in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` that `binding.addToCoordinatedShutdown(config.shutdownTimeout)` covers both REST and gRPC (it does, since both are served by the same `Http` binding). Remove the now-deleted `stop-grpc-server` shutdown task reference if any remains. Ensure the `health-status-shutting-down` and `close-db-pool` tasks remain

**Checkpoint**: Graceful shutdown works for the unified server. No separate gRPC shutdown needed.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Documentation, test verification, and cleanup

- [X] T014 [P] Update `README.md`: (a) Remove `ORTHANC_GRPC_HOST` and `ORTHANC_GRPC_PORT` from the Configuration table. (b) Update any text that mentions separate gRPC port. (c) Note that gRPC and REST are served on the same port
- [X] T015 [P] Run `sbt test` in `control-plane/` and verify all existing tests pass without modification. Fix any test compilation errors caused by the gRPC trait migration (e.g., tests that import `FooGrpc` types or reference `GrpcConfig`)
- [X] T016 Run quickstart.md validation: verify scenarios 1-6 from `specs/033-unified-http-grpc-port/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (new codegen must produce pekko-grpc traits)
- **User Story 1 (Phase 3)**: Depends on Phase 2 (service impls must compile with new traits)
- **User Story 2 (Phase 4)**: Depends on Phase 3 (config removal happens after server wiring works)
- **User Story 3 (Phase 5)**: Depends on Phase 3 (shutdown only relevant once unified server exists)
- **Polish (Phase 6)**: Depends on all previous phases

### User Story Dependencies

- **User Story 1 (P1)**: Core migration — all other stories depend on this
- **User Story 2 (P2)**: Depends on US1 (config removal after server works)
- **User Story 3 (P3)**: Depends on US1 (verify shutdown on unified server)

### Within Each Phase

- Phase 1: T001 → T002 → T003 (sequential — each builds on previous)
- Phase 2: T004, T005, T006 can be partially parallel (different files) but T006 is used by T004/T005
- Phase 3: T007 → T008 → T009 → T010 (sequential — composition builds up)
- Phase 4: T011 → T012 (sequential — config removal then code update)
- Phase 5: T013 (single task)
- Phase 6: T014 and T015 can run in parallel; T016 depends on both

### Parallel Opportunities

- T004 and T005 can run in parallel (different service impl files), but both need T006
- T014 and T015 can run in parallel (README vs test verification)
- US2 and US3 can run in parallel after US1 is complete

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T003)
2. Complete Phase 2: Foundational (T004-T006)
3. Complete Phase 3: User Story 1 (T007-T010)
4. **STOP and VALIDATE**: `curl localhost:8080/health` + `grpcurl -plaintext localhost:8080 list`
5. Both protocols work on single port — MVP achieved

### Incremental Delivery

1. Setup + Foundational → Build compiles with pekko-grpc
2. User Story 1 → Single port works (MVP)
3. User Story 2 → Config simplified
4. User Story 3 → Shutdown verified
5. Polish → Docs updated, tests passing

---

## Notes

- Proto files remain unchanged throughout the migration
- The Windows codegen skip logic must be preserved (regenerate via Docker)
- `pekko.http.server.enable-http2 = on` is already configured — no change needed
- Business logic layer (services, repositories) is completely untouched
- Node agents need no changes — they speak gRPC to a URL regardless of transport
