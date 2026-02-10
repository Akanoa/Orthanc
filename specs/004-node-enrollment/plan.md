# Implementation Plan: Node Enrollment

**Branch**: `004-node-enrollment` | **Date**: 2026-02-10 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/004-node-enrollment/spec.md`

## Summary

Secure node enrollment for Orthanc projects using token-based
registration (GitLab CI runner model). Project owners generate
enrollment tokens carrying resource requirements; data-plane nodes
present tokens to join projects and receive per-project credentials
for all subsequent communication. Nodes can join multiple projects
with resource quota deduction. The deliverables are an ADR (0017),
Protobuf contract extensions, and updated data model — not
application code.

## Technical Context

**Language/Version**: Scala 3.5+/JVM 21 (control plane), Rust (node agents) — per ADR-0001/0002
**Primary Dependencies**: Pekko gRPC/ScalaPB (Scala), tonic/prost (Rust) — per ADR-0003/0006
**Storage**: PostgreSQL via ScalikeJDBC + Flyway — per ADR-0005
**Testing**: Contract tests (buf breaking), integration tests (gRPC)
**Target Platform**: Linux server (control plane), Linux/macOS/Windows (node agents)
**Project Type**: Distributed system — control plane + node agents
**Performance Goals**: Enrollment in <30s; credential validation on every RPC (<5ms overhead)
**Constraints**: All enrollment RPCs over TLS; enrollment tokens are bearer secrets; per-project credential isolation
**Scale/Scope**: Configurable per-tenant caps; no hard architectural ceiling

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Pre-Design | Post-Design | Notes |
|-----------|-----------|-------------|-------|
| **I. Incremental Complexity** | PASS | PASS | Feature is self-contained: introduces Project + enrollment without requiring unimplemented features. MVP checkpoint = single-project enrollment (US1+US2). Multi-project (US3) and credential rotation (US5) are additive. |
| **II. Contract-First Design** | PASS | PASS | New `NodeEnrollmentService` proto contract defined before implementation. Extends existing `uruk_task.proto` and `uruk_observability.proto` with `project_id` fields. Contract versioning maintained. |
| **III. Security by Default** | PASS | PASS | Enrollment tokens are short-lived bearer secrets with configurable expiration. Node credentials are per-project with rotation and revocation support. Token-credential separation ensures enrollment tokens cannot access operational RPCs (FR-014). All communication over TLS. Audit trail for all enrollment events (FR-015). |
| **IV. Technology Agnosticism** | PASS | PASS | Enrollment protocol defined in language-agnostic Protobuf. No provider-specific types. Node credential format is an implementation concern (opaque in contract). |
| **V. Distributed Resilience** | PASS | PASS | Heartbeat-based automatic decommissioning (FR-018). Per-project credential isolation prevents cascading failures. Unenrollment triggers graceful drain via existing `DIRECTIVE_DRAIN_NODE`. Atomic enrollment prevents partial state. |

## Project Structure

### Documentation (this feature)

```text
specs/004-node-enrollment/
├── plan.md              # This file
├── research.md          # Phase 0: enrollment patterns, credential models
├── data-model.md        # Phase 1: entities, relationships, state machines
├── quickstart.md        # Phase 1: reading order and glossary
├── contracts/           # Phase 1: Protobuf service definitions
│   ├── README.md
│   ├── node_enrollment.proto
│   └── node_enrollment_ext.proto  # Extensions to existing protos
└── tasks.md             # Phase 2: implementation tasks (via /speckit.tasks)
```

### Source Code (repository root)

```text
docs/ADR/
└── 0017-node-enrollment.md    # ADR deliverable

proto/orthanc/enrollment/v1/   # Finalized contracts
├── node_enrollment.proto
└── node_enrollment_ext.proto
```

**Structure Decision**: New proto package `orthanc.enrollment.v1`
for enrollment-specific services. Extensions to existing
`orthanc.uruk.v1` messages (adding `project_id` fields) are
defined in a separate extension proto to avoid modifying the
existing finalized contracts. The ADR documents the enrollment
architecture alongside the existing control-plane and data-plane
ADRs (0001-0016).

## ADR Mapping

This feature produces one ADR:

| ADR | Title | Covers |
|-----|-------|--------|
| **0017** | Node Enrollment and Project Identity | Token-based enrollment, per-project credentials, multi-project resource partitioning, heartbeat-based decommissioning, credential rotation |

## Complexity Tracking

No constitution violations. No justifications needed.
