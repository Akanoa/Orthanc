# Data Model: Internet Search Capability

**Feature**: 068-internet-search-capability
**Date**: 2026-02-28 (revised)

## Database Changes

**None.** This feature is entirely within the Rust node-agent. No new tables, columns, or migrations are required. The `internet_search` permission already exists in `platform_permissions` (seeded by V024 migration from feature 057).

## Rust Types

### SearchProvider Trait

```rust
#[async_trait]
pub trait SearchProvider: Send + Sync {
    /// Unique identifier for this provider (e.g., "duckduckgo", "searxng")
    fn name(&self) -> &str;

    /// Perform a web search and return results.
    async fn search(&self, query: &str, max_results: usize)
        -> Result<SearchResponse, SearchError>;
}
```

Pluggable interface for search backends. Implementations:
- `DuckDuckGoProvider` — shipped (v1), HTML scraping via `reqwest` + `scraper`
- `SearxngProvider` — stubbed (future), JSON API client

### SearchResponse

```rust
pub struct SearchResponse {
    pub results: Vec<SearchResult>,
    pub query: String,
}
```

### SearchResult

```rust
pub struct SearchResult {
    pub title: String,
    pub url: String,
    pub snippet: String,
}
```

Each result is bounded:
- `title`: max 200 characters (truncated)
- `snippet`: max 500 characters (truncated)
- `url`: max 2048 characters (standard URL limit)

### SearchError

```rust
pub enum SearchError {
    /// Network/timeout error — agent may retry
    Transient { message: String },
    /// Invalid query (empty, too long)
    InvalidQuery { message: String },
}
```

Maps directly to `CapabilityError` variants:
- `Transient` → `CapabilityError::Transient`
- `InvalidQuery` → `CapabilityError::InvalidInput`

### InternetSearchCapability

```rust
pub struct InternetSearchCapability {
    provider: Box<dyn SearchProvider>,
}
```

Unlike other built-in capabilities (unit structs), this one holds state: the search provider instance. Constructed during `register_builtins()` based on configuration.

### Provider Selection (at startup)

```rust
fn create_search_provider() -> Box<dyn SearchProvider> {
    match std::env::var("SEARCH_PROVIDER").as_deref() {
        Ok("searxng") => {
            // Future: SearxngProvider::new(std::env::var("SEARXNG_URL").unwrap())
            panic!("SearXNG provider not yet implemented")
        }
        _ => Box::new(DuckDuckGoProvider::new()),
    }
}
```

Default: DuckDuckGo (no configuration needed).

## Tool Input Schema (JSON Schema)

```json
{
  "type": "object",
  "properties": {
    "query": {
      "type": "string",
      "description": "The search query to perform. Be specific and use keywords for best results.",
      "minLength": 1,
      "maxLength": 500
    },
    "max_results": {
      "type": "integer",
      "description": "Maximum number of results to return. Defaults to 5.",
      "minimum": 1,
      "maximum": 10,
      "default": 5
    }
  },
  "required": ["query"]
}
```

## Tool Output Schema (JSON Schema)

```json
{
  "type": "object",
  "properties": {
    "results": {
      "type": "array",
      "items": {
        "type": "object",
        "properties": {
          "title": { "type": "string" },
          "url": { "type": "string" },
          "snippet": { "type": "string" }
        },
        "required": ["title", "url", "snippet"]
      }
    },
    "result_count": {
      "type": "integer",
      "description": "Number of results returned."
    },
    "query": {
      "type": "string",
      "description": "The query that was searched."
    }
  },
  "required": ["results", "result_count", "query"]
}
```

## State & Lifecycle

The capability is **stateless per invocation**. Each `execute()` call:
1. Validates and extracts `query` and `max_results` from input
2. Delegates to the `SearchProvider` instance
3. The provider makes an HTTP request (DuckDuckGo HTML endpoint)
4. Parses response, sanitizes and truncates results
5. Returns structured JSON output

No state is persisted between invocations. The `SearchProvider` instance is created once at startup and reused.
