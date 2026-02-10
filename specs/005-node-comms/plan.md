# Implementation Plan: Node-to-Control-Plane Communication

**Branch**: `005-node-comms` | **Date**: 2026-02-10 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/005-node-comms/spec.md`

## Summary

Define the communication protocol between the Scala/JVM control plane and Rust node agents. A node handles multiple projects, each with multiple Uruks. The control plane sends messages (task assignments, cancellations, child results, directives) to nodes via per-project mTLS-authenticated gRPC connections. The node maintains a local routing table mapping (project_id, task_id) to Uruk handles and dispatches inbound messages to the correct Uruk's signal channel. Outbound messages from Uruks carry project, task, and fencing token context for attribution. Per-project heartbeat streams operate independently for liveness detection and directive delivery.

## Technical Context

**Language/Version**: Scala 3.5+/JVM 21 (control plane) + Rust (node agents)
**Primary Dependencies**: Pekko gRPC + ScalaPB (control plane), tonic (Rust gRPC node)
**Storage**: PostgreSQL (control plane task state, fencing tokens, quota ledger)
**Testing**: Contract tests (proto validation), integration tests (message routing)
**Target Platform**: Linux server (distributed cluster)
**Project Type**: Distributed hybrid (Scala control plane + Rust node agents)
**Performance Goals**: <1s task assignment delivery, <500ms inter-Uruk message routing, <2s cross-node child result delivery
**Constraints**: Per-project mTLS isolation, fencing token validation on every write, no head-of-line blocking between Uruks
**Scale/Scope**: Nodes with up to 8+ concurrent Uruks across 3+ projects

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Feature is self-contained: extends existing proto services with project_id routing and node-side dispatch. No dependency on unimplemented features -- builds on already-accepted ADRs 0010, 0013, 0014, 0017. |
| **II. Contract-First Design** | PASS | This feature defines new contracts (`node_routing.proto`, `uruk.v1` extensions) and extends existing ratified contracts from ADR-0010, 0013, 0014, 0015, 0016, 0017. All dependency contracts are in Accepted status. Breaking changes to dependency contracts would require re-evaluation of this feature's field numbers and routing semantics. |
| **III. Security by Default** | PASS | Per-project mTLS credential binding at transport layer. Fencing token validation on every message. Project isolation enforced at routing layer. Security Considerations section in spec. |
| **IV. Technology Agnosticism** | PASS | Contracts defined in language-agnostic Protobuf/gRPC. Node routing logic specified behaviorally, not tied to specific async runtime. ADR references existing tech decisions (ADR-0001, 0002). |
| **V. Distributed Resilience** | PASS | Failure modes documented for 7 scenarios. Heartbeat-based failure detection. Checkpoint-based recovery. Per-project isolation prevents cascading failures. Fencing tokens prevent split-brain. |

No violations. Gate passed.

## Project Structure

### Documentation (this feature)

```text
specs/005-node-comms/
├── plan.md              # This file
├── research.md          # Phase 0: communication patterns research
├── data-model.md        # Phase 1: routing table, message envelope, signal channel models
├── quickstart.md        # Phase 1: developer onboarding guide
├── contracts/           # Phase 1: proto extensions and new message definitions
│   ├── README.md        # Contract overview and out-of-scope
│   ├── node_routing.proto           # Node-side routing table and dispatch contracts
│   └── node_comms_ext.proto         # Backward-compatible extensions documentation
└── tasks.md             # Phase 2 output (NOT created by /speckit.plan)
```

### Source Code (repository root)

```text
proto/orthanc/
├── uruk/v1/
│   ├── uruk_task.proto           # Extended: project_id field on AssignTaskRequest
│   ├── uruk_execution.proto      # Extended: project_id on SpawnRequest, ChildResultDelivery
│   └── uruk_observability.proto  # Extended: project_id on HeartbeatRequest, DIRECTIVE_UNENROLL_PROJECT
├── enrollment/v1/
│   ├── node_enrollment.proto     # Existing (from feature 004)
│   └── node_enrollment_ext.proto # Existing extensions doc (from feature 004)
└── node/v1/
    └── node_routing.proto        # NEW: Node-side routing and dispatch contracts
```

**Structure Decision**: This feature primarily extends existing `orthanc.uruk.v1` protos with project_id routing fields and introduces a new `orthanc.node.v1` package for node-internal routing contracts. No new source code directories needed -- this is a contract-first ADR feature.
