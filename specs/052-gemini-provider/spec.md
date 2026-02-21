# Feature Specification: Gemini AI Provider

**Feature Branch**: `052-gemini-provider`
**Created**: 2026-02-21
**Status**: Draft
**Input**: User description: "Add Gemini provider"

## User Scenarios & Testing

### User Story 1 - Add a Gemini Provider to a Project (Priority: P1)

A project owner navigates to their project's AI providers section and adds a Gemini (Google AI) provider. They select "Gemini" as the provider type, enter a label and their API key, and save. The endpoint URL field is hidden because Gemini is a cloud provider with a fixed endpoint. The provider appears in the project's AI provider list.

**Why this priority**: This is the foundational flow. Without the ability to create a Gemini provider, the connectivity test and model listing are meaningless.

**Independent Test**: Can be fully tested by selecting "Gemini" in the provider dropdown, entering a label and API key, saving, and verifying the provider card appears with the correct details and a hidden URL.

**Acceptance Scenarios**:

1. **Given** the add provider form, **When** the user selects "Gemini", **Then** the endpoint URL field is hidden and the API key field is labeled "API Key".
2. **Given** the add provider form with "Gemini" selected, **When** the user enters a label and API key and saves, **Then** the provider is created with the endpoint URL automatically set to the Gemini API base URL.
3. **Given** a project with an existing Gemini provider, **When** the user views the provider card, **Then** the endpoint URL row is hidden (consistent with Anthropic and OpenAI card behavior).
4. **Given** a project, **When** the user edits an existing Gemini provider, **Then** the endpoint URL field remains hidden — only the label and API key are editable.

---

### User Story 2 - Gemini Provider Connectivity Test (Priority: P2)

A project owner triggers a connectivity test on their saved Gemini provider. The system queries the Gemini models endpoint using the provider's API key and returns the list of available models. If the key is invalid or the service is unreachable, a clear error message is shown.

**Why this priority**: Connectivity testing validates that credentials are correct and the provider is reachable, preventing silent failures when agents later try to use the provider.

**Independent Test**: Can be fully tested by adding a Gemini provider with a valid API key, triggering the connectivity test, and verifying models are returned.

**Acceptance Scenarios**:

1. **Given** a saved Gemini provider with a valid API key, **When** the user triggers a connectivity test, **Then** the system queries the Gemini models endpoint with the API key and returns available Gemini models (e.g., "gemini-2.0-flash", "gemini-2.5-pro").
2. **Given** a saved Gemini provider with an invalid API key, **When** the user triggers a connectivity test, **Then** the system reports an authentication failure with a clear error message.
3. **Given** a saved Gemini provider without an API key, **When** the user triggers a connectivity test, **Then** the system reports an authentication failure because Gemini requires an API key.

---

### User Story 3 - Select a Default Model from Gemini (Priority: P3)

After saving a Gemini provider with a valid API key, the project owner clicks "Fetch models" and a dropdown is populated with available Gemini models. They select one as the default model for the provider.

**Why this priority**: Model selection enhances usability but depends on the provider being saved and the connectivity test working first (US1 + US2).

**Independent Test**: Can be tested by configuring a Gemini provider with a valid API key, fetching models, and verifying the dropdown lists actual Gemini model names.

**Acceptance Scenarios**:

1. **Given** a saved Gemini provider with a valid API key, **When** the user clicks "Fetch models", **Then** a dropdown is populated with available Gemini model names.
2. **Given** a populated model dropdown, **When** the user selects a model and saves, **Then** the provider's default model is persisted and shown on the provider card.
3. **Given** a saved Gemini provider with an invalid API key, **When** the user clicks "Fetch models", **Then** the system shows an error and the model field remains editable as free text (fallback).

---

### Edge Cases

- What happens when the user selects "Gemini" but doesn't provide an API key? The system allows saving but the connectivity test will fail with an authentication error, since the Gemini API requires a key for all requests.
- What happens when the Gemini API returns models the user doesn't have access to (e.g., experimental or restricted models)? The system lists all models returned by the API — access control is the provider's responsibility.
- What happens when the Gemini models endpoint response format differs from other providers? The Gemini adapter handles its specific response format (models listed under a `models` array with `name` fields) and normalizes model names for display.
- What happens when the Gemini API returns model names with a `models/` prefix (e.g., `models/gemini-2.0-flash`)? The adapter strips the prefix and displays the short name (e.g., `gemini-2.0-flash`) in the dropdown and on the provider card.

## Requirements

### Functional Requirements

- **FR-001**: The system MUST support the "gemini" provider type in addition to the existing types ("ollama", "openai", "anthropic", "azure_openai").
- **FR-002**: The frontend form MUST hide the endpoint URL field when "Gemini" is selected, consistent with Anthropic and OpenAI behavior.
- **FR-003**: For Gemini providers, the system MUST auto-fill the endpoint URL on save. The user MUST NOT be required to enter it.
- **FR-004**: The Gemini adapter MUST authenticate requests by including the API key as the `x-goog-api-key` HTTP header. The query parameter method (`?key=`) MUST NOT be used to avoid key exposure in URLs and access logs.
- **FR-005**: The Gemini adapter MUST query the Gemini models listing endpoint to retrieve available models for the connectivity test and model selection dropdown.
- **FR-006**: The Gemini adapter MUST parse the Gemini-specific response format (which uses a `models` array with `name` fields) and normalize model names by stripping the `models/` prefix.
- **FR-007**: The Gemini provider card MUST hide the endpoint URL row, consistent with Anthropic and OpenAI card display.
- **FR-008**: No database schema changes are required — the existing `provider_type` TEXT column supports the new "gemini" value.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Users can add a Gemini provider by entering only a label and API key — no URL entry required.
- **SC-002**: The connectivity test returns available Gemini models when a valid API key is provided, within 10 seconds.
- **SC-003**: The model selection dropdown works for Gemini providers, displaying human-readable model names.
- **SC-004**: Zero database migrations required — confirms the extensibility design from feature 050.
- **SC-005**: The Gemini provider form and card behavior are visually consistent with the existing Anthropic and OpenAI providers.

## Assumptions

- The Gemini API (Google AI) uses a models listing endpoint that returns model names in a `models` array format, different from the OpenAI `{ "data": [{ "id": "..." }] }` format.
- Gemini model names are returned with a `models/` prefix (e.g., `models/gemini-2.0-flash`) that should be stripped for display.
- The Gemini API is a cloud provider with a fixed base URL — no user-configurable endpoint is needed.
- The Gemini API requires an API key for all requests (no unauthenticated access).
- The existing provider adapter pattern (established in feature 051) accommodates adding new adapters without architectural changes.

## Scope

### In Scope

- Gemini provider adapter in the backend (connectivity test + model listing)
- Gemini-specific authentication and response parsing
- Frontend form adaptation for the Gemini provider type (hide URL, show API key)
- Frontend card display for Gemini providers (hide URL row)
- Unit and E2E tests for the Gemini provider

### Out of Scope

- Actually invoking Gemini for AI agent tasks (separate feature — task execution)
- Vertex AI (Google Cloud's enterprise variant of Gemini with different authentication) — could be added as a separate provider type later, similar to Azure OpenAI vs OpenAI
- Provider-specific model parameter tuning (temperature, max tokens, etc.)
- Custom endpoint URL override for Gemini (e.g., for proxy setups)

## Security Considerations

- Gemini API keys follow the same encryption and masking rules established in feature 050 (AES-256-GCM at rest, never in responses/logs).
- API keys MUST NOT appear in application logs, even when passed as query parameters for the models endpoint.
