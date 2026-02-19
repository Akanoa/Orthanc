# System Architecture Overview

Orthanc is a distributed orchestrator for AI agents. It enables users to assemble a "virtual company" -- a team of AI agents with distinct roles such as architect, product manager, designer, security assessor, and developer -- that collaborate on software projects. Agents may be backed by different AI providers (Anthropic Claude, Google Gemini, Mistral, Ollama, and others) and run across heterogeneous infrastructure: developer laptops, CI machines, or cloud VMs.

This document describes the system architecture at a conceptual level. It synthesizes the rationale captured in the project's Architecture Decision Records (ADRs) into a single coherent narrative. For the detailed evaluation criteria and trade-off analysis behind each choice, refer to the individual ADRs linked throughout.

---

## High-Level System Context

The following diagram shows Orthanc's major boundaries and external interactions.

```mermaid
flowchart TB
    User["User (Browser / CLI)"]
    CP["Control Plane\n(Scala 3.5+ / JVM 21)"]
    NA1["Node Agent A\n(Rust)"]
    NA2["Node Agent B\n(Rust)"]
    NA3["Node Agent N\n(Rust)"]
    AI1["AI Provider\n(Anthropic)"]
    AI2["AI Provider\n(Google)"]
    AI3["AI Provider\n(Ollama / Local)"]
    DB[("PostgreSQL")]

    User -- "REST API\n(HTTPS)" --> CP
    CP -- "gRPC\n(Protobuf)" --> NA1
    CP -- "gRPC\n(Protobuf)" --> NA2
    CP -- "gRPC\n(Protobuf)" --> NA3
    NA1 -- "HTTP/SSE" --> AI1
    NA2 -- "HTTP/SSE" --> AI2
    NA3 -- "HTTP/SSE" --> AI3
    CP -- "JDBC" --> DB
```

Users interact with the control plane through a REST API. The control plane coordinates work by dispatching tasks to node agents over gRPC. Each node agent communicates directly with its assigned AI provider, keeping latency low and avoiding a control-plane bottleneck. Persistent state lives in PostgreSQL, accessed exclusively by the control plane.

---

## Hybrid Architecture

Orthanc follows a hybrid architecture, splitting responsibilities between two language runtimes chosen for their respective strengths ([ADR-0001: Hybrid Architecture](../ADR/0001-hybrid-architecture.md), [ADR-0002: Primary Languages](../ADR/0002-primary-languages.md)).

**Control plane -- Scala 3.5+ on JVM 21.** The control plane handles cluster management, node registration, heartbeat and failure detection, task sharding, event-sourced persistence, and the external API. These are deeply distributed-systems problems, and the JVM ecosystem -- specifically Apache Pekko Cluster -- provides battle-tested primitives that would take significant effort to replicate from scratch.

**Node agents -- Rust (stable).** Agents run on worker machines that may not have a JVM installed. A Rust agent compiles to a single static binary (~10 MB) with zero runtime dependencies, making deployment as simple as copying a file. Rust's async runtime (Tokio) and gRPC stack (tonic/prost) are production-grade and integrate cleanly with the Protobuf contracts shared with the control plane.

This split mirrors industry patterns such as Kubernetes (Go control plane, various kubelet runtimes) and Linkerd (Go control plane, Rust data-plane proxy). The key trade-off is maintaining two build chains (sbt and Cargo), offset by the clean contract boundary that Protobuf provides between the two sides.

---

## Container-Level Architecture

The diagram below shows the internal components of both the control plane and a representative node agent.

```mermaid
flowchart TB
    subgraph ControlPlane["Control Plane (Scala 3.5+ / JVM 21)"]
        direction TB
        API["REST API\n(Pekko HTTP + Tapir)"]
        Auth["Authentication\n(Yubico WebAuthn)"]
        Cluster["Cluster Coordination\n(Pekko Cluster)"]
        Sharding["Task Sharding\n(Pekko Cluster Sharding)"]
        Persist["Event Journal\n(Pekko Persistence)"]
        GRPC_S["gRPC Server\n(Pekko gRPC / ScalaPB)"]
        Storage["Data Access\n(ScalikeJDBC)"]
        Adapter_S["AI Adapter\n(sttp)"]

        API --> Auth
        API --> Cluster
        Cluster --> Sharding
        Cluster --> Persist
        Cluster --> GRPC_S
        Persist --> Storage
        Cluster --> Adapter_S
    end

    subgraph NodeAgent["Node Agent (Rust)"]
        direction TB
        GRPC_R["gRPC Client\n(tonic / prost)"]
        Runtime["Async Runtime\n(Tokio)"]
        Adapter_R["AI Adapter\n(reqwest)"]
        Exec["Task Executor"]

        GRPC_R --> Runtime
        Runtime --> Exec
        Exec --> Adapter_R
    end

    DB[("PostgreSQL\n+ Flyway Migrations")]
    AI["AI Providers"]

    API -- "HTTPS" --> User["User"]
    GRPC_S -- "gRPC (Protobuf)" --> GRPC_R
    Storage -- "JDBC" --> DB
    Adapter_S -- "HTTP/SSE" --> AI
    Adapter_R -- "HTTP/SSE" --> AI
```

---

## Control Plane Components

### Cluster Coordination (Pekko Cluster)

The control plane runs as a cluster of JVM nodes using Apache Pekko Cluster. Pekko provides automatic node membership, heartbeat-based failure detection, and shard rebalancing without custom implementation. Actors communicate within the cluster via Pekko Cluster Remoting with TLS encryption enabled by default ([ADR-0006: Inter-Node Transport](../ADR/0006-inter-node-transport.md)).

Task distribution uses Pekko Cluster Sharding, which partitions agent workloads across control-plane nodes and rebalances automatically when nodes join or leave. Event-sourced actors persist their state through Pekko Persistence, backed by a JDBC journal stored in PostgreSQL. This combination provides crash recovery: if a control-plane node fails, another node can replay the event journal and resume coordination.

### REST API (Pekko HTTP + Tapir)

The external-facing HTTP layer uses Pekko HTTP with Tapir for typed endpoint definitions ([ADR-0004: Control Plane Web Framework](../ADR/0004-control-plane-web-framework.md)). Tapir generates OpenAPI specifications automatically from endpoint definitions, ensuring documentation stays in sync with the implementation. The API also supports WebSocket and Server-Sent Events (SSE) connections for real-time agent status streaming.

Pekko HTTP was chosen over alternatives like http4s or ZIO HTTP because it shares the same actor system that powers the cluster. This eliminates the need to bridge between different concurrency paradigms (e.g., Pekko actors and cats-effect IO), keeping the runtime model uniform.

### Persistent Storage

The control plane stores user accounts, passkey credentials, project definitions, agent role assignments, and task state in PostgreSQL 16+ ([ADR-0005: Persistent Storage](../ADR/0005-persistent-storage.md)). The data access layer uses ScalikeJDBC, a SQL-first library whose use of Scala Futures integrates naturally with Pekko actors.

Schema migrations are managed by Flyway, providing repeatable, version-controlled database evolution. PostgreSQL also hosts the Pekko Persistence JDBC journal, consolidating all persistent state in a single database engine.

### Authentication

Orthanc uses passkey-only authentication -- no passwords are stored or accepted. The WebAuthn/FIDO2 protocol handles both registration (creating new passkeys) and authentication (verifying existing ones). The server-side implementation uses the Yubico java-webauthn-server library, accessed through Scala's native JVM interop with a thin idiomatic wrapper ([ADR-0007: Authentication](../ADR/0007-authentication.md)).

This approach eliminates an entire class of security concerns: password storage, hashing, rotation policies, and credential stuffing attacks. The trade-off is that all client devices must support WebAuthn, which is now available in all major browsers and operating systems.

---

## Node Agent Runtime

Each node agent is a Rust binary built on the Tokio async runtime. It connects to the control plane over gRPC using tonic (transport) and prost (Protobuf code generation), consuming the same `.proto` contracts that ScalaPB generates server stubs from on the control plane side ([ADR-0003: Cross-Language IDL](../ADR/0003-cross-language-idl.md)).

The agent's responsibilities are deliberately narrow: receive task assignments, execute them by calling an AI provider, and report results. Business logic -- scheduling, prioritization, conflict resolution -- stays in the control plane. This keeps node agents thin and reduces the surface area for cross-language logic duplication.

---

## Communication

Orthanc uses two distinct transport mechanisms, each optimized for its context ([ADR-0006: Inter-Node Transport](../ADR/0006-inter-node-transport.md)).

**Pekko Cluster Remoting (internal).** Communication between control-plane JVM nodes uses Pekko's built-in remoting protocol with TLS. This carries actor messages, shard coordination, heartbeats, and failure detection signals. It is invisible to node agents.

**gRPC over Protobuf (cross-language).** Communication between the control plane and Rust node agents uses gRPC, with `.proto` files in the `proto/` directory serving as the single source of truth ([ADR-0003: Cross-Language IDL](../ADR/0003-cross-language-idl.md)). ScalaPB generates Scala types; tonic/prost generates Rust types. The binary wire format is identical on both sides, eliminating interoperability risk.

This two-layer approach avoids forcing a single transport to serve both internal cluster coordination and cross-language RPC -- concerns with fundamentally different requirements.

---

## AI Provider Integration

Orthanc supports multiple AI providers (Anthropic, Google, Mistral, Ollama) through a custom adapter trait ([ADR-0009: AI Provider Integration](../ADR/0009-ai-provider-integration.md)). Each provider implements a common interface that exposes completion, streaming, and model enumeration operations. Provider-specific details -- API keys, model identifiers, response formats, rate limiting -- are fully encapsulated within each adapter implementation and do not leak into orchestration logic.

On the Scala side (control plane), adapters use sttp as the HTTP client, which supports backend-agnostic streaming for SSE responses. On the Rust side (node agents), adapters use reqwest. Node agents call AI providers directly rather than proxying through the control plane, minimizing latency for interactive agent sessions.

Adding support for a new AI provider requires implementing a single trait. No changes to orchestration logic, task scheduling, or transport layers are needed.

---

## Technology Summary

| Layer | Control Plane (Scala) | Node Agent (Rust) |
|---|---|---|
| Language | Scala 3.5+ / JVM 21 | Rust stable |
| Build | sbt 1.10+ | Cargo |
| Concurrency | Pekko Cluster (actors, sharding) | Tokio |
| HTTP (external) | Pekko HTTP + Tapir | -- |
| gRPC | Pekko gRPC / ScalaPB | tonic + prost |
| HTTP client | sttp | reqwest |
| Database | ScalikeJDBC + PostgreSQL + Flyway | -- |
| Authentication | Yubico java-webauthn-server | -- |
| Testing | ScalaTest + ScalaCheck + Pekko TestKit | cargo test |

---

## Related Documents

- [Agent Model](01-agent-model.md) -- describes the agent role taxonomy, lifecycle, and collaboration patterns within a virtual company.
- [Design Philosophy](02-design-philosophy.md) -- explains the constitutional principles and design constraints that guided the architecture decisions summarized here.
- [mTLS and Transport Security](03-mtls-and-transport-security.md) -- describes the mTLS architecture, certificate hierarchy, and dual-port deployment model.
- [Node Health](04-node-health.md) -- describes the heartbeat protocol, staleness detection sweep, and automatic recovery mechanism for node agents.
