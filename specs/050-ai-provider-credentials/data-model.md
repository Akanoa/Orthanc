# Data Model: AI Provider Credentials

## Entity: project_ai_providers

### Table Definition (V020)

| Column | Type | Constraints | Description |
|--------|------|-------------|-------------|
| id | UUID | PRIMARY KEY | Unique provider configuration ID |
| project_id | UUID | NOT NULL, FK → projects(id) ON DELETE CASCADE | Parent project |
| label | VARCHAR(100) | NOT NULL | User-defined display name |
| provider_type | VARCHAR(50) | NOT NULL | Provider identifier (e.g., "ollama", "anthropic", "gemini") |
| endpoint_url | VARCHAR(2048) | NOT NULL | Provider API base URL |
| encrypted_api_key | BYTEA | NULL | AES-256-GCM encrypted API key (IV ‖ ciphertext ‖ tag) |
| default_model | VARCHAR(255) | NULL | Default model name (plain text, not a secret) |
| updated_by | UUID | FK → accounts(id) | Account that last modified this record |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Creation timestamp |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Last modification timestamp |

### Constraints

| Constraint | Type | Definition |
|------------|------|------------|
| pk_project_ai_providers | PRIMARY KEY | (id) |
| fk_project_ai_providers_project | FOREIGN KEY | project_id → projects(id) ON DELETE CASCADE |
| fk_project_ai_providers_account | FOREIGN KEY | updated_by → accounts(id) |
| uq_project_ai_providers_label | UNIQUE | (project_id, label) |
| chk_provider_type_not_empty | CHECK | provider_type <> '' |
| chk_endpoint_url_not_empty | CHECK | endpoint_url <> '' |

### Indexes

| Index | Columns | Purpose |
|-------|---------|---------|
| idx_project_ai_providers_project_id | project_id | Fast lookup by project |

## Scala Models

### AiProviderEntity (internal, no secrets)

```
AiProviderEntity(
  id: UUID,
  projectId: UUID,
  label: String,
  providerType: String,
  endpointUrl: String,
  defaultModel: Option[String],
  updatedBy: UUID,
  createdAt: Instant,
  updatedAt: Instant
)
```

### AiProviderRow (DB row with encrypted fields)

```
AiProviderRow(
  entity: AiProviderEntity,
  encryptedApiKey: Option[Array[Byte]]
)
```

### AiProviderResponse (API response — secrets masked)

```
AiProviderResponse(
  id: UUID,
  project_id: UUID,
  label: String,
  provider_type: String,
  endpoint_url: String,
  default_model: Option[String],
  has_api_key: Boolean,           // true if encrypted_api_key is set
  created_at: Instant,
  updated_at: Instant
)
```

### AddAiProviderRequest

```
AddAiProviderRequest(
  label: String,                  // required, ≤100 chars, unique per project
  provider_type: String,          // required (e.g., "ollama")
  endpoint_url: String,           // required, valid URL with scheme
  api_key: Option[String],        // optional, encrypted at rest
  default_model: Option[String]   // optional
)
```

### UpdateAiProviderRequest

```
UpdateAiProviderRequest(
  label: Option[String],          // optional, update if provided
  endpoint_url: Option[String],   // optional, update if provided
  api_key: Option[String],        // optional, update if provided (None = keep existing)
  default_model: Option[String]   // optional, update if provided (explicit null = clear)
)
```

### TestConnectionResponse

```
TestConnectionResponse(
  success: Boolean,
  message: String,                // human-readable status
  models: Option[List[String]]    // available model names on success
)
```

### ListModelsResponse

```
ListModelsResponse(
  models: List[String]            // available model names
)
```

## Relationships

```
projects 1 ──── * project_ai_providers
accounts 1 ──── * project_ai_providers (via updated_by)
```

When a project is deleted (CASCADE), all its AI provider configurations are removed.
