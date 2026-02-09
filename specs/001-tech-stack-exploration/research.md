# Research: Tech Stack Exploration

**Date**: 2026-02-09
**Feature**: 001-tech-stack-exploration
**Purpose**: Resolve all NEEDS CLARIFICATION from Technical Context;
evaluate Rust and Scala ecosystems; produce scored comparison matrix
and Technology Decision Records.

Detailed per-language reports:
- [research-scala.md](research-scala.md) -- full Scala ecosystem analysis
- [research-rust.md](research-rust.md) -- full Rust ecosystem analysis
- Sections 4-5 below cover hybrid architecture and Smithy vs Protobuf IDL analysis

---

## 1. Scored Comparison Matrix

### Weighting (per FR-002 clarification)

| Tier | Weight | Criteria |
|------|--------|----------|
| Critical | 3x | Distributed systems support, Passkey/WebAuthn + security |
| Important | 2x | Web framework maturity, AI/LLM integration ecosystem |
| Nice-to-have | 1x | Developer experience, Frontend story, Maintainability |

### Scoring Scale

- **5**: Excellent -- production-proven, batteries-included, minimal risk
- **4**: Good -- mature solutions exist, minor gaps manageable
- **3**: Adequate -- solutions exist but require notable custom work
- **2**: Weak -- significant gaps, high custom effort
- **1**: Poor -- no viable solution

### Comparison Matrix

| Criterion | Tier | Weight | Rust | Scala | Rust Rationale | Scala Rationale |
|-----------|------|--------|------|-------|----------------|-----------------|
| Distributed systems | Critical | 3 | 3 | 5 | No cluster framework; build from Tokio + tonic + NATS primitives | Pekko Cluster: turnkey node mgmt, sharding, persistence, heartbeat |
| Passkey/WebAuthn + Security | Critical | 3 | 4 | 4 | webauthn-rs (pre-1.0 but excellent); rustls for TLS | Yubico java-webauthn-server (production-grade); JVM TLS |
| Web framework maturity | Important | 2 | 5 | 4 | Axum is best-in-class, shares Tower with tonic | Pekko HTTP + Tapir is strong but less ergonomic |
| AI/LLM integration | Important | 2 | 3 | 3 | No official SDKs; reqwest + custom adapters | No official SDKs; sttp/langchain4j + custom adapters |
| Developer experience | Nice-to-have | 1 | 3 | 3 | Steep learning curve (borrow checker); excellent tooling | Steep learning curve (FP + actors); excellent IDE support |
| Frontend story | Nice-to-have | 1 | 4 | 3 | Decoupled TS/React is standard; Leptos/Dioxus emerging | Scala.js + Laminar viable but niche |
| Long-term maintainability | Nice-to-have | 1 | 4 | 3 | Memory safety; no GC pauses; growing ecosystem | JVM stability; Pekko fork governance risk (low) |

### Weighted Scores

| Candidate | Critical (x3) | Important (x2) | Nice-to-have (x1) | Total |
|-----------|---------------|-----------------|---------------------|-------|
| **Rust** | (3+4) x 3 = 21 | (5+3) x 2 = 16 | (3+4+4) x 1 = 11 | **48** |
| **Scala** | (5+4) x 3 = 27 | (4+3) x 2 = 14 | (3+3+3) x 1 = 9 | **50** |

### Analysis

The scores are remarkably close (**48 vs 50**). The key differentiator:

**Scala's advantage**: Pekko Cluster provides a batteries-included
distributed orchestration framework (5/5 vs Rust's 3/5). This is the
single largest gap. For Orthanc -- a distributed orchestrator by
definition -- this is the most directly relevant capability. Pekko
Cluster handles node registration, heartbeat, failure detection, task
sharding, and event-sourced state persistence out of the box. With
Rust, all of this must be built from scratch on top of Tokio + tonic +
NATS + PostgreSQL.

**Rust's advantage**: Axum's Tower middleware sharing with tonic (5/5
vs Scala's 4/5) provides a more elegant unified middleware story.
Rust's memory safety and performance characteristics offer stronger
long-term maintainability (4/5 vs 3/5). The frontend story benefits
from the universal acceptance of "Rust backend + TS/React frontend"
as a standard pattern.

**Tie areas**: Both ecosystems have identical gaps in AI/LLM
integration (no official SDKs from any provider; custom adapters
required). Both have steep learning curves. Both have adequate
WebAuthn support.

### Recommendation

**Scala is recommended** as the primary language for Orthanc, with
a narrow margin. The deciding factor is Principle V (Distributed
Resilience): Pekko Cluster dramatically reduces the effort and risk
of building Orthanc's core distributed orchestration layer.

However, this is a close call. If the team is already proficient in
Rust and would face a significant ramp-up cost for Scala, the
calculus shifts. The Rust ecosystem can achieve everything Orthanc
needs -- it just requires more custom infrastructure work upfront.

**Decision**: Present both stacks to the project lead with this
analysis. The recommendation is Scala, but the final choice should
factor in team expertise.

---

## 2. Technology Decision Records (TDR)

### TDR-001: Primary Language

| Field | Value |
|-------|-------|
| **Layer** | Primary programming language |
| **Chosen** | Scala 3.5+ on JVM 21 |
| **Alternative rejected** | Rust (stable ~1.85) |
| **Criteria** | Distributed systems (Critical), WebAuthn (Critical), Web framework (Important), AI/LLM (Important), DX (Nice-to-have) |
| **Rationale** | Pekko Cluster provides turnkey distributed orchestration; JVM ecosystem fills all library gaps; weighted score 50 vs 48 |
| **Risks** | Steeper learning curve for non-JVM teams; ecosystem fragmentation (Pekko vs Cats vs ZIO); smaller community than Java/TS |
| **Constitution compliance** | Principle IV: Tech decision documented in TDR. Principle V: Pekko Cluster natively satisfies distributed resilience. |

### TDR-002: Web Framework (Control Plane)

| Field | Value |
|-------|-------|
| **Layer** | Web framework (control plane HTTP API server) |
| **Chosen** | Pekko HTTP + Tapir |
| **Alternatives rejected** | http4s + smithy4s (viable but requires paradigm shift from Pekko to cats-effect; see Section 5 Smithy analysis), Play (overkill), ZIO HTTP (no cluster abstraction) |
| **Rationale** | Native integration with Pekko actor system; Tapir provides typed endpoints + OpenAPI generation; WebSocket + SSE support for agent streaming. In the hybrid architecture (TDR-008), this serves the control plane's external REST API for UI and clients. Inter-node transport uses gRPC (TDR-009), not Tapir. |
| **Risks** | Pekko HTTP is less ergonomic than Axum or http4s for simple REST; Tapir adds a layer of abstraction |
| **Constitution compliance** | Principle II: Tapir enables Contract-First Design via typed endpoints and auto-generated OpenAPI specs. |

### TDR-003: Persistent Storage

| Field | Value |
|-------|-------|
| **Layer** | Database access + migrations |
| **Chosen** | ScalikeJDBC + PostgreSQL + Flyway |
| **Alternatives rejected** | Slick (slower community), Doobie (Cats Effect mismatch with Pekko), Quill (ZIO-aligned) |
| **Rationale** | ScalikeJDBC uses Scala Futures, matching Pekko's concurrency model; pragmatic SQL-first approach; Flyway is the industry standard for migrations |
| **Risks** | Less type-safe than Slick or Quill; manual SQL may accumulate errors (mitigated by contract tests) |
| **Constitution compliance** | Principle V: PostgreSQL supports durable state persistence for agent task recovery. Pekko Persistence journals can also use JDBC. |

### TDR-004: Inter-Node Transport

| Field | Value |
|-------|-------|
| **Layer** | Inter-node messaging and RPC |
| **Chosen** | Pekko gRPC (ScalaPB) + Pekko Cluster Remoting |
| **Alternatives rejected** | NATS (no Scala-native client; unnecessary with Pekko Cluster), raw HTTP (loses contract-first benefits), Kafka (overkill for orchestration RPC) |
| **Rationale** | Pekko Cluster handles node-to-node communication natively with TLS; gRPC via ScalaPB provides typed contracts for external node registration; Protobuf schemas enforce contract versioning |
| **Risks** | Pekko Cluster networking has its own learning curve; debugging distributed actor messages requires Pekko tooling |
| **Constitution compliance** | Principle II: Protobuf schemas are versioned contracts. Principle III: TLS built into Pekko Remoting. Principle V: Pekko Cluster handles failure detection and recovery. |

### TDR-005: Authentication

| Field | Value |
|-------|-------|
| **Layer** | User authentication (passkey/WebAuthn) |
| **Chosen** | Yubico java-webauthn-server (via Scala wrapper) |
| **Alternatives rejected** | webauthn4j (lower-level, more manual), custom implementation (unjustified complexity) |
| **Rationale** | Production-grade, BSD-licensed, maintained by Yubico (FIDO Alliance member); handles full passkey lifecycle; zero-cost JVM interop |
| **Risks** | Java API requires thin Scala wrapper; library updates may change builder patterns |
| **Constitution compliance** | Principle III: Passkey-only authentication as mandated by constitution. No password-based auth. |

### TDR-006: Frontend / UI

| Field | Value |
|-------|-------|
| **Layer** | Frontend framework |
| **Chosen** | Scala.js + Laminar (MVP); migration path to TypeScript/React if needed |
| **Alternatives rejected** | TypeScript/React immediately (loses shared-code advantage for small team), Scala.js + ScalaJS-React (extra React abstraction layer) |
| **Rationale** | Shared domain models between backend and frontend; single-language development for MVP; Tapir/OpenAPI ensures migration to TS/React is non-destructive |
| **Risks** | Smaller component ecosystem than React; hiring difficulty for Scala.js; may need to migrate later |
| **Constitution compliance** | Principle IV: Frontend decoupled from backend via API contracts (Tapir/OpenAPI). Technology choice does not leak into backend logic. |

### TDR-007: AI Provider Integration

| Field | Value |
|-------|-------|
| **Layer** | AI/LLM provider adapters |
| **Chosen** | Custom adapter trait + sttp HTTP client per provider |
| **Alternatives rejected** | langchain4j (too opinionated, couples to its abstractions), direct reqwest/provider SDK (leaks provider types) |
| **Rationale** | Constitution Principle IV mandates provider-agnostic adapters; sttp is backend-agnostic with streaming support; custom trait ensures no provider types leak into orchestration logic |
| **Risks** | No official SDKs means maintaining custom HTTP adapters; SSE streaming parsing requires boilerplate |
| **Constitution compliance** | Principle IV: Provider-specific code isolated behind adapter trait. No Anthropic/OpenAI/etc. types in orchestration layer. |

---

## 3. Resolved NEEDS CLARIFICATION

| Original Unknown | Resolution | Source |
|------------------|-----------|--------|
| Language/Version | Scala 3.5+ on JVM 21 | Comparison matrix (this document) |
| Primary Dependencies | Pekko Cluster, Pekko HTTP, Tapir, ScalikeJDBC, ScalaPB, sttp | TDR-001 through TDR-007 |
| Storage | PostgreSQL via ScalikeJDBC + Flyway migrations | TDR-003 |
| Testing | ScalaTest + ScalaCheck + Pekko TestKit + TestContainers-Scala | Scala research report, Section F |
| Performance Goals | Deferred to first implementation feature (not applicable to research) | N/A |

All Technical Context unknowns are resolved.

---

## 4. Hybrid Architecture Analysis

### Proposal

Scala control plane (Pekko Cluster) + Rust node agents communicating
over a shared protocol. This exploits each language's strongest domain:

- **Scala**: Distributed orchestration, cluster management, persistence,
  API gateway, UI backend (Pekko Cluster rated 5/5)
- **Rust**: Lightweight node agent binary, zero JVM dependency on edge
  nodes, native performance for agent execution (Axum + tonic rated 5/5)

### What You Gain

| Benefit | Detail |
|---------|--------|
| Best-of-both ecosystems | Pekko Cluster for control plane, Tokio + tonic for node agents |
| Trivial node deployment | Single static Rust binary (~10 MB); no JVM install on worker nodes |
| Constitution alignment | Principle IV (Tech Agnosticism): contract-first boundary enforces decoupling. Principle V (Distributed Resilience): Pekko Cluster handles coordination |
| Proven pattern | Kubernetes (Go control plane + various kubelet runtimes), Linkerd (Go + Rust proxy), Envoy/Istio (Go + C++) |

### What You Risk

| Risk | Mitigation |
|------|------------|
| Two build chains (sbt + Cargo) | CI builds both; IDL generates all types from single source |
| Schema coordination | Single IDL source of truth, code-generated on both sides |
| Shared logic duplication | Keep business logic in control plane; node agents are thin executors |
| AI adapter placement | Nodes call LLMs directly (lower latency, no control plane bottleneck) |
| Debugging cross-language | Structured logging + distributed tracing (OpenTelemetry) |

### Verdict

All assumptions hold. The hybrid architecture is **recommended** as the
primary direction. The remaining question is the IDL choice for the
cross-language contract.

---

## 5. Smithy vs Protobuf as Cross-Language IDL

### Context

With the hybrid architecture confirmed (Scala control plane + Rust
node agents), a single Interface Definition Language (IDL) must define
the contract between them. Two candidates:

1. **Smithy** (https://smithy.io/) -- AWS's protocol-agnostic IDL
2. **Protobuf/gRPC** -- Google's binary serialization + RPC framework

### Smithy Overview

Smithy is an IDL developed by AWS over 10+ years internally before
being open-sourced as Smithy 2.0. Key differentiators:

- **Trait system**: First-class extensible annotations (`@required`,
  `@length`, `@range`, `@pattern`, custom traits)
- **Resource modeling**: First-class CRUD lifecycle (create, read,
  update, delete, list) organized around resource identifiers
- **Protocol agnostic**: One model targets REST/JSON, XML, gRPC, CBOR,
  MQTT -- not locked to any wire format
- **Mixins**: Copy members/traits across shapes for reuse
- **Validation built-in**: Constraint traits replace external plugins
  like `protoc-gen-validate`

### Ecosystem Assessment

#### Scala: smithy4s (Excellent)

| Aspect | Assessment |
|--------|-----------|
| **Repository** | [disneystreaming/smithy4s](https://github.com/disneystreaming/smithy4s) |
| **Version** | v0.18.47 (Feb 2025), active releases every 1-2 weeks |
| **Stars / Contributors** | ~394 / 55+ |
| **Backed by** | Disney Streaming (production use) |
| **Generates** | Case classes, service traits, HTTP routes, clients, JSON codecs, OpenAPI |
| **Framework** | http4s (first-party), ZIO HTTP (community) |
| **Scala 3** | Full support (also Scala.js, Scala Native) |
| **gRPC** | Generates `.proto` files from annotated shapes; runtime gRPC via ScalaPB |
| **Build tools** | sbt plugin, Mill plugin, CLI |
| **Maturity** | Production-quality for REST/JSON; gRPC is two-step |

smithy4s is the most mature non-AWS Smithy code generator. It aligns
well with a contract-first architecture and would replace Tapir as the
API layer.

**Trade-off vs Tapir**: smithy4s constrains HTTP flexibility in
exchange for protocol agnosticism and cross-language contracts. Tapir
offers broader backend support (Pekko HTTP, http4s, Netty, Play, etc.)
but is Scala-only. For Orthanc's hybrid architecture, smithy4s's
cross-language benefit is more valuable.

**Framework impact**: smithy4s integrates with **http4s**, not Pekko
HTTP. Adopting smithy4s would mean:
- Replacing TDR-002 (Pekko HTTP + Tapir) with http4s + smithy4s
- Pekko Cluster still handles distributed orchestration
- http4s handles HTTP serving (well-tested with cats-effect)
- This is a viable architecture but changes the web layer

#### Rust: smithy-rs (Problematic)

| Aspect | Assessment |
|--------|-----------|
| **Repository** | [smithy-lang/smithy-rs](https://github.com/smithy-lang/smithy-rs) |
| **Version** | Active monthly releases |
| **Stars** | ~627 |
| **Backed by** | AWS (powers entire AWS SDK for Rust) |
| **Generates** | Rust types, HTTP servers (Tower-based), HTTP clients |
| **Stability** | All APIs explicitly "unstable and subject to change" |
| **gRPC** | Not supported |
| **Build** | Requires **JDK 17 + Gradle** (Kotlin code generator) |
| **Non-AWS use** | Pokemon service demo proves it works; sparse docs |
| **Maturity** | Production for AWS SDK; rough for non-AWS |

**Critical blockers for Orthanc**:

1. **JVM dependency on Rust side**: smithy-rs code generation requires
   JDK 17 + Gradle. This undermines a key argument for the hybrid
   architecture (avoiding JVM on node agents). The generated Rust code
   runs without JVM, but the build pipeline needs it.
2. **No gRPC**: smithy-rs only supports AWS HTTP protocols
   (restJson1, restXml, awsJson). The Scala side (smithy4s) can
   generate gRPC via protobuf, but smithy-rs cannot consume it.
3. **Unstable APIs**: All interfaces subject to breaking changes.
4. **AWS-centric**: Documentation, examples, and community are
   overwhelmingly focused on the AWS SDK.

#### Protocol Alignment Problem

For the control plane (Scala) to talk to node agents (Rust), both
sides must agree on a wire protocol. With Smithy:

- smithy4s supports `alloy#simpleRestJson`
- smithy-rs supports `aws.protocols#restJson1`

These are **different protocols** with subtly different serialization
semantics. Getting them to interoperate requires careful testing and
is not guaranteed to work seamlessly.

### Comparison Matrix: Smithy vs Protobuf

| Dimension | Smithy | Protobuf/gRPC |
|-----------|--------|---------------|
| **Richness** | Superior (traits, resources, constraints, mixins) | Minimal (messages + services) |
| **Protocol flexibility** | Multi-protocol (REST, gRPC, CBOR, MQTT) | Primarily gRPC |
| **Validation** | Built-in (`@length`, `@range`, `@pattern`) | External (protoc-gen-validate) |
| **Scala tooling** | smithy4s: excellent (4/5) | ScalaPB: excellent (5/5) |
| **Rust tooling** | smithy-rs: problematic (2/5) | tonic + prost: excellent (5/5) |
| **Rust JVM-free?** | No (Kotlin codegen needs JDK) | Yes (tonic-build is pure Rust) |
| **gRPC interop** | Fragmented (different protocols per language) | Native, identical on both sides |
| **Ecosystem maturity** | Niche (AWS + Disney Streaming) | Massive (every language, every framework) |
| **Learning resources** | Limited | Abundant |
| **Schema evolution** | Member addition with `@default` | Field-number-based (battle-tested) |
| **OpenAPI generation** | Built-in | Separate tooling (grpc-gateway) |

### Three Options Evaluated

#### Option A: Protobuf/gRPC as Single IDL (Pragmatic)

```
.proto files ──┬── ScalaPB ──> Scala control plane (Pekko gRPC)
               └── tonic/prost ──> Rust node agent
```

- **Pros**: Both ecosystems production-grade (5/5); identical wire
  format; no JVM needed on Rust side; massive community
- **Cons**: No built-in validation; weaker REST modeling; less
  expressive than Smithy
- **Constitution**: Principle II (Contract-First): `.proto` files are
  versioned contracts. Satisfied.

#### Option B: Smithy → Proto Bridge (Best of Both)

```
.smithy files ──┬── smithy4s ──> Scala control plane (http4s)
                └── smithy-translate ──> .proto ──> tonic/prost ──> Rust agent
```

- **Pros**: Richer modeling in Smithy; Scala side gets smithy4s
  benefits; Rust side uses proven tonic/prost
- **Cons**: Two-step build for Rust; smithy-translate may not
  preserve all semantics; JVM needed in CI for smithy-translate
- **Risk**: Semantic mismatch between Smithy and Proto (the Smithy
  maintainer has explicitly noted diverging semantics)
- **Constitution**: Principle II: Smithy is the source of truth.
  Principle IV: Tech-agnostic, but adds build complexity.

#### Option C: Smithy for Both (Full Smithy)

```
.smithy files ──┬── smithy4s ──> Scala control plane
                └── smithy-rs ──> Rust node agent
```

- **Pros**: Single IDL everywhere; Smithy's rich modeling
- **Cons**: smithy-rs unstable APIs; JVM needed for Rust codegen;
  no gRPC on Rust side; protocol alignment uncertainty between
  `simpleRestJson` and `restJson1`
- **Risk**: High maintenance burden; unstable foundation for Rust
  side; protocol mismatch between language implementations
- **Constitution**: Principle V (Distributed Resilience): Unstable
  Rust codegen is a resilience risk.

### Recommendation

**Option A (Protobuf/gRPC)** is recommended for the MVP.

Rationale:
1. Both Scala (ScalaPB) and Rust (tonic + prost) have production-grade,
   stable gRPC tooling rated 5/5
2. Identical wire format on both sides -- zero interop risk
3. No JVM dependency in the Rust build chain
4. Aligns with Pekko gRPC (already in TDR-004)
5. `.proto` files serve as versioned contracts per Principle II
6. Massive community means abundant examples and support

The Protobuf IDL is less expressive than Smithy (no built-in
validation, no resource modeling), but these gaps are manageable:
- Validation: Use `protoc-gen-validate` or validate in application code
- REST APIs: The control plane's external REST API can use Tapir or
  smithy4s independently of the internal gRPC contracts
- Rich modeling: Domain logic lives in application code, not the IDL

**Option B** remains a viable future path if the team later wants
Smithy's richer modeling for the external API layer. The `.proto`
files can coexist with Smithy specs (smithy-translate bridges them).

**Option C is not recommended** due to smithy-rs instability and
protocol alignment risks.

### TDR-008: Hybrid Architecture

| Field | Value |
|-------|-------|
| **Layer** | System architecture |
| **Chosen** | Hybrid: Scala control plane + Rust node agents |
| **Alternative rejected** | Single-language (Scala only or Rust only) |
| **Rationale** | Maps each language to its strongest domain; trivial node deployment (single Rust binary); Pekko Cluster handles orchestration; proven industry pattern |
| **Risks** | Two build chains; schema coordination; debugging cross-language |
| **Mitigation** | Single IDL source of truth; OpenTelemetry tracing; CI builds both |
| **Constitution compliance** | Principle IV: Contract boundary enforces tech agnosticism. Principle V: Pekko Cluster for resilience + lightweight Rust agents for node reliability. |

### TDR-009: Cross-Language IDL

| Field | Value |
|-------|-------|
| **Layer** | Inter-service contract definition |
| **Chosen** | Protobuf/gRPC (`.proto` files) |
| **Alternatives rejected** | Smithy (Rust tooling immature), Smithy-to-Proto bridge (unnecessary complexity for MVP), Cap'n Proto (smaller ecosystem), Flatbuffers (less suited for RPC) |
| **Rationale** | Production-grade on both Scala (ScalaPB) and Rust (tonic + prost); identical binary format; no JVM in Rust build; aligns with Pekko gRPC |
| **Risks** | Less expressive than Smithy (no built-in constraints); REST modeling requires separate layer |
| **Mitigation** | External REST API uses Tapir/smithy4s independently; validation in application code; `protoc-gen-validate` if needed |
| **Future path** | Smithy can be adopted later for external API via Option B (smithy-translate bridge) |
| **Constitution compliance** | Principle II: `.proto` files are versioned, typed contracts. Principle III: gRPC supports mutual TLS natively. |
