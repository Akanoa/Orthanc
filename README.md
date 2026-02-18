# Orthanc

**A distributed orchestrator for AI agents.**

![Status: Pre-Alpha](https://img.shields.io/badge/status-pre--alpha-orange)
![License: BSD-3-Clause](https://img.shields.io/badge/license-BSD--3--Clause-blue)

---

## What is Orthanc?

Orthanc enables users to assemble a **virtual company** -- a team of AI agents with distinct roles -- that collaborates on software projects. Each agent has a defined role (architect, developer, product owner, designer, security assessor) and capability tier, and may be backed by different AI providers (Anthropic Claude, Google Gemini, Mistral, Ollama, and others). Agents communicate through structured channels, decompose work into task trees, and produce artifacts (code, documents, analyses) with human oversight at critical decision points.

The system is designed as a distributed orchestrator: a central control plane coordinates work across a fleet of heterogeneous compute nodes, each running one or more agent processes. Nodes join and leave dynamically. Agents crash and recover transparently. The control plane persists all task state for crash recovery and tolerates node failures without data loss.

## Current Status

Orthanc has moved from pure design into **active implementation**. The architecture is stable (22 ratified ADRs) and the first runnable component is live.

### What's running

- **Control Plane API** (`control-plane/`) -- a Scala 3 / Pekko HTTP + Tapir service exposing REST and gRPC endpoints on a single port. Includes health, version, OpenAPI documentation, and node enrollment/heartbeat gRPC services. See [Getting Started](#getting-started) below.

### What's designed

- **22 Architecture Decision Records** covering the complete system design -- from hybrid architecture and language choices to agent models, task lifecycle, human interaction patterns, and formal verification strategy. See [docs/ADR/](docs/ADR/).
- **Protobuf contract definitions** for all cross-language boundaries (control plane to node agent communication).
- **Architecture documentation** synthesizing the ADRs into a coherent narrative.
- **19 feature specifications** following the speckit workflow.

### What's verified

- **TLA+ model checking** -- safety and liveness properties for task lifecycle, checkpoint recovery, and human interaction protocols.
- **Dafny proofs** -- algorithmic correctness for fencing tokens, task lifecycle transitions, and checkpoint recovery.
- **CI pipeline** runs all TLA+ and Dafny verification as merge gates, plus sbt tests for the control plane.

## Getting Started

### Prerequisites

- JDK 21+ (e.g. [Eclipse Temurin](https://adoptium.net/))
- [sbt](https://www.scala-sbt.org/) 1.10+

### Run the control plane

```bash
cd control-plane
sbt run
```

The server starts on `http://localhost:8080` by default. Override with environment variables:

```bash
ORTHANC_HTTP_HOST=127.0.0.1 ORTHANC_HTTP_PORT=9090 sbt run
```

### Available endpoints

| Endpoint | Description |
|----------|-------------|
| `GET /health` | Service health check (status, service name, version) |
| `GET /version` | Build and version metadata (version, git commit hash, Scala/JVM versions) |
| `GET /docs` | Interactive Swagger UI with OpenAPI documentation |

### Build a distributable package

```bash
cd control-plane
sbt stage
```

This produces a self-contained distribution in `control-plane/target/universal/stage/` with launch scripts in `bin/`. You can then run the packaged binary directly:

```bash
./target/universal/stage/bin/orthanc-control-plane
```

### Run the tests

```bash
cd control-plane
sbt test
```

## Configuration

### Control Plane

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_HTTP_HOST` | HTTP server bind address (serves both REST and gRPC) | `0.0.0.0` |
| `ORTHANC_HTTP_PORT` | HTTP server port (serves both REST and gRPC) | `8080` |
| `ORTHANC_SHUTDOWN_TIMEOUT` | Graceful shutdown timeout (seconds) | `30` |
| `POSTGRESQL_ADDON_HOST` | PostgreSQL host | `localhost` |
| `POSTGRESQL_ADDON_PORT` | PostgreSQL port | `5432` |
| `POSTGRESQL_ADDON_DB` | PostgreSQL database name | `orthanc` |
| `POSTGRESQL_ADDON_USER` | PostgreSQL user | `orthanc` |
| `POSTGRESQL_ADDON_PASSWORD` | PostgreSQL password | `orthanc` |
| `ORTHANC_WEBAUTHN_RP_ID` | WebAuthn Relying Party ID | `localhost` |
| `ORTHANC_WEBAUTHN_RP_NAME` | WebAuthn Relying Party display name | `Orthanc` |
| `ORTHANC_CA_KEY_PATH` | Path to CA private key PEM file | `./ca-key.pem` |
| `ORTHANC_CA_CERT_PATH` | Path to CA certificate PEM file | `./ca-cert.pem` |
| `ORTHANC_CA_KEY` | Inline CA private key PEM content (takes precedence over file path) | — |
| `ORTHANC_CA_CERT` | Inline CA certificate PEM content (takes precedence over file path) | — |

### Node Agent

| Variable | Description | Default |
|----------|-------------|---------|
| `ORTHANC_CONTROL_PLANE_URL` | gRPC URL of the control plane | — |
| `ORTHANC_ENROLL_TOKEN` | Enrollment token for `enroll` command | — |
| `ORTHANC_CA_CERT` | Inline CA certificate PEM content (takes precedence over `--ca-cert` file path) | — |
| `ORTHANC_CREDENTIAL_DIR` | Directory for storing enrollment credentials | `~/.orthanc` |
| `ORTHANC_HEALTH_PORT` | HTTP liveness probe port (for hosting provider health checks) | `8080` |
| `ORTHANC_LOG_FORMAT` | Log output format (`text` or `json`) | `text` |
| `ORTHANC_AGENT_BIN` | Path to the `orthanc-agent` binary | `orthanc-agent` |

### Enrollment Entrypoint Script

The script `node-agent/scripts/enrollment.sh` conditionally enrolls the node agent using environment variables. It is intended to run before the daemon starts (e.g., in a container entrypoint or init script):

- If `ORTHANC_ENROLL_TOKEN` is set and non-empty, the script attempts enrollment via `orthanc-agent enroll`.
- If `ORTHANC_ENROLL_TOKEN` is unset or empty, the script does nothing.
- Enrollment failure is logged but does not cause a non-zero exit.

```bash
# Enroll the agent
ORTHANC_ENROLL_TOKEN="tok_..." ORTHANC_CONTROL_PLANE_URL="https://..." enrollment.sh
```

Use in a container entrypoint before starting the daemon:

```dockerfile
RUN enrollment.sh && exec orthanc-agent run
```

## Key Concepts

**Virtual Company.** A user-defined team of AI agents, each assigned a role. The virtual company collaborates on a project through structured workflows, with the user as the ultimate authority.

**Agent Roles.** Agents are not generic -- each has a specific role (Architect, Developer, Merge Master, Product Owner, Designer, Security Assessor) that determines its responsibilities, capabilities, and interaction patterns.

**Capability Tiers.** Agents operate at one of two tiers: *Executors* handle single tasks autonomously; *Organizers* can decompose work and delegate subtasks to other agents, forming task trees.

**Control Plane.** The central coordination layer (Scala 3 / JVM 21) that manages user accounts, project definitions, task scheduling, node health, and the external REST API.

**Node Agents.** Lightweight worker processes (Rust) that run on compute nodes and execute tasks by communicating with AI providers. A node agent compiles to a single static binary with zero runtime dependencies.

**Passkey Authentication.** Users authenticate exclusively via WebAuthn/FIDO2 passkeys. No passwords are stored or accepted.

## Architecture

The architecture is documented in detail in three documents:

- **[System Architecture Overview](docs/architecture/00-overview.md)** -- hybrid architecture (Scala control plane + Rust node agents), communication layers, storage, and authentication.
- **[Agent Model and Collaboration](docs/architecture/01-agent-model.md)** -- role taxonomy, capability tiers, task lifecycle, human-workflow interaction, and git integration.
- **[Design Philosophy](docs/architecture/02-design-philosophy.md)** -- the six constitutional principles that govern every design decision.

For the full technology decision table and detailed rationale behind individual decisions, see the [architecture documentation](docs/architecture/) and the [Architecture Decision Records](docs/ADR/).

## Technology Stack

| Component | Technology |
|-----------|-----------|
| Control plane | Scala 3.3 LTS / JVM 21, Pekko HTTP + Tapir, PostgreSQL |
| Node agents | Rust (stable), Tokio, tonic/prost (gRPC) |
| IDL / RPC | Protobuf / gRPC |
| Authentication | Passkey / WebAuthn (Yubico java-webauthn-server) |
| Formal verification | TLA+ (model checking), Dafny (algorithmic proofs) |
| CI | GitLab CI -- sbt tests, TLC model checking, Dafny verification |

## Repository Structure

```
orthanc/
├── control-plane/              # Scala control-plane service
│   ├── build.sbt               # sbt build definition
│   ├── project/                # sbt project config and plugins
│   └── src/
│       ├── main/
│       │   ├── resources/      # application.conf, logback.xml
│       │   └── scala/          # Application source code
│       │       └── com/orthanc/controlplane/
│       │           ├── Main.scala
│       │           ├── api/    # Tapir endpoint definitions and routing
│       │           ├── config/ # HOCON configuration loading
│       │           └── model/  # Domain models (health, build info, errors)
│       └── test/               # ScalaTest specs
├── docs/
│   ├── ADR/                    # 22 Architecture Decision Records
│   ├── architecture/           # High-level architecture documentation
│   ├── RFC/                    # Proposals under review
│   ├── meta-analyze/           # Cross-ADR consistency analysis
│   └── verification/           # TLA+ and Dafny specifications
│       ├── tlaplus/            # TLA+ specs and model configs
│       └── dafny/              # Dafny verified modules
├── node-agent/                 # Rust node agent
│   └── scripts/
│       └── enrollment.sh       # Container entrypoint with conditional enrollment
├── proto/orthanc/              # Protobuf contract definitions
├── specs/                      # 19 feature specifications (speckit workflow)
├── .gitlab-ci.yml              # CI pipeline (tests + verification)
├── CLAUDE.md                   # AI agent development guidelines
├── LICENSE                     # BSD 3-Clause
└── README.md
```

## Contributing

Contributions are welcome:

- **Design feedback**: Review the [ADRs](docs/ADR/) and [architecture docs](docs/architecture/) and open issues for questions or concerns.
- **Specification review**: Browse the [feature specs](specs/) and provide feedback on scope, requirements, or edge cases.
- **Code contributions**: The control plane is open for contributions. Run `sbt test` before submitting.
- **RFC proposals**: Submit new RFCs for undecided areas (e.g., frontend framework -- see `docs/RFC/`).

## License

Orthanc is licensed under the [BSD 3-Clause License](LICENSE).
