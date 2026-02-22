# Credential Hot-Reload and Live Enrollment

This document describes how the node-agent daemon detects new or rotated enrollment credentials at runtime and dynamically reconciles its active heartbeat connections without requiring a restart. It covers the inter-process signaling mechanism, the credential watcher, and the reconciliation loop that ties them together.

---

## Problem

Before this mechanism, the node-agent daemon loaded credentials once at startup via `CredentialStore::load_all()` and never re-checked the credential directory. If an operator enrolled the node into a new project while the daemon was running, the daemon would not discover the new credentials until it was restarted -- disrupting existing heartbeat connections to other projects in the process.

---

## Architecture Overview

The solution introduces two cooperating detection paths -- a fast signal path for same-host enrollment and a periodic polling path as a universal fallback -- feeding into a reconciliation loop that manages heartbeat loop lifecycles.

```
+--------------------------------------------------------------+
|                       run_daemon()                            |
|                                                               |
|  +--------------+    +------------------------------------+   |
|  |  PID File    |    |    Credential Watcher              |   |
|  |  (pid.rs)    |    |    (watcher.rs)                    |   |
|  |              |    |                                    |   |
|  |  Write on    |    |  +-----------+   +-------------+  |   |
|  |  startup     |    |  | SIGHUP    |   | Poll Timer  |  |   |
|  |  Remove on   |    |  | handler   |   | (30s default)|  |   |
|  |  shutdown    |    |  +-----+-----+   +------+------+  |   |
|  +--------------+    |        |                |          |   |
|                      |        +--------+-------+          |   |
|                      |                 v                   |   |
|                      |          scan_credentials()         |   |
|                      |                 |                   |   |
|                      |                 v                   |   |
|                      |          diff(old, new)             |   |
|                      |                 |                   |   |
|                      |       +---------+---------+         |   |
|                      |       v         v         v         |   |
|                      |     added    changed   removed      |   |
|                      |       |         |      (logged)     |   |
|                      |       v         v                   |   |
|                      |     spawn    signal                 |   |
|                      |     new      reload                 |   |
|                      |     loop     channel                |   |
|                      +------------------------------------+   |
|                                                               |
|  Active Heartbeat Loops                                       |
|  +-----------------------------------------------------------+
|  |  HashMap<Uuid, ActiveLoop>                                 |
|  |                                                            |
|  |  project-A --> heartbeat_loop(reload_rx, shutdown_rx)      |
|  |  project-B --> heartbeat_loop(reload_rx, shutdown_rx)      |
|  |  project-C --> heartbeat_loop(reload_rx, shutdown_rx)      |
|  +-----------------------------------------------------------+
+--------------------------------------------------------------+

+--------------------------------------------------------------+
|                   enroll (separate process)                    |
|                                                               |
|  1. Call EnrollNode RPC                                       |
|  2. credential_store.save(...)                                |
|  3. pid::signal_daemon(credential_dir)  <-- best-effort       |
+--------------------------------------------------------------+
```

---

## Detection Paths

### Path 1: SIGHUP Signal (Fast)

When the `enroll` subcommand finishes writing credentials, it reads the daemon's PID file and sends `SIGHUP`. The daemon's signal handler forwards this to the credential watcher, which immediately re-scans the credential directory. Detection latency is under 1 second.

This path requires both processes to share the same credential directory on the same host -- the normal deployment model.

### Path 2: Periodic Polling (Fallback)

The credential watcher also runs a configurable poll timer (default: 30 seconds). On each tick, it scans the credential directory and diffs against its last known state. This catches any changes that the signal path missed -- for example, if the daemon PID was unknown, the signal failed, or the enrollment happened on a different host writing to a shared filesystem.

### Coalescing

The SIGHUP channel uses a bounded capacity of 1. If multiple signals arrive before the watcher processes one, extras are silently dropped. This is intentional -- a single scan after the last write captures all accumulated changes.

---

## Inter-Process Communication: The PID File

The daemon and the enrollment process communicate through a PID file at `{credential_dir}/.daemon.pid`.

### Lifecycle

1. **Daemon start**: `PidGuard::write()` atomically creates `.daemon.pid` (write to temp file, then rename) with `0600` permissions on Unix.
2. **Enrollment**: After `credential_store.save()`, `PidFile::signal_daemon()` reads the PID file, validates the process is alive (`kill -0`), and sends `SIGHUP`.
3. **Daemon shutdown**: The `PidGuard` RAII wrapper removes the PID file when dropped.

### Safety Properties

| Property | Mechanism |
|---|---|
| No stale PID signals | `kill(pid, 0)` checks process liveness before sending SIGHUP |
| Enrollment never blocks | Signal delivery is best-effort; enrollment succeeds regardless |
| No unauthorized signals | PID file has `0600` permissions (owner-only read/write) |
| Atomic writes | Temp file + rename prevents reading a half-written PID |
| Automatic cleanup | `PidGuard` Drop trait removes the file on graceful shutdown |

### Platform Behavior

| Platform | Signal | Fallback |
|---|---|---|
| Linux | `SIGHUP` via `libc::kill()` | Poll timer |
| macOS | `SIGHUP` via `libc::kill()` | Poll timer |
| Windows | Skipped (logged at debug) | Poll timer only |

---

## Credential Change Detection

### The Credential Snapshot

A `CredentialSnapshot` is an in-memory map of `project_id -> enrollment.json mtime` for all complete credential directories at a point in time.

```rust
struct CredentialSnapshot {
    entries: HashMap<Uuid, SystemTime>,  // project_id -> enrollment.json mtime
}
```

**Why `enrollment.json` mtime?** The `save()` function writes files in a fixed order: `client-cert.pem`, `client-key.pem`, `ca-cert.pem`, `enrollment.json` (last). The mtime of `enrollment.json` therefore serves as a natural "commit marker" -- if it exists and its mtime has changed, the credential set was fully written.

### Scanning Rules

When scanning the credential directory, the watcher applies these filters:

1. **Must be a directory** -- regular files are skipped.
2. **Directory name must be a valid UUID** -- non-UUID names are skipped silently.
3. **Must be complete** -- all 4 required files must exist: `client-cert.pem`, `client-key.pem`, `ca-cert.pem`, `enrollment.json`. Incomplete directories are skipped with a debug log.
4. **mtime must be readable** -- directories where `enrollment.json` metadata cannot be read are skipped.

If the credential directory itself does not exist (e.g., the daemon started before any enrollment), the scan returns an empty snapshot and continues -- the next scan picks up the directory once it appears.

### Diffing

Comparing two snapshots produces a `CredentialDiff`:

| Field | Meaning |
|---|---|
| `added: Vec<Uuid>` | Projects in the new snapshot but not the old |
| `changed: Vec<Uuid>` | Projects in both snapshots but with different `enrollment.json` mtime |
| `removed: Vec<Uuid>` | Projects in the old snapshot but not the new (informational only) |

---

## Reconciliation Loop

The daemon's `run_daemon()` function runs a `tokio::select!` reconciliation loop that reacts to three event sources:

```rust
loop {
    tokio::select! {
        // (a) Credential watcher detected changes
        Some(diff) = diff_rx.recv() => {
            reconcile_diff(diff, ...);
        }
        // (b) A heartbeat loop exited on its own
        result = join_set.join_next(), if !join_set.is_empty() => {
            active_loops.remove(&project_id);
        }
        // (c) Shutdown signal (SIGTERM/SIGINT)
        _ = shutdown.recv() => {
            break;
        }
    }
}
```

### Reconciliation Actions

| Diff type | Action |
|---|---|
| **Added** | Load credential from disk, spawn a new `heartbeat_loop` with a fresh `watch::Receiver<bool>` reload channel, insert into `active_loops` HashMap |
| **Changed** | Look up the project in `active_loops`, send `true` on its `reload_tx` watch channel. No new loop is spawned (prevents duplicates) |
| **Removed** | Log at debug level. No loop is stopped -- decommission is handled by the control plane via heartbeat directives |

---

## Flow 1: Enrolling a New Project on a Running Daemon

```mermaid
sequenceDiagram
    participant Op as Operator
    participant Enroll as orthanc-agent enroll
    participant CP as Control Plane
    participant FS as Filesystem
    participant Daemon as orthanc-agent run
    participant Watcher as CredentialWatcher

    Op->>Enroll: orthanc-agent enroll --token ...
    Enroll->>CP: EnrollNodeRequest (gRPC-Web)
    CP-->>Enroll: EnrollNodeResponse (cert, key, ca, metadata)
    Enroll->>FS: write client-cert.pem
    Enroll->>FS: write client-key.pem
    Enroll->>FS: write ca-cert.pem
    Enroll->>FS: write enrollment.json (last)
    Enroll->>FS: read .daemon.pid
    Enroll->>Daemon: SIGHUP (kill -HUP <pid>)
    Note over Enroll: best-effort; enrollment<br/>succeeds regardless
    Daemon->>Watcher: SIGHUP forwarded via mpsc channel
    Watcher->>FS: scan credential directory
    Watcher->>Watcher: diff(old_snapshot, new_snapshot)
    Note over Watcher: new project_id in added list
    Watcher->>Daemon: send CredentialDiff via channel
    Daemon->>FS: CredentialStore::load(project_id)
    Daemon->>Daemon: spawn heartbeat_loop(credential, reload_rx)
    Daemon->>CP: HeartbeatRequest (mTLS, new project)
    CP-->>Daemon: HeartbeatResponse (acknowledged)
```

**Timing**: With the signal path, the new heartbeat loop starts within ~1 second of enrollment completing. If the signal is missed, the poll timer catches it within at most 30 seconds (configurable via `--credential-poll-interval`).

---

## Flow 2: Credential Rotation (Re-Enrollment)

When an operator re-enrolls into an already-active project, the credential files are overwritten with new certificates. The daemon detects this as a "changed" entry (different `enrollment.json` mtime) and hot-swaps the credentials in the existing heartbeat loop without creating a duplicate.

```mermaid
sequenceDiagram
    participant Op as Operator
    participant Enroll as orthanc-agent enroll
    participant CP as Control Plane
    participant FS as Filesystem
    participant Daemon as orthanc-agent run
    participant Loop as heartbeat_loop (project A)

    Note over Loop: heartbeating with cert C1

    Op->>Enroll: orthanc-agent enroll --token <new>
    Enroll->>CP: EnrollNodeRequest
    CP-->>Enroll: EnrollNodeResponse (new cert C2)
    Enroll->>FS: rotate existing files to .bak
    Enroll->>FS: write new cert C2 files
    Enroll->>Daemon: SIGHUP

    Daemon->>Daemon: scan + diff -> project A in "changed" list
    Daemon->>Loop: reload_tx.send(true) via watch channel

    Note over Loop: finishes current heartbeat cycle

    Loop->>FS: CredentialStore::load(project_id)
    Loop->>Loop: create_mtls_channel(new_credential)
    Loop->>Loop: replace ObservabilityServiceClient

    Note over Loop: heartbeating with cert C2
    Loop->>CP: HeartbeatRequest (mTLS, cert C2)
    CP-->>Loop: HeartbeatResponse (acknowledged)
```

### Key Properties

- **No duplicate loops**: The reconciliation logic sends a reload signal to the existing loop rather than spawning a new one.
- **No heartbeat gap**: The loop finishes its current request-response cycle before reloading. The next heartbeat uses the new credentials immediately.
- **Graceful fallback**: If reloading fails (e.g., new cert is corrupt), the loop logs an error and continues with the old credentials.

---

## Flow 3: Incomplete Credential Safety

During enrollment, credential files are written sequentially. If the daemon's watcher fires mid-write (via poll timer or an early signal), incomplete directories are safely skipped.

```
Timeline:

  t=0   enroll writes client-cert.pem
  t=1   enroll writes client-key.pem
  t=2   *** poll timer fires ***
         scan() finds 2 of 4 files -> is_complete() = false -> skipped
  t=3   enroll writes ca-cert.pem
  t=4   enroll writes enrollment.json (last)
  t=5   enroll sends SIGHUP
         scan() finds 4 of 4 files -> is_complete() = true -> detected as added
```

The `is_complete()` check requires all four files to exist:

```rust
const REQUIRED_FILES: [&str; 4] = [
    "client-cert.pem",
    "client-key.pem",
    "ca-cert.pem",
    "enrollment.json",
];

fn is_complete(project_dir: &Path) -> bool {
    REQUIRED_FILES.iter().all(|f| project_dir.join(f).exists())
}
```

This is the same check applied on both signal-triggered and poll-triggered scans, satisfying the requirement that detection always validates completeness regardless of trigger source.

---

## Filesystem Layout

```
~/.orthanc/credentials/
├── .daemon.pid                    <- daemon PID file (created/removed automatically)
├── {project-uuid-1}/
│   ├── enrollment.json            <- written last; mtime = change marker
│   ├── client-cert.pem
│   ├── client-key.pem
│   └── ca-cert.pem
├── {project-uuid-2}/
│   ├── enrollment.json
│   ├── client-cert.pem
│   ├── client-key.pem
│   ├── ca-cert.pem
│   ├── client-cert.pem.bak       <- rotated files from previous enrollment
│   ├── client-key.pem.bak
│   ├── ca-cert.pem.bak
│   └── enrollment.json.bak
└── ...
```

---

## Internal Channel Architecture

The daemon uses several tokio channels to coordinate its async tasks:

```
                   OS Signal
                      |
                      v
              +---------------+
              | SIGHUP handler|   tokio::signal::unix::SignalKind::hangup()
              | (shutdown.rs) |
              +-------+-------+
                      |
                mpsc::channel(1)     bounded(1) = coalescing
                      |
                      v
              +---------------+
              | Credential    |
              | Watcher       |   also woken by poll timer
              | (watcher.rs)  |
              +-------+-------+
                      |
               mpsc::channel(8)     CredentialDiff
                      |
                      v
              +---------------+
              | Reconciliation|
              | Loop          |   run_daemon() select! loop
              | (heartbeat.rs)|
              +--+----+----+--+
                 |    |    |
      +----------+    |    +----------+
      |               |               |
      v               v               v
 +---------+    +---------+    +---------+
 | Loop A  |    | Loop B  |    | Loop C  |   heartbeat_loop() per project
 +---------+    +---------+    +---------+
      ^               ^               ^
      |               |               |
 watch::channel   watch::channel  watch::channel
 (reload signal)  (reload signal) (reload signal)
```

| Channel | Type | Capacity | Purpose |
|---|---|---|---|
| SIGHUP -> Watcher | `mpsc::channel(1)` | 1 | Coalesced reload trigger |
| Watcher -> Reconciler | `mpsc::channel(8)` | 8 | Credential diffs |
| Reconciler -> each Loop | `watch::channel(bool)` | 1 (latest) | Per-project reload signal |
| Shutdown coordinator | `watch::channel(bool)` | 1 (latest) | Global shutdown broadcast |

---

## Configuration

| Flag | Env Var | Default | Description |
|---|---|---|---|
| `--credential-poll-interval` | `ORTHANC_CREDENTIAL_POLL_INTERVAL` | `30` | Polling interval in seconds for credential directory scanning |
| `--credential-dir` | `ORTHANC_CREDENTIAL_DIR` | `~/.orthanc/credentials` | Shared credential directory (used by both `enroll` and `run`) |

The signal path has no configuration -- it is always active on Unix and always disabled on Windows.

---

## Startup Sequence

```
run_daemon()
    |
    +--> PidGuard::write()           write .daemon.pid
    +--> start health server         HTTP liveness endpoint
    +--> CredentialStore::load_all() initial credential load
    +--> spawn heartbeat loops       one per existing credential
    +--> reload_signal()             register SIGHUP handler
    +--> CredentialWatcher::new()    take initial snapshot
    +--> spawn watcher task          SIGHUP + poll timer
    +--> spawn signal handler task   SIGTERM/SIGINT -> shutdown
    +--> reconciliation loop         select! on diff/exit/shutdown
         ...
    +--> (shutdown) drain loops      wait for all heartbeat loops
    +--> (shutdown) stop health      wait for health server
    +--> PidGuard dropped            remove .daemon.pid
```

---

## Related Documents

- [03-mtls-and-transport-security.md](03-mtls-and-transport-security.md) -- Certificate hierarchy, enrollment flow, mTLS handshake
- [04-node-health.md](04-node-health.md) -- Heartbeat protocol, staleness detection, directive processing
- [ADR-0017](../ADR/0017-node-enrollment.md) -- Node enrollment protocol and token lifecycle
- [ADR-0018](../ADR/0018-node-comms.md) -- Node-to-control-plane communication
