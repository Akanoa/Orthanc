# Feature Specification: SearXNG Search Provider

**Feature Branch**: `070-searxng-search-provider`
**Created**: 2026-02-28
**Status**: Draft
**Input**: User description: "implement the searxng provider for internet search. don't forget to create a docker/searxng.Dockerfile to ease the deployment of the proxy. The searxng server must be authenticated to avoid ddos."

## User Scenarios & Testing

### User Story 1 - SearXNG Search Provider Implementation (Priority: P1)

When the `SEARCH_PROVIDER` environment variable is set to `searxng`, the node agent uses a self-hosted SearXNG instance to perform internet searches. The agent sends a query to the SearXNG JSON API and receives structured search results (title, URL, snippet) that are returned to the AI model for reasoning.

**Why this priority**: This is the core feature — without a working SearXNG provider, there is no value. The existing stub returns an error; this story replaces it with a real implementation.

**Independent Test**: Set `SEARCH_PROVIDER=searxng` and `SEARXNG_URL=http://localhost:8888`, start a SearXNG instance, and verify the agent returns real search results for a query like "Rust async runtime".

**Acceptance Scenarios**:

1. **Given** `SEARCH_PROVIDER=searxng` and `SEARXNG_URL` points to a running SearXNG instance, **When** the agent performs an internet search, **Then** the search returns results with title, URL, and snippet fields populated.
2. **Given** `SEARCH_PROVIDER=searxng` and `SEARXNG_URL` is not set, **When** the node agent starts, **Then** it panics with a clear error message indicating `SEARXNG_URL` is required.
3. **Given** `SEARCH_PROVIDER=searxng` and `SEARXNG_API_KEY` is set, **When** the agent sends a search request, **Then** the request includes an `Authorization: Bearer <key>` header.
4. **Given** the SearXNG instance is unreachable or returns a server error, **When** the agent performs a search, **Then** a `Transient` error is returned with a descriptive message so the AI model can inform the user.
5. **Given** the SearXNG instance returns an empty result set, **When** the agent performs a search, **Then** an empty results list is returned (not an error).

---

### User Story 2 - SearXNG Docker Deployment (Priority: P2)

Operators can deploy a pre-configured SearXNG instance using a provided Dockerfile. The Docker image includes authentication enabled by default (via a secret key) to prevent unauthorized access and DDoS abuse.

**Why this priority**: Without an easy deployment path, operators would have to manually configure SearXNG, which is error-prone and discourages adoption. This story makes deployment turnkey.

**Independent Test**: Build the Docker image, run it with a `SEARXNG_SECRET_KEY` env var, and verify: (a) requests without the key are rejected, (b) requests with the key return search results.

**Acceptance Scenarios**:

1. **Given** the Dockerfile at `docker/searxng.Dockerfile`, **When** an operator builds and runs it with `SEARXNG_SECRET_KEY=mysecret`, **Then** the SearXNG instance starts and listens on port 8080.
2. **Given** a running SearXNG container with `SEARXNG_SECRET_KEY=mysecret`, **When** a request is made without the `Authorization: Bearer mysecret` header, **Then** the request is rejected (HTTP 403 or 401).
3. **Given** a running SearXNG container with `SEARXNG_SECRET_KEY=mysecret`, **When** a request is made with `Authorization: Bearer mysecret`, **Then** the search succeeds and results are returned.
4. **Given** no `SEARXNG_SECRET_KEY` is set, **When** the container starts, **Then** authentication is disabled (open access) with a warning logged — allowing local development without extra setup.

---

### User Story 3 - Auto-Detection in Provider Factory (Priority: P3)

The provider factory (`create_search_provider()`) supports SearXNG in its auto-detection logic. When `SEARXNG_URL` is set (and no explicit `SEARCH_PROVIDER`), the factory automatically selects SearXNG.

**Why this priority**: Improves developer experience by reducing configuration, but the provider works fine with explicit `SEARCH_PROVIDER=searxng` from US1.

**Independent Test**: Set `SEARXNG_URL` and `SEARXNG_API_KEY` without setting `SEARCH_PROVIDER`, then verify the agent uses SearXNG.

**Acceptance Scenarios**:

1. **Given** `SEARXNG_URL` is set and `SEARCH_PROVIDER` is not set and `BRAVE_SEARCH_API_KEY` is not set, **When** the provider factory runs, **Then** it selects SearXNG.
2. **Given** both `BRAVE_SEARCH_API_KEY` and `SEARXNG_URL` are set and `SEARCH_PROVIDER` is not set, **When** the provider factory runs, **Then** it selects Brave (existing behavior preserved — Brave takes priority in auto-detection).
3. **Given** `SEARCH_PROVIDER=searxng` is explicitly set, **When** the provider factory runs, **Then** it selects SearXNG regardless of other env vars.

---

### Edge Cases

- What happens when the SearXNG instance returns malformed JSON? The provider returns an empty result set (not a crash).
- What happens when the SearXNG instance returns results with missing fields (no snippet, no URL)? Results with missing URLs are filtered out; missing snippets default to an empty string.
- What happens when `max_results` exceeds SearXNG's configured limit? The provider requests the max and returns whatever SearXNG provides (up to `max_results`).
- What happens on HTTP 429 (rate limit) from SearXNG? A `Transient` error is returned.
- What happens when the SearXNG API key is wrong? HTTP 403/401 is mapped to a `Transient` error with a message about invalid credentials.

## Requirements

### Functional Requirements

- **FR-001**: System MUST implement the `SearchProvider` trait for SearXNG, calling the SearXNG JSON API (`/search?format=json&q=...`).
- **FR-002**: System MUST read `SEARXNG_URL` from the environment to determine the SearXNG instance base URL.
- **FR-003**: System MUST read `SEARXNG_API_KEY` from the environment and, if set, include it as a `Bearer` token in the `Authorization` header on every request.
- **FR-004**: System MUST parse SearXNG JSON responses into `SearchResult` structs (title, URL, snippet), filtering out results with empty URLs and truncating fields to the same limits used by other providers (200 chars title, 500 chars snippet, 2048 chars URL).
- **FR-005**: System MUST map HTTP error statuses (401, 403, 429, 5xx) to `SearchError::Transient` with descriptive messages.
- **FR-006**: System MUST map network errors (timeout, connection refused) to `SearchError::Transient`.
- **FR-007**: System MUST provide a `docker/searxng.Dockerfile` that builds a SearXNG image with authentication support via an nginx reverse proxy.
- **FR-008**: The Docker image MUST use an nginx sidecar (or entrypoint script) that validates `Authorization: Bearer <SEARXNG_SECRET_KEY>` on incoming requests when `SEARXNG_SECRET_KEY` is set.
- **FR-009**: The provider factory MUST select SearXNG when `SEARCH_PROVIDER=searxng` and panic with a clear message if `SEARXNG_URL` is missing.
- **FR-010**: The provider factory SHOULD auto-detect SearXNG when `SEARXNG_URL` is set and no other provider is explicitly configured, with Brave taking priority if both `BRAVE_SEARCH_API_KEY` and `SEARXNG_URL` are present.
- **FR-011**: System MUST include unit tests for JSON response parsing, covering: basic results, empty results, malformed JSON, missing fields, max_results truncation.

### Key Entities

- **SearxngProvider**: Implements `SearchProvider` trait. Holds a `reqwest::Client`, the base URL, and an optional API key.
- **SearXNG JSON Response**: Contains a `results` array with objects having `title`, `url`, and `content` (snippet) fields.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Agent successfully returns search results when configured with `SEARCH_PROVIDER=searxng` and a valid SearXNG instance.
- **SC-002**: All unit tests for SearXNG JSON parsing pass (at least 6 test cases covering the edge cases listed above).
- **SC-003**: Docker image builds successfully and starts within 30 seconds.
- **SC-004**: Authenticated SearXNG instance rejects unauthenticated requests and accepts authenticated ones.
- **SC-005**: Existing search providers (Brave, DuckDuckGo) continue to work without any behavioral change.

## Assumptions

- SearXNG's JSON API format is stable and uses `results[].title`, `results[].url`, and `results[].content` fields (based on SearXNG documentation).
- The SearXNG Docker image is based on the official `searxng/searxng` image.
- Authentication is handled at the reverse proxy layer (nginx) since SearXNG itself does not natively support API key authentication.
- The nginx auth layer uses a simple `Authorization: Bearer <key>` check, which is sufficient for preventing casual DDoS/abuse but not for high-security scenarios.
- Port 8080 is used for the Docker container's external-facing port (configurable at `docker run` time).
