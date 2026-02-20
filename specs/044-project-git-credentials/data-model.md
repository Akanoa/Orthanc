# Data Model: Project Git Repository Credentials

## Entities

### ProjectRepository

A labeled git repository registration belonging to a project.

| Field | Type | Constraints | Notes |
|-------|------|-------------|-------|
| id | UUID | PK, default gen_random_uuid() | |
| project_id | UUID | FK → projects(id), NOT NULL | |
| label | VARCHAR(100) | NOT NULL | Unique per project (partial index where not deleted) |
| repository_url | VARCHAR(2048) | NOT NULL | HTTPS or SSH git remote URL |
| credential_type | VARCHAR(10) | NOT NULL, CHECK IN ('HTTPS', 'SSH') | |
| encrypted_username | BYTEA | nullable | Only for HTTPS; AES-256-GCM encrypted |
| encrypted_token | BYTEA | nullable | Only for HTTPS; AES-256-GCM encrypted |
| encrypted_private_key | BYTEA | nullable | Only for SSH; AES-256-GCM encrypted PEM |
| encrypted_passphrase | BYTEA | nullable | Only for SSH; AES-256-GCM encrypted (optional) |
| updated_by | UUID | FK → accounts(id), NOT NULL | Who last modified |
| created_at | TIMESTAMPTZ | NOT NULL, default now() | |
| updated_at | TIMESTAMPTZ | NOT NULL, default now() | |

**Constraints**:
- `UNIQUE (project_id, label)` — each label unique within a project
- `CHECK`: HTTPS type requires encrypted_username and encrypted_token to be NOT NULL
- `CHECK`: SSH type requires encrypted_private_key to be NOT NULL
- FK `project_id` → `projects(id)` with ON DELETE CASCADE (deleting a project removes its repos)

**Indexes**:
- `idx_project_repositories_project_id ON project_repositories (project_id)`

### SystemSettings

Key-value store for application-level settings. Used to store the encryption key fingerprint.

| Field | Type | Constraints | Notes |
|-------|------|-------------|-------|
| key | VARCHAR(100) | PK | Setting name |
| value | VARCHAR(1000) | NOT NULL | Setting value |
| updated_at | TIMESTAMPTZ | NOT NULL, default now() | |

**Initial row**: `key='encryption_key_fingerprint'`, `value=SHA-256(encryption_key)` hex-encoded.

## Relationships

```
tenants 1──* projects 1──* project_repositories
                              │
                              └── encrypted credentials (BYTEA)

system_settings (encryption_key_fingerprint)
```

## State Transitions

ProjectRepository has no lifecycle states — it is either present or deleted (hard delete). When a project transitions to DELETED, its repositories are cascade-deleted.

## Encryption Format

Each encrypted BYTEA column stores: `IV (12 bytes) || ciphertext (variable) || GCM auth tag (16 bytes)`

- Algorithm: AES-256-GCM
- IV: 12 bytes, randomly generated per encryption operation
- Key: 256-bit, loaded from `ORTHANC_ENCRYPTION_KEY` environment variable (Base64-encoded)
- Auth tag: 128-bit (GCM default), appended by the cipher implementation

## Scala Model

```scala
final case class ProjectRepository(
    id: UUID,
    projectId: UUID,
    label: String,
    repositoryUrl: String,
    credentialType: String, // "HTTPS" or "SSH"
    updatedBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)
// Note: encrypted fields are NOT in the case class — they are
// handled by the encryption service during read/write operations.
```

```scala
// Response model (no secrets)
final case class ProjectRepositoryResponse(
    id: UUID,
    projectId: UUID,
    label: String,
    repositoryUrl: String,
    credentialType: String,
    username: Option[String],        // Only for HTTPS, plaintext (not a secret)
    sshKeyFingerprint: Option[String], // Only for SSH, SHA-256 fingerprint
    createdAt: Instant,
    updatedAt: Instant
)
```
