# Feature Specification: Web Fetch JS Rendering

**Feature Branch**: `072-web-fetch-js-rendering`
**Created**: 2026-02-28
**Status**: Draft
**Input**: User description: "some page fetch with the web_fetch tool are mostly blank because dynamically loaded by js. we have to found a way to make the rendering possible to get the content of the real page after js hydration"

## Problem Statement

The existing `web_fetch` capability retrieves raw HTML from web pages, but many modern websites rely on JavaScript to render their content (SPAs, client-side frameworks, lazy-loaded content). When fetching these pages, the returned content is mostly blank or contains only skeleton/loader markup because the JavaScript has not been executed. This makes `web_fetch` unreliable for a significant portion of the modern web.

## Clarifications

### Session 2026-02-28

- Q: When the agent calls `web_fetch` without specifying a rendering preference, what should happen? → A: Always render — always use the JS rendering path for HTML pages by default
- Q: How should the system handle concurrent rendering requests? → A: External rendering service — a dedicated container (like SearXNG) that the node agent calls via HTTP API, following the established provider pattern
- Q: Should the rendering service be restricted from loading sub-resources from private/internal IPs? → A: Initial URL only — the node agent validates the initial URL against SSRF rules; the rendering service handles sub-resources freely (network isolation is a deployment concern)

## User Scenarios & Testing

### User Story 1 — Agent Fetches a JS-Rendered Page (Priority: P1)

An AI agent uses `web_fetch` on a URL that requires JavaScript execution (e.g., a React/Vue/Angular SPA, a page with lazy-loaded content) and receives the fully rendered page content instead of empty skeleton HTML.

**Why this priority**: This is the core problem — without JS rendering, `web_fetch` is useless on a large portion of modern websites. This directly blocks agent research tasks.

**Independent Test**: Fetch a known JS-rendered page (e.g., a page that shows "Loading..." without JS) and verify the returned content contains the actual rendered text, not just the loading placeholder.

**Acceptance Scenarios**:

1. **Given** a URL pointing to a JS-rendered page, **When** the agent calls `web_fetch` with that URL, **Then** the returned content contains the fully rendered page text (not just skeleton HTML or "Loading..." placeholders)
2. **Given** a URL pointing to a static HTML page, **When** the agent calls `web_fetch`, **Then** the page is fetched as before (no regression — static pages still work without invoking the JS rendering path)
3. **Given** a JS-rendered page that takes longer to hydrate, **When** the agent calls `web_fetch`, **Then** the system waits for the page content to stabilize before extracting text, up to a reasonable timeout

---

### User Story 2 — Graceful Fallback on Rendering Failure (Priority: P2)

When the JS rendering engine fails or times out for a particular page, the system falls back to returning the raw HTML content (same behavior as today) rather than returning an error.

**Why this priority**: Resilience is important — rendering failures should not break the existing capability. A degraded response (raw HTML) is better than no response.

**Independent Test**: Fetch a page with intentionally broken JavaScript or an extremely long render time, and verify the system returns raw HTML content instead of an error.

**Acceptance Scenarios**:

1. **Given** a page where JS rendering times out, **When** the agent calls `web_fetch`, **Then** the system returns the raw HTML converted to Markdown (same as current behavior) with a flag indicating rendering was not applied
2. **Given** a page where the rendering engine encounters an error, **When** the agent calls `web_fetch`, **Then** the system falls back to raw HTML extraction and does not propagate the rendering error

---

### User Story 3 — Rendering Opt-In Control (Priority: P3)

The agent can explicitly request whether JS rendering should be attempted via an optional parameter, allowing control over performance tradeoffs (rendering is slower than raw fetch).

**Why this priority**: Some agents know in advance whether a page needs JS rendering. Giving them control avoids unnecessary overhead for pages that are known to be static.

**Independent Test**: Call `web_fetch` with rendering explicitly disabled on a JS-rendered page and verify raw HTML is returned; call with rendering enabled and verify full content is returned.

**Acceptance Scenarios**:

1. **Given** a `web_fetch` call with rendering explicitly enabled, **When** the page requires JS, **Then** the system renders it and returns full content
2. **Given** a `web_fetch` call with rendering explicitly disabled, **When** the page requires JS, **Then** the system returns raw HTML (current behavior)
3. **Given** a `web_fetch` call with no rendering preference specified, **When** the page is fetched, **Then** the system always renders HTML pages with JavaScript (always-render default)

---

### Edge Cases

- What happens when a page requires authentication (login wall) before JS rendering can proceed? The system returns whatever content is visible without authentication, same as today.
- What happens when a page has infinite scroll or continuously loading content? The system captures the initial viewport/first render, not attempting to scroll or trigger additional loads.
- What happens when a page redirects via JavaScript (meta-refresh or `window.location`)? The system follows the redirect and renders the destination page.
- What happens when a page opens popups, dialogs, or cookie consent banners? The system extracts the main page content, ignoring overlay elements where possible.
- What happens when the rendering engine itself is unavailable or not installed? The system falls back to raw HTML fetch (current behavior) and logs a warning.

## Requirements

### Functional Requirements

- **FR-001**: System MUST execute JavaScript on fetched HTML pages to produce fully rendered DOM content before converting to Markdown
- **FR-002**: System MUST wait for the page to reach a stable state (network idle or DOM settled) before extracting content, with a configurable maximum wait time
- **FR-003**: System MUST fall back to raw HTML extraction (current behavior) when JS rendering fails or times out
- **FR-004**: System MUST support an optional parameter on `web_fetch` to control rendering behavior (enable, disable); the default when omitted is always-render for HTML pages
- **FR-005**: System MUST preserve all existing `web_fetch` behavior for non-HTML content types (JSON, XML, CSV, plain text are unaffected)
- **FR-006**: System MUST enforce SSRF protections (DNS pre-resolution, IP blocklist) on the initial URL before passing it to the rendering service; sub-resource requests made by the rendering service during page load are not subject to node-agent SSRF rules (network isolation of the rendering container is a deployment concern)
- **FR-007**: System MUST enforce the same download size limits and content truncation as the existing `web_fetch` capability
- **FR-008**: System MUST not execute JavaScript that navigates away from the target page (no popup windows, no cross-origin navigations)
- **FR-009**: System MUST strip cookie consent banners, overlay dialogs, and non-content elements where feasible during content extraction
- **FR-010**: System MUST include a `rendered` flag in the response indicating whether JS rendering was applied to the returned content
- **FR-011**: System MUST complete the full fetch-and-render cycle within a total timeout (rendering timeout is a subset of the overall request timeout)
- **FR-012**: System MUST delegate JS rendering to an external rendering service via HTTP API, following the established provider pattern (like SearXNG for search)
- **FR-013**: System MUST be configurable via environment variables to connect to the rendering service (service URL, optional API key)
- **FR-014**: System MUST treat the rendering service as an optional dependency — when unavailable or unconfigured, the system falls back to raw HTML extraction for all pages

### Assumptions

- JS rendering is performed by an external rendering service (dedicated container), not embedded in the node agent — following the same pattern as SearXNG for internet search
- The rendering service is configured via environment variables (e.g., service URL) and is an optional dependency — when unavailable, the system falls back to raw HTML
- The rendering timeout default is sufficient for most modern web pages (exact value determined during planning)
- Pages requiring authentication will not be rendered differently than today — no login automation
- Concurrency and resource management (browser pool, memory limits) are the responsibility of the external rendering service, not the node agent

## Success Criteria

### Measurable Outcomes

- **SC-001**: At least 90% of the top 100 JS-rendered websites return meaningful content (not blank/skeleton) when fetched with rendering enabled
- **SC-002**: Static HTML pages show no performance regression — fetch time remains within 20% of current baseline when rendering is disabled or not needed
- **SC-003**: Rendering failures never cause `web_fetch` to return an error — fallback to raw HTML succeeds 100% of the time
- **SC-004**: The full fetch-and-render cycle completes within 30 seconds for 95% of pages
- **SC-005**: Existing `web_fetch` unit tests continue to pass without modification (backward compatibility)
