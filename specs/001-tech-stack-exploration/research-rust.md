# Rust Ecosystem Research Report for Orthanc

**Date**: 2026-02-09
**Purpose**: Evaluate Rust ecosystem suitability for the Orthanc distributed agent orchestrator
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

### A.1 Tokio (Async Runtime)

| Attribute | Detail |
|-----------|--------|
| **Crate** | `tokio` |
| **Version** | 1.43+ (stable semver) |
| **Downloads** | 300M+ all-time on crates.io |
| **Status** | Active -- weekly releases, backed by the Tokio team |
| **License** | MIT |

Production adoption: AWS (Firecracker, Lambda runtime), Cloudflare
Workers, Discord, Linkerd 2, Fly.io, 1Password. Tokio is the de facto
standard async runtime for Rust.

Tokio provides: multi-threaded work-stealing scheduler, I/O reactor,
timers, channels (`mpsc`, `broadcast`, `watch`, `oneshot`),
synchronization primitives (`Mutex`, `RwLock`, `Semaphore`, `Barrier`),
and `tokio::task::JoinSet` for structured concurrency. The `tokio-util`
crate adds codec framing, `CancellationToken`, and task trackers.

**Assessment for Orthanc**: Tokio is the obvious choice for the async
foundation. Heartbeat loops, task assignment channels, and concurrent
agent management map directly onto Tokio primitives. No risk here.

### A.2 Actor Frameworks

| Crate | Version | Status | Notes |
|-------|---------|--------|-------|
| `actix` (actor lib) | 0.13.x | Maintained but low activity | Mature, proven by actix-web internals. Stable API. |
| `ractor` | 0.12.x+ | Active | Erlang/OTP-inspired. Supervision trees, named processes, distributed actors via `ractor_cluster`. |
| `kameo` | 0.x | Active, young | Async/await-native API. Less production track record. |
| `xactor` | 0.7.x | Stale | Last update ~2022. Not recommended. |

**Recommendation**: `ractor` is the strongest choice. Its supervision
tree model maps well to Orthanc's agent lifecycle (agents crash, get
restarted, get reassigned), and `ractor_cluster` provides distributed
actor primitives. However, for initial increments, raw Tokio tasks +
channels may be simpler -- actor frameworks can be introduced when
complexity warrants it (per Constitution Principle I).

### A.3 gRPC Support

| Crate | Version | Status | Notes |
|-------|---------|--------|-------|
| `tonic` | 0.12.x+ | Active | Dominant Rust gRPC framework. Built on `hyper`, `prost`, and `tokio`. |
| `prost` | 0.13.x | Active | Protobuf code generation. Used by `tonic`. |
| `tonic-reflection` | -- | Active | gRPC server reflection for debugging. |
| `tonic-health` | -- | Active | gRPC health checking protocol. |

Production adoption: Linkerd, Materialize, Vector (Datadog). Highly
battle-tested.

**Assessment for Orthanc**: tonic is an excellent fit for node-to-
orchestrator communication (registration, heartbeat, task assignment).
Protobuf schemas enforce Constitution Principle II (Contract-First
Design). TLS support satisfies Principle III. Streaming capabilities
handle real-time agent output forwarding.

### A.4 Message Broker Clients

| Broker | Crate | Version | Status | Notes |
|--------|-------|---------|--------|-------|
| NATS | `async-nats` | 0.38.x+ | Active (maintained by Synadia/NATS team) | Full NATS + JetStream support. Pub/sub, request/reply, KV store. |
| RabbitMQ | `lapin` | 2.x | Active | Full AMQP 0.9.1 support. Tokio-native. |
| Kafka | `rdkafka` | 0.36.x+ | Active | Rust wrapper around librdkafka (C). High-performance. |
| Kafka | `rskafka` | 0.5.x | Maintained | Pure Rust Kafka client. Less feature-complete. |
| Redis | `redis` | 0.27.x+ | Active | Full async support, streams, pub/sub. |

**Assessment for Orthanc**: NATS (`async-nats`) is the strongest fit.
Lightweight, supports pub/sub for task events, request/reply for RPCs,
and JetStream for durable task queues. Operationally simpler than Kafka
or RabbitMQ. Maintained by the NATS vendor.

### A.5 Service Discovery / Cluster Management

| Approach | Crate/Tool | Status | Notes |
|----------|-----------|--------|-------|
| etcd | `etcd-client` | 0.14.x, Active | Official Rust client. gRPC-based. Leader election, distributed locks. |
| Consul | `consul-api` / `rs-consul` | Low activity | Thin HTTP wrappers. Functional but not deeply maintained. |
| Custom | N/A | N/A | Build on gRPC or NATS subject-based routing. |

**Assessment for Orthanc**: For MVP, custom service discovery built on
gRPC (nodes register with orchestrator, heartbeat checks liveness) is
the pragmatic choice. `etcd-client` is available if consensus-based
coordination is needed later.

### A.6 Notable Gaps and Risks

- **No cluster framework**: Unlike Scala's Pekko Cluster, Rust has no
  turnkey distributed orchestration framework. Node registration,
  heartbeat, failure detection, task sharding, and state persistence
  must all be built from primitives (Tokio + tonic + NATS + PostgreSQL).
  This is the single largest gap compared to Scala.
- **Consensus algorithms**: `openraft` (0.10.x, by Databend team) is the
  best Raft library but still pre-1.0. For Orthanc's use case (single
  orchestrator with node registration), full Raft is likely overkill
  initially.
- **Distributed tracing**: `tracing` (Tokio team) + `tracing-opentelemetry`
  + `opentelemetry` crate provide excellent observability. This is a
  strength.

### A.7 Distributed Systems Summary

| Requirement | Solution | Quality |
|-------------|----------|---------|
| Async runtime | Tokio | Excellent |
| Node registration | Custom (tonic gRPC) | Good (must build) |
| Heartbeat / failure detection | Custom (Tokio timers + gRPC) | Good (must build) |
| Task distribution | Custom (Tokio channels + NATS) | Good (must build) |
| State persistence | SQLx + PostgreSQL | Excellent |
| gRPC inter-node communication | tonic + prost | Excellent |
| Encrypted transport | rustls | Excellent |
| Message broker | async-nats (NATS) | Excellent |
| Cluster management | Custom or etcd-client | Adequate |

**Verdict**: ADEQUATE (3/5). The individual building blocks are
excellent, but there is no batteries-included orchestration framework.
Orthanc would need to build its distributed coordination layer from
scratch, which is both a risk (more code, more bugs) and an advantage
(no framework lock-in, full control).

---

## B. Passkey/WebAuthn Support (Critical)

### B.1 webauthn-rs

| Attribute | Detail |
|-----------|--------|
| **Crate** | `webauthn-rs` |
| **Version** | 0.5.x |
| **Author** | William Brown (Kanidm project) |
| **Status** | Active -- author is a FIDO/WebAuthn expert |
| **Downloads** | ~500K+ all-time |
| **License** | MPL-2.0 |

Full WebAuthn Level 2 + Level 3 support. Passkey registration and
authentication. Attestation verification. Resident key (discoverable
credential) support. Conditional UI support.

Production adoption: Kanidm (open-source identity management system)
is entirely built on webauthn-rs.

The library is split into sub-crates: `webauthn-rs` (high-level),
`webauthn-rs-core` (low-level), `webauthn-rs-proto` (types).

### B.2 Other WebAuthn/FIDO2 Crates

| Crate | Status | Notes |
|-------|--------|-------|
| `passkey` (Devolutions) | 0.3.x, Active | Alternative FIDO2/passkey implementation. Commercial company backing. |
| `fido2-rs` | Stale | Abandoned. |
| `ctap-hid-fido2` | Niche | Low-level USB/HID CTAP2. Not server-side. |

**Assessment for Orthanc**: `webauthn-rs` is the clear choice. Most
mature, best-documented, most actively maintained WebAuthn library in
Rust. `passkey` by Devolutions is a viable backup.

### B.3 TLS Support

| Crate | Version | Status | Notes |
|-------|---------|--------|-------|
| `rustls` | 0.23.x+ | Active | Pure-Rust TLS. No OpenSSL dependency. Audited. TLS 1.2/1.3. |
| `native-tls` | 0.2.x | Maintained | Wraps OS-native TLS. Less preferred in Rust ecosystem. |
| `tokio-rustls` | 0.26.x+ | Active | Tokio integration for rustls. |
| `rcgen` | 0.13.x | Active | Certificate generation for testing. |
| `ring` | 0.17.x | Active | Crypto primitives underlying rustls. |

**Assessment for Orthanc**: rustls is the recommended choice. No
OpenSSL dependency. All major Rust networking libraries support it.
tonic + rustls provides mutual TLS (mTLS) for inter-node communication.

### B.4 Notable Gaps and Risks

- **webauthn-rs is pre-1.0**: API may change between minor versions.
  Mitigation: wrap behind internal trait (Constitution Principle IV).
- **No "passkey-as-a-service" Rust SDK**: Irrelevant if using
  webauthn-rs directly.
- **Session management**: webauthn-rs handles authentication ceremonies
  but not sessions. Pair with `tower-sessions` or `axum-extra` cookies.

### B.5 WebAuthn Summary

| Requirement | Solution | Quality |
|-------------|----------|---------|
| Passkey registration | webauthn-rs | Good (pre-1.0 but feature-complete) |
| Passkey authentication | webauthn-rs | Good |
| Discoverable credentials | webauthn-rs 0.5+ | Good |
| TLS for inter-node | rustls + tonic | Excellent |
| TLS for client-facing | rustls + axum | Excellent |

**Verdict**: GOOD (4/5). webauthn-rs is excellent but pre-1.0. The
TLS story via rustls is best-in-class.

---

## C. Web Framework Maturity (Important)

### C.1 Framework Comparison

| Framework | Version | Status | Backed by | Key characteristics |
|-----------|---------|--------|-----------|---------------------|
| **Axum** | 0.8.x+ | Very active | Tokio team | Built on `hyper` + `tower`. Type-safe routing. Best Tokio integration. |
| **Actix-web** | 4.x | Active | Community | Own runtime. Top TechEmpower benchmarks. Large plugin ecosystem. |
| **Rocket** | 0.5.x | Maintained | Sergio Benitez | Elegant API. Async since 0.5. Smaller community. |
| **Poem** | 3.x | Active | sunli | Good OpenAPI integration. Less community. |

Axum has overtaken Actix-web in monthly downloads (2024-2025) and is
the most popular Rust web framework.

Production adoption:
- **Axum**: 1Password, Cloudflare, numerous startups.
- **Actix-web**: Microsoft, fintech companies. Long track record.
- **Rocket**: Smaller-scale production. Strong in hobby/educational.

### C.2 REST + WebSocket + SSE Support

| Feature | Axum | Actix-web | Rocket |
|---------|------|-----------|--------|
| REST/JSON | Excellent (serde) | Excellent | Excellent |
| WebSocket | Built-in (`axum::extract::ws`) | Built-in (`actix-ws`) | Via `rocket_ws` |
| SSE | Built-in (`axum::response::Sse`) | Via `actix-web-lab` | Limited |
| Middleware | Tower layers (shared with tonic/hyper) | Own middleware | Fairings |
| State | `State<T>` extractor | `web::Data<T>` | `State<T>` managed |

### C.3 OpenAPI/Swagger Generation

| Crate | Version | Status | Frameworks |
|-------|---------|--------|------------|
| `utoipa` | 5.x+ | Active | Axum, Actix-web, Rocket. OpenAPI 3.0/3.1. Swagger UI + Redoc. |
| `aide` | 0.13.x+ | Active | Axum-specific. |
| `poem-openapi` | 3.x+ | Active | Poem-specific. Tightest OpenAPI integration. |

### C.4 Assessment for Orthanc

**Axum is the recommended choice.** Rationale:

1. First-class Tokio integration -- shares the Tower middleware
   ecosystem with tonic, meaning the same auth, tracing, rate limiting
   middleware works for both HTTP and gRPC.
2. Most active development and fastest-growing community.
3. Extractors and type system catch handler errors at compile time.
4. WebSocket + SSE built-in, essential for agent output streaming.
5. `utoipa` provides excellent OpenAPI generation.

The Tower layer sharing between Axum and tonic is a significant
architectural advantage: the same authentication middleware protects
both the Web UI API and the gRPC node communication API.

**Verdict**: EXCELLENT (5/5). Axum is best-in-class for Orthanc's
web layer needs.

---

## D. AI/LLM Integration Ecosystem (Important)

### D.1 Existing Rust SDKs

| Provider | Crate | Version | Status | Notes |
|----------|-------|---------|--------|-------|
| **Anthropic** | `misanthropic` / `anthropic` | Various 0.x | Community, mixed quality | No official SDK. `misanthropic` by webauthn-rs author is relatively good. |
| **OpenAI** | `async-openai` | 0.25.x+ | Active | Dominant community SDK. Full API coverage + streaming. |
| **Google Gemini** | `google-generative-ai-rs` | 0.x | Small, active | Basic chat and generation. Less mature. |
| **Ollama** | `ollama-rs` | 0.2.x+ | Active | Chat, generate, embeddings, model management, streaming. |
| **Mistral** | `mistralai-client-rs` | 0.x | Small | Basic coverage. |
| **Multi-provider** | `rig` | 0.x | Active | Multi-provider LLM framework. Growing but young. |

### D.2 HTTP Client Ecosystem

| Crate | Version | Status | Notes |
|-------|---------|--------|-------|
| `reqwest` | 0.12.x+ | Very active | Standard HTTP client. Async, JSON, streaming, TLS. 200M+ downloads. |
| `hyper` | 1.x | Active | Low-level HTTP. Used by reqwest, axum, tonic internally. |

### D.3 Streaming Response Support

| Feature | Support | Notes |
|---------|---------|-------|
| SSE client | `reqwest-eventsource` (0.6.x) or manual streaming | Claude/OpenAI use SSE. `eventsource-stream` helps parse. |
| SSE server | `axum::response::Sse` | For streaming agent output to UI. |
| WebSocket client | `tokio-tungstenite` (0.24.x+) | For providers using WebSocket. |
| WebSocket server | Built into Axum | For real-time UI updates. |

### D.4 Assessment for Orthanc

The lack of official SDKs is a real gap but manageable. Recommended
approach (aligns with Constitution Principle IV):

1. Define a `ProviderAdapter` trait internally (the contract).
2. Implement adapters per provider using `reqwest` directly.
3. Adapters handle provider-specific serialization, streaming, errors.
4. For OpenAI-compatible APIs, `async-openai` can bootstrap quickly.

This is common practice -- even in mature ecosystems, many teams build
thin HTTP adapters rather than relying on vendor SDKs. `reqwest` is
more than sufficient.

**Risk**: SSE streaming parsing requires some boilerplate. The
`eventsource-stream` and `reqwest-eventsource` crates help but are less
polished than Python equivalents.

**Verdict**: ADEQUATE (3/5). No official SDKs, but the adapter pattern
is clean and `reqwest` covers all HTTP needs.

---

## E. Frontend Story (Nice-to-have)

### E.1 Full-Stack Rust (WASM)

| Framework | Version | Status | Notes |
|-----------|---------|--------|-------|
| **Leptos** | 0.7.x+ | Very active | Current leader. SSR, hydration, islands architecture. Signals-based. |
| **Dioxus** | 0.6.x+ | Very active | React-like RSX macro. Web, desktop, mobile, TUI. Hot-reload. |
| **Yew** | 0.21.x | Maintained, slower | Oldest Rust WASM framework. Momentum shifting to Leptos/Dioxus. |
| **Sycamore** | 0.9.x | Active | Signals-based. Smaller community. |

### E.2 Rust Backend + TypeScript Frontend

The most common production pattern:
- Axum serves REST/WebSocket API
- React / Next.js / Vue / Svelte as separate project
- OpenAPI spec (via `utoipa`) generates TypeScript client code

Advantages: vastly larger talent pool, mature tooling, existing
component libraries, better debugging.

### E.3 Template Engines (Server-Rendered)

| Crate | Version | Status | Notes |
|-------|---------|--------|-------|
| `askama` | 0.12.x+ | Active | Compile-time templates. Jinja2-like. Zero-cost. |
| `tera` | 1.x | Active | Runtime Jinja2-like templates. |
| `minijinja` | 2.x+ | Active | By Flask author (Armin Ronacher). Excellent API. |
| `maud` | 0.26.x | Active | HTML macro. Type-safe, compile-time. |

### E.4 Assessment for Orthanc

**Recommended**: Rust backend (Axum) + separate TypeScript/React
frontend. Rationale:

- Orthanc's "virtual company" UI implies rich interactivity: agent
  status panels, real-time updates, drag-and-drop, workflow editors.
  React's component ecosystem is unmatched for this.
- Leptos and Dioxus are impressive but pre-1.0, with smaller component
  ecosystems.
- Frontend consumes Axum API via generated TypeScript types from
  OpenAPI.
- Satisfies Principle IV -- frontend decoupled from backend language.
- Askama could serve as simpler MVP if rich frontend is deferred.

**Verdict**: GOOD (4/5). The decoupled TS/React pattern is well-
established and universally accepted. Rust WASM frameworks are
emerging but not yet mature enough for a complex dashboard UI.

---

## F. Developer Experience (Nice-to-have)

### F.1 Compile Times

| Scenario | Typical Time | Notes |
|----------|-------------|-------|
| Clean build (~50 crates) | 2-5 minutes | Depends on proc macros (serde, sqlx, tonic). |
| Incremental rebuild | 3-15 seconds | Acceptable for development. |
| With `cargo-watch` | Auto-recompile on save | `cargo watch -x run` is standard workflow. |
| With `mold`/`lld` linker | 30-50% faster link times | Significant improvement for large projects. |
| `sccache` | Dramatic CI improvement | Shared compilation cache. |

Mitigation: workspace with small crates, feature flags, `cargo-chef`
for Docker layer caching.

### F.2 Debugging Tooling

| Tool | Status | Notes |
|------|--------|-------|
| `rust-analyzer` | Excellent | Full LSP. VS Code, IntelliJ, Neovim. |
| `lldb` / `gdb` | Good | Via CodeLLDB in VS Code. |
| `tracing` + `tracing-subscriber` | Excellent | Structured logging with spans. OpenTelemetry integration. |
| `cargo-flamegraph` | Good | Performance profiling. |
| `tokio-console` | Good | Runtime inspection of Tokio tasks (htop for async). |
| `cargo-expand` | Good | Expand proc macros for debugging. |

### F.3 Testing Ecosystem

| Tool | Status | Notes |
|------|--------|-------|
| `cargo test` | Built-in | Unit tests, integration tests, doc tests. Parallel. |
| `tokio::test` | Built-in | Async test macro. |
| `mockall` | 0.13.x, Active | Mock generation from traits. |
| `wiremock` | 0.6.x, Active | HTTP mock server. Excellent for LLM adapter tests. |
| `testcontainers-rs` | 0.23.x+, Active | Docker integration tests (Postgres, NATS). |
| `proptest` / `quickcheck` | Active | Property-based testing. |
| `insta` | 1.x, Active | Snapshot testing. |
| `criterion` | 0.5.x, Active | Benchmarking. |
| `rstest` | 0.23.x, Active | Parameterized tests, fixtures. |
| `fake` | 3.x, Active | Fake data generation. |

**Assessment**: Rust's testing ecosystem is excellent and mature. The
combination of `cargo test` + `mockall` + `wiremock` + `testcontainers`
covers all of Orthanc's testing needs.

### F.4 Learning Curve

- **Honest assessment**: Rust has the steepest learning curve of
  mainstream languages. Borrow checker, lifetimes, and trait system
  require 2-4 weeks of focused learning.
- **Async Rust adds complexity**: `Pin`, `Send`/`Sync` bounds, async
  trait patterns take additional time.
- **Mitigating factors**: Once learned, the type system catches entire
  categories of bugs at compile time. Refactoring is dramatically
  safer. "If it compiles, it usually works."
- **For solo/small team**: If already comfortable with Rust, not an
  issue. If learning, expect 4-8 week ramp-up.

**Verdict**: ADEQUATE (3/5). Excellent tooling and testing offset by
steep learning curve and compile times.

---

## G. Persistent Storage

### G.1 Database Libraries

| Crate | Version | Status | Approach | Notes |
|-------|---------|--------|----------|-------|
| **SQLx** | 0.8.x+ | Very active | Compile-time checked SQL | No ORM. Write SQL, verified against DB at compile time. Async. Most popular. |
| **Diesel** | 2.2.x | Active | Type-safe query builder/ORM | Strongly typed. Sync (async via `diesel-async` 0.5.x). Mature. |
| **SeaORM** | 1.1.x+ | Active | ActiveRecord-style ORM | Built on SQLx. Async-first. Migrations, entity generation. |
| **Cornucopia** | 0.9.x | Active | Codegen from SQL files | Generates type-safe Rust from SQL. Postgres-only. |

### G.2 PostgreSQL Driver Support

| Crate | Status | Notes |
|-------|--------|-------|
| `sqlx` (postgres) | Excellent | Native async. Connection pooling. TLS. LISTEN/NOTIFY. JSONB. |
| `tokio-postgres` | Active | Lower-level async driver. |
| `deadpool-postgres` | Active | Connection pool for tokio-postgres. |
| `diesel` (postgres) | Excellent | Sync driver. Full type mapping. |

### G.3 Migration Tooling

| Tool | Status | Notes |
|------|--------|-------|
| `sqlx migrate` | Built into SQLx | SQL migration files. Reversible. |
| `diesel_migrations` | Built into Diesel | Embedded migrations. |
| `sea-orm-migration` | Built into SeaORM | Programmatic migrations. |
| `refinery` | 0.8.x, Active | Standalone migration tool. |

### G.4 Assessment for Orthanc

**SQLx is the recommended choice.** Rationale:

1. Compile-time query verification catches SQL errors before runtime.
2. Async-native, built on Tokio.
3. Full PostgreSQL features (JSONB for agent configs, LISTEN/NOTIFY for
   real-time events, array types).
4. Write actual SQL -- no ORM abstraction leaking.
5. Built-in migration tooling.

SeaORM is the second choice if a more ORM-like experience is preferred.

**Verdict**: EXCELLENT (4.5/5, rounded to 4). SQLx's compile-time
query checking is a unique Rust advantage.

---

## H. Summary and Risk Assessment

### Ecosystem Maturity Scorecard

| Area | Tier | Score (1-5) | Key Technology |
|------|------|-------------|----------------|
| Async runtime | Critical | 5 | Tokio |
| gRPC | Critical | 5 | tonic + prost |
| WebAuthn/Passkey | Critical | 4 | webauthn-rs (pre-1.0) |
| TLS/Crypto | Critical | 5 | rustls |
| Distributed orchestration | Critical | 3 | Custom (Tokio + tonic + NATS) |
| Web framework | Important | 5 | Axum |
| Message broker | Important | 4 | async-nats (NATS) |
| AI/LLM SDKs | Important | 3 | reqwest + custom adapters |
| Database/ORM | Important | 4 | SQLx + PostgreSQL |
| OpenAPI generation | Important | 4 | utoipa |
| Frontend | Nice-to-have | 4 | Separate React/TS app |
| Testing | Nice-to-have | 5 | cargo test + mockall + wiremock + testcontainers |
| Developer experience | Nice-to-have | 3 | rust-analyzer, cargo-watch, tracing |

### Scoring by Requirement Tier

#### Critical Tier

| Requirement | Score | Notes |
|-------------|-------|-------|
| Distributed systems support | 3 | No cluster framework; must build from primitives |
| Passkey/WebAuthn + security | 4 | webauthn-rs excellent but pre-1.0; rustls best-in-class |
| **Critical average** | **3.5** | |

#### Important Tier

| Requirement | Score | Notes |
|-------------|-------|-------|
| Web framework maturity | 5 | Axum is best-in-class, Tower sharing with tonic |
| AI/LLM integration | 3 | No official SDKs; reqwest adapters required |
| **Important average** | **4.0** | |

#### Nice-to-have Tier

| Requirement | Score | Notes |
|-------------|-------|-------|
| Developer experience | 3 | Steep learning curve; excellent tooling |
| Frontend story | 4 | Decoupled TS/React is standard and well-proven |
| Long-term maintainability | 4 | Memory safety, no GC, growing ecosystem |
| **Nice-to-have average** | **3.67** | |

### Key Strengths

1. **Performance and safety**: Rust's ownership model eliminates entire
   classes of bugs (use-after-free, data races) at compile time. No
   garbage collector means predictable latency -- important for an
   orchestrator managing real-time agent interactions.

2. **Axum + tonic + Tower unification**: The same middleware stack
   serves HTTP and gRPC, providing a uniquely elegant architecture for
   a system that needs both a web API and inter-node RPC.

3. **SQLx compile-time SQL checking**: Queries are verified against the
   actual database schema at compile time. No other ecosystem offers
   this level of database type safety.

4. **webauthn-rs**: A Rust-native WebAuthn library that is arguably
   more idiomatic than Scala's approach of wrapping a Java library.

5. **Ecosystem momentum**: Rust's web and async ecosystems are growing
   rapidly. Axum, tonic, and SQLx are all actively developed with
   strong corporate backing (Tokio team, AWS, etc.).

6. **Deployment simplicity**: Single statically-linked binary. No JVM,
   no runtime dependencies. Dramatically simpler container images and
   deployment pipelines.

### Key Risks

1. **No distributed orchestration framework**: This is the largest gap.
   Rust has no equivalent to Pekko Cluster. Building node registration,
   heartbeat, failure detection, task sharding, and state persistence
   from scratch is significant engineering effort (estimated 2-4 weeks
   of additional work compared to Pekko Cluster). This directly impacts
   Constitution Principle V (Distributed Resilience).

2. **No official LLM SDKs**: No provider (Anthropic, OpenAI, Google,
   Mistral) offers an official Rust SDK. Custom adapters via reqwest
   are manageable but add development overhead and maintenance burden.

3. **webauthn-rs pre-1.0**: The library is excellent but API changes
   between versions are possible. Mitigation: isolate behind trait.

4. **Learning curve**: If the team is not already proficient in Rust,
   the ramp-up is significant (4-8 weeks). Async Rust + lifetimes +
   trait-based abstractions are the main hurdles.

5. **Compile times**: Clean builds of a medium-large project take 2-5
   minutes. Incremental builds are fast (seconds). Mitigation:
   workspace structure, fast linker, sccache.

6. **Actor framework immaturity**: `ractor` is the best option but
   pre-1.0 with smaller community than Erlang/Akka/Pekko equivalents.

### Notable Gaps Requiring Mitigation

| Gap | Severity | Mitigation |
|-----|----------|------------|
| No cluster framework (vs Pekko Cluster) | High | Build from Tokio + tonic + NATS + PostgreSQL; start simple, add complexity incrementally |
| No Anthropic Claude SDK | Medium | Custom REST+SSE adapter via reqwest; API is well-documented |
| webauthn-rs pre-1.0 API stability | Medium | Wrap behind internal trait per Principle IV |
| No turnkey distributed scheduler | Medium | Build custom task queue on NATS JetStream + PostgreSQL |
| Actor framework (ractor) pre-1.0 | Low | Start with raw Tokio tasks; adopt ractor when needed |

### Recommended Rust Stack (if selected)

| Layer | Technology | Rationale |
|-------|-----------|-----------|
| Language | Rust (stable ~1.85) | Performance, safety, async ecosystem |
| Async runtime | Tokio | De facto standard, production-proven |
| Web framework | Axum | Tower middleware sharing with tonic |
| gRPC (node comms) | tonic + prost | Contract-first, streaming, mTLS |
| Message broker | NATS (async-nats) | Lightweight, pub/sub + durable queues |
| Database | PostgreSQL via SQLx | Compile-time SQL, async, full PG features |
| Authentication | webauthn-rs | Rust-native WebAuthn, passkey support |
| TLS | rustls | Pure Rust, audited, no OpenSSL |
| AI provider adapters | reqwest + custom trait | Provider-agnostic, Principle IV compliant |
| OpenAPI | utoipa | Proc-macro OpenAPI 3.x generation |
| Frontend | React/TypeScript (separate) | Rich UI ecosystem, decoupled |
| Testing | cargo test + mockall + wiremock + testcontainers | Comprehensive coverage |
| Observability | tracing + opentelemetry | Structured logging, distributed tracing |
| Serialization | serde + serde_json | Universal, zero-cost |

This stack has no critical blockers. The main trade-off versus Scala
is development velocity on the distributed orchestration layer:
building what Pekko Cluster provides out of the box requires
significant custom engineering.

---

*This report satisfies FR-003 (ecosystem evaluation per architectural
layer) and contributes to FR-002 (scored comparison matrix) for the
Rust candidate.*
