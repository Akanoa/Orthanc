# Tasks: Node Heartbeat Expiry

**Input**: Design documents from `/specs/036-node-heartbeat-expiry/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md, data-model.md, contracts/

**Tests**: Included per Constitution V (testing discipline: mandatory for all business logic and cross-boundary interactions).

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

- **Control plane**: `control-plane/src/main/scala/com/orthanc/controlplane/`
- **Tests**: `control-plane/src/test/scala/com/orthanc/controlplane/`
- **Resources**: `control-plane/src/main/resources/`
- **Proto**: `proto/orthanc/enrollment/v1/`

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Add Pekko Cluster dependency and staleness configuration before any feature code.

- [x] T001 Add `pekko-cluster-typed` dependency to `control-plane/build.sbt`. Add `"org.apache.pekko" %% "pekko-cluster-typed" % PekkoVersion` to `libraryDependencies`. Verify it compiles.
- [x] T002 [P] Add Pekko Cluster configuration to `control-plane/src/main/resources/application.conf`. Add `pekko.actor.provider = "cluster"`, `pekko.remote.artery` block (hostname 127.0.0.1, port 25520, env overrides `PEKKO_REMOTE_HOSTNAME` / `PEKKO_REMOTE_PORT`), and `pekko.cluster` block (self-join seed node, SBR downing provider, env override `PEKKO_CLUSTER_SEED_NODES`). See research.md R6 for exact HOCON.
- [x] T003 [P] Add staleness configuration to `control-plane/src/main/resources/application.conf`. Add `orthanc.staleness { threshold = 5 minutes, sweep-interval = 1 minute }` with env overrides `ORTHANC_STALENESS_THRESHOLD` and `ORTHANC_STALENESS_SWEEP_INTERVAL`. See research.md R4 for exact HOCON.
- [x] T004 Add `StalenessConfig` case class and load it in `control-plane/src/main/scala/com/orthanc/controlplane/config/AppConfig.scala`. Define `final case class StalenessConfig(threshold: FiniteDuration, sweepInterval: FiniteDuration)`. Add `staleness: StalenessConfig` field to `AppConfig`. Parse from `orthanc.staleness.*` in `AppConfig.load()`.

**Checkpoint**: Project compiles with Pekko Cluster and staleness config wired. No behavioral changes yet.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Schema migration and model changes that ALL user stories depend on.

**CRITICAL**: No user story work can begin until this phase is complete.

- [x] T005 Create Flyway migration `control-plane/src/main/resources/db/migration/V013__add_stale_status.sql`. Content: `ALTER TABLE node_registrations DROP CONSTRAINT node_registrations_status_check, ADD CONSTRAINT node_registrations_status_check CHECK (status IN ('ACTIVE', 'DRAINING', 'DECOMMISSIONED', 'STALE'));`. See data-model.md for exact SQL.
- [x] T006 Add `Stale` case to `RegistrationStatus` enum in `control-plane/src/main/scala/com/orthanc/controlplane/model/NodeRegistration.scala`. Add `case Stale extends RegistrationStatus("STALE")` after the existing `Decommissioned` case.
- [x] T007 Add `REGISTRATION_STATUS_STALE = 4` to `RegistrationStatus` enum in `proto/orthanc/enrollment/v1/node_enrollment.proto`. Insert after `REGISTRATION_STATUS_DECOMMISSIONED = 3`.

**Checkpoint**: Foundation ready — STALE status exists in DB, Scala model, and proto. User story implementation can begin.

---

## Phase 3: User Story 1 — Stale nodes automatically reflect their true health (Priority: P1) MVP

**Goal**: Nodes that stop sending heartbeats are automatically transitioned from ACTIVE to STALE by a periodic sweep.

**Independent Test**: Enroll a node, let it heartbeat, stop it, wait for threshold + sweep interval. Node status should change to STALE without manual intervention.

### Tests for User Story 1

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [x] T008 [P] [US1] Create test file `control-plane/src/test/scala/com/orthanc/controlplane/service/StalenessServiceSpec.scala`. Extend `PostgresSpec`. Write tests: (1) nodes with last_heartbeat_at older than threshold are marked STALE, (2) nodes with last_heartbeat_at within threshold remain ACTIVE, (3) DRAINING nodes are NOT marked STALE, (4) DECOMMISSIONED nodes are NOT marked STALE, (5) nodes with NULL last_heartbeat_at and enrolled_at older than threshold are marked STALE, (6) nodes with NULL last_heartbeat_at and enrolled_at within threshold remain ACTIVE, (7) sweep returns count and details of transitioned nodes for logging. Use `TestDataFactory` to set up test data. Use `NodeRegistrationRepository` to verify status changes.

### Implementation for User Story 1

- [x] T009 [P] [US1] Add `markStaleNodes` method to `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala`. Method signature: `def markStaleNodes(thresholdTime: Instant)(using DBSession): List[StalenessTransition]`. Define `case class StalenessTransition(nodeId: UUID, projectId: UUID, lastHeartbeatAt: Option[Instant], enrolledAt: Instant)`. Use a single `UPDATE ... SET status = 'STALE' WHERE status = 'ACTIVE' AND ((last_heartbeat_at IS NOT NULL AND last_heartbeat_at < ?) OR (last_heartbeat_at IS NULL AND enrolled_at < ?)) RETURNING id, project_id, last_heartbeat_at, enrolled_at` query. See research.md R2.
- [x] T010 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/StalenessService.scala`. Class `StalenessService(registrationRepository: NodeRegistrationRepository)`. Method `sweepStaleNodes(threshold: FiniteDuration): Int` that: (1) computes `thresholdTime = Instant.now().minus(threshold)`, (2) calls `registrationRepository.markStaleNodes(thresholdTime)` inside `DB.localTx`, (3) logs structured line per transitioned node (FR-010): `"Node {id} in project {projectId} transitioned ACTIVE → STALE (last heartbeat {duration} ago)"`, (4) returns count of transitioned nodes.
- [x] T011 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/actor/StalenessSweepActor.scala`. Typed actor using `Behaviors.withTimers`. Message protocol: `sealed trait Command`, `case object Tick extends Command`, `private case object TimerKey`. On `Tick`: call `stalenessService.sweepStaleNodes(config.threshold)`, log summary count. Use `SupervisorStrategy.restartWithBackoff(1.second, 30.seconds, 0.2)` for resilience. Start timer with `timers.startTimerWithFixedDelay(TimerKey, Tick, config.sweepInterval)`. Include an initial `Tick` on startup for immediate first sweep.
- [x] T012 [US1] Wire Cluster Singleton in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`. Import `ClusterSingleton`, `SingletonActor`. After `AppConfig.load`, create `StalenessService(registrationRepository)`. Initialize singleton: `ClusterSingleton(system).init(SingletonActor(Behaviors.supervise(StalenessSweepActor(stalenessService, appConfig.staleness)).onFailure(SupervisorStrategy.restartWithBackoff(...)), "staleness-sweep"))`. Must be done AFTER DB connection pool init and BEFORE HTTP binding.

**Checkpoint**: ACTIVE nodes with expired heartbeats are automatically marked STALE by the sweep. User Story 1 is fully functional and testable.

---

## Phase 4: User Story 2 — Node list API surfaces STALE status (Priority: P2)

**Goal**: REST and gRPC APIs return `"STALE"` / `REGISTRATION_STATUS_STALE` for stale nodes so any consumer can distinguish them.

**Independent Test**: Create a STALE node in the DB, call `GET /api/v1/projects/{id}/nodes`, verify the response includes `"status": "STALE"`.

### Tests for User Story 2

- [x] T013 [P] [US2] Add test to `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala`. Test: (1) `listEnrolledNodes` with status filter `"STALE"` returns only STALE nodes, (2) `listEnrolledNodes` without filter returns nodes of all statuses including STALE.

### Implementation for User Story 2

- [x] T014 [P] [US2] Verify `RegistrationStatus.Stale` mapping in gRPC response in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala`. Check the `toProtoStatus` / status mapping logic. If the existing mapping uses a match or map from string to proto enum, add the STALE case. If it uses the proto-generated enum directly from the DB string, verify the string `"STALE"` maps to `RegistrationStatus.REGISTRATION_STATUS_STALE`. Ensure `listEnrolledNodes` gRPC response includes STALE nodes correctly.
- [x] T015 [US2] Verify REST API mapping in `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`. The `EnrolledNodeResponse` uses `status: String` which comes directly from `NodeRegistration.status`. Since the DB now stores `"STALE"`, this should flow through automatically. Verify by reading the mapping code. If any filtering or validation rejects unknown statuses, update to include STALE.

**Checkpoint**: Both REST and gRPC APIs return STALE status. User Story 2 is independently testable.

---

## Phase 5: User Story 3 — Stale node recovers automatically on heartbeat resumption (Priority: P2)

**Goal**: A STALE node that sends a heartbeat automatically transitions back to ACTIVE immediately.

**Independent Test**: Set a node to STALE in DB, send a heartbeat via gRPC, verify the node returns to ACTIVE.

### Tests for User Story 3

- [x] T016 [P] [US3] Add tests to `control-plane/src/test/scala/com/orthanc/controlplane/service/HeartbeatServiceSpec.scala`. Tests: (1) heartbeat from a STALE node transitions it to ACTIVE and updates last_heartbeat_at in a single operation, (2) heartbeat response for a recovering STALE node has `acknowledged = true` and empty directives, (3) verify the DB shows status = ACTIVE and last_heartbeat_at = now after recovery.

### Implementation for User Story 3

- [x] T017 [P] [US3] Add `updateStatusAndHeartbeat` method to `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala`. Method: `def updateStatusAndHeartbeat(id: UUID, status: String, heartbeatAt: Instant)(using DBSession): Int`. SQL: `UPDATE node_registrations SET status = ?, last_heartbeat_at = ? WHERE id = ?`. Returns rows affected.
- [x] T018 [US3] Modify `processHeartbeat` in `control-plane/src/main/scala/com/orthanc/controlplane/service/HeartbeatService.scala`. Add a new case for STALE status (between DRAINING and the default ACTIVE case): when `reg.status == RegistrationStatus.Stale.value`, call `registrationRepository.updateStatusAndHeartbeat(nodeId, RegistrationStatus.Active.value, Instant.now())`, log structured recovery message (FR-010): `"Node {id} in project {projectId} transitioned STALE → ACTIVE (was stale for {duration})"`, return `HeartbeatResult(acknowledged = true, directives = Nil)`.

**Checkpoint**: STALE nodes recover to ACTIVE immediately on heartbeat. User Story 3 is independently testable.

---

## Phase 6: Edge Cases & Admin Actions

**Goal**: Ensure STALE nodes work correctly with existing admin operations (unenroll, decommission).

### Tests

- [x] T019 [P] Add tests to `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala`. Tests: (1) `unenrollNode` succeeds for a STALE node (transitions to DRAINING), (2) decommission succeeds for a STALE node (transitions to DECOMMISSIONED).

### Implementation

- [x] T020 Modify `unenrollNode` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala`. Change the status guard from `if reg.status != RegistrationStatus.Active.value` to `if reg.status != RegistrationStatus.Active.value && reg.status != RegistrationStatus.Stale.value`. This allows unenrolling STALE nodes per spec edge case. See research.md R7.

**Checkpoint**: Admin actions (unenroll, decommission) work on STALE nodes. All edge cases covered.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Final verification, compilation, and cleanup.

- [x] T021 Compile both main and test sources. Run `pushd "F:\Projets\Lab\Rust\orthanc\control-plane" && "C:\Users\Noa\AppData\Local\Coursier\data\bin\sbt.bat" --no-colors test`. Fix any compilation errors across all source files.
- [x] T022 [P] Run `cargo build` in `node-agent/` to verify Rust proto codegen picks up the new `REGISTRATION_STATUS_STALE` enum value without errors. Command: `pushd "F:\Projets\Lab\Rust\orthanc\node-agent" && cargo build`.
- [x] T023 Validate against quickstart.md in `specs/036-node-heartbeat-expiry/quickstart.md`. Verify all listed files were changed and the verification steps are accurate.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (build.sbt must have cluster dep for compilation)
- **User Story 1 (Phase 3)**: Depends on Phase 2 (STALE enum + migration must exist)
- **User Story 2 (Phase 4)**: Depends on Phase 2 only (API mapping is independent of sweep)
- **User Story 3 (Phase 5)**: Depends on Phase 2 only (heartbeat recovery is independent of sweep)
- **Edge Cases (Phase 6)**: Depends on Phase 2 only
- **Polish (Phase 7)**: Depends on all previous phases

### User Story Dependencies

- **User Story 1 (P1)**: Can start after Phase 2 — No dependencies on other stories
- **User Story 2 (P2)**: Can start after Phase 2 — Independent of US1 (just needs STALE in DB/model)
- **User Story 3 (P2)**: Can start after Phase 2 — Independent of US1 (just needs STALE in DB/model)
- **Edge Cases**: Can start after Phase 2 — Independent of all stories

### Within Each User Story

- Tests MUST be written and FAIL before implementation
- Repository methods before service logic
- Service logic before actor/wiring
- Core implementation before integration

### Parallel Opportunities

- T002 + T003 can run in parallel (separate config sections in application.conf)
- T008 + T009 can run in parallel (test file vs repository method — different files)
- T013 + T014 + T015 can run in parallel within US2
- T016 + T017 can run in parallel within US3
- **US2 (Phase 4), US3 (Phase 5), and Edge Cases (Phase 6) can ALL run in parallel** after Phase 2 completes
- T021 + T022 can run in parallel (sbt vs cargo — independent build tools)

---

## Parallel Example: After Phase 2

```text
# All three can start simultaneously after Phase 2:
Stream A (US1): T008 → T009 → T010 → T011 → T012
Stream B (US2): T013 → T014 → T015
Stream C (US3): T016 → T017 → T018
Stream D (Edge): T019 → T020
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001–T004)
2. Complete Phase 2: Foundational (T005–T007)
3. Complete Phase 3: User Story 1 (T008–T012)
4. **STOP and VALIDATE**: Run sbt test, verify sweep marks nodes STALE
5. Deploy/demo if ready

### Incremental Delivery

1. Setup + Foundational → Foundation ready
2. Add User Story 1 → Test → Deploy (MVP!)
3. Add User Story 2 → API surfaces STALE → Deploy
4. Add User Story 3 → Heartbeat recovery → Deploy
5. Edge Cases + Polish → Full feature complete

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- Each user story is independently completable and testable
- Tests use existing `PostgresSpec` + `TestDataFactory` patterns
- Commit after each task or logical group
- The Rust node agent requires NO code changes — only a cargo build to verify proto codegen
- Stop at any checkpoint to validate story independently
