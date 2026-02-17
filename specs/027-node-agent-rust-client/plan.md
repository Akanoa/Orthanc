# Implementation Plan: Node Agent Rust Client — Enrollment & Heartbeat

**Branch**: `027-node-agent-rust-client` | **Date**: 2026-02-17 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/027-node-agent-rust-client/spec.md`

## Summary

Implement the first Rust crate (`orthanc-agent`) in the Orthanc project: a headless
daemon that enrolls to control-plane projects via gRPC and heartbeats liveness. Uses
tonic 0.14 for gRPC with rustls mTLS, clap 4 for CLI, and tracing for structured logging.
Credentials are stored on the local filesystem as PEM files per project.

## Technical Context

**Language/Version**: Rust stable (edition 2024, MSRV 1.85)
**Primary Dependencies**: tonic 0.14 (gRPC + mTLS via `tls-ring`), prost 0.14 (protobuf), tokio 1 (async runtime), clap 4 (CLI), tracing 0.1 + tracing-subscriber 0.3 (logging)
**Build Dependencies**: tonic-build 0.14, prost-build (via tonic-build)
**Storage**: Local filesystem only (PEM files + enrollment.json per project)
**Testing**: `cargo test` + `#[tokio::test]`, tempdir for unit tests, CI-only integration tests against real control plane
**Target Platform**: Linux x86_64 + macOS aarch64/x86_64 (unix only)
**Project Type**: Single Rust binary crate
**Performance Goals**: Heartbeat RPC < 50ms p95, enrollment < 500ms
**Constraints**: No persistent state beyond credential files, no listening ports, graceful shutdown within 5s
**Scale/Scope**: Single agent instance, 1-10 concurrent project enrollments

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|---|---|---|
| Rust for node agents (ADR-0002) | PASS | This is a Rust binary crate |
| Protobuf/gRPC cross-language contract (ADR-0002) | PASS | Consumes existing proto definitions via tonic/prost |
| Interface-first design | PASS | Proto contracts already defined and implemented server-side |
| Zero-trust between components | PASS | mTLS for all post-enrollment communication |
| No direct database access from agents | PASS | Agent stores only local files, no DB access |
| No unencrypted cross-node communication | PASS | All gRPC over TLS/mTLS |
| Cargo clippy with no warnings | PLANNED | CI will enforce `cargo clippy -- -D warnings` |
| All public APIs have integration tests | PLANNED | CI-only integration tests against real control plane |
| ADR required for significant technical choices | PASS | ADR-0002 covers architecture; no new ADR needed |

**Result: All gates PASS.**

## Project Structure

### Documentation (this feature)

```text
specs/027-node-agent-rust-client/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output (N/A — uses existing protos)
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/
├── Cargo.toml
├── build.rs                    # tonic-build proto codegen
├── src/
│   ├── main.rs                 # CLI entry point (clap App)
│   ├── config.rs               # Config struct: CLI + env var resolution
│   ├── enrollment.rs           # EnrollNode RPC client logic
│   ├── heartbeat.rs            # Per-project heartbeat loop
│   ├── connection.rs           # gRPC channel builder (mTLS + reconnect)
│   ├── credential.rs           # On-disk PEM credential store
│   └── shutdown.rs             # Graceful shutdown coordinator (signals + directives)
└── tests/
    ├── backoff_test.rs         # Exponential backoff + jitter
    ├── config_test.rs          # Config parsing + env var precedence
    ├── contract_test.rs        # Proto round-trip (EnrollNode, Heartbeat)
    ├── credential_test.rs      # PEM read/write, .bak rotation
    ├── enrollment_test.rs      # Enrollment response handling + secret sanitization
    └── heartbeat_test.rs       # Directive dispatch logic
```

**Structure Decision**: Single binary crate at `node-agent/` (peer to `control-plane/`).
Proto files are referenced from the repo root `proto/` directory via `tonic-build`
with `proto_path` set to the repo root. No symlinks needed.
