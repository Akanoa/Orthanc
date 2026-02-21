# Research: Gemini AI Provider

## Decision 1: Gemini API Protocol

**Decision**: Query `GET /v1beta/models` with header `x-goog-api-key: {key}`. Parse response `{ "models": [{ "name": "models/gemini-2.0-flash", ... }] }`.

**Rationale**: The Google AI (Gemini) API uses a custom header `x-goog-api-key` for authentication — not a Bearer token and not the legacy `?key=` query parameter. The header method is preferred for security (avoids key leaking in URLs/logs). The `/v1beta/models` endpoint returns all available models including the latest ones. The `/v1/models` (stable) endpoint exists but may lag behind on newer model availability.

**Alternatives considered**:
- Query parameter authentication (`?key=API_KEY`): Works but exposes the key in URLs, access logs, and proxy logs. Rejected for security.
- `/v1/models` instead of `/v1beta/models`: Fewer models returned and may not include the latest. Both are valid but `/v1beta` is what Google's own SDKs default to.
- Bearer token in Authorization header: Not supported by the Gemini API.

## Decision 2: Response Format Parsing

**Decision**: Add Gemini-specific response parsing alongside the existing OpenAI-format parsing. Gemini returns `{ "models": [{ "name": "models/gemini-2.0-flash" }] }` instead of `{ "data": [{ "id": "model-name" }] }`. Strip the `models/` prefix from the `name` field to produce clean model identifiers.

**Rationale**: The existing `queryProviderModels()` method assumes all providers return the OpenAI-compatible `{ "data": [{ "id": "..." }] }` format. Gemini uses a different structure: a top-level `models` array with `name` fields that include a `models/` prefix. This requires branching the response parsing — either in the pattern match or after the HTTP call. Since only Gemini has this difference, a simple conditional on `providerType` after the response is the cleanest approach.

**Alternatives considered**:
- Force Gemini into the OpenAI format with a response transformer: Overengineered for a single provider.
- Use a separate method for Gemini: Duplicates the HTTP client code. The current method structure (URL/headers differ, then shared HTTP call, then parse) works well with a parse-time branch.

## Decision 3: Provider Form Configuration

**Decision**: Gemini is a cloud provider with `showUrl: false` and `defaultUrl: "https://generativelanguage.googleapis.com"`. API key is required.

**Rationale**: Gemini (Google AI) has a single fixed API endpoint. Users should not need to enter or see the URL. This is consistent with Anthropic and OpenAI treatment. The API key is mandatory — Google AI has no unauthenticated access.

## Decision 4: Adapter Pattern — Match Branch, Not Separate Class

**Decision**: Add a `"gemini"` case to the existing `providerType match` in `queryProviderModels()`. No separate adapter class.

**Rationale**: Consistent with the approach taken in feature 051. With 5 providers, each differing in URL path, auth header, and response parsing, a match expression is still manageable. The constitution prohibits premature abstraction (Principle I) until 3+ concrete uses of shared logic exist. A config-map approach could be considered if providers grow beyond ~8, but that's a future concern.
