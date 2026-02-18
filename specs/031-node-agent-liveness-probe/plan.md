# Implementation Plan: Node Agent Liveness Probe

**Branch**: `031-node-agent-liveness-probe` | **Date**: 2026-02-18 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/031-node-agent-liveness-probe/spec.md`

## Summary

The node agent must expose an HTTP liveness endpoint at `/` returning `200 OK` so hosting providers can verify the process is alive. The endpoint uses `hyper` (already in the dependency tree via `tonic`) to serve a minimal HTTP/1.1 response on a configurable port (default `8080`). It starts before gRPC connections and shuts down via the existing `ShutdownSignal` mechanism.

## Technical Context

**Language/Version**: Rust stable (1.85+, edition 2021)  
**Primary Dependencies**: `hyper 1.x` (already transitive via tonic), `hyper-util` (server builder), `http-body-util` (response body)  
**Storage**: N/A  
**Testing**: `cargo test` — unit tests + contract test for HTTP response  
**Target Platform**: Linux server (hosting provider), cross-compiles on Windows  
**Project Type**: Single Rust binary (`orthanc-agent`)  
**Performance Goals**: < 100ms response latency, 100+ concurrent requests  
**Constraints**: No new heavyweight dependencies; reuse hyper from tonic's dep tree  
**Scale/Scope**: Single static endpoint, ~100 lines of new code

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### Pre-Design Gate

| Principle | Status | Notes |
|-----------|--------|-------|
| **I. Incremental Complexity** | PASS | Self-contained increment. Compiles and tests independently. No dependency on unimplemented features. MVP checkpoint: agent responds 200 OK on `/`. No premature abstraction — single module, no shared framework. |
| **II. Contract-First Design** | PASS | Contract defined in `contracts/health-endpoint.md`. Boundary: agent ↔ hosting provider. Versioned (1.0.0). This is a plain HTTP endpoint — OpenAPI rule applies to REST API endpoints on the control plane (Pekko HTTP + Tapir), not to the node agent's internal health probe. |
| **III. Security by Default** | PASS | Endpoint is explicitly unauthenticated — justified and documented (liveness probe, no data exposed). Security considerations included in contract. No secrets exposed. No TLS required (plain HTTP health probe is standard for hosting platforms). |
| **IV. Technology Agnosticism** | PASS | Uses Rust (ratified in ADR-0002 for node agents). `hyper` is already a transitive dependency — no new technology decision. Health endpoint pattern is language-agnostic in spec. |
| **V. Distributed Resilience** | PASS | Health check mechanism directly supports node liveness detection (Constitution V requires "health-check and heartbeat mechanisms"). This feature implements the HTTP health-check complement to the existing gRPC heartbeat. |
| **VI. Formal Verification** | N/A | No distributed protocols or safety-critical algorithms introduced. De minimis exception applies — this is a stateless HTTP response, no state transitions or invariants to verify. |

### Post-Design Gate

| Principle | Status | Notes |
|-----------|--------|-------|
| **I. Incremental Complexity** | PASS | Design confirmed: 1 new module (`health.rs`), 1 extended struct (`AgentConfig`), 3 new test functions. No abstraction layers. |
| **II. Contract-First Design** | PASS | Contract written before implementation plan. Contract test will verify HTTP response matches contract. |
| **III. Security by Default** | PASS | Security review in contract: no data exposure, no amplification vector, static response. Unauthenticated access justified. |
| **IV. Technology Agnosticism** | PASS | `hyper` is the HTTP layer already used by `tonic`. No new technology choices. |
| **V. Distributed Resilience** | PASS | Liveness probe complements heartbeat. Graceful shutdown via existing `ShutdownSignal`. |
| **VI. Formal Verification** | N/A | No change from pre-design. |

## Project Structure

### Documentation (this feature)

```text
specs/031-node-agent-liveness-probe/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/
│   └── health-endpoint.md
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/
├── Cargo.toml           # Add hyper, hyper-util, http-body-util deps
├── src/
│   ├── main.rs          # Add --health-port CLI arg to Run subcommand
│   ├── lib.rs           # Export health module
│   ├── config.rs        # Add health_port field to AgentConfig
│   ├── health.rs        # NEW — HTTP liveness server
│   ├── heartbeat.rs     # Modified — start health server in run_daemon()
│   └── shutdown.rs      # Unchanged
└── tests/
    └── health_test.rs   # NEW — contract + unit tests for health endpoint
```

**Structure Decision**: Existing single-binary layout. One new module (`health.rs`) and one new test file (`health_test.rs`). No structural changes — follows the pattern of existing modules (`heartbeat.rs`, `enrollment.rs`).

## Design Details

### New Module: `health.rs`

Responsibilities:
1. Bind an HTTP/1.1 server to `0.0.0.0:<health_port>`.
2. For requests to `/`: respond with `200 OK`, body `OK\n`, `Content-Type: text/plain`.
3. For all other paths: respond with `404 Not Found`.
4. Accept a `ShutdownSignal` to stop the server gracefully.
5. Log server start (info) and shutdown (info).

The function signature:

```rust
pub async fn run_health_server(port: u16, shutdown: ShutdownSignal) -> Result<(), String>
```

This is spawned as a `tokio::spawn` task in `run_daemon()`, before loading credentials or spawning heartbeat loops, ensuring it is available immediately.

### Integration into `heartbeat.rs` (`run_daemon`)

Current flow:
1. Load credentials
2. Spawn heartbeat loops
3. Wait for OS signal
4. Wait for loops to finish

New flow:
1. **Start health server** (tokio::spawn with ShutdownSignal clone)
2. Load credentials
3. Spawn heartbeat loops
4. Wait for OS signal (triggers ShutdownSignal → stops health server + heartbeat loops)
5. Wait for all tasks to finish

### CLI Changes (`main.rs`)

Add to `Run` subcommand:
```rust
/// Port for the HTTP health/liveness endpoint
#[arg(long, env = "ORTHANC_HEALTH_PORT", default_value = "8080")]
health_port: u16,
```

### Config Changes (`config.rs`)

Add field:
```rust
pub health_port: u16,
```

## Complexity Tracking

No constitution violations. No complexity justifications needed.
