# 0002: Primary Languages -- Scala 3.5+ and Rust

**Status**: Accepted
**Date**: 2026-02-09

## Context

The hybrid architecture (ADR-0001) requires selecting specific
language versions for each component. Both Rust and Scala were
evaluated across 7 criteria in 3 tiers:

| Criterion | Tier | Rust | Scala |
|-----------|------|------|-------|
| Distributed systems | Critical (x3) | 3 | 5 |
| Passkey/WebAuthn | Critical (x3) | 4 | 4 |
| Web framework | Important (x2) | 5 | 4 |
| AI/LLM integration | Important (x2) | 3 | 3 |
| Developer experience | Nice-to-have (x1) | 3 | 3 |
| Frontend story | Nice-to-have (x1) | 4 | 3 |
| Maintainability | Nice-to-have (x1) | 4 | 3 |

Weighted totals: **Rust 48, Scala 50**. The deciding factor is
Pekko Cluster (distributed systems 5/5 vs 3/5) -- directly relevant
to Orthanc's core purpose as a distributed orchestrator.

Detailed ecosystem reports: `research-rust.md`, `research-scala.md`.

## Decision

- **Control plane**: Scala 3.5+ on JVM 21 (LTS)
- **Node agents**: Rust stable (~1.85+)

### Control Plane Stack (Scala)

| Layer | Technology |
|-------|-----------|
| Runtime | JVM 21 (Eclipse Temurin) |
| Build | sbt 1.10+ |
| Concurrency | Pekko Cluster (actors, sharding, persistence) |
| HTTP | Pekko HTTP + Tapir |
| Database | ScalikeJDBC + PostgreSQL + Flyway |
| gRPC | ScalaPB |
| HTTP client | sttp |
| Auth | Yubico java-webauthn-server |
| Testing | ScalaTest + ScalaCheck + Pekko TestKit + TestContainers |

### Node Agent Stack (Rust)

| Layer | Technology |
|-------|-----------|
| Async runtime | Tokio |
| gRPC | tonic + prost |
| HTTP client | reqwest |
| Testing | cargo test (built-in) |

## Consequences

**What becomes easier:**
- Control plane benefits from JVM ecosystem maturity and Pekko
  Cluster's distributed primitives
- Node agents benefit from Rust's zero-dependency deployment and
  memory safety
- Both ecosystems have production-grade gRPC tooling

**What becomes harder:**
- Team must maintain proficiency in two languages
- Ecosystem fragmentation in Scala (Pekko vs Cats vs ZIO) requires
  disciplined library choices
- Rust's learning curve (borrow checker) may slow initial node agent
  development

**Constitution compliance:**
- Principle IV: Technology choices documented in this ADR as required
- Principle V: Pekko Cluster natively satisfies distributed resilience
