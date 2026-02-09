# Architecture Decision Records

This directory contains the Architecture Decision Records (ADRs) for
the Orthanc project -- a distributed orchestrator for AI agents.

## Format

Each ADR follows this structure:

```markdown
# NNNN: Title

**Status**: Accepted | Superseded | Deprecated
**Date**: YYYY-MM-DD
**Supersedes**: (if applicable)
**Superseded by**: (if applicable)

## Context

What is the issue that we're seeing that is motivating this decision?

## Decision

What is the change that we're proposing and/or doing?

## Consequences

What becomes easier or more difficult to do because of this change?
```

## Numbering Convention

ADRs are numbered sequentially: `0001`, `0002`, etc. Numbers are never
reused. If a decision is reversed, the original ADR is marked
"Superseded" and a new ADR is created.

## Index

| ADR | Title | Status |
|-----|-------|--------|
| [0001](0001-hybrid-architecture.md) | Hybrid Architecture: Scala Control Plane + Rust Node Agents | Accepted |
| [0002](0002-primary-languages.md) | Primary Languages: Scala 3.5+ and Rust | Accepted |
| [0003](0003-cross-language-idl.md) | Cross-Language IDL: Protobuf/gRPC | Accepted |
| [0004](0004-control-plane-web-framework.md) | Control Plane Web Framework: Pekko HTTP + Tapir | Accepted |
| [0005](0005-persistent-storage.md) | Persistent Storage: ScalikeJDBC + PostgreSQL + Flyway | Accepted |
| [0006](0006-inter-node-transport.md) | Inter-Node Transport: Pekko gRPC + Pekko Cluster | Accepted |
| [0007](0007-authentication.md) | Authentication: Passkey/WebAuthn via Yubico | Accepted |
| ~~0008~~ | ~~Frontend: Scala.js + Laminar (MVP)~~ | Moved to [RFC](../RFC/0008-frontend.md) |
| [0009](0009-ai-provider-integration.md) | AI Provider Integration: Custom Adapter Trait | Accepted |

## Related Documents

Detailed research backing these decisions is in
`specs/001-tech-stack-exploration/`:
- `research.md` -- Comparison matrix, TDRs, hybrid/IDL analysis
- `research-rust.md` -- Full Rust ecosystem report
- `research-scala.md` -- Full Scala ecosystem report

## Constitution Compliance

All ADRs have been validated against the
[Orthanc Constitution](../../.specify/memory/constitution.md):
- **Principle I** (Incremental Complexity): Each decision enables incremental delivery
- **Principle II** (Contract-First Design): ADR-0003/0004/0006 establish contract mechanisms
- **Principle III** (Security by Default): ADR-0007 mandates passkey auth; ADR-0006 mandates TLS
- **Principle IV** (Technology Agnosticism): ADR-0009 mandates adapter trait for AI providers
- **Principle V** (Distributed Resilience): ADR-0001/0006 select Pekko Cluster for resilience
