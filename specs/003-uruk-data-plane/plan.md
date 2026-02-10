# Implementation Plan: Uruk Data-Plane

**Branch**: `003-uruk-data-plane` | **Date**: 2026-02-10 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/003-uruk-data-plane/spec.md`

## Summary

Define the data-plane architecture for Orthanc's node agents — specifically how **Uruks** (worker processes) execute AI-driven tasks asynchronously, manage working memory, checkpoint for crash recovery via redistribution, spawn child Uruks for parallel work, and expose pluggable capabilities. The deliverable is a set of **Architecture Decision Records (ADRs 0013–0016)** plus supporting contracts (Protobuf schemas) that extend the existing control-plane architecture into the data plane. No application code is produced — this is a design-phase feature following the precedent of features 001 and 002.

## Technical Context

**Language/Version**: Rust (stable) for node agents (ADR-0001/0002); Scala 3.5+/JVM 21 for control-plane side of contracts (ADR-0002)
**Primary Dependencies**: Tokio (async runtime), tonic/prost (gRPC), reqwest (HTTP/AI calls) on Rust side; Pekko Cluster, ScalaPB on Scala side (ADR-0002/0006)
**Storage**: PostgreSQL 16+ via control plane (ADR-0005) — centralized checkpoint and working memory storage. Centralized object store for large blobs (raw AI responses)
**Testing**: Contract tests for all Protobuf schemas; property-based tests for state machine transitions (cargo test + ScalaTest)
**Target Platform**: Linux server (node agents), JVM 21 (control plane)
**Project Type**: Distributed system — hybrid Scala control plane + Rust node agents
**Performance Goals**: 50 concurrent Uruks per node with sub-linear resource growth; task pickup within 5s; checkpoint persistence after every step; crash recovery redistribution within 10s (SC-001–SC-004)
**Constraints**: Uruks are stateless between tasks (centralized persistence only); node agents are single static Rust binaries with no JVM; all node↔control-plane communication via gRPC (ADR-0003/0006)
**Scale/Scope**: Initial: single-digit nodes, 10s of concurrent tasks. Design for: 100+ nodes, 1000s of concurrent tasks across task trees with quota enforcement

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### Pre-Phase 0 Gate

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Feature is self-contained — ADRs define data-plane architecture independently of unimplemented control-plane scheduling. MVP checkpoint: single Uruk executing a single task (US1). Scope bounded in Assumptions section |
| **II. Contract-First Design** | PASS | All node↔control-plane boundaries defined as Protobuf contracts in this plan (Phase 1). Task dispatch, heartbeat, checkpoint persistence, spawn requests, and status queries all get explicit contract definitions before implementation |
| **III. Security by Default** | PASS | Spec includes dedicated Security Considerations section: encrypted working memory at rest, unforgeable fencing tokens, sandboxed capability execution, runtime-only credential injection, authenticated heartbeats |
| **IV. Technology Agnosticism** | PASS | AI provider interaction is behind adapter trait (ADR-0009). Capability model is pluggable (FR-006/007). Domain entities defined in language-agnostic terms before implementation. Protobuf schemas are the source of truth |
| **V. Distributed Resilience** | PASS | Step-based checkpointing with redistribution (not rewind). Fencing tokens for split-brain. Task tree with orphan handling. Failure modes and recovery strategies documented for all scenarios |

**Gate result: PASS** — No violations. Proceeding to Phase 0.

### Post-Phase 1 Re-check

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Deliverables are 4 ADRs + Protobuf contracts — self-contained design artifacts. No code dependencies on unimplemented features. MVP path clear: ADR-0013 (single Uruk) → ADR-0014 (checkpointing) → ADR-0015 (capabilities) → ADR-0016 (spawning). Each ADR is independently valuable |
| **II. Contract-First Design** | PASS | Three Protobuf contracts produced (`uruk_task.proto`, `uruk_execution.proto`, `uruk_observability.proto`) defining all node↔control-plane boundaries. Contracts are versioned (`orthanc.uruk.v1`). Data model defines entity schemas before implementation |
| **III. Security by Default** | PASS | Contracts include fencing token fields on all mutation RPCs. Heartbeat includes authentication context. Blob storage is via control plane (no direct node-to-database access). Capability sandboxing defined in spec security section |
| **IV. Technology Agnosticism** | PASS | Protobuf contracts are language-agnostic (ScalaPB + tonic/prost). Capability trait is provider-agnostic. No AI-provider-specific types in contracts. Domain entities defined in data-model.md without implementation coupling |
| **V. Distributed Resilience** | PASS | Checkpoint persistence via gRPC (centralized, survives node loss). Fencing tokens in all assignment/checkpoint RPCs. Task tree with orphan handling. CancellationToken hierarchy for graceful shutdown. Heartbeat-based failure detection |

**Post-design gate result: PASS** — No violations introduced during Phase 1 design.

## Project Structure

### Documentation (this feature)

```text
specs/003-uruk-data-plane/
├── plan.md              # This file
├── spec.md              # Feature specification (complete)
├── research.md          # Phase 0: research findings and ADR decisions
├── data-model.md        # Phase 1: entity definitions and state machines
├── quickstart.md        # Phase 1: reading guide for the ADR set
├── contracts/           # Phase 1: Protobuf contract definitions
│   ├── uruk_task.proto          # Task lifecycle, working memory, checkpoints
│   ├── uruk_execution.proto     # Capability invocation, spawn requests, quotas
│   ├── uruk_observability.proto # Heartbeat, status, trace correlation
│   └── README.md                # Contract index and versioning notes
├── checklists/
│   └── requirements.md  # Spec quality checklist (complete)
└── tasks.md             # Phase 2 output (NOT created by /speckit.plan)
```

### Target ADR Output (docs/ADR/)

```text
docs/ADR/
├── 0013-uruk-execution-model.md       # Uruk lifecycle, async execution, signal-driven wake-up
├── 0014-task-state-and-working-memory.md  # Task state machine, working memory, step-based checkpointing, redistribution
├── 0015-capability-model.md           # Pluggable capabilities, workflow hybrid model, extensibility
├── 0016-task-tree-and-quotas.md       # Spawn requests, task trees, quota enforcement, orphan handling
└── README.md                          # Updated index with 0013-0016
```

### Proto Contracts (future — defined in specs, implemented later)

```text
proto/
└── orthanc/
    └── uruk/
        └── v1/
            ├── uruk_task.proto
            ├── uruk_execution.proto
            └── uruk_observability.proto
```

**Structure Decision**: This feature produces ADRs and contract definitions (Protobuf schemas in the specs directory). The proto files define the contracts as part of the design phase. They will be moved to `proto/` and compiled when implementation begins in a future feature. No source code directories are created.

## Complexity Tracking

> No violations detected. Table left empty.

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| — | — | — |
