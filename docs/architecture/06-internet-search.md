# Web Capabilities (Search & Fetch)

This document covers the web-facing capabilities that allow AI agents to access public internet resources during task execution: `internet_search` for querying search engines and `web_fetch` for reading full web page content.

## Internet Search

The internet search capability allows AI agents to query the web for up-to-date information during task execution. It is registered as the `internet_search` tool in the capability system and is gated by the `internet_search` permission on agent roles.

## Architecture

```
Agent ReAct loop
  → internet_search tool call (query, max_results)
    → SearchProvider::search()
      → HTTP request to external search API
    ← SearchResponse { results: [{ title, url, snippet }] }
  ← Tool result formatted for the AI model
```

The search subsystem lives in `node-agent/src/capability/search/` and follows the pluggable provider pattern established by ADR-0015 (Capability Model).

## SearchProvider Trait

All providers implement a common trait defined in `node-agent/src/capability/search/mod.rs`:

```rust
pub trait SearchProvider: Send + Sync {
    fn name(&self) -> &str;
    async fn search(&self, query: &str, max_results: usize)
        -> Result<SearchResponse, SearchError>;
}
```

- **SearchResult**: `{ title, url, snippet }` — truncated to 200, 2048, and 500 characters respectively.
- **SearchError::Transient**: Network, timeout, rate-limit, or server errors. The agent may retry.
- **SearchError::InvalidQuery**: Malformed query (empty, too long). The agent should reformulate.

## Providers

### Brave Search

| | |
|---|---|
| **File** | `node-agent/src/capability/search/brave.rs` |
| **API** | Brave Search API (`api.search.brave.com/res/v1/web/search`) |
| **Auth** | API key via `X-Subscription-Token` header |
| **Requires** | `BRAVE_SEARCH_API_KEY` environment variable |
| **Best for** | Production use — reliable managed API with generous free tier |

Brave Search is a commercial API that returns structured JSON results. It requires a free API key from [brave.com/search/api](https://brave.com/search/api/). Results include title, URL, and description. The provider handles rate limiting (HTTP 429) and auth errors (HTTP 401) gracefully.

### DuckDuckGo

| | |
|---|---|
| **File** | `node-agent/src/capability/search/duckduckgo.rs` |
| **API** | DuckDuckGo HTML + d.js endpoint (unofficial) |
| **Auth** | None required |
| **Requires** | No environment variables |
| **Best for** | Fallback when no API key is available |

DuckDuckGo is scraped via a two-step process: (1) obtain a VQD session token from the homepage, (2) query the `links.duckduckgo.com/d.js` JSONP endpoint. This is an unofficial API and may be rate-limited on datacenter IPs. HTML parsing uses the `scraper` crate as a fallback. No API key is needed.

### SearXNG

| | |
|---|---|
| **File** | `node-agent/src/capability/search/searxng.rs` |
| **API** | SearXNG JSON API (`/search?format=json&q=...`) |
| **Auth** | Optional Bearer token via `Authorization` header |
| **Requires** | `SEARXNG_URL` environment variable |
| **Best for** | Self-hosted deployments with full control over search infrastructure |

SearXNG is a privacy-respecting meta-search engine that aggregates results from multiple upstream engines (Google, Bing, DuckDuckGo, etc.). It must be self-hosted. The node agent calls the JSON API endpoint, which must be enabled in SearXNG's `settings.yml` (`search.formats: [html, json]`).

A ready-to-use Docker image is provided at `docker/searxng.Dockerfile` with an nginx reverse proxy for Bearer token authentication (see Docker Deployment below).

## Provider Selection

The factory function `create_search_provider()` in `mod.rs` selects a provider at startup.

### Explicit Selection

Set `SEARCH_PROVIDER` to one of: `brave`, `duckduckgo`, `searxng`.

### Auto-Detection

When `SEARCH_PROVIDER` is not set, the factory auto-detects based on available environment variables:

| Priority | Condition | Provider Selected |
|----------|-----------|-------------------|
| 1 | `BRAVE_SEARCH_API_KEY` is set | Brave |
| 2 | `SEARXNG_URL` is set | SearXNG |
| 3 | (fallback) | DuckDuckGo |

## Environment Variables

| Variable | Used By | Required | Description |
|----------|---------|----------|-------------|
| `SEARCH_PROVIDER` | Node agent | No | Explicit provider selection: `brave`, `duckduckgo`, or `searxng` |
| `BRAVE_SEARCH_API_KEY` | Node agent | When using Brave | API key for Brave Search API |
| `SEARXNG_URL` | Node agent | When using SearXNG | Base URL of the SearXNG instance (e.g., `http://searxng:8080`) |
| `SEARXNG_API_KEY` | Node agent | No | Bearer token for authenticated SearXNG instances |
| `SEARXNG_SECRET_KEY` | Docker image | No | Secret for the nginx auth proxy in `docker/searxng.Dockerfile`. Should match `SEARXNG_API_KEY`. |

## Docker Deployment (SearXNG)

A pre-configured Docker image bundles SearXNG with an nginx auth proxy:

```bash
# Build
docker build -f docker/searxng.Dockerfile -t orthanc-searxng .

# Run with authentication
docker run -d -e SEARXNG_SECRET_KEY=my-secret -p 8080:8080 orthanc-searxng

# Run without authentication (local dev)
docker run -d -p 8080:8080 orthanc-searxng
```

The image architecture:

```
Client → nginx (:8080, auth check) → SearXNG (:8888, internal)
```

- When `SEARXNG_SECRET_KEY` is set, nginx validates the `Authorization: Bearer <key>` header. Requests without a valid token receive HTTP 403.
- When `SEARXNG_SECRET_KEY` is empty or unset, all requests pass through without authentication.

Configure the node agent to use it:

```bash
export SEARCH_PROVIDER=searxng
export SEARXNG_URL=http://localhost:8080
export SEARXNG_API_KEY=my-secret  # must match SEARXNG_SECRET_KEY
```

---

## Web Fetch

The web fetch capability allows AI agents to read the full content of a web page they already know the URL for. Where `internet_search` returns short snippets from search results, `web_fetch` retrieves and converts entire pages — giving agents access to detailed documentation, benchmark tables, pricing pages, and API references.

It is registered as the `web_fetch` tool in the capability system and gated by the `web_fetch` permission (assigned to the Analyst and Developer roles by default).

### Architecture

```
Agent ReAct loop
  → web_fetch tool call (url, max_length?, render?)
    → URL validation (scheme, length)
    → DNS pre-resolution + SSRF check
    → HTTP GET with pinned IP (reqwest + resolve())
    → Content-type routing:
        text/html        → [optional JS rendering] → html2md → Markdown
        application/json → as-is
        text/xml         → as-is
        text/csv         → as-is
        text/plain       → as-is
        other            → reject (Permanent error)
    → Download size enforcement (5 MB limit)
    → Content truncation (max_length, default 100K chars)
  ← FetchResult { content, url, content_type, truncated, content_length, rendered }
```

The fetch module lives in `node-agent/src/capability/fetch/` with the render subsystem in `node-agent/src/capability/render/`:

| File | Purpose |
|------|---------|
| `fetch/mod.rs` | URL validation, DNS resolution, HTTP client, content-type routing, download size enforcement, HTML-to-Markdown conversion, content truncation, render integration |
| `fetch/ssrf.rs` | IP blocklist check (`is_blocked_ip`) for SSRF protection |
| `render/mod.rs` | `RenderProvider` trait, `RenderResult`/`RenderError` types, `create_render_provider()` factory |
| `render/browserless.rs` | Browserless headless Chrome provider implementation |

### Tool Contract

**Input schema**:

```json
{
  "type": "object",
  "properties": {
    "url": {
      "type": "string",
      "description": "The URL to fetch. Must use http:// or https:// scheme.",
      "minLength": 10,
      "maxLength": 2048
    },
    "max_length": {
      "type": "integer",
      "description": "Maximum number of characters to return. Content exceeding this is truncated. Default: 100000.",
      "minimum": 1000,
      "maximum": 100000,
      "default": 100000
    },
    "render": {
      "type": "boolean",
      "description": "Whether to execute JavaScript and render the page before extracting content. Default: true. Set to false for known-static pages to reduce latency.",
      "default": true
    }
  },
  "required": ["url"],
  "additionalProperties": false
}
```

**Output schema**:

```json
{
  "type": "object",
  "properties": {
    "content": {
      "type": "string",
      "description": "Page content as Markdown (for HTML) or raw text (for JSON/XML/plain text)"
    },
    "url": {
      "type": "string",
      "description": "Final URL after following redirects"
    },
    "content_type": {
      "type": "string",
      "description": "Original Content-Type header from the server response"
    },
    "truncated": {
      "type": "boolean",
      "description": "True if content was truncated to fit max_length"
    },
    "content_length": {
      "type": "integer",
      "description": "Length of the returned content in characters"
    },
    "rendered": {
      "type": "boolean",
      "description": "True if JavaScript rendering was applied to the returned content. False if raw HTML was used (rendering disabled, unavailable, or failed)."
    }
  },
  "required": ["content", "url", "content_type", "truncated", "content_length", "rendered"]
}
```

### JavaScript Rendering

Many modern web pages load content dynamically via JavaScript (SPAs, React, Vue, etc.). Without JS execution, `web_fetch` would return skeleton HTML with loading placeholders instead of the actual page content.

To solve this, `web_fetch` optionally delegates to a headless browser rendering service before converting HTML to Markdown. This is transparent to the agent — the tool returns fully rendered content by default.

#### Rendering Flow

```
fetch_url()
  → HTTP GET (raw HTML)
  → Is HTML and render=true and provider available?
    → Yes: RenderProvider::render(url, 15s timeout)
      → Success: use rendered HTML for Markdown conversion (rendered=true)
      → Failure: fall back to raw HTML (rendered=false, warn logged)
    → No: use raw HTML (rendered=false)
  → html2md conversion
  → truncation
```

The raw HTTP fetch always happens first. If rendering fails for any reason (timeout, service down, render error), the system gracefully falls back to the raw HTML — no error is returned to the agent.

#### RenderProvider Trait

All rendering backends implement the trait defined in `node-agent/src/capability/render/mod.rs`:

```rust
pub trait RenderProvider: Send + Sync {
    fn name(&self) -> &str;
    async fn render(&self, url: &str, timeout: Duration)
        -> Result<RenderResult, RenderError>;
}
```

- **RenderResult**: `{ html, final_url }` — the fully rendered HTML after JS execution.
- **RenderError::Timeout**: Page did not reach a stable state within the timeout.
- **RenderError::ServiceUnavailable**: Rendering service is down or unreachable.
- **RenderError::RenderFailed**: Rendering service returned an error for the specific page.

#### Browserless Provider

| | |
|---|---|
| **File** | `node-agent/src/capability/render/browserless.rs` |
| **API** | Browserless `/content` endpoint (HTTP POST, JSON body) |
| **Auth** | Optional Bearer token via `Authorization` header |
| **Requires** | `BROWSERLESS_URL` environment variable |
| **Image** | `ghcr.io/browserless/chromium` |

Browserless is an open-source headless Chrome service. The provider POSTs to `{base_url}/content` with:

```json
{
  "url": "https://example.com",
  "gotoOptions": {
    "waitUntil": "networkidle2",
    "timeout": 15000
  }
}
```

HTTP status mapping: 200 → success, 408 → Timeout, 500 → RenderFailed, 503 → ServiceUnavailable.

#### Render Provider Selection

The factory function `create_render_provider()` in `render/mod.rs` selects a provider at startup:

| `RENDER_PROVIDER` | `BROWSERLESS_URL` | Result |
|--------------------|-------------------|--------|
| `browserless` | set | Browserless provider |
| `browserless` | not set | **panic** (required) |
| `none` | any | Rendering disabled |
| not set | set | Auto-detect → Browserless |
| not set | not set | Rendering disabled |

#### Docker Deployment (Browserless)

A Dockerfile is provided at `docker/browserless.Dockerfile`:

```bash
# Build
docker build -f docker/browserless.Dockerfile -t orthanc-browserless .

# Run (default port 3000)
docker run -d -p 3000:3000 orthanc-browserless

# Run on custom port
docker run -d -e PORT=8080 -p 8080:8080 orthanc-browserless

# Run with token authentication
TOKEN=$(openssl rand -hex 32)
docker run -d -e TOKEN=$TOKEN -p 3000:3000 orthanc-browserless
```

Then configure the node agent:

```bash
export BROWSERLESS_URL=http://localhost:3000
export BROWSERLESS_TOKEN=$TOKEN  # must match TOKEN from the container
```

#### Render Environment Variables

| Variable | Used By | Required | Description |
|----------|---------|----------|-------------|
| `RENDER_PROVIDER` | Node agent | No | Explicit provider selection: `browserless` or `none` |
| `BROWSERLESS_URL` | Node agent | When using Browserless | Base URL of the Browserless instance (e.g., `http://localhost:3000`) |
| `BROWSERLESS_TOKEN` | Node agent | No | Bearer token for authenticated Browserless instances. Must match the `TOKEN` env var on the Browserless container. |
| `PORT` | Docker image | No | Port the Browserless container listens on. Default: `3000` |
| `TOKEN` | Docker image | No | When set, Browserless requires `Authorization: Bearer <token>` on all requests. Should match `BROWSERLESS_TOKEN`. |

### SSRF Protection

To prevent Server-Side Request Forgery, the fetch module resolves DNS before making the HTTP request and checks all resolved IP addresses against a blocklist:

| Blocked Range | Description |
|---------------|-------------|
| `127.0.0.0/8` | IPv4 loopback |
| `::1` | IPv6 loopback |
| `10.0.0.0/8` | Private class A |
| `172.16.0.0/12` | Private class B |
| `192.168.0.0/16` | Private class C |
| `169.254.0.0/16` | Link-local (includes cloud metadata `169.254.169.254`) |
| `fe80::/10` | IPv6 link-local |
| `fc00::/7` | IPv6 unique local |
| `0.0.0.0/8` | Unspecified / "this" network |
| `100.64.0.0/10` | CGNAT (RFC 6598) |
| `198.18.0.0/15` | Benchmarking (RFC 2544) |
| `::ffff:x.x.x.x` | IPv4-mapped IPv6 (checked against IPv4 rules) |

After SSRF validation, the verified IP is pinned via `reqwest::ClientBuilder::resolve()` to prevent TOCTOU race conditions between DNS resolution and the HTTP connection.

### Content-Type Routing

| Content-Type | Action |
|-------------|--------|
| `text/html`, `application/xhtml+xml` | Convert to Markdown via `fast_html2md` (Cloudflare `lol_html` streaming rewriter) |
| `text/plain`, `application/json`, `text/xml`, `application/xml`, `text/csv` | Return as-is |
| Everything else | Reject with Permanent error |

### Error Handling

| Condition | Error Type | Retry |
|-----------|-----------|-------|
| Malformed URL, non-HTTP scheme | InvalidInput | No |
| SSRF blocked (private IP) | InvalidInput | No |
| Timeout (15s) | Transient | Yes (5s) |
| DNS failure | Transient | Yes (5s) |
| HTTP 429 | Transient | Yes (10s) |
| HTTP 5xx | Transient | Yes (5s) |
| HTTP 401/403 | Permanent | No |
| HTTP 404 | Permanent | No |
| Unsupported content type | Permanent | No |
| Download > 5 MB | Transient | No |
| JS rendering timeout | *(no error)* | Fallback to raw HTML, `rendered=false` |
| JS rendering service down | *(no error)* | Fallback to raw HTML, `rendered=false` |
| JS rendering failed | *(no error)* | Fallback to raw HTML, `rendered=false` |

Rendering failures never propagate as errors to the agent. All three `RenderError` variants are caught, logged at warn level, and the system falls back to the raw HTML content.

### Permission

The `web_fetch` permission (category: `operational`) is defined in Flyway migration V028 and assigned to the Analyst and Developer roles by default. Agents in other roles (Designer, Architect, Merge Master) do not have access unless explicitly granted.
