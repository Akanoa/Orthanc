# Implementation Plan: Tech Stack Exploration

**Branch**: `001-tech-stack-exploration` | **Date**: 2026-02-09 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/001-tech-stack-exploration/spec.md`

## Summary

Evaluate Rust and Scala as primary language candidates for the Orthanc
distributed agent orchestrator. Produce a scored comparison matrix using
three-tier weighted criteria, and Architecture Decision Records (ADRs)
documenting the chosen technology per architectural layer.

## Technical Context

**Architecture**: Hybrid -- Scala control plane + Rust node agents
(TDR-008). Cross-language contract via Protobuf/gRPC (TDR-009).

**Control Plane (Scala)**:
- Language/Version: Scala 3.5+ on JVM 21
- Primary Dependencies: Apache Pekko Cluster, Pekko HTTP, Tapir,
  ScalikeJDBC, ScalaPB, sttp, java-webauthn-server (Yubico)
- Storage: PostgreSQL via ScalikeJDBC + Flyway migrations
- Testing: ScalaTest + ScalaCheck + Pekko TestKit + TestContainers

**Node Agent (Rust)**:
- Language/Version: Rust stable (~1.85+)
- Primary Dependencies: Tokio, tonic, prost, reqwest
- Testing: cargo test + standard Rust test ecosystem

**Cross-Language Contract**: `.proto` files in `proto/` directory,
consumed by ScalaPB (Scala) and tonic/prost (Rust).

**Target Platform**: Linux server (primary), Windows/macOS (dev)
**Project Type**: Distributed system (Scala control plane + Rust
node agents + future frontend)
**Performance Goals**: Not applicable for this exploratory feature
**Constraints**: Stack MUST support passkey/WebAuthn (Yubico lib on
control plane), encrypted inter-node transport (gRPC with mutual TLS),
and AI provider adapter pattern (custom trait + sttp on control plane,
reqwest on node agents)
**Scale/Scope**: Evaluation documents + Architecture Decision Records
in `docs/ADR/`. PoC skeleton deferred to follow-up feature spec.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Gate | Status |
|-----------|------|--------|
| I. Incremental Complexity | Feature is self-contained; deliverables are research documents + ADRs. No dependency on unimplemented features. MVP checkpoint: comparison matrix alone delivers value. | PASS |
| II. Contract-First Design | This feature does not introduce component boundaries. N/A for research deliverables and ADRs. | PASS (N/A) |
| III. Security by Default | Spec includes Security Considerations section. TDR MUST evaluate passkey and TLS support per FR-007. No secrets involved. | PASS |
| IV. Technology Agnosticism | This feature's explicit purpose is to make a documented technology choice, fulfilling the constitution's requirement for a "tech decision record." TDR MUST verify adapter pattern for AI providers (FR-006). | PASS |
| V. Distributed Resilience | TDR MUST evaluate distributed systems support and encrypted transport (FR-007). No runtime distributed components in this feature. | PASS |

All gates pass. Proceeding to Phase 0.

## Project Structure

### Research (speckit artifacts)

```text
specs/001-tech-stack-exploration/
├── plan.md              # This file
├── spec.md              # Feature specification
├── tasks.md             # Task list
├── research.md          # Comparison matrix, TDRs, hybrid/IDL analysis
├── research-rust.md     # Detailed Rust ecosystem report
├── research-scala.md    # Detailed Scala ecosystem report
├── data-model.md        # Evaluation entities
└── contracts/
    └── README.md        # Explains why contracts are N/A
```

### Deliverable (repository root)

```text
docs/ADR/
├── README.md                          # Format template + index
├── 0001-hybrid-architecture.md
├── 0002-primary-languages.md
├── 0003-cross-language-idl.md
├── 0004-control-plane-web-framework.md
├── 0005-persistent-storage.md
├── 0006-inter-node-transport.md
├── 0007-authentication.md
├── 0008-frontend.md
└── 0009-ai-provider-integration.md
```

**Structure Decision**: ADRs are the permanent deliverable. The
source code layout for the hybrid architecture (`control-plane/`,
`node-agent/`, `proto/`) will be defined in a follow-up feature
spec when the PoC skeleton is built.

## Constitution Re-Check (Post Phase 1)

| Principle | Gate | Status |
|-----------|------|--------|
| I. Incremental Complexity | Deliverables remain self-contained (research docs + ADRs). No implementation dependencies. | PASS |
| II. Contract-First Design | TDR-002 selects Tapir for typed endpoint contracts on control plane. TDR-009 selects Protobuf/gRPC as cross-language IDL with `.proto` files as versioned contracts. Contracts dir documents N/A for this research feature. | PASS |
| III. Security by Default | TDR-005 selects Yubico java-webauthn-server for passkey auth. TDR-009 confirms gRPC supports mutual TLS for encrypted transport. | PASS |
| IV. Technology Agnosticism | TDR-001/008 document binding architecture choices (hybrid Scala + Rust). TDR-007 mandates adapter trait for AI providers. TDR-008's contract boundary enforces tech agnosticism between control plane and node agents. | PASS |
| V. Distributed Resilience | TDR-001/008 select Scala/Pekko Cluster for control plane resilience. TDR-008 provides lightweight Rust agents for node reliability. TDR-004 confirms heartbeat and failure detection built-in. | PASS |

All gates pass post-design. No violations to justify.

## Complexity Tracking

No constitution violations to justify. All gates pass cleanly.
