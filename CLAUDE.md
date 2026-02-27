# orthanc Development Guidelines

Auto-generated from all feature plans. Last updated: 2026-02-11

## Active Technologies
- Scala 3.5+ / JVM 21 (control plane); Rust stable (node agent — no changes needed for this feature) + Pekko 1.1.3 (actor-typed, stream, http, **cluster-typed** [new]), ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1 (036-node-heartbeat-expiry)
- PostgreSQL (existing `node_registrations` table; Flyway migration V013) (036-node-heartbeat-expiry)
- Scala 3.5+ / JVM 21 (control plane only — no Rust changes needed) + Pekko 1.1.3 (actor-typed, http), ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1 (041-project-crud)
- PostgreSQL (existing `projects`, `enrollment_tokens`, `node_registrations` tables; new Flyway migration V018) (041-project-crud)
- Dockerfile, GitLab CI YAML + eclipse-temurin:21-jdk-noble (base), Node.js, sbt 1.10.7, Playwright (Chromium), Rust stable, protobuf-compiler (043-e2e-docker-image)
- GitLab Container Registry (`$CI_REGISTRY_IMAGE/e2e`) (043-e2e-docker-image)
- Scala 3.5+ / JVM 21 (control plane only) + Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2, BouncyCastle 1.83, javax.crypto (JDK built-in for AES-256-GCM) (044-project-git-credentials)
- PostgreSQL (new `project_repositories` table V019, new `system_settings` table V019), Flyway (044-project-git-credentials)
- N/A — ADR document only (Markdown) + ADR-0017 (Node Enrollment/mTLS), ADR-0018 (Node-to-Control-Plane Communication), ADR-0021 §5 (Credential Injection) (045-git-credentials-adr)
- N/A (references existing `project_repositories` table from V019) (045-git-credentials-adr)
- Scala 3.5+ / JVM 21 (control plane), TypeScript (e2e tests) + Pekko HTTP 1.1.0, ScalikeJDBC 4.3.2, BouncyCastle 1.83 (existing — no new dependencies) (047-ssh-connection-test)
- PostgreSQL (existing `project_repositories` table — no schema changes) (047-ssh-connection-test)
- Rust (stable) for node agents; Scala 3.5+/JVM 21 for control plane (no control plane changes in this RFC) + Linux cgroup v2 (kernel 5.2+), systemd >= 244, sysinfo crate (existing), libc crate (for pre_exec) (048-project-resource-quota)
- cgroup v2 filesystem (`/sys/fs/cgroup/`), XFS/ext4 project quotas (for disk storage) (048-project-resource-quota)
- Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript (frontend) + Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2, BouncyCastle 1.83 (AES-256-GCM encryption), sttp (HTTP client for provider connectivity tests) (050-ai-provider-credentials)
- PostgreSQL (new `project_ai_providers` table, Flyway V020) (050-ai-provider-credentials)
- Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript (frontend) + Existing from feature 050 — Pekko HTTP 1.1.0, Tapir 1.11.11, Circe, ScalikeJDBC, java.net.http.HttpClient (connectivity tests) (051-anthropic-openai-providers)
- PostgreSQL — no schema changes (existing `project_ai_providers` table, `provider_type` TEXT column) (051-anthropic-openai-providers)
- Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript (frontend) + Existing from feature 050/051 — Pekko HTTP 1.1.0, Tapir 1.11.11, Circe, ScalikeJDBC, java.net.http.HttpClient (connectivity tests) (052-gemini-provider)
- Vanilla JavaScript (ES2020+), CSS3 + None — no new dependencies required (053-foldable-project-sections)
- Browser localStorage (client-side persistence for UI state) (053-foldable-project-sections)
- Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript ES2020+ (frontend) + Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2, BouncyCastle 1.83 (AES-256-GCM encryption) (054-normalize-ai-credentials)
- PostgreSQL (new `project_ai_credentials` table, modified `project_ai_providers` table, Flyway V021) (054-normalize-ai-credentials)
- PostgreSQL (new migration V022), Flyway (055-agent-roles)
- PostgreSQL (new Flyway migration V023 for spawn permissions table) (056-seed-project-roles)
- PostgreSQL (new `platform_permissions` table, new `project_agent_role_permissions` join table, Flyway V024) (057-role-permissions)
- Rust stable (node-agent only — no control-plane changes) + tokio 1.x (async runtime, signals, channels), tonic 0.14 (gRPC), clap 4 (CLI) (058-enroll-credential-reload)
- Filesystem (`~/.orthanc/credentials/` directory tree, PID file) (058-enroll-credential-reload)
- Vanilla JavaScript ES2020+ (matching existing frontend), CSS3 + marked 17.x (markdown rendering, ESM), DOMPurify 3.x (XSS sanitization, ESM), Prism.js 1.29+ (syntax highlighting, CDN autoloader) (059-agent-chat-ui)
- In-memory mock store (client-side); localStorage for UI state persistence (059-agent-chat-ui)
- Vanilla JavaScript ES2020+ (frontend), TypeScript (e2e tests) + None new — uses existing marked 17.x, DOMPurify 3.x; Playwright 1.x (e2e) (060-project-startup-wizard)
- localStorage (CTA visibility state); PostgreSQL via existing API (entity persistence) (060-project-startup-wizard)
- Vanilla JavaScript ES2020+ (frontend), TypeScript (e2e tests) + None new — uses existing `api.js` functions (`createProjectEnrollmentToken`, `listEnrolledNodes`) (061-wizard-node-enrollment)
- localStorage (existing wizard state flag); PostgreSQL via existing APIs (no schema changes) (061-wizard-node-enrollment)
- Scala 3.5+ / JVM 21 (control plane backend), Vanilla JavaScript ES2020+ (frontend) + Pekko HTTP 1.1.0 (REST + SSE), Tapir 1.11.11 (REST endpoints), Circe (JSON), ScalikeJDBC 4.3.2 (DB), java.net.http.HttpClient (AI provider streaming calls) (062-agent-chat-spawn)
- PostgreSQL (Flyway V027 for conversations + messages tables) (062-agent-chat-spawn)
- Scala 3.5+ / JVM 21 (control plane) + Rust stable (node agent) + Pekko HTTP 1.1.0, pekko-grpc 1.1.1, Tapir 1.11.11, ScalikeJDBC 4.3.2, Circe (Scala); tonic 0.14, tonic-prost 0.14, reqwest (new), tokio 1.x, serde_json (Rust) (064-node-agent-ai-chat)
- PostgreSQL (existing V027 schema — no changes) (064-node-agent-ai-chat)
- Scala 3.5+ / JVM 21 (control plane only — no Rust changes) + Pekko HTTP 1.1.0 (SSL session attribute), pekko-grpc 1.1.1 (Power API with Metadata), BouncyCastle 1.83 (existing — X.509 cert parsing) (065-grpc-cert-validation)
- N/A (no database changes — purely in-memory identity validation) (065-grpc-cert-validation)
- N/A — ADR document only (Markdown) + ADR-0015 (Capability Model), ADR-0019 (Uruk-AI Interaction), ADR-0021 (Agent-Git Interaction), ADR-0009 (AI Provider Integration) (066-uruk-tool-context)
- Rust stable (node agent) + Scala 3.5+/JVM 21 (control plane, minimal change) + jsonschema 0.42 (new), serde_json 1 (existing), tokio 1 (existing), tonic 0.14 (existing), reqwest 0.12 (existing), async-trait (new) (067-tool-definition-inject)
- N/A (no database changes) (067-tool-definition-inject)

- Scala 3.5+/JVM 21 (control plane) + Rust stable (node agent) + sysinfo crate (RAM detection), Flyway V015 (NUMERIC CPU columns), pekko-grpc 1.1.1 (039-enrollment-resource-quota)
- PostgreSQL (ALTER COLUMN INTEGER → NUMERIC(10,2) on enrollment_tokens.requested_cpu_cores, node_registrations.reserved_cpu_cores) (039-enrollment-resource-quota)

- Rust (stable) for node agents (ADR-0002); Scala 3.5+/JVM 21 for control-plane side (ADR-0002) + Tokio (async runtime), tonic/prost (gRPC) on Rust side; Pekko Cluster, ScalaPB, Pekko HTTP + Tapir (REST API for human-facing endpoints) on Scala side (ADR-0002/0004/0006) (007-human-workflow-interaction)
- PostgreSQL (control plane — interaction requests, authorization policies, escalation chains, audit entries via ADR-0005) (007-human-workflow-interaction)

## Project Structure

```text
docs/ADR/
proto/orthanc/
specs/
.specify/
```

## Commands

cargo test; cargo clippy

## Code Style

Rust (stable) for node agents (ADR-0002); Scala 3.5+/JVM 21 for control-plane side (ADR-0002): Follow standard conventions

## Recent Changes
- 067-tool-definition-inject: Added Rust stable (node agent) + Scala 3.5+/JVM 21 (control plane, minimal change) + jsonschema 0.42 (new), serde_json 1 (existing), tokio 1 (existing), tonic 0.14 (existing), reqwest 0.12 (existing), async-trait (new)
- 066-uruk-tool-context: Added N/A — ADR document only (Markdown) + ADR-0015 (Capability Model), ADR-0019 (Uruk-AI Interaction), ADR-0021 (Agent-Git Interaction), ADR-0009 (AI Provider Integration)
- 065-grpc-cert-validation: Added Scala 3.5+ / JVM 21 (control plane only — no Rust changes) + Pekko HTTP 1.1.0 (SSL session attribute), pekko-grpc 1.1.1 (Power API with Metadata), BouncyCastle 1.83 (existing — X.509 cert parsing)



<!-- MANUAL ADDITIONS START -->
<!-- MANUAL ADDITIONS END -->
