# Implementation Plan: Control-Plane gRPC Endpoints for Node Enrollment & Heartbeat

**Branch**: `026-node-agent-enroll-heartbeat` | **Date**: 2026-02-17 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/026-node-agent-enroll-heartbeat/spec.md`

## Summary

Implement the control-plane-side gRPC handlers for the `NodeEnrollmentService` (from `node_enrollment.proto`) and the `Heartbeat` RPC (from `uruk_observability.proto`). This requires: (1) adding Pekko gRPC infrastructure to the build, (2) creating database tables for enrollment tokens, node registrations, and node credentials per ADR-0017, (3) implementing service logic for token management, enrollment with X.509 certificate issuance, heartbeat processing, and node lifecycle management, and (4) wiring the gRPC server alongside the existing REST API on a separate port.

## Technical Context

**Language/Version**: Scala 3.3.4 / JVM 21
**Primary Dependencies**: Pekko 1.1.3, Pekko HTTP 1.1.0, Pekko gRPC 1.1.1 (new), Bouncy Castle 1.83 (new), ScalaPB 0.11.17, Tapir 1.11.11
**Storage**: PostgreSQL via ScalikeJDBC + Flyway
**Testing**: ScalaTest (AnyWordSpec) + PostgresSpec base trait + Pekko HTTP TestKit + Pekko gRPC client stubs
**Target Platform**: Linux server (Docker/CI), Windows development
**Project Type**: Single sbt project (control-plane)
**Performance Goals**: EnrollNode < 500ms, Heartbeat < 50ms (SC-001, SC-004)
**Constraints**: Atomic token consumption (SC-003), no secrets in logs (SC-005)
**Scale/Scope**: 6 gRPC RPCs implemented, 3 new database tables, ~15 new source files

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Pre-Design Status | Evidence |
|-----------|------------------|----------|
| **I. Incremental Complexity** | PASS | Self-contained feature: adds gRPC server + enrollment/heartbeat without requiring unimplemented features. MVP checkpoint: EnrollNode + Heartbeat RPCs functional. RotateCredential/RevokeCredential deferred to follow-up spec. |
| **II. Contract-First Design** | PASS | Proto contracts (`node_enrollment.proto`, `uruk_observability.proto`) already defined and versioned. gRPC service stubs generated from contracts. Existing REST enrollment endpoints (`EnrollmentScopeService`) migrated to use the new hashed-token schema for consistency. |
| **III. Security by Default** | PASS | Token secrets SHA-256 hashed, shown once, never stored. mTLS certificates for post-enrollment auth. Log sanitization (FR-009). Self-signed CA with configurable key path. Spec includes Security Considerations section. |
| **IV. Technology Agnosticism** | PASS | Domain logic defined in language-agnostic Protobuf contracts. Service implementations behind generated traits. Bouncy Castle is a standard JVM crypto library, not vendor-locked. |
| **V. Distributed Resilience** | PASS | Heartbeat mechanism enables failure detection. Atomic enrollment prevents partial state. Per-project credential isolation. DRAINING state machine for graceful unenrollment. |
| **VI. Formal Verification** | DEFERRED | Enrollment token state machine (ACTIVE→EXPIRED/REVOKED/EXHAUSTED) and node registration state machine (ACTIVE→DRAINING→DECOMMISSIONED) are candidates for TLA+ verification. De minimis applies for this initial implementation since state transitions are simple linear progressions. Full verification recommended when multi-project enrollment is added. |

## Project Structure

### Documentation (this feature)

```text
specs/026-node-agent-enroll-heartbeat/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output (references existing protos)
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── project/
│   └── plugins.sbt                          # + pekko-grpc-sbt-plugin 1.1.1
├── build.sbt                                # + PekkoGrpcPlugin, Bouncy Castle deps
├── src/main/
│   ├── resources/
│   │   ├── application.conf                 # + grpc.host, grpc.port config
│   │   └── db/migration/
│   │       └── V011__create_enrollment_tables.sql  # New: full ADR-0017 schema
│   └── scala/com/orthanc/controlplane/
│       ├── config/AppConfig.scala           # + GrpcConfig
│       ├── model/
│       │   ├── AuditEntry.scala             # + new AuditAction values
│       │   ├── EnrollmentToken.scala        # New: token domain model
│       │   ├── NodeRegistration.scala       # New: registration domain model
│       │   └── NodeCredential.scala         # New: credential domain model
│       ├── repository/
│       │   ├── EnrollmentTokenRepository.scala  # New: token CRUD + hash lookup
│       │   ├── NodeRegistrationRepository.scala # New: registration CRUD
│       │   └── NodeCredentialRepository.scala   # New: credential CRUD
│       ├── service/
│       │   ├── EnrollmentService.scala      # New: enrollment business logic
│       │   ├── HeartbeatService.scala       # New: heartbeat processing
│       │   └── CertificateService.scala     # New: X.509 CA + cert issuance
│       ├── grpc/
│       │   ├── GrpcSessionInterceptor.scala     # New: session-token metadata auth
│       │   ├── NodeEnrollmentServiceImpl.scala  # New: gRPC handler
│       │   ├── HeartbeatServiceImpl.scala       # New: gRPC handler (partial ObservabilityService)
│       │   └── GrpcServer.scala                 # New: server binding + shutdown
│       └── Main.scala                       # + gRPC server wiring
└── src/test/scala/com/orthanc/controlplane/
    ├── test/
    │   ├── PostgresSpec.scala               # Update: enrollment table schema
    │   └── TestDataFactory.scala            # + enrollment test helpers
    ├── service/
    │   ├── EnrollmentServiceSpec.scala      # New: token + enrollment tests
    │   ├── HeartbeatServiceSpec.scala       # New: heartbeat tests
    │   └── CertificateServiceSpec.scala     # New: cert generation tests
    └── grpc/
        └── NodeEnrollmentGrpcSpec.scala     # New: gRPC integration test

proto/orthanc/
├── enrollment/v1/node_enrollment.proto      # Existing (no changes)
└── uruk/v1/uruk_observability.proto         # Existing (no changes)
```

**Structure Decision**: All new code goes into the existing `control-plane` sbt project. gRPC handlers live in a new `grpc/` package. Service logic (enrollment, heartbeat, certificate) lives in `service/`. Domain models and repositories follow existing patterns.

## Complexity Tracking

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| Bouncy Castle dependency | X.509 certificate generation has no JDK public API | JDK internal API (`sun.security.x509`) is module-restricted on JDK 21+ and not public |
| Separate gRPC port | mTLS for nodes vs session cookies for REST require different TLS configs | Same-port multiplexing complicates TLS configuration and protocol debugging |

## Constitution Re-Check (Post-Design)

| Principle | Post-Design Status | Delta |
|-----------|-------------------|-------|
| **I. Incremental Complexity** | PASS | No change. Feature remains self-contained. No premature abstractions — each service class has a single concrete use. |
| **II. Contract-First Design** | PASS | No change. Contracts pre-exist in versioned proto files. `contracts/README.md` documents which RPCs are implemented vs deferred. gRPC stubs are contract tests by definition. Existing REST endpoints migrated to consistent token schema. |
| **III. Security by Default** | PASS | No change. Token secret hashing, mTLS cert issuance, log sanitization all addressed in design. CA key path configurable. EnrollNode is the only unauthenticated-connection RPC (token in request body). |
| **IV. Technology Agnosticism** | PASS | No change. Bouncy Castle is a standard JVM library, not vendor-locked. Domain models are plain Scala case classes. |
| **V. Distributed Resilience** | PASS | No change. Heartbeat handler enables liveness detection. Atomic enrollment transaction prevents partial state. DRAINING state machine for graceful unenrollment. |
| **VI. Formal Verification** | DEFERRED | No change. De minimis exception applies — state transitions are simple linear progressions. TLA+ spec recommended when multi-project enrollment is added. |
