# Data Model: Agent Git Workspace Provisioning

**Feature**: 076-agent-git-workspace

## Entities

### GitWorkspace (Node Agent — in-memory)

An isolated git clone bound to a Uruk. Not persisted to database — exists only in node agent memory and filesystem.

| Field | Type | Description |
|-------|------|-------------|
| uruk_id | String | Uruk this workspace belongs to |
| project_id | String (UUID) | Project scope |
| repository_url | String | Git repository URL |
| branch | String | Currently checked-out branch |
| clone_depth | u32 | 0 = full, 1 = shallow |
| workspace_path | PathBuf | Absolute path to the cloned directory |
| state | WorkspaceState | UNPROVISIONED → CLONING → READY |

**State transitions**:
```
UNPROVISIONED ──(git_read invoked)──► CLONING ──(clone success)──► READY
                                         │                           │
                                         ▼                           ▼
                                       FAILED              (fetch + checkout on branch change)
                                                                     │
                                                                     ▼
                                                                   READY
```

**Lifecycle**: Created on first git operation, destroyed when Uruk exits.

### CredentialLease (Node Agent — in-memory)

In-memory credential held in the broker. Never persisted.

| Field | Type | Description |
|-------|------|-------------|
| uruk_id | String | Uruk this credential is bound to |
| task_id | String (UUID) | Task correlation |
| fencing_token | u64 | Validates lease is for current assignment |
| repository_url | String | Git repository URL this authenticates |
| credential_type | Enum (HTTPS) | Only HTTPS in this feature |
| username | SecretString | HTTPS username (zeroized on drop) |
| token | SecretString | HTTPS token/PAT (zeroized on drop) |
| provisioned_at | Timestamp | When received from control plane |
| expires_at | Option\<Timestamp\> | When credential becomes invalid |
| state | LeaseState | ACTIVE, RENEWING, WIPED |

**State transitions**:
```
──(FetchProjectCredentials)──► ACTIVE ◄──(RenewCredentials success)──
                                  │
                    ┌─────────────┼─────────────┐
                    │             │             │
               drain/wipe   task complete   401/403
                    │             │             │
                    ▼             ▼             ▼
                  WIPED        WIPED       RENEWING
                                               │
                                               ▼
                                            ACTIVE (fresh credential)
```

**Key constraint**: `(uruk_id, repository_url)` is the unique key. One credential per Uruk per repository.

### CredentialBroker (Node Agent — singleton)

The in-memory credential store and IPC server. One per node agent process.

| Field | Type | Description |
|-------|------|-------------|
| leases | HashMap\<(String, String), CredentialLease\> | Keyed by (uruk_id, repo_url) |
| ipc_endpoints | HashMap\<String, IpcEndpoint\> | Keyed by uruk_id |
| renewal_handles | HashMap\<(String, String), JoinHandle\> | Background renewal tasks |

### WorkspaceManager (Node Agent — singleton)

Manages all git workspaces on the node. One per node agent process.

| Field | Type | Description |
|-------|------|-------------|
| workspaces | HashMap\<String, GitWorkspace\> | Keyed by uruk_id |
| base_path | PathBuf | Root directory for all workspaces |

## Existing Entities (no changes)

### project_repositories (PostgreSQL — V019)

Already exists. Used by control plane to read credentials for `FetchProjectCredentials`.

| Column | Type | Description |
|--------|------|-------------|
| id | UUID | PK |
| project_id | UUID | FK → projects |
| label | VARCHAR(100) | Human-readable name |
| repository_url | VARCHAR(2048) | Git repo URL |
| credential_type | VARCHAR(10) | 'HTTPS' or 'SSH' |
| encrypted_username | BYTEA | AES-256-GCM encrypted |
| encrypted_token | BYTEA | AES-256-GCM encrypted |
| encrypted_private_key | BYTEA | SSH only |
| encrypted_passphrase | BYTEA | SSH only |

No schema changes needed — the existing table has all required data.

## Relationships

```
project_repositories (CP DB)
        │
        │ decrypted via EncryptionService
        ▼
FetchProjectCredentials RPC ──────► CredentialBroker (Node memory)
                                          │
                                          │ serves via IPC
                                          ▼
                                    GIT_ASKPASS helper
                                          │
                                          │ stdout
                                          ▼
                                    git CLI (clone/fetch)
                                          │
                                          │ clones into
                                          ▼
                                    GitWorkspace (filesystem)
                                          │
                                          │ read via git2-rs
                                          ▼
                                    git_read capability
```
