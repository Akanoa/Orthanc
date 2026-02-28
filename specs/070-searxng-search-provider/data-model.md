# Data Model: SearXNG Search Provider

No database entities. This feature is stateless. The data model below describes the in-memory structures for JSON parsing.

## SearXNG JSON Response (External API)

The SearXNG JSON API returns the following structure. We only deserialize the fields we need.

### SearxngApiResponse

| Field | Type | Required | Description |
|-------|------|----------|-------------|
| `query` | String | Yes | The search query as echoed by SearXNG |
| `number_of_results` | u64 | No | Estimated total number of results |
| `results` | Vec\<SearxngApiResult\> | Yes | Array of search results |

### SearxngApiResult

| Field | Type | Required | Description |
|-------|------|----------|-------------|
| `title` | String | Yes | Title of the result |
| `url` | String | Yes | URL of the result |
| `content` | String | No | Snippet/description (may be empty string) |

Additional fields returned by SearXNG (`engine`, `engines`, `category`, `score`, `parsed_url`, `positions`, `template`, `publishedDate`, `thumbnail`, etc.) are ignored — `#[serde(deny_unknown_fields)]` is NOT used, allowing forward compatibility.

## Mapping to Internal Types

| SearXNG Field | Internal `SearchResult` Field | Transformation |
|---------------|-------------------------------|----------------|
| `title` | `title` | Truncate to 200 chars |
| `url` | `url` | Truncate to 2048 chars |
| `content` | `snippet` | Default to `""` if absent, truncate to 500 chars |

Results with empty `url` or empty `title` are filtered out.

## SearxngProvider Struct

| Field | Type | Description |
|-------|------|-------------|
| `client` | reqwest::Client | HTTP client with 15s timeout |
| `base_url` | String | SearXNG instance URL from `SEARXNG_URL` env var |
| `api_key` | Option\<String\> | Bearer token from `SEARXNG_API_KEY` env var |
