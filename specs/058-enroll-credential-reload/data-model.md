# Data Model: Enrollment Credential Hot-Reload

**Feature**: 058-enroll-credential-reload
**Date**: 2026-02-22

## Entities

### Existing Entities (no schema changes)

#### ProjectCredential
Represents a node's enrollment into a single project. Loaded from disk.

| Field | Type | Source |
|-------|------|--------|
| metadata | EnrollmentMetadata | `enrollment.json` |
| client_cert_pem | bytes | `client-cert.pem` |
| client_key_pem | bytes | `client-key.pem` |
| ca_cert_pem | bytes | `ca-cert.pem` |

#### EnrollmentMetadata
JSON metadata written as the last file during enrollment.

| Field | Type | Description |
|-------|------|-------------|
| node_id | UUID | Assigned by control plane |
| project_id | UUID | Project this enrollment belongs to |
| enrolled_at | DateTime (UTC) | When enrollment occurred |
| control_plane_url | String | Control plane URL used during enrollment |

### New Entities

#### CredentialSnapshot
In-memory snapshot of the credential directory state at a point in time. Used for change detection.

| Field | Type | Description |
|-------|------|-------------|
| entries | HashMap<Uuid, SystemTime> | Map of project_id → `enrollment.json` modification time |

**Operations**:
- `scan(credential_dir) → CredentialSnapshot`: Reads directory, collects valid UUID subdirectories with their `enrollment.json` mtime.
- `diff(old, new) → CredentialDiff`: Computes added, changed, and removed project IDs.

#### CredentialDiff
Result of comparing two snapshots.

| Field | Type | Description |
|-------|------|-------------|
| added | Vec<Uuid> | New project directories (not in previous snapshot) |
| changed | Vec<Uuid> | Existing projects with updated `enrollment.json` mtime |
| removed | Vec<Uuid> | Projects present before but now missing (informational only) |

#### ActiveLoop
Tracking entry for a running heartbeat loop.

| Field | Type | Description |
|-------|------|-------------|
| project_id | Uuid | The project this loop serves |
| join_handle | JoinHandle<()> | Tokio task handle for the loop |
| reload_tx | watch::Sender<bool> | Channel to signal credential reload |

#### PidFile
Daemon PID file for inter-process signaling.

| Attribute | Value |
|-----------|-------|
| Location | `{credential_dir}/.daemon.pid` |
| Content | ASCII decimal PID, newline-terminated |
| Permissions | `0600` (Unix) |
| Lifecycle | Created on daemon start, removed on graceful shutdown |

## State Transitions

### Heartbeat Loop States (extended)

```
                                ┌──────────────┐
                                │   SPAWNED    │
                                └──────┬───────┘
                                       │ initial connect
                                       ▼
                     ┌─────────► HEARTBEATING ◄────────────┐
                     │              │    │                  │
                     │   (reload    │    │  (transient      │
                     │    signal)   │    │   error)         │
                     │              ▼    │                  │
                     │         RELOADING │                  │
                     │          │        │                  │
                     │          │ load   ▼                  │
                     │          │ new  RECONNECTING ────────┘
                     │          │ creds   │
                     │          │         │ (max retries)
                     │          ▼         ▼
                     └──── RECONNECTING  DISCONNECTED
                           (new creds)      │
                                            │ (exit loop)
                                            ▼
                                         EXITED
```

New states:
- **RELOADING**: Entered when reload signal received after completing current heartbeat cycle. Reads fresh credentials from disk, creates new mTLS channel, transitions to RECONNECTING with new credentials.

### Credential Watcher States

```
  IDLE ──(SIGHUP or poll timer)──► SCANNING ──(diff)──► RECONCILING ──► IDLE
                                      │                      │
                                      │ (no changes)         │ (spawn/reload/log)
                                      └──────────────────────┘
```

## File System Layout (unchanged)

```
~/.orthanc/credentials/
├── .daemon.pid                    ← NEW: daemon PID file
├── {project-uuid-1}/
│   ├── enrollment.json
│   ├── client-cert.pem
│   ├── client-key.pem
│   └── ca-cert.pem
└── {project-uuid-2}/
    └── ...
```
