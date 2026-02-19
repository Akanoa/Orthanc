# Tasks: Draining-to-Decommissioned Transition

**Input**: Design documents from `/specs/038-draining-decommission/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Tests**: Included — constitution mandates automated tests for all business logic and cross-boundary interactions.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup (Protocol Extension)

**Purpose**: Extend the protobuf contract — blocking prerequisite for all code changes

- [X] T001 Add `bool drain_complete = 9` field to `HeartbeatRequest` message in proto/orthanc/uruk/v1/uruk_observability.proto
- [X] T002 Add `DIRECTIVE_DECOMMISSION_CONFIRMED = 5` to `DirectiveType` enum in proto/orthanc/uruk/v1/uruk_observability.proto
- [X] T003 Verify protobuf compiles for Scala (pekko-grpc) by running `sbt compile` in control-plane/
- [X] T004 Verify protobuf compiles for Rust (tonic-prost) by running `cargo build` in node-agent/

**Checkpoint**: Protobuf contract updated, both Scala and Rust codegen succeeds

---

## Phase 2: Foundational (Domain Model Extension)

**Purpose**: Extend the Scala domain model — MUST complete before user story implementation

- [X] T005 Add `DecommissionConfirmed(projectId: String)` case to `HeartbeatDirective` enum in control-plane/src/main/scala/com/orthanc/controlplane/service/HeartbeatService.scala
- [X] T006 Extend `HeartbeatService.processHeartbeat` signature to accept `drainComplete: Boolean` parameter in control-plane/src/main/scala/com/orthanc/controlplane/service/HeartbeatService.scala

**Checkpoint**: Domain model extended — user story implementation can begin

---

## Phase 3: User Story 1 — Node agent confirms drain completion (Priority: P1) 🎯 MVP

**Goal**: When a DRAINING node agent reports drain completion via heartbeat, the control plane transitions it to DECOMMISSIONED, records a timestamp and audit entry, and returns a decommission-confirmed directive.

**Independent Test**: Unenroll a node, have the agent report drain_complete=true on the next heartbeat, verify the node transitions to DECOMMISSIONED with timestamp and audit entry.

### Tests for User Story 1

- [X] T007 [P] [US1] Add unit test: DRAINING node + drain_complete=true → transitions to DECOMMISSIONED, returns DecommissionConfirmed directive in control-plane/src/test/scala/com/orthanc/controlplane/service/HeartbeatServiceSpec.scala
- [X] T008 [P] [US1] Add unit test: DRAINING node + drain_complete=false → stays DRAINING, returns UnenrollProject directive in control-plane/src/test/scala/com/orthanc/controlplane/service/HeartbeatServiceSpec.scala
- [X] T009 [P] [US1] Add unit test: DECOMMISSIONED node heartbeat → returns DecommissionConfirmed directive (not error) in control-plane/src/test/scala/com/orthanc/controlplane/service/HeartbeatServiceSpec.scala
- [X] T010 [P] [US1] Add unit test: ACTIVE node + drain_complete=true → ignored, stays ACTIVE with no directives in control-plane/src/test/scala/com/orthanc/controlplane/service/HeartbeatServiceSpec.scala

### Implementation for User Story 1

- [X] T011 [US1] Implement DRAINING → DECOMMISSIONED transition in HeartbeatService.processHeartbeat: when drainComplete=true and status=DRAINING, call updateStatusWithDecommission, insert NODE_DECOMMISSIONED audit entry, return DecommissionConfirmed directive in control-plane/src/main/scala/com/orthanc/controlplane/service/HeartbeatService.scala
- [X] T012 [US1] Change DECOMMISSIONED branch in HeartbeatService.processHeartbeat from Left(error) to Right(HeartbeatResult) with DecommissionConfirmed directive in control-plane/src/main/scala/com/orthanc/controlplane/service/HeartbeatService.scala
- [X] T013 [US1] Update HeartbeatServiceImpl.heartbeat to extract drain_complete from HeartbeatRequest and pass to processHeartbeat in control-plane/src/main/scala/com/orthanc/controlplane/grpc/HeartbeatServiceImpl.scala
- [X] T014 [US1] Add mapping for HeartbeatDirective.DecommissionConfirmed → Directive(DIRECTIVE_DECOMMISSION_CONFIRMED) in HeartbeatServiceImpl.heartbeat in control-plane/src/main/scala/com/orthanc/controlplane/grpc/HeartbeatServiceImpl.scala
- [X] T015 [US1] Update existing HeartbeatServiceSpec tests that call processHeartbeat to pass the new drainComplete parameter (default false) in control-plane/src/test/scala/com/orthanc/controlplane/service/HeartbeatServiceSpec.scala
- [X] T016 [US1] Run `sbt test` to verify all HeartbeatService tests pass (both new and existing)

**Checkpoint**: Core DRAINING → DECOMMISSIONED transition works. Unit tests pass. MVP complete.

---

## Phase 4: User Story 2 — Decommissioned nodes hidden from UI (Priority: P2)

**Goal**: The REST API node list endpoint excludes DECOMMISSIONED nodes by default, so the UI only shows active/operational nodes.

**Independent Test**: After a node is decommissioned, GET /api/v1/projects/{id}/nodes should not include it.

### Tests for User Story 2

- [X] T017 [P] [US2] Add unit test: listEnrolledNodes excludes DECOMMISSIONED nodes by default in control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala

### Implementation for User Story 2

- [X] T018 [US2] Add `listByProjectIdExcluding(projectId: UUID, excludeStatus: String)` method to NodeRegistrationRepository with SQL `WHERE status != excludeStatus` in control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala
- [X] T019 [US2] Update EnrollmentService.listEnrolledNodes to call listByProjectIdExcluding with DECOMMISSIONED when statusFilter is None in control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala
- [X] T020 [US2] Run `sbt test` to verify EnrollmentService tests pass (both new and existing)

**Checkpoint**: REST API now hides DECOMMISSIONED nodes. UI automatically benefits since it calls the same endpoint.

---

## Phase 5: User Story 3 — Node agent cleans up credentials after decommission (Priority: P3)

**Goal**: The Rust node agent handles the DIRECTIVE_DECOMMISSION_CONFIRMED directive by deleting project credentials and stopping heartbeats. The agent also signals drain_complete in its heartbeat when draining.

**Independent Test**: Agent receives DECOMMISSION_CONFIRMED directive → deletes credential directory, stops heartbeat loop.

### Tests for User Story 3

- [X] T021 [P] [US3] Add unit test: process_directives returns Decommissioned action on DIRECTIVE_DECOMMISSION_CONFIRMED in node-agent/src/heartbeat.rs
- [X] T022 [P] [US3] Add unit test: process_directives still returns Unenroll on DIRECTIVE_UNENROLL_PROJECT in node-agent/src/heartbeat.rs (non-regression)

### Implementation for User Story 3

- [X] T023 [US3] Add `DirectiveDecommissionConfirmed` variant handling in process_directives(): add new HeartbeatAction::Decommissioned variant and return it (distinct from Unenroll) in node-agent/src/heartbeat.rs
- [X] T024 [US3] Modify heartbeat_loop to set `drain_complete = true` in HeartbeatRequest when the agent has received DIRECTIVE_UNENROLL_PROJECT and is draining (instead of breaking immediately) in node-agent/src/heartbeat.rs
- [X] T025 [US3] Modify heartbeat_loop to handle HeartbeatAction::Decommissioned by calling credential_store.remove(project_id) and breaking the loop in node-agent/src/heartbeat.rs
- [X] T026 [US3] Run `cargo test` and `cargo clippy` in node-agent/ to verify all Rust tests pass

**Checkpoint**: Node agent correctly signals drain completion and processes decommission confirmation.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation across all components

- [X] T027 Run full `sbt test` in control-plane/ to verify no regressions across all test suites
- [X] T028 Run full `cargo test` in node-agent/ to verify no regressions
- [X] T029 Run `cargo clippy` in node-agent/ to verify no lint warnings

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (protobuf must compile first)
- **User Story 1 (Phase 3)**: Depends on Phase 2 (domain model extension)
- **User Story 2 (Phase 4)**: Depends on Phase 2 only (independent of US1)
- **User Story 3 (Phase 5)**: Depends on Phase 1 only (Rust code needs proto, not Scala domain model)
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: Core transition — can start after Phase 2. No dependency on other stories.
- **US2 (P2)**: REST filtering — can start after Phase 2. Independent of US1.
- **US3 (P3)**: Rust agent — can start after Phase 1. Independent of US1 and US2 (only needs protobuf, not Scala changes).

### Within Each User Story

- Tests written first (can be written in parallel with each other)
- Implementation tasks are sequential within a story (same file modifications)
- Run test suite after implementation to verify

### Parallel Opportunities

- T001 and T002 are in the same file (sequential)
- T003 and T004 can run in parallel (different build systems)
- T007, T008, T009, T010 can all run in parallel (different test cases, same file but independent additions)
- T017 can run in parallel with any US1 task
- T021, T022 can run in parallel with any Scala task
- US2 (Phase 4) and US3 (Phase 5) can run in parallel once their prerequisites are met

---

## Parallel Example: User Story 1

```bash
# Write all US1 tests in parallel (same file, but independent test cases):
Task T007: "DRAINING + drain_complete=true → DECOMMISSIONED test"
Task T008: "DRAINING + drain_complete=false → stays DRAINING test"
Task T009: "DECOMMISSIONED heartbeat → DecommissionConfirmed test"
Task T010: "ACTIVE + drain_complete=true → ignored test"

# Then implement sequentially (same file, dependent changes):
Task T011: "Implement DRAINING → DECOMMISSIONED transition"
Task T012: "Change DECOMMISSIONED branch from error to success"
Task T013: "Extract drain_complete in gRPC layer"
Task T014: "Map DecommissionConfirmed directive"
```

## Parallel Example: US2 + US3 in parallel

```bash
# After Phase 2, US2 and US3 can run simultaneously:
# Stream A (Scala):
Task T017 → T018 → T019 → T020

# Stream B (Rust, only needs Phase 1):
Task T021, T022 → T023 → T024 → T025 → T026
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Protobuf extension
2. Complete Phase 2: Domain model extension
3. Complete Phase 3: US1 — drain-complete transition
4. **STOP and VALIDATE**: HeartbeatService unit tests pass, transition works
5. This is the core feature — deployable without US2 and US3

### Incremental Delivery

1. Phase 1 + Phase 2 → Foundation ready
2. US1 → Test → **MVP deployed** (transition works, but decommissioned nodes still visible in UI)
3. US2 → Test → **Improved UX** (decommissioned nodes hidden)
4. US3 → Test → **Complete** (agent handles full lifecycle)
5. Phase 6 → Full regression suite passes

### Suggested MVP Scope

**US1 only** — The DRAINING → DECOMMISSIONED transition is the core value. UI filtering (US2) and agent cleanup (US3) are refinements that can follow.
