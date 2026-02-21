# Feature Specification: AI Provider Adapters (Anthropic, OpenAI, Azure OpenAI)

**Feature Branch**: `051-anthropic-openai-providers`
**Created**: 2026-02-21
**Status**: Draft
**Input**: User description: "Add the Anthropic, OpenAI, and Azure OpenAI providers"

## User Scenarios & Testing

### User Story 1 - Provider-Adaptive Form (Priority: P1)

When a project owner selects a provider type, the add/edit form adapts to show only the fields relevant to that provider. Cloud providers with fixed endpoints (Anthropic, OpenAI) hide the URL field. Providers requiring a user-specific URL (Ollama, Azure OpenAI) show it. Each provider type displays contextual help (placeholder text, field labels) appropriate to its configuration.

**Why this priority**: The adaptive form is the foundation for all other stories — without it, users face a confusing one-size-fits-all form that asks for irrelevant fields.

**Independent Test**: Can be tested by switching between all four provider types in the dropdown and verifying the correct fields appear/disappear with appropriate placeholders.

**Provider form configurations:**

| Provider | Endpoint URL | API Key | Notes |
|----------|-------------|---------|-------|
| Ollama | Visible, editable, placeholder: `http://localhost:11434` | Optional | Self-hosted, URL varies |
| OpenAI | Hidden, auto-filled: `https://api.openai.com` | Required label, optional on save | Cloud API, fixed URL |
| Anthropic | Hidden, auto-filled: `https://api.anthropic.com` | Required label, optional on save | Cloud API, fixed URL |
| Azure OpenAI | Visible, editable, placeholder: `https://{resource}.openai.azure.com` | Required label, optional on save | Deployment-specific URL |

**Acceptance Scenarios**:

1. **Given** the add provider form, **When** the user selects "Ollama", **Then** the endpoint URL field is visible and editable, and the API key field is labeled "API Key (optional)".
2. **Given** the add provider form, **When** the user selects "Anthropic", **Then** the endpoint URL field is hidden, and the API key field is labeled "API Key".
3. **Given** the add provider form, **When** the user selects "OpenAI", **Then** the endpoint URL field is hidden, and the API key field is labeled "API Key".
4. **Given** the add provider form, **When** the user selects "Azure OpenAI", **Then** the endpoint URL field is visible with placeholder "https://{resource}.openai.azure.com", and the API key field is labeled "API Key".

---

### User Story 2 - Anthropic Provider Connectivity (Priority: P2)

A project owner adds an Anthropic provider with their API key. The connectivity test queries the Anthropic models endpoint using Anthropic-specific authentication (the `x-api-key` and `anthropic-version` headers) and returns available Claude models.

**Why this priority**: Anthropic (Claude) is one of the most widely used commercial AI providers.

**Independent Test**: Can be fully tested by adding an Anthropic provider with a valid API key, triggering the connectivity test, and verifying models are returned.

**Acceptance Scenarios**:

1. **Given** a saved Anthropic provider with a valid API key, **When** the user triggers a connectivity test, **Then** the system queries `https://api.anthropic.com/v1/models` with `x-api-key` and `anthropic-version` headers, and returns available Claude models.
2. **Given** a saved Anthropic provider with an invalid API key, **When** the user triggers a connectivity test, **Then** the system reports an authentication failure.
3. **Given** a saved Anthropic provider, **When** the user fetches models, **Then** the dropdown is populated with available model names.

---

### User Story 3 - OpenAI Provider Connectivity (Priority: P3)

A project owner adds an OpenAI provider with their API key. The connectivity test queries the OpenAI models endpoint using Bearer token authentication and returns available models.

**Why this priority**: OpenAI is the other dominant commercial AI provider.

**Independent Test**: Can be fully tested by adding an OpenAI provider with a valid API key, triggering the connectivity test, and verifying models are returned.

**Acceptance Scenarios**:

1. **Given** a saved OpenAI provider with a valid API key, **When** the user triggers a connectivity test, **Then** the system queries `https://api.openai.com/v1/models` with `Authorization: Bearer {key}` header, and returns available models.
2. **Given** a saved OpenAI provider with an invalid API key, **When** the user triggers a connectivity test, **Then** the system reports an authentication failure.

---

### User Story 4 - Azure OpenAI Provider Connectivity (Priority: P4)

A project owner adds an Azure OpenAI provider with their resource URL and API key. The connectivity test queries the Azure-specific models endpoint using the `api-key` header and the required `api-version` query parameter.

**Why this priority**: Azure OpenAI is widely adopted in enterprise environments. Its distinct protocol (different URL, auth header, and models path) requires dedicated adapter logic.

**Independent Test**: Can be tested by adding an Azure OpenAI provider with a valid resource URL and API key, triggering the connectivity test, and verifying models are returned.

**Acceptance Scenarios**:

1. **Given** a saved Azure OpenAI provider with a valid resource URL and API key, **When** the user triggers a connectivity test, **Then** the system queries `{resource_url}/openai/models?api-version=2024-06-01` with `api-key: {key}` header, and returns available models.
2. **Given** a saved Azure OpenAI provider with an invalid API key, **When** the user triggers a connectivity test, **Then** the system reports an authentication failure.
3. **Given** a saved Azure OpenAI provider, **When** the user fetches models, **Then** the dropdown is populated with available model names.

---

### User Story 5 - Migrate Ollama to Unified Protocol (Priority: P5)

The existing Ollama connectivity test is migrated from the native `/api/tags` endpoint to the OpenAI-compatible `/v1/models` endpoint. This unifies the response parsing logic for Ollama, OpenAI, and Anthropic (all three return `{ "data": [{ "id": "model-name" }] }`). Azure OpenAI uses a similar format but at a different path.

**Why this priority**: Unifying Ollama with the OpenAI-compatible protocol reduces code paths. Lower priority because Ollama already works — this is a refactoring improvement.

**Independent Test**: Can be tested by verifying existing Ollama connectivity still works after the endpoint migration.

**Acceptance Scenarios**:

1. **Given** an existing Ollama provider, **When** the user triggers a connectivity test, **Then** the system queries `{endpoint_url}/v1/models` (not `/api/tags`) and returns model names.
2. **Given** an Ollama instance that doesn't support `/v1/models` (very old version), **When** the connectivity test fails, **Then** the user can still save the provider and use the free-text model field.

---

### Edge Cases

- What happens when the user selects "Anthropic" or "OpenAI" but doesn't provide an API key? The system allows saving but the connectivity test will fail with an authentication error since these cloud providers require authentication.
- What happens when an Azure OpenAI resource URL is malformed? The system validates the URL format on save and rejects invalid URLs.
- What happens when the Azure OpenAI API version becomes outdated? The system uses a sensible default API version. A future feature could allow the user to override it.
- What happens when the Anthropic API returns models the user doesn't have access to? The system lists all models returned — access control is the provider's responsibility.
- What happens when the response format differs from expected? The model listing gracefully degrades — returns an empty list if parsing fails.
- What happens when the user edits an Anthropic/OpenAI provider — can they change the URL? The URL field remains hidden for cloud providers during edit. If an advanced user needs a proxy URL, they can use the API directly.

## Requirements

### Functional Requirements

- **FR-001**: The system MUST support four provider types: "ollama", "openai", "anthropic", "azure_openai".
- **FR-002**: The frontend form MUST adapt based on the selected provider type, showing/hiding the endpoint URL field and adjusting field labels and placeholders as defined in the provider form configuration table.
- **FR-003**: For providers with fixed endpoints (Anthropic, OpenAI), the system MUST auto-fill the endpoint URL on save. The user MUST NOT be required to enter it.
- **FR-004**: For providers with user-specific endpoints (Ollama, Azure OpenAI), the endpoint URL field MUST be visible and editable.
- **FR-005**: The backend MUST implement a provider adapter pattern for connectivity tests and model listing, dispatching to provider-specific logic based on the `provider_type` field.
- **FR-006**: The Anthropic adapter MUST send the API key as `x-api-key` header with `anthropic-version: 2023-06-01`, and query `/v1/models`.
- **FR-007**: The OpenAI adapter MUST send the API key as `Authorization: Bearer {key}` and query `/v1/models`.
- **FR-008**: The Azure OpenAI adapter MUST send the API key as `api-key` header and query `/openai/models?api-version=2024-06-01`.
- **FR-009**: The Ollama adapter MUST send the API key as `Authorization: Bearer {key}` (if configured) and query `/v1/models` (migrated from `/api/tags`).
- **FR-010**: Model listing responses MUST be parsed per provider: OpenAI/Anthropic/Ollama use `{ "data": [{ "id": "..." }] }`, Azure OpenAI uses `{ "data": [{ "id": "..." }] }` with the same format but different endpoint path.
- **FR-011**: No database schema changes are required — the existing `provider_type` TEXT column supports all new values.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Users can add Anthropic or OpenAI providers by entering only a label and API key — no URL entry required.
- **SC-002**: Users can add Azure OpenAI providers by entering a label, resource URL, and API key.
- **SC-003**: The connectivity test returns available models for all four provider types when valid credentials are provided.
- **SC-004**: Zero database migrations required — confirms the extensibility design from feature 050.
- **SC-005**: The model selection dropdown works for all four provider types.

## Assumptions

- Anthropic, OpenAI, and Ollama (v0.1.14+) all support the `/v1/models` endpoint with `{ "data": [{ "id": "..." }] }` response format.
- Azure OpenAI supports `/openai/models?api-version=2024-06-01` with the same `data[].id` response format.
- The endpoint URL is still stored in the database for all provider types (for display and potential proxy overrides) — it's just auto-filled for cloud providers.
- The Anthropic API requires the `anthropic-version` header (currently `2023-06-01`).
- The Azure OpenAI API version `2024-06-01` is the current stable GA version.

## Scope

### In Scope

- Provider adapter pattern in the backend service (4 adapters: Ollama, OpenAI, Anthropic, Azure OpenAI)
- Provider-specific authentication headers and model listing paths
- Adaptive frontend form (conditional fields per provider type)
- Migration of Ollama from `/api/tags` to `/v1/models`
- Unit and E2E tests for all four provider types

### Out of Scope

- Actually invoking the providers for AI tasks (separate feature)
- Provider-specific model parameter tuning (temperature, max tokens, etc.)
- Custom API version override for Azure OpenAI (use default)
- Proxy URL override for Anthropic/OpenAI (can be done via API if needed)

## Security Considerations

- API keys for all providers follow the same encryption and masking rules established in feature 050 (AES-256-GCM at rest, never in responses/logs).
- The `anthropic-version` and Azure `api-version` headers are not secrets — they are protocol version identifiers.
- Azure OpenAI resource URLs may reveal the customer's Azure resource name — these are stored but not treated as secrets (they're visible in the UI like any endpoint URL).
