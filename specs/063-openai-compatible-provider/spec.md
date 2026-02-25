# Feature Specification: OpenAI-Compatible Provider Type

**Feature Branch**: `063-openai-compatible-provider`
**Created**: 2026-02-25
**Status**: Draft
**Input**: User description: "We need another AI Provider type — OpenAI-compatible — to handle third-party services (e.g., OVH AI Endpoints, Together AI, Groq, Mistral API) that expose the OpenAI chat completions API at a custom endpoint URL."

## Context

The platform currently supports five AI provider types: Ollama, OpenAI, Anthropic, Azure OpenAI, and Gemini. Each type determines the API format (URL path, request body, authentication headers, and streaming response parsing).

A common pattern in the AI industry is third-party inference services that are **OpenAI API-compatible** — they accept the same `/v1/chat/completions` request format but are hosted at different URLs (e.g., `https://oai.endpoints.kepler.ai.cloud.ovh.net`). Today, users must choose between:

- **OpenAI**: Uses the correct API format but hardcodes the endpoint to `https://api.openai.com` with no way to change it.
- **Ollama**: Allows a custom endpoint URL but uses the wrong API format (`/api/chat`), causing 404 errors on OpenAI-compatible services.

Neither option works. Users need a provider type that combines OpenAI's API format with a user-supplied endpoint URL.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Configure an OpenAI-compatible provider (Priority: P1)

A project administrator wants to connect a third-party AI inference service (e.g., OVH AI Endpoints serving Mistral-7B) that uses the OpenAI chat completions API format. They create a credential with the "OpenAI Compatible" provider type, enter the service's base URL and API key, then link it to an agent role. When a user sends a chat message to that role, the system routes the request to the third-party service using the OpenAI API format and streams the response back.

**Why this priority**: This is the core value of the feature — without it, users cannot use any OpenAI-compatible third-party inference service.

**Independent Test**: Can be fully tested by creating an "OpenAI Compatible" credential with a valid third-party endpoint, linking it to a role, and sending a chat message. The agent responds with streamed AI output.

**Acceptance Scenarios**:

1. **Given** the credential creation form is open, **When** the user selects "OpenAI Compatible" as the provider type, **Then** the form shows an editable endpoint URL field, an API key field, and a placeholder suggesting a custom URL format.
2. **Given** an "OpenAI Compatible" credential with endpoint `https://oai.endpoints.kepler.ai.cloud.ovh.net` and a valid API key, **When** the user sends a chat message to a role linked to this provider, **Then** the system sends a POST request to `https://oai.endpoints.kepler.ai.cloud.ovh.net/v1/chat/completions` with the OpenAI request body format, and the response is streamed token-by-token to the user.
3. **Given** an "OpenAI Compatible" credential exists, **When** the user runs the connection test, **Then** the system validates connectivity against the custom endpoint URL.

---

### User Story 2 - Distinguish OpenAI-compatible from native OpenAI (Priority: P2)

A project administrator has both a native OpenAI credential and a third-party OpenAI-compatible credential (e.g., OVH). The system clearly distinguishes between the two in the credential list so the administrator can manage them separately.

**Why this priority**: Clarity prevents confusion when managing multiple credentials with similar API formats but different endpoints and billing.

**Independent Test**: Can be tested by creating both an "OpenAI" credential and an "OpenAI Compatible" credential and verifying they appear with distinct labels and badges in the credential list.

**Acceptance Scenarios**:

1. **Given** both an "OpenAI" and an "OpenAI Compatible" credential exist in the same project, **When** the user views the credentials list, **Then** each credential displays its provider type distinctly (e.g., "openai" vs "openai_compatible") so they are not confused.
2. **Given** the user edits an existing "OpenAI Compatible" credential, **When** the edit form opens, **Then** the endpoint URL field is editable and pre-filled with the current URL.

### Edge Cases

- What happens when the user enters an endpoint URL that does not support the OpenAI API format? The system shows the provider's error response after the connection test or first chat message (existing behavior from diagnostic logging).
- What happens when the third-party service requires a different API version or non-standard headers? The feature covers the standard OpenAI chat completions format only; services with non-standard extensions are out of scope.
- What happens when the endpoint URL has a trailing `/v1/chat/completions` path already included? The system strips trailing slashes from the base URL before appending the path, consistent with existing adapter behavior.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST offer an "OpenAI Compatible" provider type when creating AI credentials, in addition to the existing five types (Ollama, OpenAI, Anthropic, Azure OpenAI, Gemini).
- **FR-002**: The "OpenAI Compatible" credential form MUST show an editable endpoint URL field (required) and an API key field (required).
- **FR-003**: When sending chat messages through an "OpenAI Compatible" provider, the system MUST use the same request body format, authentication headers (`Authorization: Bearer`), streaming response parsing, and done-signal detection as the existing OpenAI adapter.
- **FR-004**: When sending chat messages through an "OpenAI Compatible" provider, the system MUST append `/v1/chat/completions` to the user-supplied base URL to form the request URL.
- **FR-005**: The connection test MUST work against the custom endpoint URL for "OpenAI Compatible" credentials.
- **FR-006**: The credential list MUST visually distinguish "OpenAI Compatible" credentials from native "OpenAI" credentials.

### Key Entities

- **AI Credential**: Extended with a new `provider_type` value of `openai_compatible`. No schema changes required — the `provider_type` column is a free-text string.

## Assumptions

- The "OpenAI Compatible" provider type reuses the OpenAI adapter's request/response format entirely (same body schema, same `Authorization: Bearer` header, same SSE streaming format with `data: [DONE]` terminator). No custom header or body extension support is needed.
- The internal identifier for the new provider type is `openai_compatible` (snake_case, consistent with `azure_openai`).
- No database migration is required — the existing `provider_type` TEXT column accepts any string value.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can create an "OpenAI Compatible" credential, link it to an agent role, and receive streamed AI responses from a third-party OpenAI-compatible service within the same time as other provider types.
- **SC-002**: The connection test succeeds against a valid OpenAI-compatible endpoint.
- **SC-003**: Existing provider types (Ollama, OpenAI, Anthropic, Azure OpenAI, Gemini) continue to work without any behavioral changes.
