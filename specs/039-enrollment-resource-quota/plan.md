# Implementation Plan: Enrollment Resource Quota

**Branch**: `039-enrollment-resource-quota` | **Date**: 2026-02-19 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/039-enrollment-resource-quota/spec.md`

## Summary

Add resource quota enforcement to the enrollment pipeline. Three changes: (1) widen CPU fields from integer to fractional across the full stack (Postgres, Scala, Protobuf, Rust), (2) provide aggregated reservation data to node agents so they can detect and reject over-commitment with clear error messages, (3) expose per-hostname aggregated reservations in the node listing for UI visibility.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane); Rust stable (node agent)
**Primary Dependencies**: Pekko 1.1.3, ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1 (control plane); tonic/prost, sysinfo (node agent)
**Storage**: PostgreSQL — existing `enrollment_tokens` and `node_registrations` tables (Flyway V015 migration)
**Testing**: sbt test (Scala, PostgresSpec integration tests); cargo test (Rust unit tests)
**Target Platform**: Linux server (Clever Cloud); Windows dev (git-bash)
**Project Type**: Distributed system — Scala control plane + Rust node agent
**Performance Goals**: Enrollment completes < 2 seconds including resource aggregation query
**Constraints**: No rolling upgrade needed — both sides deploy together. Protobuf type change (uint32 → double) is wire-incompatible but acceptable.
**Scale/Scope**: Hundreds of nodes, tens of projects. Aggregation query per hostname is small (< 50 registrations per machine).

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| **I. Incremental Complexity** | PASS | Feature is self-contained: 3 independent user stories, each deliverable as standalone increment. No dependency on unimplemented features. |
| **II. Contract-First Design** | PASS | Proto changes defined in `contracts/proto-changes.md`. REST changes documented. All boundary changes specified before implementation. |
| **III. Security by Default** | PASS | No new unauthenticated endpoints. Resource data is scoped to project membership (existing RBAC). No secrets in error messages. Security consideration: resource exhaustion errors do not leak information about other projects' allocations (only aggregate totals). |
| **IV. Technology Agnosticism** | PASS | Domain logic (quota enforcement) is spec'd independently of implementation. Adapts to existing Scala+Rust stack per ADR decisions. |
| **V. Distributed Resilience** | PASS | Node agent is final authority on capacity — tolerates stale aggregation data. Race condition on concurrent enrollment is a soft check (node agent catches over-commitment). No new single points of failure. |
| **VI. Formal Verification** | PASS (exempt) | De minimis: this feature does not alter protocol state transitions or algorithm invariants. It adds a validation step (capacity check) that is idempotent and does not affect the enrollment state machine. |

## Project Structure

### Documentation (this feature)

```text
specs/039-enrollment-resource-quota/
├── spec.md
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/
│   └── proto-changes.md # Phase 1 output
├── checklists/
│   └── requirements.md
└── tasks.md             # Phase 2 output (via /speckit.tasks)
```

### Source Code (repository root)

```text
# Control Plane (Scala)
control-plane/
├── src/main/resources/db/migration/
│   └── V015__fractional_cpu_cores.sql         # NEW: ALTER COLUMN type
├── src/main/scala/com/orthanc/controlplane/
│   ├── model/
│   │   ├── EnrollmentToken.scala              # MODIFY: requestedCpuCores Int → Double
│   │   └── NodeRegistration.scala             # MODIFY: reservedCpuCores Int → Double
│   ├── repository/
│   │   ├── EnrollmentTokenRepository.scala    # MODIFY: result-set mapping int → double
│   │   └── NodeRegistrationRepository.scala   # MODIFY: result-set mapping + new aggregation query
│   ├── service/
│   │   └── EnrollmentService.scala            # MODIFY: types + aggregation in enrollment flow
│   ├── grpc/
│   │   └── NodeEnrollmentServiceImpl.scala    # MODIFY: populate existing_reservations in response
│   └── api/
│       └── EnrollmentEndpoints.scala          # MODIFY: response DTO + aggregation field
└── src/test/scala/com/orthanc/controlplane/
    └── service/
        └── EnrollmentServiceSpec.scala        # MODIFY: add tests for fractional CPU, aggregation, exhaustion

# Proto
proto/orthanc/enrollment/v1/
└── node_enrollment.proto                      # MODIFY: cpu type changes + new fields

# Node Agent (Rust)
node-agent/
├── Cargo.toml                                 # MODIFY: add sysinfo dependency
└── src/
    ├── enrollment.rs                          # MODIFY: capacity check logic + error messages
    └── lib.rs or main.rs                      # MODIFY: handle new response fields
```

**Structure Decision**: No new files in the control plane (all changes are modifications to existing files). One new Flyway migration file. No new Rust source files — the capacity check is added to the existing enrollment flow.

## Complexity Tracking

No constitution violations to justify.

## Implementation Phases

### Phase A: Fractional CPU (US1) — Foundation

1. Flyway V015 migration: ALTER COLUMN type on both tables
2. Proto: change `uint32` → `double` for cpu_cores in `ResourceEnvelopeRequest` and `NodeCapacityDeclaration`
3. Scala models: `Int` → `Double` for CPU fields in `EnrollmentToken`, `NodeRegistration`, `ResourceEnvelope`
4. Scala repositories: update ScalikeJDBC result-set mapping (`rs.int` → `rs.double`)
5. Scala service: update `EnrollmentService` parameter types and validation
6. Scala gRPC impl: update `NodeEnrollmentServiceImpl` mapping
7. Scala REST: update `EnrollmentEndpoints` DTO and Tapir schema
8. Rust agent: `u32` → `f64` for CPU in proto-generated types (automatic from proto change)
9. Tests: fractional CPU token creation and enrollment

### Phase B: Resource Aggregation + Node-Side Check (US2) — Core

1. Scala repository: add `sumReservationsByHostname(hostname: String)` query
2. Scala service: call aggregation in `enrollNode`, populate `existing_reservations` in result
3. Scala gRPC impl: populate `existing_reservations` field in `EnrollNodeResponse`
4. Proto: add `existing_reservations` field (number 9) to `EnrollNodeResponse`
5. Rust agent: add `sysinfo` dependency for real RAM detection
6. Rust agent: add capacity check after receiving `EnrollNodeResponse` — compare physical vs committed
7. Rust agent: generate descriptive error messages per exhausted resource
8. Tests: control-plane aggregation tests; Rust unit tests for capacity check logic

### Phase C: Aggregated Visibility (US3) — Display

1. Scala repository: reuse `sumReservationsByHostname` in node listing queries
2. Proto: add `node_total_reserved` field (number 12) to `EnrolledNodeInfo`
3. Scala gRPC impl: populate `node_total_reserved` in `ListEnrolledNodes`
4. Scala REST: add `node_total_reserved` to `EnrolledNodeResponse` DTO
5. Tests: verify aggregated data appears in listing
