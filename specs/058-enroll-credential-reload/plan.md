# Implementation Plan: Enrollment Credential Hot-Reload

**Branch**: `058-enroll-credential-reload` | **Date**: 2026-02-22 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/058-enroll-credential-reload/spec.md`

## Summary

The node-agent daemon currently loads credentials once at startup and never re-checks. When an operator enrolls the node into a new project via `orthanc-agent enroll`, the daemon is unaware of the new credentials and won't create a gRPC heartbeat pipe to the control plane until restarted.

This feature adds a credential watcher to the daemon that detects new or changed credentials via two paths: (1) a SIGHUP signal sent by the `enroll` subcommand for near-instant detection, and (2) periodic directory polling as a fallback. The daemon reconciles the on-disk credential set with its active heartbeat loops — spawning new loops, hot-swapping rotated credentials, and logging all transitions.

## Technical Context

**Language/Version**: Rust stable (node-agent only — no control-plane changes)
**Primary Dependencies**: tokio 1.x (async runtime, signals, channels), tonic 0.14 (gRPC), clap 4 (CLI)
**Storage**: Filesystem (`~/.orthanc/credentials/` directory tree, PID file)
**Testing**: `cargo test` (unit tests), integration tests with temp directories
**Target Platform**: Linux (primary), macOS (secondary), Windows (polling-only, dev/test)
**Project Type**: Single Rust crate (`node-agent/`)
**Performance Goals**: Signal-path detection within 1 second; polling-path within configured interval (default 30s)
**Constraints**: No new crate dependencies required; reuses existing tokio signal infrastructure
**Scale/Scope**: ~6 modified files, ~2 new files (`watcher.rs`, `pid.rs`), ~400 lines of new code

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained node-agent feature. Compiles, testable, and demonstrable in isolation. No dependency on unimplemented features. |
| II. Contract-First Design | PASS | No boundary changes. The gRPC protocol (heartbeat, enrollment RPCs) is unchanged. The IPC mechanism (SIGHUP + PID file) is internal to the node-agent binary. No new REST endpoints. |
| III. Security by Default | PASS | PID file written with `0600` permissions. Credential file permissions preserved (0600/0700). SIGHUP handler only triggers a credential directory scan — no arbitrary code execution. No secrets in logs. |
| IV. Technology Agnosticism | PASS | Uses standard Unix signals and filesystem operations. No new external dependencies. Platform-gated (`#[cfg(unix)]`/`#[cfg(windows)]`) for portability. |
| V. Distributed Resilience | PASS | Polling fallback ensures detection even if signal path fails. Heartbeat loop reconnection uses existing exponential backoff. No single-point-of-failure introduced. |
| VI. Formal Verification | PASS (de minimis) | No distributed protocol state transitions changed. The heartbeat protocol with the control plane is unmodified. The new coordination is local (single host, single process) and deterministic (scan → diff → reconcile). |

**Post-Phase-1 re-check**: All gates still PASS. No design decisions introduced boundary changes or new distributed protocols.

## Project Structure

### Documentation (this feature)

```text
specs/058-enroll-credential-reload/
├── spec.md              # Feature specification
├── plan.md              # This file
├── research.md          # Phase 0: research decisions
├── data-model.md        # Phase 1: data model
├── quickstart.md        # Phase 1: usage guide
└── checklists/
    └── requirements.md  # Spec quality checklist
```

### Source Code (repository root)

```text
node-agent/src/
├── main.rs              # MODIFY: add --credential-poll-interval CLI arg
├── config.rs            # MODIFY: add credential_poll_interval field to AgentConfig
├── credential.rs        # MODIFY: add scan(), diff(), is_complete() methods
├── heartbeat.rs         # MODIFY: refactor run_daemon() for reconciliation loop, add reload channel to heartbeat_loop()
├── shutdown.rs          # MODIFY: add SIGHUP handler (Unix only)
├── watcher.rs           # NEW: CredentialWatcher (scan, diff, reconcile logic)
├── pid.rs               # NEW: PidFile (write, read, cleanup, signal sending)
├── connection.rs        # NO CHANGES
├── enrollment.rs        # MODIFY: call pid::signal_daemon() after save()
└── health.rs            # NO CHANGES

node-agent/src/
└── tests/               # Unit tests inline (Rust convention: #[cfg(test)] mod tests)
```

**Structure Decision**: Single Rust crate, following existing project layout. New modules (`watcher.rs`, `pid.rs`) added alongside existing modules. No new crates or workspace changes.

## Design

### Component Overview

```
┌─────────────────────────────────────────────────────────────┐
│                     run_daemon()                            │
│                                                             │
│  ┌──────────────┐    ┌──────────────────────────────────┐   │
│  │  PID File    │    │    Credential Watcher            │   │
│  │  (pid.rs)    │    │    (watcher.rs)                  │   │
│  │              │    │                                  │   │
│  │  Write on    │    │  ┌─────────┐   ┌─────────────┐  │   │
│  │  startup     │    │  │ SIGHUP  │   │ Poll Timer  │  │   │
│  │  Remove on   │    │  │ handler │   │ (30s default)│  │   │
│  │  shutdown    │    │  └────┬────┘   └──────┬──────┘  │   │
│  └──────────────┘    │       │               │         │   │
│                      │       └───────┬───────┘         │   │
│                      │               ▼                 │   │
│                      │         scan_credentials()      │   │
│                      │               │                 │   │
│                      │               ▼                 │   │
│                      │        diff(old, new)           │   │
│                      │               │                 │   │
│                      │     ┌─────────┼─────────┐       │   │
│                      │     ▼         ▼         ▼       │   │
│                      │   added    changed   (removed)  │   │
│                      │     │         │       (ignored)  │   │
│                      │     ▼         ▼                  │   │
│                      │   spawn    signal                │   │
│                      │   new      reload                │   │
│                      │   loop     channel               │   │
│                      └──────────────────────────────────┘   │
│                                                             │
│  Active Heartbeat Loops                                     │
│  ┌───────────────────────────────────────────────────────┐  │
│  │  HashMap<Uuid, ActiveLoop>                            │  │
│  │                                                       │  │
│  │  project-A ─► heartbeat_loop(reload_rx, shutdown_rx)  │  │
│  │  project-B ─► heartbeat_loop(reload_rx, shutdown_rx)  │  │
│  │  project-C ─► heartbeat_loop(reload_rx, shutdown_rx)  │  │
│  └───────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────────┐
│                     enroll (separate process)               │
│                                                             │
│  1. Call EnrollNode RPC                                     │
│  2. credential_store.save(...)                              │
│  3. pid::signal_daemon(credential_dir)  ← NEW (best-effort)│
└─────────────────────────────────────────────────────────────┘
```

### Key Design Decisions

1. **SIGHUP + PID file**: Standard Unix daemon reload pattern. No new dependencies. `tokio::signal::unix::signal(SignalKind::hangup())` is already available via `tokio = { features = ["full"] }`.

2. **`enrollment.json` mtime as change marker**: Since `save()` writes `enrollment.json` last, its modification time serves as a reliable "enrollment complete" signal. Only one `fs::metadata()` call per project per scan.

3. **Per-loop `watch<bool>` for reload**: Reuses the same channel pattern as `ShutdownSignal`. The heartbeat loop checks `reload_rx.has_changed()` after each heartbeat cycle and reloads from disk if flagged.

4. **Reconciliation in `run_daemon()`**: The main function transitions from a linear "spawn all + wait" pattern to a reconciliation loop that processes both reload triggers and shutdown signals via `tokio::select!`.

### Modified Function Signatures

**`heartbeat_loop()`** — gains a reload receiver:
```rust
async fn heartbeat_loop(
    credential: ProjectCredential,
    control_plane_url: String,
    interval: Duration,
    mut shutdown: ShutdownSignal,
    mut reload: watch::Receiver<bool>,  // ← NEW
    credential_store: &CredentialStore,
)
```

**`run_daemon()`** — becomes a reconciliation loop:
```rust
pub async fn run_daemon(config: AgentConfig) -> Result<(), String> {
    // 1. Write PID file
    // 2. Initial credential load
    // 3. Spawn initial heartbeat loops → HashMap<Uuid, ActiveLoop>
    // 4. Create reload trigger channel (SIGHUP + poll timer → mpsc)
    // 5. Reconciliation loop:
    //    select! {
    //       reload_trigger => scan, diff, reconcile
    //       shutdown_signal => break
    //       join_set.join_next() => handle exited loops
    //    }
    // 6. Cleanup PID file
}
```

### Security Considerations

- **PID file permissions**: `0600` — only the daemon owner can read/write. Prevents unauthorized signal sending.
- **SIGHUP handler scope**: Only triggers a credential directory scan. No arbitrary command execution or configuration reload.
- **Credential file permissions preserved**: The watcher reads files using the same `CredentialStore::load()` path, which already handles permission validation.
- **No new network surface**: No new ports, sockets, or endpoints. The IPC is via kernel signals (zero network exposure).
- **Stale PID safety**: Before sending SIGHUP, `enroll` validates the PID is alive (kill-0 check). On Linux, process recycling is sufficiently unlikely for short-lived PID files, and SIGHUP to a wrong process is non-destructive (default handler terminates, but most daemons handle or ignore it).

## Complexity Tracking

No constitution violations to justify. All gates pass.
