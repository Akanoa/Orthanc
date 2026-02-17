# 027 — Node Agent Rust Client: Enrollment & Heartbeat

## Summary
First Rust crate in the Orthanc project. Implements a headless agent binary
(`orthanc-agent`) that enrolls to projects via gRPC and heartbeats liveness
to the control plane.

## Key Decisions
- Tokio + tonic + prost (ADR-0002 mandate)
- CLI subcommands: `enroll`, `run`, `status` (clap)
- Credentials stored on local filesystem (PEM + enrollment.json)
- Per-project mTLS connections
- Exponential backoff with jitter for reconnection
- Structured logging via `tracing` crate

## Dependencies
- Feature 026 (control-plane enrollment + heartbeat) — merged
- Proto: `node_enrollment.proto`, `uruk_observability.proto`

## Status
- Spec: complete (v1.0.0)
- Implementation: complete (all 32 tasks done)
- Tests: 37 tests passing (contract, credential, config, enrollment, heartbeat/backoff)
- CI: rust:build + rust:test jobs in .gitlab-ci.yml
