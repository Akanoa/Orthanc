# Research: AI Provider Adapters

## Decision 1: Provider Adapter Implementation

**Decision**: Implement the adapter pattern as a `match` on `providerType` string inside the existing `queryProviderModels()` method, not as separate adapter classes.

**Rationale**: With 4 providers, each differing only in (1) model listing URL path, (2) auth header name/value, and (3) any extra headers, a simple match expression is sufficient. The differences are 3-5 lines per branch. Extracting to separate classes would be overengineered for this scope.

**Alternatives considered**:
- Trait-based adapter with separate implementations per provider: Rejected — 4 classes for what amounts to header configuration differences. Violates Constitution Principle I (premature abstraction with < 3 concrete uses of shared logic).
- Configuration map (providerType → config object): Viable but less readable than pattern matching for 4 cases. Could be adopted if providers grow beyond ~8.

## Decision 2: Anthropic API Protocol

**Decision**: Query `GET /v1/models` with headers `x-api-key: {key}` and `anthropic-version: 2023-06-01`. Parse response `{ "data": [{ "id": "model-name", ... }] }`.

**Rationale**: This is the documented Anthropic API. The `anthropic-version` header is required by their API and `2023-06-01` is the stable version that supports model listing.

## Decision 3: OpenAI API Protocol

**Decision**: Query `GET /v1/models` with header `Authorization: Bearer {key}`. Parse response `{ "data": [{ "id": "model-name", ... }] }`.

**Rationale**: Standard OpenAI API protocol. Also works for all OpenAI-compatible services (vLLM, LiteLLM, etc.) when users enter a custom endpoint URL.

## Decision 4: Azure OpenAI API Protocol

**Decision**: Query `GET /openai/models?api-version=2024-06-01` with header `api-key: {key}`. Parse response `{ "data": [{ "id": "model-name", ... }] }`.

**Rationale**: Azure OpenAI uses a distinct endpoint path (`/openai/models` instead of `/v1/models`) and requires the `api-version` query parameter. The auth header is `api-key` (not `Authorization: Bearer`). API version `2024-06-01` is the current stable GA version.

## Decision 5: Ollama Migration to /v1/models

**Decision**: Replace the existing Ollama-specific `GET /api/tags` call with `GET /v1/models` (OpenAI-compatible mode). Parse the same `{ "data": [{ "id": "..." }] }` format.

**Rationale**: Ollama has supported the OpenAI-compatible `/v1/models` endpoint since v0.1.14 (widely deployed). This unifies the response parsing for 3 of the 4 providers (Ollama, OpenAI, Anthropic), reducing code paths. Azure uses the same response format but at a different path.

## Decision 6: Frontend Endpoint URL Auto-Fill

**Decision**: For Anthropic and OpenAI, the backend sets the endpoint URL on save if the request doesn't include one (or if it's empty). The frontend hides the URL field for these types. For Ollama and Azure OpenAI, the URL field remains visible and required.

**Rationale**: Cloud providers have fixed API URLs. Requiring users to type them is friction with no value. Storing the URL in the database (even auto-filled) preserves flexibility for potential proxy scenarios and provides consistent data for display/audit.
