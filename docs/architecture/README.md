# Architecture Documentation

This directory contains the high-level architecture documentation for Orthanc, synthesized from the [Architecture Decision Records](../ADR/).

## Documents

| Document | Description |
|----------|-------------|
| [00-overview.md](00-overview.md) | System architecture overview -- hybrid architecture, communication layers, storage, authentication |
| [01-agent-model.md](01-agent-model.md) | Agent model and collaboration -- role taxonomy, capability tiers, task lifecycle, human-workflow interaction, git integration |
| [02-design-philosophy.md](02-design-philosophy.md) | Design philosophy -- the six constitutional principles that govern every design decision |
| [03-mtls-and-transport-security.md](03-mtls-and-transport-security.md) | mTLS and transport security -- dual-port architecture, certificate hierarchy, enrollment and heartbeat trust chains |
| [04-node-health.md](04-node-health.md) | Node health and staleness detection -- heartbeat protocol, periodic sweep, automatic recovery |
| [05-credential-hot-reload.md](05-credential-hot-reload.md) | Credential hot-reload -- live enrollment detection via SIGHUP + polling, credential rotation, reconciliation loop |
| [06-internet-search.md](06-internet-search.md) | Internet search capability -- pluggable provider trait, Brave/DuckDuckGo/SearXNG providers, auto-detection, Docker deployment |

## Technology Decisions

| Domain | Decision | ADR |
|--------|----------|-----|
| Architecture | Hybrid: Scala control plane + Rust node agents | [ADR-0001](../ADR/0001-hybrid-architecture.md) |
| Languages | Scala 3.5+ / JVM 21 + Rust stable | [ADR-0002](../ADR/0002-primary-languages.md) |
| IDL / RPC | Protobuf / gRPC | [ADR-0003](../ADR/0003-cross-language-idl.md) |
| Web framework | Pekko HTTP + Tapir | [ADR-0004](../ADR/0004-control-plane-web-framework.md) |
| Storage | ScalikeJDBC + PostgreSQL + Flyway | [ADR-0005](../ADR/0005-persistent-storage.md) |
| Transport | Pekko gRPC + Pekko Cluster Remoting | [ADR-0006](../ADR/0006-inter-node-transport.md) |
| Authentication | Passkey / WebAuthn (Yubico) | [ADR-0007](../ADR/0007-authentication.md) |
| AI integration | Custom adapter trait (sttp / reqwest) | [ADR-0009](../ADR/0009-ai-provider-integration.md) |
| Agent tiers | Executor / Organizer capability grades | [ADR-0010](../ADR/0010-agent-tiers.md) |
| Agent roles | Architect, Developer, Merge Master, etc. | [ADR-0011](../ADR/0011-agent-roles.md) |
| Communication | Dual-channel: text + git | [ADR-0012](../ADR/0012-communication-channels.md) |
| Execution model | Tokio-based channel-driven actors (Uruk) | [ADR-0013](../ADR/0013-uruk-execution-model.md) |
| Task state | 8-state machine with step-based checkpointing | [ADR-0014](../ADR/0014-task-state-and-working-memory.md) |
| Capabilities | Pluggable trait system with ReAct loop | [ADR-0015](../ADR/0015-capability-model.md) |
| Task trees | Parent-child decomposition with quota enforcement | [ADR-0016](../ADR/0016-task-tree-and-quotas.md) |
| Node enrollment | Token-based enrollment with mTLS credentials | [ADR-0017](../ADR/0017-node-enrollment.md) |
| Node comms | Routing table + dispatch pipeline | [ADR-0018](../ADR/0018-node-comms.md) |
| AI interaction | Prompt assembly + ReAct conversation + summarization | [ADR-0019](../ADR/0019-uruk-ai-interaction.md) |
| Human workflow | Authorization, clarification, review, intervention | [ADR-0020](../ADR/0020-human-workflow-interaction.md) |
| Git interaction | Workspace provisioning + credential injection + merge coordination | [ADR-0021](../ADR/0021-agent-git-interaction.md) |
| Formal verification | TLA+ (model checking) + Dafny (algorithmic proofs) | [ADR-0022](../ADR/0022-formal-verification-tooling.md) |
