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
  → web_fetch tool call (url, max_length?)
    → URL validation (scheme, length)
    → DNS pre-resolution + SSRF check
    → HTTP GET with pinned IP (reqwest + resolve())
    → Content-type routing:
        text/html        → fast_html2md → Markdown
        application/json → as-is
        text/xml         → as-is
        text/csv         → as-is
        text/plain       → as-is
        other            → reject (Permanent error)
    → Download size enforcement (5 MB limit)
    → Content truncation (max_length, default 100K chars)
  ← FetchResult { content, url, content_type, truncated, content_length }
```

The fetch module lives in `node-agent/src/capability/fetch/` with two sub-modules:

| File | Purpose |
|------|---------|
| `fetch/mod.rs` | URL validation, DNS resolution, HTTP client, content-type routing, download size enforcement, HTML-to-Markdown conversion, content truncation |
| `fetch/ssrf.rs` | IP blocklist check (`is_blocked_ip`) for SSRF protection |

### Tool Contract

**Input**:
- `url` (string, required): The URL to fetch. Must use `http://` or `https://`.
- `max_length` (integer, optional): Maximum content characters to return (1,000–100,000). Default: 100,000.

**Output**:
- `content` (string): Page content as Markdown (HTML) or raw text (JSON/XML/CSV/plain text).
- `url` (string): Final URL after following redirects.
- `content_type` (string): Original Content-Type header.
- `truncated` (boolean): True if content was truncated to fit `max_length`.
- `content_length` (integer): Length of returned content in characters.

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

### Permission

The `web_fetch` permission (category: `operational`) is defined in Flyway migration V028 and assigned to the Analyst and Developer roles by default. Agents in other roles (Designer, Architect, Merge Master) do not have access unless explicitly granted.
