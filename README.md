# Orthanc

**A distributed orchestrator for AI agents.**

![Status: Pre-Alpha / Design Phase](https://img.shields.io/badge/status-pre--alpha%20%2F%20design%20phase-orange)
![License: BSD-3-Clause](https://img.shields.io/badge/license-BSD--3--Clause-blue)

---

## What is Orthanc?

Orthanc enables users to assemble a **virtual company** -- a team of AI agents with distinct roles -- that collaborates on software projects. Each agent has a defined role (architect, developer, product owner, designer, security assessor) and capability tier, and may be backed by different AI providers (Anthropic Claude, Google Gemini, Mistral, Ollama, and others). Agents communicate through structured channels, decompose work into task trees, and produce artifacts (code, documents, analyses) with human oversight at critical decision points.

The system is designed as a distributed orchestrator: a central control plane coordinates work across a fleet of heterogeneous compute nodes, each running one or more agent processes. Nodes join and leave dynamically. Agents crash and recover transparently. The control plane persists all task state for crash recovery and tolerates node failures without data loss.

## Current Status

**Orthanc is in the design and specification phase.** There is no implementation code yet.

What exists today:

- **22 ratified Architecture Decision Records (ADRs)** covering the complete system design -- from hybrid architecture and language choices to agent models, task lifecycle, human interaction patterns, and formal verification strategy.
- **Protobuf contract definitions** for all cross-language boundaries (control plane to node agent communication).
- **Architecture documentation** synthesizing the ADRs into a coherent narrative.
- **Formal verification setup** with TLA+ tooling and sample specifications.
- **Feature specifications** for 12 completed design cycles following the speckit workflow.

Implementation will follow the existing design artifacts. The architecture is stable and ready for coding.

## Key Concepts

**Virtual Company.** A user-defined team of AI agents, each assigned a role. The virtual company collaborates on a project through structured workflows, with the user as the ultimate authority.

**Agent Roles.** Agents are not generic -- each has a specific role (Architect, Developer, Merge Master, Product Owner, Designer, Security Assessor) that determines its responsibilities, capabilities, and interaction patterns.

**Capability Tiers.** Agents operate at one of two tiers: *Executors* handle single tasks autonomously; *Organizers* can decompose work and delegate subtasks to other agents, forming task trees.

**Control Plane.** The central coordination layer (Scala 3.5+ / JVM 21) that manages user accounts, project definitions, task scheduling, node health, and the external REST API.

**Node Agents.** Lightweight worker processes (Rust) that run on compute nodes and execute tasks by communicating with AI providers. A node agent compiles to a single static binary with zero runtime dependencies.

**Passkey Authentication.** Users authenticate exclusively via WebAuthn/FIDO2 passkeys. No passwords are stored or accepted.

## Architecture

The architecture is documented in detail in three documents:

- **[System Architecture Overview](docs/architecture/00-overview.md)** -- hybrid architecture (Scala control plane + Rust node agents), communication layers, storage, and authentication.
- **[Agent Model and Collaboration](docs/architecture/01-agent-model.md)** -- role taxonomy, capability tiers, task lifecycle, human-workflow interaction, and git integration.
- **[Design Philosophy](docs/architecture/02-design-philosophy.md)** -- the six constitutional principles that govern every design decision.

For detailed rationale behind individual decisions, see the [Architecture Decision Records](docs/ADR/).

## Technology Decisions

| Domain | Decision | ADR |
|--------|----------|-----|
| Architecture | Hybrid: Scala control plane + Rust node agents | [ADR-0001](docs/ADR/0001-hybrid-architecture.md) |
| Languages | Scala 3.5+ / JVM 21 + Rust stable | [ADR-0002](docs/ADR/0002-primary-languages.md) |
| IDL / RPC | Protobuf / gRPC | [ADR-0003](docs/ADR/0003-cross-language-idl.md) |
| Web framework | Pekko HTTP + Tapir | [ADR-0004](docs/ADR/0004-control-plane-web-framework.md) |
| Storage | ScalikeJDBC + PostgreSQL + Flyway | [ADR-0005](docs/ADR/0005-persistent-storage.md) |
| Transport | Pekko gRPC + Pekko Cluster Remoting | [ADR-0006](docs/ADR/0006-inter-node-transport.md) |
| Authentication | Passkey / WebAuthn (Yubico) | [ADR-0007](docs/ADR/0007-authentication.md) |
| AI integration | Custom adapter trait (sttp / reqwest) | [ADR-0009](docs/ADR/0009-ai-provider-integration.md) |
| Agent tiers | Executor / Organizer capability grades | [ADR-0010](docs/ADR/0010-agent-tiers.md) |
| Agent roles | Architect, Developer, Merge Master, etc. | [ADR-0011](docs/ADR/0011-agent-roles.md) |
| Communication | Dual-channel: text + git | [ADR-0012](docs/ADR/0012-communication-channels.md) |
| Execution model | Tokio-based channel-driven actors (Uruk) | [ADR-0013](docs/ADR/0013-uruk-execution-model.md) |
| Task state | 8-state machine with step-based checkpointing | [ADR-0014](docs/ADR/0014-task-state-and-working-memory.md) |
| Capabilities | Pluggable trait system with ReAct loop | [ADR-0015](docs/ADR/0015-capability-model.md) |
| Task trees | Parent-child decomposition with quota enforcement | [ADR-0016](docs/ADR/0016-task-tree-and-quotas.md) |
| Node enrollment | Token-based enrollment with mTLS credentials | [ADR-0017](docs/ADR/0017-node-enrollment.md) |
| Node comms | Routing table + dispatch pipeline | [ADR-0018](docs/ADR/0018-node-comms.md) |
| AI interaction | Prompt assembly + ReAct conversation + summarization | [ADR-0019](docs/ADR/0019-uruk-ai-interaction.md) |
| Human workflow | Authorization, clarification, review, intervention | [ADR-0020](docs/ADR/0020-human-workflow-interaction.md) |
| Git interaction | Workspace provisioning + credential injection + merge coordination | [ADR-0021](docs/ADR/0021-agent-git-interaction.md) |
| Formal verification | TLA+ (model checking) + Dafny (algorithmic proofs) | [ADR-0022](docs/ADR/0022-formal-verification-tooling.md) |

## Repository Structure

```
orthanc/
├── docs/
│   ├── ADR/                    # 22 Architecture Decision Records
│   ├── architecture/           # High-level architecture documentation
│   │   ├── 00-overview.md      # System architecture overview
│   │   ├── 01-agent-model.md   # Agent model and collaboration
│   │   └── 02-design-philosophy.md  # Design principles
│   ├── RFC/                    # Request for Comments (proposals under review)
│   ├── meta-analyze/           # Cross-ADR consistency analysis
│   └── verification/           # TLA+ tooling and sample specifications
├── proto/
│   └── orthanc/                # Protobuf contract definitions
│       ├── enrollment/v1/      # Node enrollment protocol
│       ├── git/v1/             # Git operations protocol
│       ├── interaction/v1/     # Human interaction protocol
│       ├── node/v1/            # Node routing protocol
│       └── uruk/v1/            # Task execution and observability
├── specs/                      # Feature specifications (speckit workflow)
│   ├── 001-tech-stack-exploration/
│   ├── 002-agent-roles-communication/
│   ├── ...                     # 12 completed feature specs
│   └── 013-project-skeleton/   # This feature
├── CLAUDE.md                   # AI agent development guidelines
├── LICENSE                     # BSD 3-Clause
└── README.md                   # This file
```

## Contributing

Orthanc is in the design phase. Contributions are welcome in the form of:

- **Design feedback**: Review the [ADRs](docs/ADR/) and [architecture docs](docs/architecture/) and open issues for questions or concerns.
- **Specification review**: Browse the [feature specs](specs/) and provide feedback on scope, requirements, or edge cases.
- **RFC proposals**: Submit new RFCs for undecided areas (e.g., frontend framework -- see `docs/RFC/`).

Once implementation begins, a `CONTRIBUTING.md` with setup instructions, coding standards, and PR workflow will be added.

## License

Orthanc is licensed under the [BSD 3-Clause License](LICENSE).
