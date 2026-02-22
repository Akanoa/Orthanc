# Research: Enrollment Credential Hot-Reload

**Feature**: 058-enroll-credential-reload
**Date**: 2026-02-22

## R1: Inter-Process Signaling (enroll → daemon)

**Decision**: Unix signals (SIGHUP) with PID file discovery.

**Rationale**: The node-agent already handles SIGTERM/SIGINT via `tokio::signal::unix` in `shutdown.rs`. Adding SIGHUP follows the standard Unix daemon reload convention (nginx, HAProxy, systemd services). No new crate dependency needed — `tokio::signal::unix::signal(SignalKind::hangup())` is available in the existing `tokio` dependency with `features = ["full"]`.

The `enroll` subcommand discovers the daemon PID via a PID file at `{credential_dir}/.daemon.pid`, sends SIGHUP, and ignores errors (best-effort per FR-010).

**Alternatives considered**:
- **Unix domain socket**: More flexible (can pass structured messages) but requires new IPC infrastructure, socket lifecycle management, and a new dependency or manual implementation. Overkill for a simple "reload now" notification.
- **Named pipe / FIFO**: Similar to Unix socket in complexity. Not portable to Windows.
- **Sentinel file**: Write a `.reload` marker file that the polling loop detects faster. No new infrastructure but slower than a signal (still depends on poll interval) and adds file cleanup complexity.
- **D-Bus**: Too heavy for a single-process notification. Adds a system dependency.

## R2: PID File Management

**Decision**: Daemon writes PID to `{credential_dir}/.daemon.pid` on startup; removes on graceful shutdown.

**Rationale**: Standard Unix daemon pattern. The PID file lives inside the credential directory because both `enroll` and `run` subcommands already share this path via `--credential-dir`. No new CLI flag needed.

**Details**:
- Written atomically (write to temp file, then rename) to avoid partial reads.
- Permissions: `0600` (owner read/write only) to prevent PID spoofing.
- Removed in a `Drop` guard or explicit cleanup on shutdown.
- Stale PID detection: `enroll` checks if the PID is alive before sending SIGHUP (via `kill(pid, 0)` or `/proc/{pid}/` check).

**Alternatives considered**:
- **Process name search** (`pgrep orthanc-agent`): Fragile, may match multiple instances, requires system command invocation.
- **Lock file with advisory locking**: More robust for single-instance enforcement but we explicitly allow multiple daemon scenarios (different credential dirs). PID file is simpler.

## R3: Credential Change Detection

**Decision**: Compare the set of `(project_id, enrollment.json mtime)` on each scan. Use `enrollment.json` modification time as the change marker since it is the last file written during enrollment.

**Rationale**: Modification time comparison is cheap (a single `fs::metadata()` syscall per project directory). Since `enrollment.json` is written last during enrollment (confirmed: `credential.rs` save() writes it after all PEM files), its mtime changes if and only if enrollment completed.

**Details**:
- On each scan, build `HashMap<Uuid, SystemTime>` from disk.
- Compare against the previous scan's map.
- New key → new enrollment (spawn heartbeat loop).
- Changed mtime → credential rotation (signal existing loop to reload).
- Missing key → deleted directory (ignore; handled by gRPC rejection path).

**Alternatives considered**:
- **File content hashing (SHA-256)**: More reliable (timestamps can be preserved by `cp -p`) but significantly more expensive (read + hash 4 files per project per scan). Overkill for the expected use case where files are written by our own `save()` method.
- **inotify/kqueue filesystem watcher** (`notify` crate): Reactive instead of polling. But adds a new dependency, has platform-specific edge cases (NFS, overlayfs), and the polling interval is already short enough (10-30s) that the responsiveness gap is closed by the SIGHUP signal path.

## R4: Heartbeat Loop Lifecycle Management

**Decision**: Use a per-loop `tokio::sync::watch<bool>` channel to signal credential reload. A central reconciliation loop in `run_daemon()` manages the active set.

**Rationale**: The existing shutdown pattern already uses `tokio::sync::watch` (`ShutdownSignal`). Reusing the same pattern for reload keeps the codebase consistent. The heartbeat loop checks the reload channel after each heartbeat cycle (at the `tokio::select!` boundary), then reloads from disk and reconnects.

**Details**:
- `run_daemon()` maintains `HashMap<Uuid, (JoinHandle<()>, watch::Sender<bool>)>` tracking active loops.
- On reload trigger:
  1. Scan disk via `load_all()`
  2. For each new project: spawn heartbeat loop, add to map
  3. For each changed project: send `true` on its watch channel
  4. Stale entries (project removed from disk): leave alone — the loop will naturally exit on next gRPC rejection
- Each heartbeat loop: after completing a heartbeat cycle, checks `reload_rx.has_changed()`. If true, reloads credential from disk via `CredentialStore::load()`, creates new mTLS channel, and continues.

**Alternatives considered**:
- **Kill and respawn**: Send shutdown to the loop, wait for it to exit, spawn a new one with new credentials. Simpler but causes a heartbeat gap (the control plane sees the node go offline briefly). The in-place reload avoids this.
- **mpsc channel with new credential payload**: Passing the credential through the channel avoids a disk re-read, but means the reconciliation loop reads all credential files even when just detecting changes. The watch+reload-from-disk pattern is more efficient.

## R5: Polling Interval Default

**Decision**: 30 seconds default, configurable via `--credential-poll-interval` CLI flag.

**Rationale**: The polling fallback is a safety net, not the primary detection path (SIGHUP is primary). 30 seconds balances:
- Responsiveness: acceptable worst-case delay when signal path fails.
- Overhead: a directory scan every 30s is negligible even with dozens of projects.
- Alignment: SC-001 specifies "under 30 seconds" for fallback path.

## R6: Platform Considerations

**Decision**: SIGHUP + PID file on Unix (Linux, macOS). On Windows, polling-only (no signal path).

**Rationale**: The node-agent primarily targets Linux hosts (ADR-0002). Windows support is for development/testing only. The existing codebase already uses `#[cfg(unix)]`/`#[cfg(windows)]` guards for signal handling in `shutdown.rs`. The same pattern applies here.

**Details**:
- Unix: SIGHUP handler + PID file + polling fallback.
- Windows: Polling only. `enroll` on Windows skips signal sending (logs a debug message).
- The `#[cfg]` gates keep the Windows build clean with no Unix-specific imports.
