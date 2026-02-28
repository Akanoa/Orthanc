# Internet Search Capability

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
