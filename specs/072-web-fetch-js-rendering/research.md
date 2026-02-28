# Research: Web Fetch JS Rendering

**Feature**: 072-web-fetch-js-rendering
**Date**: 2026-02-28

## Decision 1: Rendering Service Selection

**Decision**: Use **Browserless** (`ghcr.io/browserless/chromium`) as the primary rendering service.

**Rationale**: Browserless is a mature, production-grade headless Chrome service with an HTTP API purpose-built for content extraction. Its `/content` endpoint accepts a URL and returns fully rendered HTML after JavaScript execution, which maps directly to our use case. It handles browser lifecycle, tab pooling, and concurrency internally — the node agent only needs a simple HTTP POST.

**Alternatives Considered**:
- **Steel Browser** (`ghcr.io/steel-dev/steel-browser`): Apache 2.0 license, newer project. `/v1/scrape` endpoint. Good runner-up but less mature, smaller community, documentation less complete. Could be added as a second provider later.
- **Prerender** (prerender/prerender): MIT license, lightweight. Simpler API. Better suited as a caching/prerender proxy than real-time rendering for arbitrary URLs. Could be a fallback option.
- **Rendertron** (Google): Archived/deprecated. No longer maintained. Do not use.
- **Splash** (Scrapinghub): Uses QtWebKit, not Chromium. Effectively dead — last release 2023. Do not use.
- **Playwright-as-a-service**: No official HTTP API server. Would require building a custom wrapper. Unnecessary when Browserless already wraps Chromium with a production API.

**Key Browserless Details**:
- Docker image: `ghcr.io/browserless/chromium` (free tier available)
- `/content` endpoint: POST with `{"url": "...", "waitForSelector": {...}, "gotoOptions": {"waitUntil": "networkidle2"}}` → returns rendered HTML
- Built-in concurrency management, queue depth, timeouts
- License: SSPL (acceptable for internal/self-hosted use; not embedding in distributed software)

## Decision 2: Provider Pattern

**Decision**: Follow the established `SearchProvider` factory pattern — a `RenderProvider` trait with factory function based on `RENDER_PROVIDER` env var.

**Rationale**: The codebase already has a clean provider pattern in `search/mod.rs` with trait + factory + auto-detection. Reusing this pattern ensures consistency and minimizes cognitive overhead. The env var naming follows `SEARCH_PROVIDER` → `RENDER_PROVIDER`.

**Alternatives Considered**:
- Hardcoding Browserless directly: Rejected — violates technology agnosticism principle and prevents users from choosing alternatives.
- Configuration file: Rejected — env vars are the established pattern for service configuration in this project.

## Decision 3: Integration Point

**Decision**: Modify `fetch_url()` in `fetch/mod.rs` to attempt rendering for HTML content types, falling back to raw HTML on failure or when rendering is unavailable.

**Rationale**: The rendering step is a transparent enhancement of the existing fetch pipeline. The SSRF check, URL validation, and content truncation all remain in `fetch_url()`. Only the "convert HTML to Markdown" step (currently `html2md::rewrite_html()`) is preceded by an optional rendering pass. This keeps the change minimal and backward-compatible.

**Flow**:
1. Existing: validate URL → SSRF check → HTTP GET → detect content-type → HTML→Markdown → truncate
2. New: validate URL → SSRF check → [if HTML & rendering enabled: call render provider → get rendered HTML] → fallback: HTTP GET → HTML→Markdown → truncate

## Decision 4: Wait Strategy

**Decision**: Use `networkidle2` (no more than 2 network connections for 500ms) as the default wait strategy, with a 15-second rendering timeout.

**Rationale**: `networkidle2` is the standard strategy for SPA hydration — it waits until the page has "settled" (most XHR/fetch calls complete) without waiting for truly idle (which some pages with analytics never reach). 15s timeout matches the existing fetch timeout and covers 95%+ of pages.

**Alternatives Considered**:
- `networkidle0` (zero connections for 500ms): Too strict — many pages have persistent WebSocket or analytics connections.
- `domcontentloaded`: Too early — doesn't wait for async JS to render content.
- `load`: Doesn't account for post-load JavaScript rendering.
- Custom selector waiting: Too page-specific; can't generalize across arbitrary URLs.

## Decision 5: Rendering Opt-In Parameter

**Decision**: Add optional `render` parameter to `web_fetch` tool. Default: `true` (always render HTML pages). Agents can pass `render: false` to skip rendering for known-static pages.

**Rationale**: Per clarification session, the default is always-render. The opt-out allows agents to save latency on known-static pages (API docs, raw HTML files, etc.).

## Decision 6: Docker Setup

**Decision**: Provide a `docker/browserless.Dockerfile` (or docker-compose snippet) following the SearXNG pattern for local development and deployment.

**Rationale**: SearXNG already has `docker/searxng.Dockerfile` with nginx proxy and optional auth token. Browserless needs similar treatment — a configured container with optional token auth via env var.

**Key env vars**:
- `RENDER_PROVIDER`: `"browserless"` | `"none"` (auto-detect if unset)
- `BROWSERLESS_URL`: URL of the Browserless instance (e.g., `http://browserless:3000`)
- `BROWSERLESS_TOKEN`: Optional API token for authenticated Browserless instances
