# Quickstart: Enrollment Credential Hot-Reload

**Feature**: 058-enroll-credential-reload
**Date**: 2026-02-22

## What This Feature Does

Today, enrolling a node into a project while the node-agent daemon is running requires a daemon restart to pick up the new credentials. This feature makes the daemon automatically detect new or rotated credentials and start heartbeating to new projects without any restart.

## How It Works

Two detection paths work together:

1. **Signal path (fast)**: After writing credentials, the `enroll` subcommand sends SIGHUP to the running daemon. The daemon immediately scans the credential directory and starts a heartbeat loop for the new project. Detection is near-instant.

2. **Polling path (fallback)**: The daemon periodically scans the credential directory (default: every 30 seconds). If the signal was missed (daemon PID unknown, different host, etc.), the next poll cycle picks up the new credentials.

## Usage

### Enrolling a new project on a running node

```bash
# Terminal 1: daemon already running
orthanc-agent run --credential-dir ~/.orthanc/credentials

# Terminal 2: enroll into a new project
orthanc-agent enroll \
  --control-plane-url https://cp.example.com \
  --token <TOKEN> \
  --credential-dir ~/.orthanc/credentials

# The daemon in Terminal 1 automatically detects the new enrollment
# and starts heartbeating to the new project. No restart needed.
```

### Configuring the polling interval

```bash
orthanc-agent run \
  --credential-dir ~/.orthanc/credentials \
  --credential-poll-interval 15  # seconds (default: 30)
```

### Re-enrolling for credential rotation

```bash
# Same command as initial enrollment. The daemon detects the
# credential change, finishes the current heartbeat cycle,
# then reconnects with the new certificates.
orthanc-agent enroll \
  --control-plane-url https://cp.example.com \
  --token <NEW_TOKEN> \
  --credential-dir ~/.orthanc/credentials
```

## What Changed

| Component | Change |
|-----------|--------|
| `run` subcommand | Writes PID file, registers SIGHUP handler, runs credential watcher loop |
| `enroll` subcommand | After saving credentials, reads PID file and sends SIGHUP (best-effort) |
| Heartbeat loop | Now accepts a reload signal; can hot-swap credentials mid-operation |
| Credential store | New `scan()` and `diff()` methods for change detection |

## Verification

After enrolling a new project, check the daemon logs for:

```
INFO credential watcher: new enrollment detected, project_id=<UUID>
INFO heartbeat: starting heartbeat loop, project_id=<UUID>
```

After re-enrolling, check for:

```
INFO credential watcher: credential change detected, project_id=<UUID>
INFO heartbeat: reloading credentials, project_id=<UUID>
```
