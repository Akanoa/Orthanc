# Feature Specification: AI Provider Credentials

**Feature Branch**: `050-ai-provider-credentials`
**Created**: 2026-02-21
**Status**: Draft
**Input**: User description: "Along git repository definition on project, we need to define AI provider credentials. We will start with Ollama AI provider but we plan to add Anthropic, Gemini, etc. This feature must define both the backend and the frontend to have a fully functional example."

## User Scenarios & Testing

### User Story 1 - Add an AI Provider to a Project (Priority: P1)

A project owner navigates to their project's settings and adds an AI provider configuration. They select the provider type (starting with Ollama), enter the endpoint URL, optionally provide an API key, and save. The configuration is stored securely and appears in the project's AI provider list.

**Why this priority**: This is the foundational flow — without the ability to create an AI provider configuration, no other feature works. Starting with Ollama (which typically requires only a URL) provides the simplest first integration.

**Independent Test**: Can be fully tested by adding an Ollama provider to a project and verifying it appears in the provider list with the correct details.

**Acceptance Scenarios**:

1. **Given** an active project with no AI providers configured, **When** the user adds an Ollama provider with label "Local Ollama" and endpoint URL "http://localhost:11434", **Then** the provider appears in the project's AI provider list with its label, provider type, and endpoint URL visible.
2. **Given** a project with an existing AI provider, **When** the user adds a second provider with a different label, **Then** both providers appear in the list.
3. **Given** a project, **When** the user attempts to add a provider with a label that already exists on the project, **Then** the system rejects the request with a clear duplicate label error.
4. **Given** a project, **When** the user adds a provider that requires an API key (e.g., Anthropic) and provides one, **Then** the API key is stored encrypted and never displayed in full after saving.

---

### User Story 2 - View and Update AI Provider Configurations (Priority: P2)

A project owner views their project's AI provider list and updates an existing configuration — changing the endpoint URL, rotating an API key, or modifying the label. The system applies changes immediately and preserves encrypted credentials that aren't explicitly changed.

**Why this priority**: Credentials need rotation, endpoints change — update capability is essential for day-to-day operations after initial setup.

**Independent Test**: Can be tested by creating a provider, updating its endpoint URL, and verifying the change persists while the API key remains intact.

**Acceptance Scenarios**:

1. **Given** a project with an Ollama provider configured, **When** the user views the provider list, **Then** they see each provider's label, type, endpoint URL, and a masked indicator for API keys (e.g., "configured" or "not set") — never the raw key.
2. **Given** a project with an AI provider, **When** the user updates the endpoint URL without providing a new API key, **Then** the endpoint URL changes and the existing API key is preserved.
3. **Given** a project with an AI provider, **When** the user provides a new API key, **Then** the old key is replaced with the new one (encrypted at rest).

---

### User Story 3 - Remove an AI Provider from a Project (Priority: P3)

A project owner removes an AI provider configuration they no longer need. The system asks for confirmation and permanently deletes the provider configuration including its encrypted credentials.

**Why this priority**: Cleanup capability is needed but less frequently used than create/update.

**Independent Test**: Can be tested by creating a provider, deleting it, and verifying it no longer appears in the list.

**Acceptance Scenarios**:

1. **Given** a project with one AI provider, **When** the user clicks delete and confirms, **Then** the provider is removed and the list shows no providers.
2. **Given** a project with multiple AI providers, **When** the user deletes one, **Then** only the targeted provider is removed; others remain unchanged.

---

### User Story 4 - Test AI Provider Connectivity (Priority: P4)

A project owner tests whether the configured AI provider is reachable and responding. The system attempts a lightweight connectivity check and reports success or failure with a meaningful message.

**Why this priority**: Validation helps catch misconfigurations early but isn't strictly required for the provider to be stored and used.

**Independent Test**: Can be tested by configuring a valid Ollama endpoint and running the connectivity test, then configuring an unreachable endpoint and verifying the failure message.

**Acceptance Scenarios**:

1. **Given** a project with an Ollama provider pointing to a running Ollama instance, **When** the user triggers a connectivity test, **Then** the system reports success with the list of available models on that provider.
2. **Given** a project with an AI provider pointing to an unreachable endpoint, **When** the user triggers a connectivity test, **Then** the system reports failure with a clear error message (e.g., "Connection refused", "Timeout").
3. **Given** a project with a provider requiring an API key, **When** the user triggers a test with an invalid key, **Then** the system reports an authentication failure.

---

### User Story 5 - Select a Default Model from Available Models (Priority: P5)

After saving an AI provider configuration, the project owner fetches the list of models available on that provider and selects a default model from a dropdown populated with real data. This avoids typos and lets the user discover which models are actually available.

**Why this priority**: Enhances usability significantly but depends on the provider being saved and reachable first (US1 + US4).

**Independent Test**: Can be tested by configuring an Ollama provider pointing to an instance with models pulled, then verifying the dropdown lists the correct models and the selected model is persisted.

**Acceptance Scenarios**:

1. **Given** a saved AI provider pointing to a running Ollama instance with models "llama3" and "codellama", **When** the user clicks "Fetch models", **Then** a dropdown is populated with "llama3" and "codellama".
2. **Given** a populated model dropdown, **When** the user selects "llama3" and saves, **Then** the provider's default model is persisted as "llama3" and shown on the provider card.
3. **Given** a saved AI provider pointing to an unreachable endpoint, **When** the user clicks "Fetch models", **Then** the system shows an error message and the model field remains editable as free text (fallback).
4. **Given** a provider with no default model selected, **When** the user views the provider, **Then** the model field shows "None selected" with a "Fetch models" button.

---

### Edge Cases

- What happens when a project is deleted? All associated AI provider configurations are deleted with it (cascade delete, consistent with git repository behavior).
- What happens when the provider type is not recognized (e.g., after a downgrade)? The system stores and displays it but marks it as "unsupported" — no connectivity test is available.
- What happens when the endpoint URL is malformed? The system validates URL format on save and rejects invalid URLs with a clear error.
- What happens when an API key is provided for a provider that doesn't require one (e.g., Ollama without auth)? The system accepts and stores it — some Ollama deployments may use a reverse proxy with authentication.
- What happens when two users update the same provider concurrently? Last-write-wins is acceptable; the system uses optimistic concurrency (no locking required).
- What happens when the provider has no models available (e.g., fresh Ollama with nothing pulled)? The model listing returns an empty list, and the UI shows a message like "No models available — pull a model on the provider first." The free-text fallback remains available.
- What happens when the previously selected default model is no longer available on the provider? The saved model name is preserved as-is. When the user fetches models again, the dropdown shows available models without the old one; the user can select a new one or keep the stale value.

## Requirements

### Functional Requirements

- **FR-001**: System MUST allow project owners to add AI provider configurations to their projects, specifying at minimum: label, provider type, and endpoint URL.
- **FR-002**: System MUST support the following provider types at launch: Ollama. The provider type list MUST be extensible to accommodate future additions (Anthropic, Gemini, etc.) without schema changes.
- **FR-003**: System MUST store API keys encrypted at rest using the same encryption mechanism as git repository credentials.
- **FR-004**: System MUST never return raw API keys in responses — only a masked status indicator (e.g., "configured" vs "not set").
- **FR-005**: System MUST enforce unique labels per project for AI provider configurations.
- **FR-006**: System MUST allow partial updates — users can change the endpoint URL without re-entering the API key.
- **FR-007**: System MUST cascade-delete AI provider configurations when their parent project is deleted.
- **FR-008**: System MUST provide a connectivity test that validates the AI provider is reachable and responding, returning the list of available models on success. The test MUST use the provider's stored credentials (API key) when making the request, as the provider may be gated behind authentication.
- **FR-009**: System MUST provide a frontend interface for managing AI provider configurations (add, list, update, delete, test, model selection) within the project detail view. The UI MUST follow the same visual style and interaction patterns as the git repository management interface (card layout, inline edit forms, action buttons, status badges).
- **FR-010**: System MUST validate endpoint URLs on save (well-formed URL with scheme).
- **FR-011**: System MUST restrict AI provider management to project owners and users with project management permissions (consistent with git repository authorization).
- **FR-012**: System MUST provide an endpoint to list available models from a configured AI provider. For Ollama, this queries the provider's model listing API. The request MUST include stored credentials (API key) if configured, as the provider may require authentication. The response includes model names suitable for populating a selection dropdown.
- **FR-013**: The frontend MUST allow users to select a default model from a dropdown populated by the model listing endpoint. If the provider is unreachable, the field MUST fall back to free-text input.

### Key Entities

- **AI Provider Configuration**: A project-scoped configuration for an AI service. Attributes: unique identifier, parent project, user-defined label (unique per project), provider type (e.g., "ollama", "anthropic", "gemini"), endpoint URL, optional encrypted API key, optional default model name, created/updated timestamps.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Users can add an AI provider configuration to a project in under 1 minute through the frontend interface.
- **SC-002**: API keys are never visible in plain text in the UI, API responses, or application logs after initial submission.
- **SC-003**: The connectivity test returns a result (success or failure) within 10 seconds.
- **SC-004**: All CRUD operations for AI providers are accessible from both the backend API and the frontend UI.
- **SC-005**: Adding a second provider type (e.g., Anthropic) requires no changes to the storage schema — only provider-specific connectivity test logic.

## Assumptions

- The existing encryption infrastructure (AES-256-GCM, `ORTHANC_ENCRYPTION_KEY`) is reused for AI provider API keys — no new key management needed.
- The frontend follows the existing vanilla JavaScript pattern with the established project detail page layout.
- AI provider configurations are project-scoped (not global/tenant-scoped). A provider endpoint can be shared across projects by creating separate configurations in each.
- The Ollama model listing uses the `/api/tags` endpoint, which also serves as the connectivity check (reachable + authenticated = models returned).
- The "default model name" field is optional and stored as plain text (not a secret). It can be set via dropdown (from fetched models) or free-text input (fallback).

## Scope

### In Scope

- Backend API: CRUD endpoints for AI provider configurations under projects
- Frontend UI: Provider management interface within the project detail view
- Encrypted storage of API keys
- Connectivity testing for Ollama providers
- Full-stack working example with Ollama

### Out of Scope

- Actually invoking AI providers for agent tasks (that's a separate feature — task execution)
- Advanced provider-specific configuration beyond endpoint URL, API key, and default model
- Global/tenant-level provider configurations (sharing across all projects)
- Rate limiting or usage tracking per provider
- Connectivity test implementations for providers other than Ollama (will be added when those providers are supported)

## Security Considerations

- API keys MUST be encrypted at rest using AES-256-GCM (consistent with existing credential storage pattern).
- API keys MUST be transmitted over HTTPS only (enforced by existing transport security).
- API keys MUST NOT appear in application logs, error messages, or stack traces.
- Connectivity tests MUST NOT log or expose the API key in test results — only the success/failure status and provider-reported messages.
