# Implementation Plan: Human-Workflow Interaction

**Branch**: `007-human-workflow-interaction` | **Date**: 2026-02-11 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/007-human-workflow-interaction/spec.md`

## Summary

This feature defines the protocols and contracts for human-in-the-loop interactions within Orthanc's automated workflows: structured authorization gates for restricted operations, clarification requests for ambiguous inputs, review gates for significant deliverables, and human intervention in running workflows. The deliverable is an ADR (ADR-0020) documenting the interaction model, Protobuf contract extensions for the interaction request/response lifecycle, and a data model capturing the Interaction Request state machine and Authorization Policy entity.

## Technical Context

**Language/Version**: Rust (stable) for node agents (ADR-0002); Scala 3.5+/JVM 21 for control-plane side (ADR-0002)
**Primary Dependencies**: Tokio (async runtime), tonic/prost (gRPC) on Rust side; Pekko Cluster, ScalaPB, Pekko HTTP + Tapir (REST API for human-facing endpoints) on Scala side (ADR-0002/0004/0006)
**Storage**: PostgreSQL (control plane — interaction requests, authorization policies, escalation chains, audit entries via ADR-0005)
**Testing**: cargo test (Rust unit/integration), contract tests for proto boundaries, integration tests for interaction lifecycle state transitions
**Target Platform**: Linux server (node agents), JVM 21 (control plane)
**Project Type**: Distributed system — Rust node agents + Scala control plane
**Performance Goals**: Interaction request creation and routing <500ms; task pause at checkpoint <1s after interaction request; human response delivery to agent <500ms after submission
**Constraints**: Interaction requests are persisted in PostgreSQL for durability across control-plane restarts; fencing token validation required on every response application; escalation timeouts configurable per project
**Scale/Scope**: Hundreds of concurrent tasks with potential human interaction points; escalation chains of up to 5 approvers; interaction request audit trail retained indefinitely

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Pre-Design Assessment | Post-Design Assessment |
|-----------|----------------------|----------------------|
| **I. Incremental Complexity** | PASS — Feature is self-contained: defines the human interaction layer on top of existing task lifecycle (ADR-0014), dual-channel communication (ADR-0012), and working memory (ADR-0019). No dependency on unimplemented features. | PASS — ADR is the deliverable. Three interaction types (authorization, clarification, review) share a single Interaction Request entity and lifecycle. Intervention reuses the existing directive mechanism (ADR-0013/0018). No premature abstraction. |
| **II. Contract-First Design** | PASS — Extends existing proto contracts with new messages for interaction requests and responses. Introduces a new proto package for the interaction domain. All boundaries pre-defined before implementation. | PASS — New proto messages (`InteractionRequest`, `InteractionResponse`, `AuthorizationPolicy`) in `orthanc.interaction.v1` package. Extensions to `uruk_task.proto` for task state integration. `InteractionService` gRPC service defines the control-plane-to-human and agent-to-control-plane boundaries. |
| **III. Security by Default** | PASS — Authorization gates are themselves a security mechanism. Human identity verification required for all responses. Fencing token validation prevents stale approvals from being applied. | PASS — Every interaction response carries responder identity (authenticated via control plane). Authorization policies are per-project, preventing cross-project approval confusion. Duplicate response prevention (FR-011) and fencing token checks (FR-007) are enforced. |
| **IV. Technology Agnosticism** | PASS — Interaction protocol is defined in Protobuf (language-agnostic). The human-facing interface is out of scope; the contracts define what information flows, not how it's rendered. | PASS — `InteractionRequest` and `InteractionResponse` are technology-agnostic message types. The authorization policy is a data structure, not tied to any specific identity provider. Human notification delivery is abstracted behind a routing contract. |
| **V. Distributed Resilience** | PASS — Interaction requests are persisted in PostgreSQL, surviving control-plane restarts. Tasks checkpoint before pausing for human input, enabling recovery on any node. Escalation chains handle approver unavailability. | PASS — Pending interaction requests are durable (PostgreSQL). If a node crashes while waiting for human response, the task can be reassigned to a new node and resume from checkpoint with the pending interaction still active. Network partitions between human and control plane are handled via durable request persistence and delivery-on-reconnect. |

## Project Structure

### Documentation (this feature)

```text
specs/007-human-workflow-interaction/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   ├── README.md
│   └── interaction.proto
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
# No source code changes in this feature — deliverable is ADR + contracts.
# Implementation will follow in a subsequent feature branch.
```

**Structure Decision**: This feature produces an ADR (ADR-0020 in `docs/ADR/`) and contract definitions (in `specs/007-human-workflow-interaction/contracts/`). No source code is written — the ADR and contracts are the deliverables, consistent with the project's research-first approach for architectural decisions. The new proto package `orthanc.interaction.v1` will be created in `proto/orthanc/interaction/v1/` when contracts are promoted to the shared proto directory in a future implementation branch.

## Complexity Tracking

No constitution violations to justify. The feature stays within the boundaries of existing abstractions (task state machine, dual-channel communication, working memory, directive mechanism) and introduces one new entity (Interaction Request) with a well-defined lifecycle.
