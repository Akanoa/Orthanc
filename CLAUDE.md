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
- Rust stable (node-agent only — no control-plane changes) + reqwest 0.12 (existing), serde_json 1 (existing), async-trait (existing), tokio 1 (existing) (068-internet-search-capability)
- N/A (stateless capability, no database changes) (068-internet-search-capability)
- Rust stable (node-agent only — no control-plane changes) + reqwest 0.12 (existing), scraper (new — HTML parsing), serde_json 1 (existing), async-trait (existing), tokio 1 (existing) (068-internet-search-capability)
- Scala 3.5+ / JVM 21 (control plane backend), vanilla JavaScript ES2020+ (frontend) + ScalikeJDBC 4.3.2 (DB), Pekko HTTP 1.1.0 (REST), Tapir 1.11.11 (endpoint definitions), Circe (JSON) (069-chat-message-loading)
- PostgreSQL (existing `conversation_messages` table, V027 migration, composite index on `(conversation_id, created_at)`) (069-chat-message-loading)
- Rust stable (node-agent only — no control-plane changes) + reqwest 0.12 (existing), serde/serde_json 1 (existing), async-trait (existing), tokio 1 (existing) (070-searxng-search-provider)
- Rust stable (node-agent), Scala 3.5+/JVM 21 (control plane — permission catalog only) + reqwest 0.12 (existing), fast_html2md (new — streaming HTML-to-Markdown via lol_html), async-trait (existing), serde_json (existing), tokio (existing) (071-web-fetch-capability)
- PostgreSQL (Flyway migration V028 — permission catalog INSERT only) (071-web-fetch-capability)
- Rust stable (node agent only — no control-plane changes) + reqwest 0.12 (existing), serde_json 1 (existing), async-trait (existing), tokio 1 (existing), html2md (existing via fast_html2md crate) (072-web-fetch-js-rendering)
- N/A (stateless — no database changes) (072-web-fetch-js-rendering)
- Rust stable (node-agent only — no control plane changes) + reqwest 0.12 (existing), tokio 1 (existing, full features), tracing (existing), async-trait (existing) (073-ai-rate-limit)
- N/A — all state is ephemeral in-memory, resets on restart (073-ai-rate-limit)
- Scala 3.5+ / JVM 21 (control plane backend), vanilla JavaScript ES2020+ (frontend) + Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2 (074-chat-agent-persona)
- PostgreSQL (existing `project_agent_roles` table, Flyway migration) (074-chat-agent-persona)
- Scala 3.5+ / JVM 21 (control plane), Rust stable (node agent — no changes), vanilla JavaScript ES2020+ (frontend) + Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2, pekko-grpc 1.1.1 (075-agent-role-separation)
- PostgreSQL (Flyway V030) (075-agent-role-separation)
- Rust stable (node agent), Scala 3.5+/JVM 21 (control plane) + git2 (new), secrecy (new), tokio (existing), tonic 0.14 (existing), git CLI >= 2.30 (runtime), ScalikeJDBC (existing), pekko-grpc 1.1.1 (existing) (076-agent-git-workspace)
- No schema changes. Existing `project_repositories` table (V019) provides encrypted git credentials. (076-agent-git-workspace)
- Rust stable (node-agent), Scala 3.5+/JVM 21 (control-plane) + git2 0.20 (local staging/commit), git CLI >= 2.30 (push/rebase), glob 0.3 (FileScope matching), secrecy 0.10 (credentials), tokio 1 (async), tonic 0.14 (gRPC); existing Scala deps (ScalikeJDBC, pekko-grpc) (077-agent-git-write)
- No schema changes. Existing `project_repositories` (V019), `platform_permissions` (V024/V025), `project_agent_role_permissions` (V024) (077-agent-git-write)
- Rust stable 1.93+ (node-agent only) + tokio 1 (process, time, io), nix 0.29 (new — sched, signal, process), landlock 0.4 (new — filesystem restriction), async-trait 0.1 (existing), serde_json 1 (existing) (078-agent-shell-exec)
- N/A (no database changes for node-agent; one Flyway migration for control-plane permission) (078-agent-shell-exec)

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
- 078-agent-shell-exec: Added Rust stable 1.93+ (node-agent only) + tokio 1 (process, time, io), nix 0.29 (new — sched, signal, process), landlock 0.4 (new — filesystem restriction), async-trait 0.1 (existing), serde_json 1 (existing)
- 077-agent-git-write: Added Rust stable (node-agent), Scala 3.5+/JVM 21 (control-plane) + git2 0.20 (local staging/commit), git CLI >= 2.30 (push/rebase), glob 0.3 (FileScope matching), secrecy 0.10 (credentials), tokio 1 (async), tonic 0.14 (gRPC); existing Scala deps (ScalikeJDBC, pekko-grpc)
- 076-agent-git-workspace: Added Rust stable (node agent), Scala 3.5+/JVM 21 (control plane) + git2 (new), secrecy (new), tokio (existing), tonic 0.14 (existing), git CLI >= 2.30 (runtime), ScalikeJDBC (existing), pekko-grpc 1.1.1 (existing)



<!-- MANUAL ADDITIONS START -->
<!-- MANUAL ADDITIONS END -->

<!-- rtk-instructions v2 -->
# RTK (Rust Token Killer) - Token-Optimized Commands

## Golden Rule

**Always prefix commands with `rtk`**. If RTK has a dedicated filter, it uses it. If not, it passes through unchanged. This means RTK is always safe to use.

**Important**: Even in command chains with `&&`, use `rtk`:
```bash
# ❌ Wrong
git add . && git commit -m "msg" && git push

# ✅ Correct
rtk git add . && rtk git commit -m "msg" && rtk git push
```

## RTK Commands by Workflow

### Build & Compile (80-90% savings)
```bash
rtk cargo build         # Cargo build output
rtk cargo check         # Cargo check output
rtk cargo clippy        # Clippy warnings grouped by file (80%)
rtk tsc                 # TypeScript errors grouped by file/code (83%)
rtk lint                # ESLint/Biome violations grouped (84%)
rtk prettier --check    # Files needing format only (70%)
rtk next build          # Next.js build with route metrics (87%)
```

### Test (90-99% savings)
```bash
rtk cargo test          # Cargo test failures only (90%)
rtk vitest run          # Vitest failures only (99.5%)
rtk playwright test     # Playwright failures only (94%)
rtk test <cmd>          # Generic test wrapper - failures only
```

### Git (59-80% savings)
```bash
rtk git status          # Compact status
rtk git log             # Compact log (works with all git flags)
rtk git diff            # Compact diff (80%)
rtk git show            # Compact show (80%)
rtk git add             # Ultra-compact confirmations (59%)
rtk git commit          # Ultra-compact confirmations (59%)
rtk git push            # Ultra-compact confirmations
rtk git pull            # Ultra-compact confirmations
rtk git branch          # Compact branch list
rtk git fetch           # Compact fetch
rtk git stash           # Compact stash
rtk git worktree        # Compact worktree
```

Note: Git passthrough works for ALL subcommands, even those not explicitly listed.

### GitHub (26-87% savings)
```bash
rtk gh pr view <num>    # Compact PR view (87%)
rtk gh pr checks        # Compact PR checks (79%)
rtk gh run list         # Compact workflow runs (82%)
rtk gh issue list       # Compact issue list (80%)
rtk gh api              # Compact API responses (26%)
```

### JavaScript/TypeScript Tooling (70-90% savings)
```bash
rtk pnpm list           # Compact dependency tree (70%)
rtk pnpm outdated       # Compact outdated packages (80%)
rtk pnpm install        # Compact install output (90%)
rtk npm run <script>    # Compact npm script output
rtk npx <cmd>           # Compact npx command output
rtk prisma              # Prisma without ASCII art (88%)
```

### Files & Search (60-75% savings)
```bash
rtk ls <path>           # Tree format, compact (65%)
rtk read <file>         # Code reading with filtering (60%)
rtk grep <pattern>      # Search grouped by file (75%)
rtk find <pattern>      # Find grouped by directory (70%)
```

### Analysis & Debug (70-90% savings)
```bash
rtk err <cmd>           # Filter errors only from any command
rtk log <file>          # Deduplicated logs with counts
rtk json <file>         # JSON structure without values
rtk deps                # Dependency overview
rtk env                 # Environment variables compact
rtk summary <cmd>       # Smart summary of command output
rtk diff                # Ultra-compact diffs
```

### Infrastructure (85% savings)
```bash
rtk docker ps           # Compact container list
rtk docker images       # Compact image list
rtk docker logs <c>     # Deduplicated logs
rtk kubectl get         # Compact resource list
rtk kubectl logs        # Deduplicated pod logs
```

### Network (65-70% savings)
```bash
rtk curl <url>          # Compact HTTP responses (70%)
rtk wget <url>          # Compact download output (65%)
```

### Meta Commands
```bash
rtk gain                # View token savings statistics
rtk gain --history      # View command history with savings
rtk discover            # Analyze Claude Code sessions for missed RTK usage
rtk proxy <cmd>         # Run command without filtering (for debugging)
rtk init                # Add RTK instructions to CLAUDE.md
rtk init --global       # Add RTK to ~/.claude/CLAUDE.md
```

## Token Savings Overview

| Category | Commands | Typical Savings |
|----------|----------|-----------------|
| Tests | vitest, playwright, cargo test | 90-99% |
| Build | next, tsc, lint, prettier | 70-87% |
| Git | status, log, diff, add, commit | 59-80% |
| GitHub | gh pr, gh run, gh issue | 26-87% |
| Package Managers | pnpm, npm, npx | 70-90% |
| Files | ls, read, grep, find | 60-75% |
| Infrastructure | docker, kubectl | 85% |
| Network | curl, wget | 65-70% |

Overall average: **60-90% token reduction** on common development operations.
<!-- /rtk-instructions -->
