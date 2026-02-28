# Research: Internet Search Capability

**Feature**: 068-internet-search-capability
**Date**: 2026-02-28 (revised)

## R1: Search Provider Architecture

### Decision: Pluggable SearchProvider trait with DuckDuckGo HTML scraper as initial backend

### Rationale

No search engine offers a free, keyless JSON API for web search results. All viable approaches require either HTML scraping (DuckDuckGo), a self-hosted proxy (SearXNG), or an API key (Brave, Google). Rather than coupling to one approach, we define a `SearchProvider` trait and implement adapters:

1. **DuckDuckGo HTML scraper** (shipped now) — zero external dependencies, works out of the box
2. **SearXNG client** (stubbed, future) — clean JSON API, more reliable, requires self-hosted instance
3. **Keyed providers** (future) — Brave Search, Google, etc. — requires credential pipeline extension

### Provider Comparison

| Provider | Keyless | Web Results | External Dep | Reliability | Status |
|----------|---------|-------------|--------------|-------------|--------|
| DDG HTML scraping | Yes | Yes | None | Moderate (CAPTCHAs, rate limits) | **Shipped (v1)** |
| SearXNG (self-hosted) | Yes | Yes (JSON) | Docker container | High | Stubbed (v2) |
| Brave Search API | No (key) | Yes (JSON) | None | High | Future |
| Google Custom Search | No (key+CX) | Yes (JSON) | None | High (sunset 2027) | Future |

### DuckDuckGo HTML Approach

**Endpoint**: `https://html.duckduckgo.com/html/?q={query}`

This is the "lite" HTML version of DuckDuckGo. It returns static HTML (no JavaScript) with search results parseable via CSS selectors:

- Result container: `.result`
- Title + link: `.result__a` (href = URL, text = title)
- Snippet: `.result__snippet`
- Display URL: `.result__url`

**Requirements**:
- A browser-like `User-Agent` header (otherwise HTTP 403)
- Conservative rate limiting (~1 request/second max)
- Handle HTTP 202 as rate-limit signal (DuckDuckGo uses 202, not 429)

**Known limitations**:
- Against DuckDuckGo's ToS and robots.txt (acceptable for personal/internal use)
- Can trigger CAPTCHA challenges under heavy use
- HTML structure may change without notice (scraper maintenance)

**New dependency**: `scraper` crate (HTML parsing with CSS selectors). Small, well-maintained, no transitive bloat.

### Configuration

Provider selection via environment variable on the node:
- `SEARCH_PROVIDER` — `duckduckgo` (default) or `searxng`
- `SEARXNG_URL` — required when `SEARCH_PROVIDER=searxng` (e.g., `http://localhost:8080`)
- If `SEARCH_PROVIDER` is unset or `duckduckgo`, no additional configuration needed.

## R2: DuckDuckGo HTML Response Parsing

### Request
```
GET https://html.duckduckgo.com/html/?q=rust+async+runtimes
Headers:
  User-Agent: Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 ...
```

### Response (relevant HTML structure)
```html
<div class="result results_links results_links_deep web-result">
  <div class="links_main links_deep result__body">
    <a class="result__a" href="https://tokio.rs/">
      Tokio - An asynchronous Rust runtime
    </a>
    <a class="result__url" href="https://tokio.rs/">tokio.rs</a>
    <a class="result__snippet">
      Tokio is an event-driven, non-blocking I/O platform for writing
      asynchronous applications with Rust...
    </a>
  </div>
</div>
```

### Parsing with `scraper` crate
```rust
let document = Html::parse_document(&html_body);
let result_selector = Selector::parse(".result__body").unwrap();
let title_selector = Selector::parse(".result__a").unwrap();
let snippet_selector = Selector::parse(".result__snippet").unwrap();
```

## R3: SearXNG JSON Response Format (for future adapter)

### Request
```
GET {SEARXNG_URL}/search?q=rust+async+runtimes&format=json&categories=general
```

### Response Structure
```json
{
  "query": "rust async runtimes",
  "results": [
    {
      "url": "https://tokio.rs/",
      "title": "Tokio - An asynchronous Rust runtime",
      "content": "Tokio is an event-driven, non-blocking I/O platform...",
      "engine": "google",
      "score": 5.0
    }
  ],
  "number_of_results": 12345,
  "suggestions": ["tokio vs async-std", "rust futures"],
  "unresponsive_engines": [["bing", "timeout"]]
}
```

## R4: Capability Trait Pattern (from feature 067)

The existing capability system uses:
- Unit struct per capability (e.g., `struct GitReadCapability;`)
- `#[async_trait] impl Capability` with 5 methods: `name()`, `description()`, `input_schema()`, `output_schema()`, `execute()`
- JSON Schema via `json!` macro for input/output validation
- `CapabilityError` with 4 variants: `InvalidInput`, `Transient` (retryable), `Permanent`, `Cancelled`
- Pre-compiled schema validators in `CapabilityRegistry`
- Registration via `register_builtins()` function
- `task_complete` is always force-included; `internet_search` will be whitelist-gated like other capabilities

The `execute()` method receives `(input: Value, ctx: &CapabilityContext)` and returns `Result<Value, CapabilityError>`. The chat loop handles serialization, stuck-loop detection, and error formatting automatically.

## R5: New Dependency Assessment

### `scraper` crate — NEW (for DuckDuckGo HTML parsing)
- CSS selector-based HTML parsing
- Small footprint, well-maintained
- Used only by the DuckDuckGo provider implementation

### `reqwest` — already present
Used for AI provider HTTP calls. Reuse for search requests.

### Summary
One new dependency: `scraper`. All others (`reqwest`, `serde_json`, `async-trait`, `tokio`) are existing.

## R6: Sanitization Strategy for Prompt Injection

Search result snippets from the open internet could contain adversarial text designed to manipulate the AI agent. Mitigation:

1. **Strip HTML tags** from title and snippet fields (DuckDuckGo returns HTML fragments)
2. **Truncate snippets** to 500 characters max per result
3. **Limit total results** to 10 (configurable via input parameter)
4. **No full page fetching** — only return snippets, not full page content
5. **Prefix results** with a framing note: results are external web content and may be inaccurate

This bounds the attack surface to ~5KB of untrusted text per search invocation.
