# Data Model: Normalize AI Provider Credentials

**Feature**: 054-normalize-ai-credentials
**Date**: 2026-02-22

## Entity Relationship

```
projects (1) ──< project_ai_credentials (1) ──< project_ai_providers (many)
    │                                                │
    └────────────────────────────────────────────────┘
              (project_id FK on both)
```

A project has many credentials. A credential has many provider configurations. A provider configuration references exactly one credential.

## New Table: `project_ai_credentials`

| Column | Type | Constraints | Notes |
|--------|------|-------------|-------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Auto-generated |
| project_id | UUID | NOT NULL, FK → projects(id) ON DELETE CASCADE | Scoped to project |
| label | VARCHAR(100) | NOT NULL | User-friendly name |
| provider_type | VARCHAR(50) | NOT NULL, CHECK (<> '') | anthropic, openai, gemini, ollama, azure_openai |
| endpoint_url | VARCHAR(2048) | NOT NULL, CHECK (<> '') | API endpoint |
| encrypted_api_key | BYTEA | Nullable | AES-256-GCM encrypted key |
| updated_by | UUID | NOT NULL, FK → accounts(id) | Audit: who last modified |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Creation time |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Last update time |

**Constraints**:
- `UNIQUE (project_id, label)` — No duplicate labels within a project
- `INDEX ON project_id` — Fast lookup by project

## Modified Table: `project_ai_providers`

### Columns Added

| Column | Type | Constraints | Notes |
|--------|------|-------------|-------|
| credential_id | UUID | NOT NULL, FK → project_ai_credentials(id) | References shared credential |

### Columns Removed

| Column | Reason |
|--------|--------|
| provider_type | Moved to credential |
| endpoint_url | Moved to credential |
| encrypted_api_key | Moved to credential |

### Final Schema

| Column | Type | Constraints | Notes |
|--------|------|-------------|-------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Unchanged |
| project_id | UUID | NOT NULL, FK → projects(id) ON DELETE CASCADE | Unchanged |
| label | VARCHAR(100) | NOT NULL | Unchanged |
| credential_id | UUID | NOT NULL, FK → project_ai_credentials(id) | NEW — links to credential |
| default_model | VARCHAR(255) | Nullable | Unchanged |
| updated_by | UUID | NOT NULL, FK → accounts(id) | Unchanged |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Unchanged |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Unchanged |

**Constraints**:
- `UNIQUE (project_id, label)` — Unchanged
- `INDEX ON project_id` — Unchanged
- `INDEX ON credential_id` — NEW — for credential deletion check and JOINs

## Migration Plan (V021)

Sequential steps in a single Flyway migration:

1. **CREATE TABLE** `project_ai_credentials` with full schema
2. **INSERT INTO** `project_ai_credentials` from existing `project_ai_providers` — one credential per provider, reusing the provider's label
3. **ADD COLUMN** `credential_id UUID` to `project_ai_providers` (nullable initially)
4. **UPDATE** `project_ai_providers` SET `credential_id` from the migrated credentials (matched by provider id → credential created from that provider)
5. **ALTER COLUMN** `credential_id` SET NOT NULL
6. **ADD FOREIGN KEY** `credential_id` → `project_ai_credentials(id)`
7. **ADD INDEX** on `credential_id`
8. **DROP COLUMNS** `provider_type`, `endpoint_url`, `encrypted_api_key` from `project_ai_providers`

### Migration Data Flow

```
BEFORE (V020):
project_ai_providers:
  id=AAA, label="Claude Sonnet", provider_type="anthropic", endpoint_url="https://api.anthropic.com", encrypted_api_key=0xABC
  id=BBB, label="Claude Opus",   provider_type="anthropic", endpoint_url="https://api.anthropic.com", encrypted_api_key=0xDEF

AFTER (V021):
project_ai_credentials:
  id=CCC, label="Claude Sonnet", provider_type="anthropic", endpoint_url="https://api.anthropic.com", encrypted_api_key=0xABC
  id=DDD, label="Claude Opus",   provider_type="anthropic", endpoint_url="https://api.anthropic.com", encrypted_api_key=0xDEF

project_ai_providers:
  id=AAA, label="Claude Sonnet", credential_id=CCC, default_model=...
  id=BBB, label="Claude Opus",   credential_id=DDD, default_model=...
```

Note: No deduplication during migration (see research.md R1). Users consolidate manually post-migration.

## Scala Domain Entities

### AiCredentialEntity (new)

```
AiCredentialEntity:
  id: UUID
  projectId: UUID
  label: String
  providerType: String
  endpointUrl: String
  updatedBy: UUID
  createdAt: Instant
  updatedAt: Instant
```

### AiCredentialRow (new, includes encrypted key)

```
AiCredentialRow:
  entity: AiCredentialEntity
  encryptedApiKey: Option[Array[Byte]]
```

### AiProviderEntity (modified)

```
AiProviderEntity:
  id: UUID
  projectId: UUID
  label: String
  credentialId: UUID          # NEW (replaces providerType, endpointUrl)
  defaultModel: Option[String]
  updatedBy: UUID
  createdAt: Instant
  updatedAt: Instant
```

### AiProviderWithCredential (new, for JOIN queries)

```
AiProviderWithCredential:
  provider: AiProviderEntity
  credentialLabel: String
  providerType: String
  endpointUrl: String
  hasApiKey: Boolean
```

## Validation Rules

### Credential
- label: 1–100 characters, non-empty, unique per project
- provider_type: non-empty string
- endpoint_url: non-empty, must match `^https?://`
- provider_type: immutable when linked providers exist (application-level, not DB constraint)

### Provider Configuration
- label: 1–100 characters, non-empty, unique per project (unchanged)
- credential_id: must reference an existing credential in the same project
- default_model: optional, max 255 characters

## Deletion Rules

- **Credential deletion**: BLOCKED if any provider references it (application-level check, not CASCADE). Returns error listing dependent providers.
- **Provider deletion**: No restriction. Hard delete (unchanged).
- **Project deletion**: CASCADE deletes all credentials and providers (via FK ON DELETE CASCADE).
