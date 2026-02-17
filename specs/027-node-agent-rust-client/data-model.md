# Data Model: 027 — Node Agent Rust Client

The node agent stores **no database state**. All persistent data lives on the
local filesystem as credential files and a JSON metadata file per project.

## Entities

### ProjectCredential (on-disk, per project)

Represents a stored enrollment for one project. Corresponds to the directory
`$ORTHANC_CREDENTIAL_DIR/<project_id>/`.

| Field | Type | Source | File |
|-------|------|--------|------|
| project_id | UUID | `EnrollNodeResponse.project_id` | directory name |
| node_id | UUID | `EnrollNodeResponse.node_id` | `enrollment.json` |
| control_plane_url | String | CLI arg at enrollment time | `enrollment.json` |
| enrolled_at | DateTime (ISO 8601) | Agent local time | `enrollment.json` |
| client_certificate | PEM bytes | `EnrollNodeResponse.client_certificate` | `client-cert.pem` |
| client_private_key | PEM bytes | `EnrollNodeResponse.client_private_key` | `client-key.pem` |
| ca_certificate | PEM bytes | `EnrollNodeResponse.ca_certificate` | `ca-cert.pem` |

**Validation rules**:
- `project_id` must be a valid UUID (directory name)
- All three PEM files must exist and be valid PEM-encoded
- `enrollment.json` must parse as valid JSON with required fields
- `client-key.pem` must have unix mode `0600`

**Lifecycle**:
```
(not enrolled) --[enroll]--> STORED --[re-enroll]--> STORED (overwrite + .bak)
                                    --[heartbeat reject]--> REMOVED
```

### ProjectConnection (in-memory, per project)

Runtime state for an active connection to the control plane for a single project.

| Field | Type | Description |
|-------|------|-------------|
| project_id | UUID | From `enrollment.json` |
| node_id | UUID | From `enrollment.json` |
| control_plane_url | String | Resolved via precedence (env > CLI > json) |
| channel | tonic::Channel | gRPC channel with mTLS |
| status | ConnectionStatus | CONNECTED / RECONNECTING / DRAINING / DISCONNECTED |
| last_heartbeat_sent | Option\<Instant\> | When last heartbeat was sent |
| last_heartbeat_ack | Option\<Instant\> | When last ack was received |
| retry_count | u32 | Consecutive failed attempts (reset on success) |

**State transitions**:
```
                    connect()
  DISCONNECTED ──────────────► CONNECTED
       ▲                          │
       │                          │ gRPC failure
       │                          ▼
       │                     RECONNECTING ──► CONNECTED (on success)
       │                          │
       │                          │ shutdown signal
       │                          ▼
       └──────────────────── DISCONNECTED

  CONNECTED ──[DRAIN/UNENROLL directive]──► DRAINING ──► DISCONNECTED
```

### AgentConfig (in-memory, parsed once)

| Field | Type | Source | Default |
|-------|------|--------|---------|
| credential_dir | PathBuf | `--credential-dir` or `ORTHANC_CREDENTIAL_DIR` | `~/.orthanc/credentials` |
| control_plane_url | Option\<String\> | `--control-plane-url` or `ORTHANC_CONTROL_PLANE_URL` | None (falls back to enrollment.json) |
| heartbeat_interval | Duration | `--heartbeat-interval` | 10s |
| log_level | String | `--log-level` or `RUST_LOG` | `info` |
| hostname | String | `--hostname` | `gethostname()` |

## Relationships

```
AgentConfig (1) ──loads──► (0..*) ProjectCredential
                                     │
                                     │ creates
                                     ▼
                              ProjectConnection (1:1)
                                     │
                                     │ uses
                                     ▼
                              tonic::Channel (mTLS)
```

## Serialization

### enrollment.json (serde_json)

```rust
#[derive(Serialize, Deserialize)]
struct EnrollmentMetadata {
    node_id: Uuid,
    project_id: Uuid,
    enrolled_at: DateTime<Utc>,
    control_plane_url: String,
}
```

### PEM files

Raw bytes written/read via `std::fs::read` / `std::fs::write`.
Passed to `tonic::transport::Certificate::from_pem()` and
`tonic::transport::Identity::from_pem()` without further parsing.
