# Scala Ecosystem Research Report for Orthanc

**Date**: 2026-02-09
**Purpose**: Evaluate Scala ecosystem suitability for the Orthanc distributed agent orchestrator
**Scope**: Libraries, frameworks, and tooling across all architectural layers
**Knowledge basis**: Ecosystem state as of early 2025; versions and statuses reflect the latest confirmed information

---

## Table of Contents

1. [A. Distributed Systems Support (Critical)](#a-distributed-systems-support-critical)
2. [B. Passkey/WebAuthn Support (Critical)](#b-passkeywebauthn-support-critical)
3. [C. Web Framework Maturity (Important)](#c-web-framework-maturity-important)
4. [D. AI/LLM Integration Ecosystem (Important)](#d-aillm-integration-ecosystem-important)
5. [E. Frontend Story (Nice-to-have)](#e-frontend-story-nice-to-have)
6. [F. Developer Experience (Nice-to-have)](#f-developer-experience-nice-to-have)
7. [G. Persistent Storage](#g-persistent-storage)
8. [H. Summary and Risk Assessment](#h-summary-and-risk-assessment)

---

## A. Distributed Systems Support (Critical)

This is the strongest area of the Scala ecosystem. The JVM has the most
mature distributed systems story of any runtime, and Scala sits at the
center of it.

### A.1 Apache Pekko (Akka successor)

| Attribute | Detail |
|-----------|--------|
| **Library** | Apache Pekko |
| **Latest version** | 1.1.x (stable), with 1.0.x LTS line |
| **License** | Apache 2.0 |
| **Status** | Active, under Apache Software Foundation governance |
| **Community** | Strong -- forked from Akka 2.6.x when Lightbend changed Akka to BSL in Sept 2022. Active contributor base, regular releases. |
| **Scala 3 support** | Yes (cross-published for Scala 2.13 and Scala 3) |

**Background**: In September 2022, Lightbend changed Akka's license
from Apache 2.0 to the Business Source License (BSL 1.1), making it
effectively commercial for production use in organizations with >$25M
revenue. The Apache Pekko project was created as a community fork of the
last Apache-licensed Akka (2.6.x) under the Apache Software Foundation.
Pekko is the clear successor for open-source Akka-based development.

**Modules relevant to Orthanc**:

- **Pekko Actor (Classic + Typed)**: The core actor model. Typed actors
  provide compile-time protocol safety. Directly maps to Orthanc's need
  for agent lifecycle management, node supervision, and task assignment.
- **Pekko Cluster**: Node discovery, membership, failure detection via
  heartbeats, cluster sharding, distributed data (CRDTs). This is
  essentially a turnkey solution for Orthanc's node registration and
  heartbeat requirements.
- **Pekko Cluster Sharding**: Distributes actors across the cluster with
  automatic rebalancing. Maps directly to distributing agent instances
  across nodes.
- **Pekko Cluster Singleton**: Ensures exactly one instance of a
  particular actor in the cluster -- useful for orchestrator coordinator
  roles.
- **Pekko Persistence**: Event-sourced actors with pluggable journal
  backends (PostgreSQL, Cassandra, JDBC). Critical for surviving node
  crashes without losing agent task state (Constitution Principle V).
- **Pekko Streams**: Reactive streams implementation for backpressured
  data processing. Useful for streaming LLM responses.
- **Pekko HTTP**: HTTP/1.1 and HTTP/2 server and client with WebSocket
  support.
- **Pekko gRPC**: gRPC server and client built on Pekko HTTP and Pekko
  Streams. Uses Protocol Buffers for contract-first design (aligns with
  Constitution Principle II).
- **Pekko Management**: Cluster bootstrap, health checks, Kubernetes
  discovery. Production-ready cluster management tooling.
- **Pekko Connectors (formerly Alpakka)**: Connectors for Kafka, AMQP
  (RabbitMQ), MQTT, AWS SQS/SNS, Google Pub/Sub, and dozens more.

**Production adoption evidence**: Akka (Pekko's predecessor) has been
used in production at PayPal, LinkedIn, Walmart, Verizon, Samsung,
Norwegian Tax Authority, UniCredit, and hundreds of other organizations.
The actor model + cluster pattern is among the most battle-tested
distributed systems approaches on the JVM.

**Migration from Akka to Pekko**: Nearly a drop-in replacement. Package
rename from `akka.*` to `org.apache.pekko.*`. The API surface is
intentionally kept compatible. All existing Akka knowledge, tutorials,
and patterns apply directly.

**Verdict**: EXCELLENT. Pekko Cluster alone covers 80%+ of Orthanc's
distributed orchestration needs (node registration, heartbeat, failure
detection, task distribution, state persistence). This is the single
strongest argument for choosing Scala.

### A.2 Akka (Commercial)

| Attribute | Detail |
|-----------|--------|
| **Library** | Akka |
| **Latest version** | 2.9.x / 24.x (Lightbend's current line) |
| **License** | BSL 1.1 (commercial for production use at scale) |
| **Status** | Actively developed by Lightbend |
| **Cost** | Free for companies with <$25M annual revenue; commercial license required above that |

**Assessment**: Akka remains technically excellent and ahead of Pekko in
features (Akka Projection, R2DBC journal, improved Cluster Sharding).
However, the BSL license is a risk for any open-source project or
company that may grow. For Orthanc, Apache Pekko is the recommended
choice to preserve licensing freedom.

**Verdict**: NOT RECOMMENDED for Orthanc due to licensing constraints.
Use Pekko instead.

### A.3 ZIO Ecosystem (Alternative)

| Attribute | Detail |
|-----------|--------|
| **Library** | ZIO 2 |
| **Latest version** | 2.1.x |
| **License** | Apache 2.0 |
| **Status** | Active, strong community |
| **Scala 3 support** | Yes |

ZIO is a pure functional effect system for Scala, offering an
alternative paradigm to the actor model.

**Relevant modules**:

- **ZIO Core**: Effect system with built-in concurrency (fibers),
  resource management, dependency injection (ZLayer).
- **ZIO HTTP**: HTTP server built on Netty. Supports REST and
  WebSockets. Less mature than Pekko HTTP or http4s but improving
  rapidly.
- **ZIO Streams**: Streaming library, alternative to Pekko Streams.
- **ZIO Kafka, ZIO AMQP**: Message broker clients.
- **ZIO gRPC (scalapb-zio-grpc)**: gRPC support through ScalaPB.

**Key difference from Pekko**: ZIO does NOT provide a distributed
cluster abstraction. There is no "ZIO Cluster" equivalent to Pekko
Cluster. With ZIO, you would need to build distributed orchestration
from lower-level primitives (gRPC + service discovery + custom
heartbeats + external coordination via ZooKeeper/etcd/Consul). This
is a significant gap for Orthanc's use case.

**Where ZIO shines**: Application-level concurrency, testability
(deterministic testing of effects), composition of complex business
logic, error handling. ZIO's `ZLayer` dependency injection is
excellent for structuring adapter patterns (relevant to Constitution
Principle IV).

**Hybrid approach**: It is possible to use Pekko Cluster for
distributed coordination while using ZIO for application logic
within each node. Libraries like `zio-actors` exist but are not
mature. The more pragmatic approach is to commit to one paradigm.

**Verdict**: GOOD for application logic, but INSUFFICIENT alone for
distributed orchestration. Pekko is the better fit for Orthanc's
core distributed requirements. ZIO could complement Pekko at the
application layer but adds complexity.

### A.4 gRPC Support

| Library | Description | Status |
|---------|-------------|--------|
| **Pekko gRPC** | gRPC on Pekko HTTP + Pekko Streams | Active, stable |
| **ScalaPB** | Protocol Buffer compiler for Scala | Active, mature, de facto standard |
| **scalapb-zio-grpc** | ZIO-based gRPC | Active |
| **fs2-grpc** | gRPC on fs2/Cats Effect | Active |

ScalaPB is the Scala Protocol Buffers ecosystem foundation. It
generates idiomatic Scala case classes from `.proto` files and
integrates with all major effect systems. gRPC support is
first-class in the Scala ecosystem.

**Verdict**: EXCELLENT. gRPC is well-supported regardless of which
framework stack is chosen.

### A.5 Message Broker Clients

| Broker | Library | Status |
|--------|---------|--------|
| **Kafka** | Pekko Connectors Kafka (formerly Alpakka Kafka) | Active, production-grade |
| **Kafka** | ZIO Kafka | Active |
| **Kafka** | fs2-kafka | Active |
| **RabbitMQ** | Pekko Connectors AMQP | Active |
| **RabbitMQ** | fs2-rabbit | Active |
| **NATS** | java-nats (Java client, usable from Scala) | Active, maintained by NATS team |
| **NATS** | nats4cats (Scala wrapper, Cats Effect) | Newer, less mature |

The Kafka story is particularly strong. For NATS, the Java client
is the primary option -- there is no mature Scala-native NATS
library, but the Java client works seamlessly from Scala.

**Verdict**: GOOD to EXCELLENT. Kafka and RabbitMQ have first-class
Scala support. NATS requires falling back to the Java client.

### A.6 Distributed Systems Summary

| Requirement | Solution | Quality |
|-------------|----------|---------|
| Node registration | Pekko Cluster membership | Excellent |
| Heartbeat / failure detection | Pekko Cluster (built-in Phi Accrual detector) | Excellent |
| Task assignment / distribution | Pekko Cluster Sharding | Excellent |
| State persistence across crashes | Pekko Persistence (event sourcing) | Excellent |
| gRPC inter-node communication | Pekko gRPC / ScalaPB | Excellent |
| Encrypted transport | JVM TLS (built-in), Pekko Remoting TLS | Excellent |
| Message broker integration | Pekko Connectors / ZIO Kafka | Good-Excellent |
| Cluster management / bootstrap | Pekko Management + Kubernetes discovery | Excellent |

---

## B. Passkey/WebAuthn Support (Critical)

### B.1 Yubico java-webauthn-server

| Attribute | Detail |
|-----------|--------|
| **Library** | com.yubico:java-webauthn-server |
| **Latest version** | 2.5.x |
| **License** | BSD 3-Clause |
| **Status** | Actively maintained by Yubico |
| **Language** | Java (fully usable from Scala) |
| **Maturity** | Production-grade; used by Yubico's own services and many enterprises |

This is the most mature WebAuthn/FIDO2 server library on the JVM.
It handles:
- Registration ceremony (creating credentials)
- Authentication ceremony (verifying assertions)
- Attestation validation
- Resident key / discoverable credential support (passkeys)

**Scala usage**: The library is pure Java with a clean builder-pattern
API. It integrates trivially into any Scala web framework. You would
create a thin Scala wrapper (50-100 lines) to provide idiomatic Scala
types (case classes, Options instead of Java Optionals).

**Storage**: Requires a `CredentialRepository` implementation (an
interface you implement against your database). Straightforward to
implement with any Scala database library.

### B.2 Scala-native WebAuthn Libraries

There are no mature Scala-native WebAuthn libraries. This is not a
gap because `java-webauthn-server` is excellent and using Java
libraries from Scala is seamless (no FFI, no marshalling, same
runtime).

### B.3 webauthn4j (Alternative Java Library)

| Attribute | Detail |
|-----------|--------|
| **Library** | com.webauthn4j:webauthn4j-core |
| **Latest version** | 0.25.x |
| **License** | Apache 2.0 |
| **Status** | Active |

Lower-level than Yubico's library. Gives more control but requires
more manual ceremony orchestration. Better suited if you need
fine-grained control over the WebAuthn flow.

### B.4 JVM TLS Support

| Component | Detail |
|-----------|--------|
| **JSSE (Java Secure Socket Extension)** | Built into the JVM. Supports TLS 1.2 and 1.3. |
| **Bouncy Castle** | Widely-used JVM cryptography provider for advanced needs |
| **Pekko Remoting TLS** | Built-in TLS configuration for Pekko cluster communication |

JVM TLS is mature, well-audited, and supports modern cipher suites.
Pekko's remoting layer supports TLS natively -- you configure it
via `application.conf` and all inter-node communication is encrypted.
This directly satisfies Constitution Principle III (Security by
Default) and Principle V (encrypted inter-node transport).

### B.5 WebAuthn/Passkey Summary

| Requirement | Solution | Quality |
|-------------|----------|---------|
| Passkey registration | java-webauthn-server (Yubico) | Excellent |
| Passkey authentication | java-webauthn-server (Yubico) | Excellent |
| Discoverable credentials | java-webauthn-server 2.x | Excellent |
| TLS for inter-node | JVM JSSE + Pekko Remoting TLS | Excellent |
| TLS for client-facing | JVM JSSE + any Scala HTTP server | Excellent |

**Gap**: No Scala-native library, but the Java library is
production-grade and zero-friction to use from Scala.

**Risk**: LOW. This is a solved problem on the JVM.

---

## C. Web Framework Maturity (Important)

### C.1 Framework Comparison

#### Play Framework

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 3.0.x |
| **License** | Apache 2.0 |
| **Status** | Maintained; transferred from Lightbend to community stewardship |
| **Scala 3 support** | Yes (Play 3.0) |
| **Paradigm** | Full MVC framework (opinionated) |

- Built on Pekko HTTP (since Play 3.0, migrated from Akka HTTP).
- Includes routing DSL, form handling, JSON support, WebSocket
  support, i18n, template engine (Twirl).
- Strong REST support; WebSocket support is first-class via Pekko
  Streams.
- Has its own DI system (Guice-based) and build tool integration
  (sbt plugin).
- Historically the most popular Scala web framework.
- **Concern**: Play is opinionated and heavyweight. For a system like
  Orthanc where the web layer is one part of a larger distributed
  system, Play's opinions may conflict with Pekko Cluster patterns.
  Play also has a slower release cadence post-Lightbend.

#### http4s

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 0.23.x (Cats Effect 3), 1.0 milestones ongoing |
| **License** | Apache 2.0 |
| **Status** | Active, strong community |
| **Scala 3 support** | Yes |
| **Paradigm** | Functional, typesafe, composable (Cats Effect ecosystem) |

- Pure functional HTTP built on Cats Effect and fs2.
- Excellent REST support via typed routes.
- WebSocket support via fs2 streams.
- Multiple backends: Ember (pure Scala), Blaze, Netty, Jetty.
- Very composable -- middleware as function composition.
- Pairs well with Tapir for OpenAPI generation.
- **Consideration**: Uses Cats Effect, not Pekko. If the distributed
  layer uses Pekko Cluster, there is a paradigm mismatch (actor
  system vs effect system) that must be bridged.

#### ZIO HTTP

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 3.0.x |
| **License** | Apache 2.0 |
| **Status** | Active |
| **Scala 3 support** | Yes |
| **Paradigm** | ZIO-native HTTP |

- Built on Netty.
- REST and WebSocket support.
- Integrates naturally with ZIO ecosystem.
- Less mature than http4s or Pekko HTTP; API has undergone
  significant changes between major versions.
- **Consideration**: Same paradigm mismatch issue with Pekko Cluster
  as http4s. If choosing ZIO HTTP, distributed orchestration would
  need to be built from scratch.

#### Pekko HTTP

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 1.1.x (aligned with Pekko core) |
| **License** | Apache 2.0 |
| **Status** | Active |
| **Scala 3 support** | Yes |
| **Paradigm** | Streaming-first HTTP, integrates with Pekko actor system |

- Direct integration with Pekko actor system and Pekko Streams.
- REST support via routing DSL.
- WebSocket support via Pekko Streams (Flow-based).
- HTTP/2 support.
- JSON support via spray-json or Jackson integration.
- **Strongest advantage for Orthanc**: Zero impedance mismatch with
  Pekko Cluster. The HTTP layer and the distributed cluster share
  the same actor system, the same streams, and the same lifecycle.
  This is the most natural choice if Pekko Cluster is used for
  orchestration.

### C.2 OpenAPI Generation

| Library | Description | Status |
|---------|-------------|--------|
| **Tapir (sttp tapir)** | Describe endpoints as values, generate OpenAPI docs + server/client code | Active, mature, excellent |
| **endpoints4s** | Similar concept, generate clients/servers/docs from endpoint descriptions | Active, less popular than Tapir |
| **Guardrail** | Generate Scala server/client from OpenAPI spec (code-gen approach) | Active |

**Tapir** is the standout choice. It supports multiple backends:
Pekko HTTP, http4s, ZIO HTTP, Play, Netty, Vert.x. This means you
can define your API with Tapir and swap the underlying server
implementation. Tapir generates OpenAPI 3.0/3.1 YAML/JSON
documentation automatically and provides Swagger UI integration.

**Verdict for Orthanc**: Tapir + Pekko HTTP is a strong combination.
Define APIs as Tapir endpoint descriptions (satisfying Contract-First
Design, Principle II), generate OpenAPI docs, and serve via Pekko HTTP.

### C.3 Web Framework Summary

| Framework | REST | WebSocket | OpenAPI | Pekko Integration | Maturity | Recommendation |
|-----------|------|-----------|---------|-------------------|----------|----------------|
| Pekko HTTP | Yes | Yes (Streams) | Via Tapir | Native | High | **RECOMMENDED** for Orthanc |
| http4s | Yes | Yes (fs2) | Via Tapir | Bridge needed | High | Good alternative if avoiding Pekko |
| Play 3.0 | Yes | Yes | Via Tapir | Built on Pekko | High | Overkill for this use case |
| ZIO HTTP | Yes | Yes | Via Tapir | Bridge needed | Medium | Good if all-in on ZIO |

---

## D. AI/LLM Integration Ecosystem (Important)

### D.1 Existing SDKs

#### Official/Maintained SDKs

| Provider | Scala SDK | Java SDK | Status |
|----------|-----------|----------|--------|
| **Anthropic (Claude)** | None | None (official Python/TypeScript only) | Gap -- requires custom HTTP client |
| **OpenAI** | None official | `openai-java` (community, active) | Usable from Scala via Java SDK |
| **Google AI (Gemini)** | None | `google-cloud-aiplatform` (official Java, for Vertex AI) | Usable from Scala |
| **Mistral** | None | `mistral-java-client` (community) | Less mature |
| **Ollama** | None | None needed (simple HTTP REST API) | Easy to wrap |

#### Community Scala Libraries

| Library | Description | Status |
|---------|-------------|--------|
| **langchain4j** | Java LangChain port; supports OpenAI, Anthropic, Ollama, many more | Active, growing fast, usable from Scala |
| **beagle** | Experimental Scala LLM library | Early stage, not production ready |

**langchain4j** deserves special attention. It is a Java library
(Apache 2.0 license) providing a unified interface to many LLM
providers including Anthropic Claude, OpenAI, Google Vertex AI,
Mistral, Ollama, and more. It handles:
- Chat completions with streaming
- Function/tool calling
- RAG (retrieval-augmented generation)
- Embeddings
- Token counting

Since it is Java, it is directly usable from Scala with zero
overhead. This could serve as the adapter layer behind Orthanc's
provider-agnostic interface (Constitution Principle IV).

### D.2 HTTP Client Ecosystem for Custom Adapters

If building custom adapters (recommended for full control), Scala
has excellent HTTP clients:

| Library | Description | Status |
|---------|-------------|--------|
| **sttp** | Scala HTTP client with multiple backends (Pekko, http4s, ZIO, async-http-client) | Active, mature, excellent |
| **http4s-client** | Functional HTTP client (Cats Effect) | Active, mature |
| **Pekko HTTP client** | Built into Pekko HTTP | Active, mature |
| **Requests-Scala** | Simple HTTP client (Li Haoyi) | Active, simple |

**sttp** is particularly noteworthy: it provides a backend-agnostic
HTTP client DSL. You write the request once, and it can execute on
Pekko, http4s, ZIO, or Java's HttpClient. It has excellent support
for:
- Streaming responses (critical for LLM token streaming)
- WebSocket clients
- JSON serialization (circe, play-json, zio-json)
- Retry, timeout, and logging middleware

### D.3 Streaming Response Support

LLM APIs return tokens as Server-Sent Events (SSE). Scala's
streaming story is strong:

- **Pekko Streams**: Source/Flow/Sink model, backpressured,
  composable. Parsing SSE streams is straightforward.
- **fs2**: Functional streaming, equally capable.
- **ZIO Streams**: ZIO-native alternative.
- **sttp streaming**: Wraps any of the above for client-side streaming.

All major approaches support chunked transfer encoding and SSE
parsing. No gaps here.

### D.4 AI/LLM Summary

| Requirement | Solution | Quality |
|-------------|----------|---------|
| Claude API | Custom adapter via sttp or langchain4j | Good (no native SDK, but HTTP API is simple) |
| OpenAI/GPT | openai-java or langchain4j or custom sttp | Good |
| Google Gemini | google-cloud-aiplatform (Java) or custom | Good |
| Mistral | langchain4j or custom sttp | Good |
| Ollama | Custom sttp (trivial REST API) | Excellent |
| Streaming responses | Pekko Streams / sttp streaming | Excellent |
| Provider-agnostic adapter | Scala trait + implementations | Excellent (language-level support) |

**Gap**: No first-party Scala or Java SDKs from Anthropic or
Mistral. This means building custom HTTP adapters or using
langchain4j. Given that the APIs are well-documented REST+SSE
endpoints, this is a manageable gap.

**Risk**: MEDIUM-LOW. The adapter pattern required by the
constitution is actually easier to implement in Scala than in
languages with official SDKs, because you are forced to define
a clean interface upfront rather than leaking provider-specific
types.

---

## E. Frontend Story (Nice-to-have)

### E.1 Scala.js

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 1.17.x |
| **License** | Apache 2.0 |
| **Status** | Active, mature |
| **Scala 3 support** | Yes |

Scala.js compiles Scala to JavaScript with excellent output size
(tree-shaking, dead code elimination). It enables full-stack Scala
development with shared code between backend and frontend (domain
models, validation logic, API contracts).

### E.2 Scala.js UI Frameworks

| Library | Description | Status | Paradigm |
|---------|-------------|--------|----------|
| **Laminar** | Reactive UI library for Scala.js | Active, growing | Functional reactive (Airstream) |
| **ScalaJS-React** | React wrapper for Scala.js | Active, mature | React component model |
| **Tyrian** | Elm-like architecture for Scala.js | Active | TEA (The Elm Architecture) |
| **Calico** | Cats Effect + fs2 based UI | Newer | Functional streams |

**Laminar** is the most recommended for new projects. It provides a
clean, Scala-idiomatic reactive UI model without wrapping a
JavaScript framework.

**ScalaJS-React** is the most mature option and provides full React
interop, meaning you can use React libraries from the JavaScript
ecosystem.

### E.3 Shared Code Advantage

The unique Scala.js advantage for Orthanc is sharing code between
backend and frontend:
- Domain models (Agent, Node, Task, Project types)
- API contract types (if using Tapir, endpoint definitions are
  shareable)
- Validation logic
- WebSocket message types

This aligns well with Constitution Principle II (Contract-First
Design) -- the same types that define the contract on the server
are used on the client.

### E.4 Separate TypeScript/React Frontend

This is the more common industry pattern and remains fully viable:

| Aspect | Assessment |
|--------|------------|
| API integration | Tapir can generate OpenAPI spec; use openapi-generator for TypeScript client |
| React ecosystem | Vastly larger component ecosystem than Scala.js alternatives |
| Developer hiring | Far easier to find TypeScript/React developers |
| Tooling | Vite, Next.js, mature ecosystem |
| Trade-off | Lose shared code; gain ecosystem breadth and hiring pool |

### E.5 Frontend Summary

| Option | Shared Code | Ecosystem Size | Hiring | Recommendation |
|--------|-------------|----------------|--------|----------------|
| Scala.js + Laminar | Excellent | Small | Hard | Best for small team / solo dev |
| Scala.js + ScalaJS-React | Good | Medium (React interop) | Hard | Good compromise |
| TypeScript + React | None (OpenAPI bridge) | Massive | Easy | Best for team scale |

**Recommendation for Orthanc**: Start with Scala.js + Laminar for
the prototype phase (shared types, single language, smaller surface
area). If the team grows or UI complexity demands it, migrating to
TypeScript/React is viable since the backend API is defined via
Tapir/OpenAPI regardless.

---

## F. Developer Experience (Nice-to-have)

### F.1 Scala 3 vs Scala 2

| Aspect | Scala 2.13 | Scala 3.x (3.5+) |
|--------|------------|-------------------|
| **Syntax** | Established | Significant indentation, optional braces, enums, export, union types, given/using |
| **Compile times** | Slow (notorious) | Improved by 10-30% (varies by project); incremental compilation improved |
| **Ecosystem** | Full support from all libraries | Most major libraries now cross-publish for Scala 3 |
| **Metaprogramming** | Scala 2 macros (blackbox/whitebox) | Inline, macros 3, quotes/splices (different API) |
| **Type system** | Mature | More expressive (match types, opaque types, type lambdas) |

**Scala 3 ecosystem readiness (as of early 2025)**:

| Library | Scala 3 Support |
|---------|----------------|
| Pekko (all modules) | Yes |
| http4s | Yes |
| ZIO 2 | Yes |
| Tapir | Yes |
| Circe (JSON) | Yes |
| Doobie | Yes |
| ScalaTest | Yes |
| MUnit | Yes |
| Cats / Cats Effect | Yes |
| Slick | Yes (Slick 3.5+) |
| Play Framework | Yes (Play 3.0) |
| Scala.js | Yes |

The Scala 3 ecosystem is now mature enough for production use.
The main risk area is macro-heavy libraries that required
rewriting for Scala 3, but all major libraries have completed
this migration.

**Recommendation**: Use Scala 3 for Orthanc. The improved syntax,
better error messages, faster compilation, and enum support are
substantial quality-of-life improvements.

### F.2 IDE Support

| IDE | Quality | Notes |
|-----|---------|-------|
| **IntelliJ IDEA + Scala plugin** | Excellent | Best-in-class Scala IDE. Full Scala 3 support. Navigation, refactoring, debugging all work well. |
| **Metals (VS Code, Neovim, Emacs)** | Very Good | LSP-based. Excellent for Scala 3. Code navigation, completions, inline errors. Improving rapidly. |
| **IntelliJ Community Edition** | Good | Scala plugin is free. Some advanced features require Ultimate. |

**Verdict**: IDE support is strong. IntelliJ is the gold standard;
Metals is an excellent free alternative.

### F.3 Build Tools

| Tool | Status | Notes |
|------|--------|-------|
| **sbt** | Active, mature | De facto standard. Scala 3 support. Incremental compilation. Plugin ecosystem. Can be slow for cold builds. |
| **Mill** | Active, growing | Faster than sbt, simpler configuration (plain Scala). Growing adoption. Supports Scala 3. |
| **Gradle (Scala plugin)** | Active | Less common in Scala, but viable for JVM-polyglot projects. |
| **Maven (scala-maven-plugin)** | Maintained | Enterprise environments. Not recommended for new Scala projects. |

**Recommendation**: sbt is the safe default. Mill is worth
evaluating for faster builds and simpler configuration.

### F.4 Testing Ecosystem

| Library | Description | Status |
|---------|-------------|--------|
| **ScalaTest** | Feature-rich testing framework (multiple styles: FunSpec, WordSpec, FlatSpec) | Active, mature, de facto standard |
| **MUnit** | Lightweight testing framework by Scalameta | Active, growing popularity |
| **ScalaCheck** | Property-based testing | Active, mature |
| **Specs2** | BDD-style testing | Maintained (less popular now) |
| **WeaverTest** | Cats Effect-native testing | Active |
| **ZIO Test** | ZIO-native testing with deterministic execution | Active |
| **TestContainers-Scala** | Docker containers for integration tests | Active |
| **Pekko TestKit** | Testing toolkit for Pekko actors | Active, essential |

The testing story is excellent. ScalaTest + ScalaCheck +
TestContainers + Pekko TestKit covers unit, property, and
integration testing comprehensively.

### F.5 Developer Experience Summary

| Aspect | Rating | Notes |
|--------|--------|-------|
| Compile times | Acceptable | Improved in Scala 3; incremental compilation helps. Not as fast as Go/Rust-incremental. |
| IDE support | Excellent | IntelliJ and Metals are both strong |
| Testing | Excellent | Rich ecosystem covering all testing styles |
| Documentation | Good | Pekko docs are extensive; Scala 3 docs are improving |
| Learning curve | Steep | Scala is a complex language; FP concepts add challenge |
| Hiring | Moderate difficulty | Smaller pool than Java/Python/TypeScript; JVM devs can ramp up |

---

## G. Persistent Storage

### G.1 Database Libraries

#### Slick

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 3.5.x |
| **License** | BSD 2-Clause |
| **Status** | Maintained (transferred to community from Lightbend) |
| **Scala 3 support** | Yes (3.5.0+) |
| **Paradigm** | Functional-relational mapping (lifted embedding) |

- Compiles Scala expressions to SQL at compile time.
- Type-safe queries.
- Supports PostgreSQL, MySQL, H2, SQLite, Oracle, DB2.
- Historically the most popular Scala database library.
- **Concern**: Development pace has slowed since Lightbend
  de-prioritized it. Community maintenance is ongoing but less
  active than it once was.

#### Doobie

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 1.0.0-RC6 (approaching 1.0 stable) |
| **License** | MIT |
| **Status** | Active |
| **Scala 3 support** | Yes |
| **Paradigm** | Functional JDBC layer (Cats Effect) |

- Write SQL directly; Doobie handles connection management,
  transaction boundaries, and result mapping.
- Type-checked SQL queries (optional, via a compile-time checker).
- Very composable -- transactions compose as monadic values.
- Built on Cats Effect.
- **Consideration**: If using Pekko, there is a paradigm mismatch
  (Cats Effect vs Pekko Futures). Bridging is possible but adds
  complexity.

#### Quill

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 4.8.x |
| **License** | Apache 2.0 |
| **Status** | Active (maintained by ZIO community) |
| **Scala 3 support** | Yes |
| **Paradigm** | Compile-time query generation from Scala code |

- Translates Scala expressions to SQL at compile time (similar to
  LINQ).
- Supports PostgreSQL, MySQL, SQLite, Cassandra, and more.
- Impressive type safety -- catches SQL errors at compile time.
- Integrated with ZIO (zio-quill).
- **Consideration**: Best paired with ZIO; usable standalone.

#### Skunk

| Attribute | Detail |
|-----------|--------|
| **Latest version** | 1.0.0-M7 (pre-release) |
| **License** | MIT |
| **Status** | Active |
| **Scala 3 support** | Yes |
| **Paradigm** | Non-blocking PostgreSQL-specific (Cats Effect + fs2) |

- Native PostgreSQL protocol (no JDBC dependency).
- Excellent streaming support for large result sets.
- PostgreSQL-specific features: LISTEN/NOTIFY, COPY, etc.
- **Concern**: Still in milestone releases (not 1.0 stable).
  PostgreSQL-only (by design).

#### Direct JDBC / ScalikeJDBC

| Library | Status | Notes |
|---------|--------|-------|
| **ScalikeJDBC** | Maintained | Thin Scala wrapper over JDBC. Simple, pragmatic. |
| **JDBC directly** | N/A | Always available as fallback. PostgreSQL JDBC driver is excellent. |

### G.2 Migration Tooling

| Tool | Description | Status |
|------|-------------|--------|
| **Flyway** | SQL-based database migrations | Active, mature, industry standard |
| **Liquibase** | XML/YAML/SQL database migrations | Active, mature |

Both are Java tools, usable from Scala with zero friction. Flyway
is the more popular choice in the Scala ecosystem. Both integrate
with sbt via plugins (`sbt-flyway`).

### G.3 PostgreSQL Driver Support

| Driver | Type | Status |
|--------|------|--------|
| **postgresql JDBC** (org.postgresql:postgresql) | Blocking JDBC | Active, mature, production-grade |
| **r2dbc-postgresql** | Reactive (non-blocking) | Active |
| **Skunk** (native protocol) | Non-blocking, PostgreSQL native | Active (pre-release) |

### G.4 Storage Summary

| Approach | Best Paired With | Maturity | Recommendation |
|----------|-----------------|----------|----------------|
| Slick | Any (standalone) | High | Safe choice, but watch community health |
| Doobie | Cats Effect / http4s | High | Best for FP-heavy stacks |
| Quill | ZIO | High | Best for ZIO stacks |
| ScalikeJDBC | Pekko (Future-based) | High | **Best fit for Pekko stack** (no paradigm mismatch) |
| Skunk | Cats Effect / http4s | Medium | Best PostgreSQL-specific features |

**Recommendation for Orthanc (Pekko-based)**: ScalikeJDBC or Slick.
Both work with Scala Futures, matching Pekko's concurrency model.
ScalikeJDBC is simpler and more pragmatic; Slick provides more
type safety. Flyway for migrations.

---

## H. Summary and Risk Assessment

### Recommended Scala Stack for Orthanc

| Layer | Technology | Rationale |
|-------|-----------|-----------|
| **Language** | Scala 3.5+ on JVM 21 | Modern syntax, mature ecosystem, JVM interop |
| **Distributed orchestration** | Apache Pekko Cluster | Turnkey node management, heartbeat, sharding, persistence |
| **Inter-node communication** | Pekko gRPC (ScalaPB) | Contract-first, encrypted (TLS), strongly typed |
| **Web server** | Pekko HTTP + Tapir | Native Pekko integration, OpenAPI generation |
| **Authentication** | java-webauthn-server (Yubico) | Production-grade passkey/WebAuthn |
| **AI/LLM integration** | Custom adapters via sttp (or langchain4j) | Provider-agnostic, streaming support |
| **Database** | ScalikeJDBC or Slick + Flyway | Pragmatic, Future-compatible, PostgreSQL |
| **Frontend** | Scala.js + Laminar (or TypeScript/React) | Shared code advantage; fallback to industry standard |
| **Testing** | ScalaTest + ScalaCheck + Pekko TestKit + TestContainers | Comprehensive coverage |
| **Build** | sbt (or Mill) | Ecosystem standard |

### Scoring by Requirement Tier

#### Critical Tier

| Requirement | Score (1-5) | Notes |
|-------------|-------------|-------|
| Distributed orchestration | **5/5** | Pekko Cluster is best-in-class for this use case |
| Node management (register, heartbeat, task assign) | **5/5** | Built into Pekko Cluster |
| Passkey/WebAuthn | **4/5** | Excellent Java library; minor wrapper needed |
| Encrypted inter-node communication | **5/5** | JVM TLS + Pekko Remoting TLS |
| **Critical average** | **4.75** | |

#### Important Tier

| Requirement | Score (1-5) | Notes |
|-------------|-------------|-------|
| Web framework maturity | **4/5** | Multiple mature options; Pekko HTTP + Tapir is strong |
| AI/LLM integration | **3/5** | No first-party SDKs; langchain4j or custom adapters fill the gap |
| **Important average** | **3.5** | |

#### Nice-to-have Tier

| Requirement | Score (1-5) | Notes |
|-------------|-------------|-------|
| Developer experience | **3/5** | Good IDE/testing; steep learning curve; compile times acceptable |
| Frontend story | **3/5** | Scala.js is viable but niche; TypeScript fallback is always available |
| **Nice-to-have average** | **3.0** | |

### Key Strengths

1. **Distributed systems**: The Pekko ecosystem is the single strongest
   argument for Scala. No other language (including Rust, Go, or Java
   directly) has a comparable batteries-included actor-based distributed
   systems framework that is open-source and production-proven.

2. **JVM fallback**: Every gap in the Scala ecosystem can be filled by
   a Java library with zero interop cost. This is not theoretical --
   it is standard practice. The JVM ecosystem is the largest in the
   world.

3. **Type safety**: Scala's type system (especially Scala 3) provides
   strong compile-time guarantees. Pekko Typed actors enforce message
   protocol correctness at compile time.

4. **Contract-first tooling**: Tapir + ScalaPB + Pekko gRPC enable
   a rigorous contract-first workflow aligned with Constitution
   Principle II.

5. **Mature persistence and streaming**: Battle-tested database
   libraries, streaming primitives, and message broker integrations.

### Key Risks

1. **Learning curve**: Scala (especially with Pekko, actor model, and
   functional patterns) has a steeper learning curve than most
   alternatives. If the team is not already Scala-proficient, ramp-up
   time is significant (2-4 weeks for experienced JVM developers,
   longer for others).

2. **Ecosystem fragmentation**: The Scala ecosystem has competing
   paradigms (Pekko/Futures vs Cats Effect vs ZIO). Choosing a stack
   means committing to one paradigm and potentially limiting library
   choices. This report recommends Pekko-aligned libraries throughout.

3. **AI/LLM SDK gap**: No major LLM provider offers a Scala SDK.
   Anthropic does not even offer a Java SDK. Building custom adapters
   is manageable but adds development time compared to Python or
   TypeScript where official SDKs exist.

4. **Community size**: Scala's community is smaller than Java, Python,
   or TypeScript. Finding answers, hiring developers, and getting
   library support can be harder. Pekko's community, while active, is
   smaller than Akka's was at its peak.

5. **Compile times**: While improved in Scala 3, compile times remain
   slower than Rust (incremental), Go, or TypeScript. For a large
   project, this affects development velocity.

6. **Akka/Pekko fork risk**: Pekko is an Apache project with solid
   governance, but it is a fork that must keep pace with distributed
   systems research independently of Lightbend/Akka. So far the
   project is healthy, but long-term divergence from Akka is a factor
   to monitor.

### Notable Gaps Requiring Mitigation

| Gap | Mitigation |
|-----|------------|
| No Anthropic Claude SDK (Scala or Java) | Build custom adapter using sttp; Claude API is well-documented REST+SSE |
| No Scala-native WebAuthn | Use Yubico's java-webauthn-server (zero-cost interop) |
| Paradigm mismatch if mixing Pekko + Cats Effect libraries | Stay within Pekko ecosystem for consistency; avoid mixing effect systems |
| Scala.js frontend hiring difficulty | Fall back to TypeScript/React if team grows |

### Comparison Note for Rust Evaluation

For the parallel Rust evaluation (per FR-001), the key comparison
points will be:

- Rust has NO equivalent to Pekko Cluster (distributed actor
  framework). This is the biggest gap. Solutions like `lunatic` or
  custom gRPC-based orchestration exist but are far less mature.
- Rust has stronger WebAuthn libraries (`webauthn-rs` is Rust-native
  and excellent).
- Rust has no JVM ecosystem fallback -- all libraries must be
  Rust-native or C FFI.
- Rust compile times for incremental builds are comparable to Scala;
  clean builds are slower.
- Rust's AI/LLM ecosystem is growing but less mature than Python/JS
  (similar gap to Scala, without the Java fallback).

---

*This report satisfies FR-003 (ecosystem evaluation per architectural
layer) and contributes to FR-002 (scored comparison matrix) for the
Scala candidate. A parallel report for Rust and the final comparative
TDR remain as separate deliverables.*
