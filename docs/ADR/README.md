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
| [0010](0010-agent-tiers.md) | Agent Capability Grades: Executor / Organizer | Accepted |
| [0011](0011-agent-roles.md) | Agent Role Taxonomy | Accepted |
| [0012](0012-communication-channels.md) | Communication Channels: Dual-Channel Architecture | Accepted |

## Agent Interaction Model

ADRs 0010-0012 define Orthanc's agent architecture. This section
shows how they work together.

### Interaction Matrix (Role x Channel x Operation)

| Role | Text Channel | Git Channel |
|------|-------------|-------------|
| **Architect** (organizer) | Send orders to developers, peer messages to merge master, receive responses/escalations | Commit specs/designs to feature branches |
| **Merge Master** (organizer) | Send orders, peer messages to architect, request human approval | Merge feature branches, request protected merges |
| **Developer** (executor) | Receive orders, send responses/escalations | Commit code to feature branches |
| **Human** | Receive/approve merge requests | Approve protected branch merges |

### End-to-End Workflow: Feature Request

```
Step  Role           Tier       Channel   Action
----  ----           ----       -------   ------
 1    Human          --         text  →   Submit feature request to Architect
 2    Architect      organizer  text      Design approach, write spec
 3    Architect      organizer  git       Commit spec to feature branch
 4    Architect      organizer  text  →   Dispatch implementation tasks to Developer(s)
 5    Developer      executor   git       Implement on feature branch (commits)
 6    Developer      executor   text  →   Report completion with commit reference
 7    Architect      organizer  text  →   Request Merge Master review
 8    Merge Master   organizer  git       Review feature branch diff
 9    Merge Master   organizer  git       Merge to feature integration branch (autonomous)
10    Merge Master   organizer  text  →   Request human approval for main merge
11    Human          --         git       Approve merge to main
```

Every step maps to a specific role, capability grade, and channel
with no ambiguity. Correlation IDs link all text messages and git
operations for full traceability.

### Escalation Flow

```
Developer (executor) encounters decision beyond authority
  → sends escalation message (text channel) to Architect
  → Architect resolves (may split task, make decision, re-scope)
  → Developer receives updated instructions (text channel)
  → Developer resumes work (git channel)
```

### Gap Check

Every role has at least one channel for every operation it needs:
- Architect: orders (text), designs (git), peer coordination (text)
- Merge Master: merge (git), approval requests (text), peer (text)
- Developer: code (git), responses (text), escalation (text)
- No role is missing a channel for any required operation.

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
- **Principle IV** (Technology Agnosticism): ADR-0009 mandates adapter trait for AI providers; ADR-0010 defines capability grades without provider coupling
- **Principle V** (Distributed Resilience): ADR-0001/0006 select Pekko Cluster for resilience; ADR-0010/0012 address agent failure recovery
