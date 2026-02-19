# Tasks: Enrollment Resource Quota

**Input**: Design documents from `/specs/039-enrollment-resource-quota/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/proto-changes.md, quickstart.md

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Proto and database schema changes that underpin all user stories

- [X] T001 [P] Update `cpu_cores` from `uint32` to `double` in `ResourceEnvelopeRequest` and `total_cpu_cores` from `uint32` to `double` in `NodeCapacityDeclaration` in `proto/orthanc/enrollment/v1/node_enrollment.proto`
- [X] T002 [P] Create Flyway migration `control-plane/src/main/resources/db/migration/V015__fractional_cpu_cores.sql` — ALTER COLUMN `requested_cpu_cores` on `enrollment_tokens` and `reserved_cpu_cores` on `node_registrations` from INTEGER to NUMERIC(10,2)

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Scala model and repository type changes that MUST be complete before ANY user story can be implemented

**Warning**: No user story work can begin until this phase is complete

- [X] T003 [P] Change `requestedCpuCores` from `Int` to `Double` in `EnrollmentToken` model in `control-plane/src/main/scala/com/orthanc/controlplane/model/EnrollmentToken.scala`
- [X] T004 [P] Change `reservedCpuCores` from `Int` to `Double` in `NodeRegistration` model in `control-plane/src/main/scala/com/orthanc/controlplane/model/NodeRegistration.scala`
- [X] T005 [P] Update ScalikeJDBC result-set mapping from `rs.int` to `rs.double` for `requested_cpu_cores` in `control-plane/src/main/scala/com/orthanc/controlplane/repository/EnrollmentTokenRepository.scala`
- [X] T006 [P] Update ScalikeJDBC result-set mapping from `rs.int` to `rs.double` for `reserved_cpu_cores` in `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala`
- [X] T007 Update `cpuCores` from `Int` to `Double` in `ResourceEnvelope` (or equivalent envelope type) used by `EnrollmentService` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala`
- [X] T008 Update `EnrollmentService.createToken` and `enrollNode` parameter types from `Int` to `Double` for CPU cores in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala`
- [X] T009 Update gRPC mapping in `NodeEnrollmentServiceImpl` to handle `double` CPU fields from proto in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala`
- [X] T010 Update Tapir endpoint schema and DTO for `requested_cpu_cores` from `Int` to `Double` in `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`

**Checkpoint**: All CPU type changes are in place — fractional values flow end-to-end through the stack

---

## Phase 3: User Story 1 — Fractional CPU Support (Priority: P1) — MVP

**Goal**: Allow enrollment tokens to specify fractional CPU cores (e.g., 2.5, 0.75) and carry them through the full enrollment pipeline

**Independent Test**: Create a token with `requested_cpu_cores = 2.5`, enroll a node, verify the registration stores `reserved_cpu_cores = 2.5` and the node listing shows the fractional value

### Implementation for User Story 1

- [X] T011 [US1] Add tests for fractional CPU token creation (2.5 cores) and enrollment in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala`
- [X] T012 [US1] Add test for backward compatibility — integer CPU values (e.g., 4) still work after type change in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala`
- [X] T013 [US1] Add gRPC contract test: verify `EnrollNode` RPC round-trips fractional `cpu_cores` (double) correctly through proto serialization in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala`
- [X] T014 [US1] Compile and run full Scala test suite to verify no regressions from type changes (`sbt test`)

**Checkpoint**: Fractional CPU values work end-to-end. Existing integer values are unaffected. US1 is complete.

---

## Phase 4: User Story 2 — Resource Exhaustion Detection (Priority: P2)

**Goal**: Provide aggregated reservation data to the node agent so it can detect and reject over-commitment with clear error messages

**Independent Test**: Enroll node on hostname `worker-01` with 6.0 CPU cores. Attempt second enrollment on same hostname requesting 3.0 cores (total 9.0 > 8.0 physical). Node agent rejects with `"Insufficient CPU: 2.0 cores available, 3.0 requested"`.

### Implementation for User Story 2

- [X] T015 [US2] Add `AggregatedReservations` case class (cpuCores: Double, ramMb: Long, diskIoMbps: Int) to `control-plane/src/main/scala/com/orthanc/controlplane/model/NodeRegistration.scala`
- [X] T016 [US2] Add `sumReservationsByHostname(hostname: String)` query to `control-plane/src/main/scala/com/orthanc/controlplane/repository/NodeRegistrationRepository.scala` — SQL: `SELECT COALESCE(SUM(reserved_cpu_cores), 0), COALESCE(SUM(reserved_ram_mb), 0), COALESCE(SUM(reserved_disk_io_mbps), 0) FROM node_registrations WHERE node_hostname = ? AND status IN ('ACTIVE', 'STALE', 'DRAINING')`
- [X] T017 [US2] Add `existing_reservations` field (number 9, type `ResourceEnvelopeRequest`) to `EnrollNodeResponse` in `proto/orthanc/enrollment/v1/node_enrollment.proto`
- [X] T018 [US2] Call `sumReservationsByHostname` during `enrollNode` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala` and return aggregated data in the enrollment result
- [X] T019 [US2] Populate `existing_reservations` field in gRPC `EnrollNodeResponse` in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala`
- [X] T020 [US2] Add Scala tests for aggregation: single registration, multiple registrations on same hostname, DECOMMISSIONED excluded, empty hostname returns zeros in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala`
- [X] T021 [US2] Add `sysinfo` dependency to `node-agent/Cargo.toml` for physical RAM detection
- [X] T022 [US2] Update `total_ram_mb()` in `node-agent/src/enrollment.rs` to return actual physical RAM via `sysinfo` crate instead of hardcoded 0
- [X] T023 [US2] Update `num_cpus()` in `node-agent/src/enrollment.rs` to return `f64` (matching proto `double` type change)
- [X] T024 [US2] Add capacity check function in `node-agent/src/enrollment.rs` — after receiving `EnrollNodeResponse` with `accepted=true`, compare `existing_reservations + reserved_resources` vs physical capacity for CPU and RAM
- [X] T025 [US2] Generate descriptive error messages per exhausted resource in `node-agent/src/enrollment.rs` — format: `"Insufficient <RESOURCE>: <available> available, <requested> requested"` listing all exhausted resources
- [X] T026 [US2] Add Rust unit tests for capacity check logic in `node-agent/src/enrollment.rs` — test cases: within capacity (pass), CPU exceeded (fail), RAM exceeded (fail), multiple resources exceeded (fail with combined message), zero existing reservations (pass)
- [X] T027 [US2] Compile and run full test suites: `sbt test` (Scala) and `cargo test` (Rust)

**Checkpoint**: Node agents detect and reject over-commitment with clear error messages. US2 is complete.

---

## Phase 5: User Story 3 — Aggregated Resource Visibility (Priority: P3)

**Goal**: Expose per-hostname aggregated reservations in the node listing for UI visibility

**Independent Test**: Enroll two nodes on hostname `worker-01` in different projects. Query node listing — each node entry includes `node_total_reserved` showing the sum across all projects on that hostname.

### Implementation for User Story 3

- [X] T028 [US3] Add `node_total_reserved` field (number 12, type `ResourceEnvelopeRequest`) to `EnrolledNodeInfo` in `proto/orthanc/enrollment/v1/node_enrollment.proto`
- [X] T029 [US3] Populate `node_total_reserved` in `ListEnrolledNodes` gRPC handler — reuse `sumReservationsByHostname` per distinct hostname in `control-plane/src/main/scala/com/orthanc/controlplane/grpc/NodeEnrollmentServiceImpl.scala`
- [X] T030 [US3] Add `node_total_reserved` (cpuCores, ramMb, diskIoMbps) to REST `EnrolledNodeResponse` DTO in `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`
- [X] T031 [US3] Populate `node_total_reserved` in REST listing by calling `sumReservationsByHostname` in `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentService.scala`
- [X] T032 [US3] Add tests: verify aggregated data appears in node listing, verify single-project node shows same values for reserved and total in `control-plane/src/test/scala/com/orthanc/controlplane/service/EnrollmentServiceSpec.scala`
- [X] T033 [US3] Compile and run full Scala test suite (`sbt test`)

**Checkpoint**: Node listings show per-hostname aggregated resource data. US3 is complete.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation and cross-cutting improvements

- [X] T034 Run `cargo clippy` on node-agent and fix any warnings in `node-agent/`
- [X] T035 Verify OpenAPI annotations are present on modified REST endpoints (`requested_cpu_cores` type, `node_total_reserved` field) in `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`
- [X] T036 Run quickstart.md scenarios end-to-end validation (manual or scripted)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately. T001 and T002 are parallel (proto vs SQL)
- **Foundational (Phase 2)**: Depends on Phase 1. T003-T006 are parallel (model + repo changes in separate files). T007-T010 depend on T003-T006 (service/gRPC/REST use the updated models)
- **US1 (Phase 3)**: Depends on Phase 2. Tests verify the type changes work end-to-end
- **US2 (Phase 4)**: Depends on Phase 2. Can run in parallel with US1 (independent concerns). T015-T020 (Scala aggregation) and T021-T026 (Rust capacity check) can proceed in parallel
- **US3 (Phase 5)**: Depends on T016 (reuses `sumReservationsByHostname` from US2). Should follow US2
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: Depends only on Phase 2 — no other story dependencies
- **US2 (P2)**: Depends only on Phase 2 — independent from US1. Scala and Rust work streams are parallelizable within US2
- **US3 (P3)**: Depends on US2's T016 (`sumReservationsByHostname` query) — must follow US2

### Within Each User Story

- Repository changes before service changes
- Service changes before gRPC/REST handlers
- Implementation before tests (non-TDD approach — spec did not request TDD)
- Run full test suite at each checkpoint

### Parallel Opportunities

- **Phase 1**: T001 (proto) and T002 (SQL migration) — different files
- **Phase 2**: T003-T006 (model + repo changes) — four separate files
- **US2 Scala vs Rust**: T015-T020 (control plane) and T021-T026 (node agent) — completely separate codebases
- **US1 and US2**: Can be worked in parallel after Phase 2

---

## Parallel Example: User Story 2

```bash
# Scala side (control plane) — can run in parallel with Rust side:
Task: "Add AggregatedReservations case class in model/NodeRegistration.scala"
Task: "Add sumReservationsByHostname query in repository/NodeRegistrationRepository.scala"

# Rust side (node agent) — can run in parallel with Scala side:
Task: "Add sysinfo dependency to Cargo.toml"
Task: "Update total_ram_mb() to use sysinfo"
Task: "Add capacity check function in enrollment.rs"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Proto + migration
2. Complete Phase 2: Type changes across Scala stack
3. Complete Phase 3: US1 tests — fractional CPU works
4. **STOP and VALIDATE**: Enrollment with `2.5` CPU cores succeeds
5. Deploy if ready — resource quotas now support fractional CPU

### Incremental Delivery

1. Setup + Foundational → Types are correct across the stack
2. Add US1 → Fractional CPU works → Deploy (MVP!)
3. Add US2 → Node agents detect over-commitment → Deploy
4. Add US3 → UI shows aggregated resources → Deploy
5. Each story adds value without breaking previous stories

---

## Notes

- Proto `uint32` → `double` is wire-incompatible — both sides must deploy together
- PostgreSQL `NUMERIC(10,2)` avoids floating-point rounding in SUM aggregation
- `sysinfo` crate is added for RAM detection; disk I/O remains at 0 ("unlimited") for this iteration
- Aggregation key is `node_hostname` — stable identifier for the physical machine across enrollments
- Race condition on concurrent enrollment is a soft check — node agent catches over-commitment as final authority
