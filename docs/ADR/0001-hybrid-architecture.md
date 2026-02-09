# 0001: Hybrid Architecture -- Scala Control Plane + Rust Node Agents

**Status**: Accepted
**Date**: 2026-02-09

## Context

Orthanc is a distributed orchestrator for AI agents. Users build a
"virtual company" of agents (architect, product, designer, security
assessor, developer) that collaborate on projects. Nodes register to
instances and run zero-to-many agent instances (Claude Code, Gemini,
Mistral, Ollama, etc.).

This architecture must satisfy two competing demands:

1. **Control plane complexity**: The orchestrator needs cluster
   management, node registration, heartbeat/failure detection, task
   sharding, event-sourced persistence, and an API gateway. These
   are deeply distributed systems problems.

2. **Node agent simplicity**: Agents run on worker nodes that may be
   developer laptops, CI machines, or cloud VMs. Requiring a JVM
   install on every node is a significant deployment barrier.

A scored evaluation of Rust and Scala (see `research.md`) showed
remarkably close results (Rust 48 vs Scala 50 weighted). Each
language excels in a different domain:

- **Scala**: Pekko Cluster provides turnkey distributed orchestration
  (rated 5/5 vs Rust's 3/5 -- the single largest gap)
- **Rust**: Single static binary (~10 MB), no runtime dependency,
  excellent web/gRPC framework maturity (Axum + tonic rated 5/5)

This pattern has industry precedent: Kubernetes (Go control plane +
various kubelet runtimes), Linkerd (Go + Rust proxy), Envoy/Istio
(Go + C++).

## Decision

Adopt a **hybrid architecture**:

- **Control plane**: Scala 3.5+ on JVM 21, using Apache Pekko Cluster
  for distributed orchestration, cluster management, and persistence.
  Serves the external REST API, UI backend, and coordinates all agents.

- **Node agents**: Rust (stable), using Tokio + tonic for async
  runtime and gRPC communication. Deployed as a single static binary
  with zero runtime dependencies.

- **Communication**: Protobuf/gRPC as the cross-language contract
  format (see ADR-0003). `.proto` files are the single source of
  truth, consumed by ScalaPB (Scala) and tonic/prost (Rust).

## Consequences

**What becomes easier:**
- Node deployment is trivial: `scp` a single binary, no JVM install
- Control plane gets Pekko Cluster's battle-tested distributed
  primitives without building them from scratch
- The contract boundary (`.proto` files) enforces clean decoupling
  between control plane and agents (Constitution Principle IV)
- Each language is used where it excels

**What becomes harder:**
- Two build chains (sbt + Cargo) must be maintained in CI
- Schema changes require coordinated updates on both sides
  (mitigated by code generation from shared `.proto` files)
- Debugging cross-language interactions requires structured logging
  and distributed tracing (OpenTelemetry)
- Shared business logic cannot be reused across languages; node
  agents must remain thin executors with logic in the control plane

**Constitution compliance:**
- Principle IV (Technology Agnosticism): The contract boundary
  enforces tech agnosticism between control plane and node agents
- Principle V (Distributed Resilience): Pekko Cluster handles
  orchestrator resilience; lightweight Rust agents minimize node
  failure impact
