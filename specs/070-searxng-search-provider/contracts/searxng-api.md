# Contract: SearXNG JSON API

**Type**: External HTTP API (consumed by node-agent)
**Provider**: Self-hosted SearXNG instance
**Consumer**: `SearxngProvider` in `node-agent/src/capability/search/searxng.rs`

## Endpoint

```
GET {SEARXNG_URL}/search?q={query}&format=json&categories=general&pageno=1
```

### Request

| Parameter | Location | Required | Description |
|-----------|----------|----------|-------------|
| `q` | Query string | Yes | URL-encoded search query |
| `format` | Query string | Yes | Must be `json` |
| `categories` | Query string | No | Default: `general` |
| `pageno` | Query string | No | Page number (default: 1) |
| `language` | Query string | No | Language code (e.g., `en`, `all`) |
| `Authorization` | Header | Conditional | `Bearer <SEARXNG_API_KEY>` — required when the SearXNG instance is behind an auth proxy |

### Response (200 OK)

```json
{
  "query": "rust async runtime",
  "number_of_results": 1250000,
  "results": [
    {
      "title": "Tokio - An asynchronous Rust runtime",
      "url": "https://tokio.rs/",
      "content": "Tokio is an event-driven, non-blocking I/O platform for writing asynchronous applications.",
      "engine": "google",
      "engines": ["google", "bing"],
      "category": "general",
      "score": 9.5,
      "parsed_url": ["https", "tokio.rs", "/", "", "", ""],
      "positions": [1, 2],
      "template": "default.html",
      "publishedDate": null,
      "thumbnail": null
    }
  ],
  "suggestions": ["rust tokio tutorial"],
  "corrections": [],
  "infoboxes": []
}
```

### Error Responses

| Status | Meaning | Node-agent mapping |
|--------|---------|--------------------|
| 200 | Success | Parse results |
| 400 | Bad request (malformed query) | `SearchError::InvalidQuery` |
| 401 | Unauthorized (bad API key) | `SearchError::Transient` with auth error message |
| 403 | Forbidden (JSON format not enabled, or bad auth) | `SearchError::Transient` with descriptive message |
| 429 | Rate limited | `SearchError::Transient` with rate limit message |
| 5xx | Server error | `SearchError::Transient` with server error message |

### Fields Used by Node-Agent

Only these fields are deserialized from the `results` array:

| Field | Type | Mapping |
|-------|------|---------|
| `title` | string | `SearchResult.title` (truncated to 200 chars) |
| `url` | string | `SearchResult.url` (truncated to 2048 chars) |
| `content` | string (nullable) | `SearchResult.snippet` (default `""`, truncated to 500 chars) |

All other fields are ignored via `serde(default)` / skipped by not being in the struct.

## Docker Auth Proxy Contract

When deployed via `docker/searxng.Dockerfile`, the SearXNG instance sits behind an nginx reverse proxy.

### Authentication Flow

```
Client → nginx (:8080) → SearXNG (:8888 internal)
         ↓
    Check Authorization header
    if SEARXNG_SECRET_KEY is set:
      - Missing/wrong token → 403 {"error": "forbidden"}
      - Correct token → proxy to SearXNG
    if SEARXNG_SECRET_KEY is empty:
      - All requests pass through (no auth)
```

### Environment Variables

| Variable | Container | Description |
|----------|-----------|-------------|
| `SEARXNG_SECRET_KEY` | Docker | Bearer token for nginx auth. Empty = no auth. |
| `SEARXNG_URL` | Node-agent | Full URL to reach the container (e.g., `http://searxng:8080`) |
| `SEARXNG_API_KEY` | Node-agent | Bearer token value. Should match `SEARXNG_SECRET_KEY`. |
