---
feature_id: "027"
title: "Node Agent Rust Client — Enrollment & Heartbeat"
version: "1.0.0"
status: "draft"
created: "2026-02-17"
author: "Noa"
---

# Node Agent Rust Client — Enrollment & Heartbeat

## 1. Overview

### 1.1 Problem Statement

Feature 026 implemented the control-plane side of node enrollment and heartbeat
(Scala gRPC services, database schema, certificate issuance). However, no Rust
node-agent exists yet. Without a working agent that can enroll to a project and
heartbeat its liveness, the enrollment infrastructure is untestable end-to-end
and no work can be dispatched to agents.

### 1.2 Goals

| # | Goal |
|---|------|
| G1 | A Rust binary (`orthanc-agent`) can enroll to a project using a pre-shared enrollment token. |
| G2 | After enrollment the agent stores its mTLS credentials on disk and uses them for all subsequent gRPC calls. |
| G3 | The agent sends periodic heartbeats to the control plane and acts on directives (DRAIN, UNENROLL_PROJECT). |
| G4 | The agent gracefully shuts down when it receives a DRAIN or TERMINATE directive, or an OS signal (SIGTERM/SIGINT/Ctrl+C). |
| G5 | The agent supports enrollment to multiple projects simultaneously (one connection per project). |
| G6 | The agent reconnects automatically after transient network failures with exponential backoff. |

### 1.3 Non-Goals

- **Task execution / Uruk runtime** — this spec only covers enrollment and liveness. Task assignment and execution are a separate feature.
- **mTLS server** — the agent is a gRPC *client* only; it does not expose any listening port.
- **GUI or TUI** — the agent is a headless daemon configured via CLI flags and environment variables.
- **Multi-node clustering** — each agent instance is independent.
- **Credential rotation** — deferred to a future spec (RotateCredential RPC is stubbed in the control plane).
- **Windows support** — initial release targets Linux + macOS (unix) only. Windows deferred.

## Clarifications

### Session 2026-02-17

- Q: How is initial TLS trust bootstrapped for the enrollment call? → A: Explicit `--ca-cert` flag required for enrollment; the CA cert from `EnrollNodeResponse` is stored and used for subsequent mTLS connections.
- Q: What happens on re-enrollment to an already-enrolled project? → A: Overwrite existing credentials, keep a single `.bak` of previous files (no history accumulation — a third enrollment overwrites the `.bak`).
- Q: How does `run` resolve the control-plane URL? → A: Precedence: `ORTHANC_CONTROL_PLANE_URL` env var > `--control-plane-url` CLI flag > `control_plane_url` from `enrollment.json`. Allows re-pointing after CP migration without re-enrolling.
- Q: Supported target platforms for initial release? → A: Linux + macOS (unix targets only). Windows deferred to a future release.

## 2. Background & Context

### 2.1 Current State

- The control plane (Scala) serves `NodeEnrollmentService` and `ObservabilityService` over gRPC on port 9090.
- Proto definitions exist at `proto/orthanc/enrollment/v1/node_enrollment.proto` and `proto/orthanc/uruk/v1/uruk_observability.proto`.
- No Rust code exists in the repository yet — this is the first Rust crate.

### 2.2 Prior Art

- ADR-0002 mandates Rust for node agents with Tokio + tonic + prost.
- The `node_routing.proto` defines the internal routing model the agent will eventually use for task dispatch (out of scope here).
- Feature 026 spec describes the enrollment flow from the server's perspective.

### 2.3 Dependencies

| Dependency | Status |
|---|---|
| Feature 026 (control-plane enrollment + heartbeat) | Merged (MR !26) |
| ADR-0002 (Hybrid Scala/Rust architecture) | Ratified |
| Proto definitions (`node_enrollment.proto`, `uruk_observability.proto`) | Committed |
| CA certificate generation (`GenerateCa.scala`) | Available in control-plane |

## 3. Detailed Design

### 3.1 Architecture

```
orthanc-agent (Rust binary)
├── src/
│   ├── main.rs           — CLI entry point (clap)
│   ├── config.rs         — Configuration from CLI + env
│   ├── enrollment.rs     — EnrollNode RPC client
│   ├── heartbeat.rs      — Heartbeat loop per project
│   ├── connection.rs     — gRPC channel management + mTLS + reconnect
│   ├── credential.rs     — On-disk credential store (PEM files)
│   └── shutdown.rs       — Graceful shutdown coordinator
├── build.rs              — tonic-build for proto codegen
├── Cargo.toml
└── proto/ → symlink or path reference to repo root proto/
```

The agent is a single Tokio-based async binary. It:

1. Reads configuration (control-plane URL, enrollment token, credential directory).
2. Enrolls to one or more projects via `EnrollNode` RPC.
3. Stores the returned mTLS credentials (client cert, private key, CA cert) on disk.
4. Opens a per-project gRPC channel authenticated with the project's mTLS certificate.
5. Runs a heartbeat loop per project connection.
6. Listens for OS signals and control-plane directives for graceful shutdown.

### 3.2 Data Model

No database — the agent stores state on the local filesystem only.

#### Credential directory layout

```
$ORTHANC_CREDENTIAL_DIR/                    # default: ~/.orthanc/credentials/
├── <project_id_1>/
│   ├── client-cert.pem
│   ├── client-key.pem
│   ├── ca-cert.pem
│   ├── enrollment.json                     # {node_id, project_id, enrolled_at}
│   ├── client-cert.pem.bak                 # previous credentials (single generation)
│   ├── client-key.pem.bak
│   ├── ca-cert.pem.bak
│   └── enrollment.json.bak
├── <project_id_2>/
│   ├── ...
```

On re-enrollment to an existing project, current files are renamed to `.bak`
(overwriting any prior `.bak`) before writing new credentials. Only one
generation of backup is kept.

#### `enrollment.json` schema

```json
{
  "node_id": "uuid",
  "project_id": "uuid",
  "enrolled_at": "2026-02-17T12:00:00Z",
  "control_plane_url": "https://cp.example.com:9090"
}
```

The `control_plane_url` scheme determines transport security:
- `https://` — TLS (production; requires valid CA cert)
- `http://` — plaintext (local development only; skips TLS configuration)

### 3.3 API Design

The agent consumes the following existing gRPC RPCs as a **client**:

| RPC | Proto | Direction | When |
|-----|-------|-----------|------|
| `EnrollNode` | `NodeEnrollmentService` | Agent → CP | On startup or `enroll` subcommand |
| `Heartbeat` | `ObservabilityService` | Agent → CP | Periodic (every `heartbeat_interval_seconds`) |

No new proto definitions are needed.

#### CLI interface

```
orthanc-agent enroll \
  --control-plane-url https://cp.example.com:9090 \
  --token <enrollment-token> \
  --ca-cert /path/to/ca-cert.pem \
  [--credential-dir ~/.orthanc/credentials] \
  [--hostname $(hostname)]

orthanc-agent run \
  [--credential-dir ~/.orthanc/credentials] \
  [--control-plane-url https://cp.example.com:9090] \
  [--heartbeat-interval 10] \
  [--log-level info]

orthanc-agent status
  # Prints enrolled projects, connection state, last heartbeat
```

- `enroll` — connects using `--ca-cert` for server verification, calls `EnrollNode`, stores returned credentials (including response CA cert for subsequent mTLS), exits.
- `run` — loads all stored credentials, opens connections, heartbeats, runs until signal. Control-plane URL resolved by precedence: `ORTHANC_CONTROL_PLANE_URL` env var > `--control-plane-url` flag > `control_plane_url` from each project's `enrollment.json`.
- `status` — reads local credential directory, prints summary.

### 3.4 Behavior

#### Enrollment flow

```
Agent                                 Control Plane
  │                                        │
  │──── EnrollNode(token, capacity) ──────►│
  │                                        │── validate token hash
  │                                        │── check capacity
  │                                        │── atomic: insert reg + incr token + issue cert
  │◄──── EnrollNodeResponse ──────────────│
  │      (node_id, cert, key, ca_cert)    │
  │                                        │
  │── write credentials to disk            │
  │── exit (enroll mode)                   │
```

#### Heartbeat flow

```
Agent                                 Control Plane
  │                                        │
  │ [load credentials from disk]           │
  │ [open mTLS channel per project]        │
  │                                        │
  ├─── loop every heartbeat_interval: ─────┤
  │                                        │
  │──── Heartbeat(node_id, project_id) ──►│
  │                                        │── update last_heartbeat_at
  │◄──── HeartbeatResponse(directives) ──│
  │                                        │
  │── if DRAIN/UNENROLL_PROJECT:           │
  │     transition to draining             │
  │     (complete in-flight, then stop)    │
  │                                        │
  │── if TERMINATE:                        │
  │     immediate shutdown                 │
  └────────────────────────────────────────┘
```

#### Reconnection strategy

On transient gRPC failures (connection refused, timeout, unavailable):

1. Mark connection status as `RECONNECTING`.
2. Retry with exponential backoff: 1s, 2s, 4s, 8s, 16s, 32s, capped at 60s.
3. Add jitter (±20%) to avoid thundering herd.
4. Log each retry attempt at `WARN` level.
5. After successful reconnection, resume heartbeat loop.
6. No maximum retry count — the agent retries indefinitely until shutdown.

#### Graceful shutdown

1. On SIGTERM/SIGINT/Ctrl+C, set a shutdown flag.
2. Cancel all heartbeat loops.
3. Allow in-flight RPCs to complete (5s timeout).
4. Log shutdown reason and exit with code 0.
5. On second signal, force-exit immediately.

### 3.5 Error Handling

| Error | Behavior |
|---|---|
| Invalid enrollment token | Log error, exit with code 1 |
| Token expired/exhausted | Log error, exit with code 1 |
| Capacity insufficient | Log error with details, exit with code 1 |
| gRPC connection refused | Retry with backoff (run mode); exit with code 1 (enroll mode) |
| TLS handshake failure | Log cert details, exit with code 1 |
| Credential files missing/corrupt | Log error, skip that project, continue with others |
| Heartbeat rejected (unknown node) | Log error, remove credentials for that project, continue |
| Disk write failure (credential store) | Log error, exit with code 1 |

## 4. Security Considerations

- **Credential storage**: Private keys are written with mode `0600` (owner-only read). The credential directory is created with mode `0700`. Unix-only (Linux + macOS); Windows is out of scope for the initial release.
- **Token handling**: The enrollment token is passed via CLI argument or environment variable (`ORTHANC_ENROLL_TOKEN`). It is never logged or written to disk.
- **mTLS**: After enrollment, all gRPC calls use the project-specific client certificate. The agent verifies the control plane's certificate against the CA cert received during enrollment.
- **No secrets in logs**: Token values, private keys, and certificate contents are never logged. Only fingerprints and serial numbers are logged for diagnostics.
- **Signal handling**: The agent handles signals gracefully to avoid leaving orphaned connections on the control plane.

**Verification Impact**: N/A — de minimis exception per Constitution Principle VI. The agent is a client-only consumer of existing enrollment/heartbeat protocols; it does not alter protocol state transitions or algorithm invariants.

## 5. Operational Considerations

### 5.1 Monitoring & Observability

- **Structured logging** via `tracing` crate. Default output is human-readable (`tracing_subscriber::fmt`). JSON output enabled via `--log-format json` flag or `ORTHANC_LOG_FORMAT=json` env var.
- **Log levels**: `ERROR` for failures, `WARN` for retries, `INFO` for lifecycle events (enroll, heartbeat, shutdown), `DEBUG` for RPC payloads, `TRACE` for connection internals.
- **Metrics** (future): Prometheus endpoint is out of scope for this spec but the code should be structured to allow adding `metrics` crate later.

### 5.2 Migration Strategy

This is a greenfield Rust crate — no migration needed. The agent can be deployed alongside the existing control plane without any control-plane changes.

### 5.3 Rollback Plan

The agent is a standalone binary. Rollback = deploy previous binary version or stop the process. Enrollment records persist in the control plane database regardless of agent version.

## 6. Testing Strategy

| Level | Scope | Approach |
|---|---|---|
| **Unit** | Config parsing, credential I/O, reconnect logic | `#[tokio::test]` with mock filesystem (`tempdir`) |
| **Integration** | EnrollNode + Heartbeat against real control plane | CI-only: start control plane + PostgreSQL, run agent |
| **E2E** | Full enroll → heartbeat → drain cycle | CI-only: multi-container docker-compose |

Key test scenarios:
1. Successful enrollment stores correct PEM files on disk.
2. Enrollment with invalid token returns clear error.
3. Heartbeat loop sends at configured interval.
4. DRAIN directive triggers graceful shutdown.
5. Agent reconnects after transient network failure.
6. Agent handles multiple project enrollments concurrently.
7. Agent skips projects with corrupt/missing credentials and continues.
8. SIGTERM triggers orderly shutdown.

## 7. Open Questions

1. **Credential encryption at rest** — should private keys be encrypted with a passphrase or keyring integration? Deferred to a security hardening pass.
2. **Systemd / launchd integration** — should the agent ship with service unit files? Deferred to packaging spec.
3. **Config file vs. CLI-only** — should there be a TOML/YAML config file in addition to CLI flags? Start with CLI + env vars; add config file if complexity grows.

## 8. References

- [ADR-0002: IDL & Transport (Protobuf + gRPC)](../docs/ADR/0002-idl-transport.md)
- [Feature 026: Node-Agent Enrollment & Heartbeat (control-plane)](../specs/026-node-agent-enroll-heartbeat/spec.md)
- [Proto: NodeEnrollmentService](../proto/orthanc/enrollment/v1/node_enrollment.proto)
- [Proto: ObservabilityService](../proto/orthanc/uruk/v1/uruk_observability.proto)
- [Proto: Node Routing (internal)](../proto/orthanc/node/v1/node_routing.proto)
- [Constitution v1.0.0](../.specify/memory/constitution.md)
