# Tasks: Scala Control-Plane Bootstrap

**Input**: Design documents from `/specs/019-scala-control-plane-bootstrap/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/openapi.yaml

**Tests**: Included — FR-011 requires a working test suite for health and version endpoints.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup (Project Initialization)

**Purpose**: Create the sbt project skeleton with all dependencies and build configuration.

- [x] T001 Create `control-plane/project/build.properties` with sbt version pin (1.12.x)
- [x] T002 Create `control-plane/project/plugins.sbt` with sbt-buildinfo and sbt-native-packager plugins
- [x] T003 Create `control-plane/build.sbt` with Scala 3.3.x LTS, all dependencies (Pekko HTTP, Tapir, circe, Logback, ScalaTest, Pekko TestKit), compiler flags, and BuildInfo/JavaAppPackaging plugin settings
- [x] T004 Verify the project compiles with `sbt compile` (expect empty project, no errors)

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Domain models, configuration, logging, and error handling that all user stories depend on.

**CRITICAL**: No user story work can begin until this phase is complete.

- [x] T005 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/HealthStatus.scala` — enum with `Healthy`, `Degraded`, `Starting` values
- [x] T006 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/ServiceHealth.scala` — case class with `status: HealthStatus`, `serviceName: String`, `version: String` and circe codecs
- [x] T007 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/AppBuildInfo.scala` — case class with `version`, `buildTimestamp`, `scalaVersion`, `sbtVersion`, `jvmVersion` fields populated from sbt-buildinfo and runtime, with circe codecs
- [x] T008 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/ErrorResponse.scala` — case class with `status: Int`, `error: String`, `message: String` and circe codecs
- [x] T009 Create `control-plane/src/main/scala/com/orthanc/controlplane/config/AppConfig.scala` — typed configuration case class reading from HOCON: `http.host`, `http.port` with defaults (0.0.0.0, 8080)
- [x] T010 Create `control-plane/src/main/resources/application.conf` — HOCON config with `orthanc.http.host`, `orthanc.http.port` with environment variable overrides (`${?ORTHANC_HTTP_HOST}`, `${?ORTHANC_HTTP_PORT}`)
- [x] T011 Create `control-plane/src/main/resources/logback.xml` — structured logging config with JSON encoder, timestamp, level, logger name, message pattern; configurable root log level

**Checkpoint**: All models, config, and logging infrastructure ready. `sbt compile` passes.

---

## Phase 3: User Story 1 — Build and Run the Control Plane (Priority: P1)

**Goal**: Application entry point that starts Pekko HTTP server, binds to configured port, logs readiness, and shuts down gracefully.

**Independent Test**: `sbt run` starts the application, logs the listening address, and `Ctrl+C` shuts it down cleanly.

### Implementation

- [x] T012 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/ApiRoutes.scala` — aggregates all Tapir endpoint routes into a single Pekko HTTP `Route`, includes reject/error handling returning `ErrorResponse` JSON for undefined routes (404) and internal errors (500)
- [x] T013 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — application entry point: creates Pekko `ActorSystem[Nothing]`, reads `AppConfig`, binds Pekko HTTP server to configured host:port, logs startup message, registers shutdown hook for graceful termination (unbind + actor system terminate)

**Checkpoint**: `sbt run` starts, logs `"Orthanc control-plane started on http://0.0.0.0:8080"`, `GET /anything` returns 404 JSON, `Ctrl+C` shuts down cleanly.

---

## Phase 4: User Story 2 — Health Check Endpoint (Priority: P1)

**Goal**: `GET /health` returns JSON with service health status, name, and version.

**Independent Test**: `curl http://localhost:8080/health` returns `{"status":"healthy","serviceName":"orthanc-control-plane","version":"0.1.0"}`.

### Implementation

- [x] T014 [US2] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/HealthEndpoint.scala` — Tapir endpoint definition for `GET /health` returning `ServiceHealth` JSON; server logic returns current health status using `AppBuildInfo` for version
- [x] T015 [US2] Wire `HealthEndpoint` into `ApiRoutes.scala` route aggregation
- [x] T016 [US2] Create `control-plane/src/test/scala/com/orthanc/controlplane/api/HealthEndpointSpec.scala` — ScalaTest + Pekko HTTP TestKit: test `GET /health` returns 200 with expected JSON fields (status, serviceName, version)

**Checkpoint**: `sbt test` passes HealthEndpointSpec. `sbt run` + `curl /health` returns expected JSON.

---

## Phase 5: User Story 3 — API Documentation (Priority: P2)

**Goal**: Swagger UI auto-generated from Tapir endpoint definitions, served at `/docs`.

**Independent Test**: Open `http://localhost:8080/docs` in browser, see Swagger UI listing health and version endpoints.

### Implementation

- [x] T017 [US3] Add Swagger UI routes to `ApiRoutes.scala` using `SwaggerInterpreter` from `tapir-swagger-ui-bundle` — pass all Tapir endpoint definitions, serve at `/docs`

**Checkpoint**: `sbt run` + open `http://localhost:8080/docs` shows Swagger UI with all endpoints.

---

## Phase 6: User Story 4 — Version and Info Endpoint (Priority: P2)

**Goal**: `GET /version` returns JSON with build metadata (version, build timestamp, Scala/sbt/JVM versions).

**Independent Test**: `curl http://localhost:8080/version` returns build info JSON.

### Implementation

- [x] T018 [US4] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/VersionEndpoint.scala` — Tapir endpoint definition for `GET /version` returning `AppBuildInfo` JSON; server logic returns build info from sbt-buildinfo + runtime JVM version
- [x] T019 [US4] Wire `VersionEndpoint` into `ApiRoutes.scala` route aggregation and Swagger UI endpoint list
- [x] T020 [US4] Create `control-plane/src/test/scala/com/orthanc/controlplane/api/VersionEndpointSpec.scala` — ScalaTest + Pekko HTTP TestKit: test `GET /version` returns 200 with expected JSON fields (version, buildTimestamp, scalaVersion, sbtVersion, jvmVersion)

**Checkpoint**: `sbt test` passes both HealthEndpointSpec and VersionEndpointSpec. Swagger UI shows both endpoints.

---

## Phase 7: User Story 5 — Structured Logging (Priority: P2)

**Goal**: All log output is structured (JSON) with timestamps, severity, and component. HTTP requests are logged with path, status, and duration.

**Independent Test**: `sbt run` + `curl /health` produces structured log output with request path, response status, and duration.

### Implementation

- [x] T021 [US5] Add request logging directive in `ApiRoutes.scala` — wrap all routes with a Pekko HTTP directive that logs each request's method, path, response status, and processing duration using scala-logging
- [x] T022 [US5] Verify structured log output: `sbt run`, send requests, confirm log entries contain timestamp, level, logger, method, path, status, duration fields

**Checkpoint**: All log output is structured. Request logs include method, path, status, duration.

---

## Phase 8: User Story 6 — Configuration Management (Priority: P3)

**Goal**: Application configuration via HOCON files with environment variable overrides.

**Independent Test**: `ORTHANC_HTTP_PORT=9090 sbt run` starts on port 9090 instead of default 8080.

### Implementation

- [x] T023 [US6] Verify `AppConfig` reads HOCON and environment overrides work: test with `ORTHANC_HTTP_PORT=9090 sbt run`, confirm app listens on 9090
- [x] T024 [US6] Verify fail-fast on invalid config: test with an invalid port value, confirm application exits with clear error message

**Checkpoint**: Config overrides work. Invalid config fails fast with clear message.

---

## Phase 9: Polish & Cross-Cutting Concerns

**Purpose**: Packaging, end-to-end validation, and commit.

- [ ] T025 Run `sbt stage` to produce runnable distribution in `control-plane/target/universal/stage/`, verify start scripts work
- [ ] T026 Run full quickstart.md validation checklist (all 9 items)
- [ ] T027 Commit all changes, push branch, create MR

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1 — BLOCKS all user stories
- **Phases 3-8 (User Stories)**: All depend on Phase 2 completion
  - US1 (Phase 3) MUST complete before US2-US6 (server must run for endpoints to work)
  - US2 (Phase 4) can proceed independently after US1
  - US3 (Phase 5) depends on at least one endpoint existing (US2)
  - US4 (Phase 6) can proceed independently after US1
  - US5 (Phase 7) can proceed independently after US1
  - US6 (Phase 8) can proceed independently after US1
- **Phase 9 (Polish)**: Depends on all user stories being complete

### Within Each User Story

- Models before services/endpoints (Phase 2 handles all models)
- Endpoint definition before route wiring
- Route wiring before tests
- Tests validate the endpoint works

### Parallel Opportunities

Within Phase 2 (Foundational):
```
T005 ─┐
T006 ─┤ All model files can be written in parallel
T007 ─┤ (different files, no dependencies)
T008 ─┘
```

After US1 (Phase 3) completes:
```
US2 (Phase 4) ─┐
US4 (Phase 6) ─┤ These stories can proceed in parallel
US5 (Phase 7) ─┤ (different files, independent functionality)
US6 (Phase 8) ─┘
US3 (Phase 5) ─── depends on US2 having at least one endpoint
```

---

## Implementation Strategy

### MVP First (User Stories 1 + 2 Only)

1. Complete Phase 1: Setup (`sbt compile` works)
2. Complete Phase 2: Models + config + logging ready
3. Complete Phase 3: US1 — app starts and shuts down
4. Complete Phase 4: US2 — health endpoint works
5. **STOP and VALIDATE**: `sbt run` + `curl /health` returns JSON
6. This is a shippable MVP

### Incremental Delivery

1. Setup + Foundational → project compiles
2. US1 → app runs and shuts down gracefully
3. US2 → health endpoint responds (MVP!)
4. US3 → Swagger UI available
5. US4 → version endpoint responds
6. US5 → structured request logging
7. US6 → config overrides validated
8. Polish → packaged and committed

---

## Notes

- All source paths are relative to `control-plane/` directory at repository root
- Package namespace: `com.orthanc.controlplane`
- Model name `AppBuildInfo` avoids collision with sbt-buildinfo's auto-generated `BuildInfo` object
- Tests use Pekko HTTP TestKit (`ScalatestRouteTest`) — no real server needed
- Commit after each phase or logical group
