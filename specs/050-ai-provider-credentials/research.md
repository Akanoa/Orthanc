# Research: AI Provider Credentials

## Decision 1: Database Schema Design

**Decision**: Single `project_ai_providers` table with a `provider_type` TEXT column (not a DB enum) and a single `encrypted_api_key` BYTEA column for credentials.

**Rationale**: Unlike git repositories which have polymorphic credential types (HTTPS vs SSH with different fields), AI providers share a uniform credential shape: endpoint URL + optional API key. A single encrypted column suffices. Using TEXT for provider_type (not a PostgreSQL ENUM) ensures adding new provider types (Anthropic, Gemini) requires no schema migration — just new connectivity test logic.

**Alternatives considered**:
- PostgreSQL ENUM for provider_type: Rejected — adding a new enum value requires a migration (`ALTER TYPE ... ADD VALUE`), violating SC-005.
- Separate tables per provider: Rejected — overengineered for uniform credential shape.
- JSONB for extensible provider-specific config: Deferred — the current fields (URL, API key, model name) cover Ollama, Anthropic, and Gemini. JSONB can be added later if provider-specific settings are needed.

## Decision 2: Connectivity Test Implementation

**Decision**: Use sttp HTTP client to query the provider's model listing endpoint. For Ollama: `GET {endpoint}/api/tags`. Forward stored API key as `Authorization: Bearer {key}` header if configured.

**Rationale**: sttp is already a project dependency (used for other HTTP client needs). The model listing endpoint serves double duty: validates connectivity AND returns available models for the dropdown (FR-008, FR-012). No need for a separate health check endpoint.

**Alternatives considered**:
- Shell out to `curl`: Rejected — requires subprocess management, harder to test, inconsistent with Scala-native approach.
- Provider-specific SDK: Rejected — adds heavy dependencies, violates Technology Agnosticism principle. A simple HTTP call to a REST endpoint is sufficient.
- TCP socket probe: Rejected — validates reachability but not authentication or API compatibility.

## Decision 3: Model Listing Response Format

**Decision**: The model listing endpoint returns a flat list of model name strings. Provider-specific details (size, digest, family) are not exposed.

**Rationale**: The frontend needs model names for a dropdown. Exposing provider-specific metadata would leak provider internals into the UI. A simple `List[String]` is sufficient for model selection across all providers.

**Alternatives considered**:
- Rich model objects (name, size, parameters): Deferred — useful for future "model info" feature but not needed for selection dropdown.
- Paginated model list: Not needed — providers typically have < 50 models.

## Decision 4: Authentication Header Convention

**Decision**: When an API key is configured, send it as `Authorization: Bearer {key}` for all provider types. Provider-specific auth schemes can be added later.

**Rationale**: Bearer token auth is the standard for Anthropic (`x-api-key` header actually, but can be adapted), Gemini, and Ollama behind a reverse proxy. For the Ollama MVP, Bearer is the most common reverse proxy auth scheme.

**Alternatives considered**:
- Provider-specific header names (e.g., `x-api-key` for Anthropic): Deferred to when Anthropic support is added. The provider adapter can override the header name.
- Basic auth: Less common for AI providers.

## Decision 5: Frontend Integration Point

**Decision**: Add the AI provider section to the existing project detail view in `nodes.js`, below the git repositories section. Same card-based layout pattern.

**Rationale**: Users manage both git repos and AI providers as project settings. Placing them in the same view maintains a single project configuration surface. The card pattern (label, type badge, URL, action buttons) is already established.

**Alternatives considered**:
- Separate tab/page for AI providers: Rejected — fragments the project settings experience. One view for all project resources.
- New standalone view file: Rejected — would duplicate the project context loading logic. Better to extend the existing view.

## Decision 6: Ollama Model Listing Endpoint

**Decision**: Use `GET {endpoint}/api/tags` which returns `{ "models": [{ "name": "llama3", ... }] }`. Extract the `name` field from each model object.

**Rationale**: This is the standard Ollama REST API endpoint for listing locally available models. It's lightweight, returns immediately (no computation), and is available in all Ollama versions.

**Alternatives considered**:
- `GET /api/ps` (running models only): Rejected — would miss models that are pulled but not loaded.
- `GET /` (version check): Only validates reachability, doesn't list models.
