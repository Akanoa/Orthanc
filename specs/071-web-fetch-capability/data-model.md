# Data Model: Web Fetch Capability

## Entities

### WebFetchCapability (Rust — node-agent)

A stateless capability that implements the `Capability` trait. No persistent storage.

**Fields (struct)**:
- `client: reqwest::Client` — Pre-configured HTTP client (15s timeout, user-agent, redirect policy)
- `max_download_bytes: usize` — Raw HTML download limit (default: 5 MB = 5_242_880)
- `max_content_chars: usize` — Extracted content limit (default: 100_000 chars ≈ 100 KB)

**Input Schema** (JSON Schema for AI tool call):
- `url: String` — Required. The URL to fetch. Must be http:// or https://.
- `max_length: Option<usize>` — Optional. Override max extracted content length (capped at 100_000).

**Output Schema** (JSON returned to AI):
- `content: String` — Extracted Markdown (for HTML) or raw text (for JSON/XML/plain text).
- `url: String` — Final URL after redirects.
- `content_type: String` — Original Content-Type header value.
- `truncated: bool` — Whether content was truncated to fit the limit.
- `content_length: usize` — Length of the returned content in characters.

### Platform Permission — `web_fetch` (Scala + PostgreSQL)

**Table**: `platform_permissions` (existing)

| Column      | Value                                              |
|-------------|-----------------------------------------------------|
| id          | `web_fetch`                                         |
| label       | `Web Fetch`                                         |
| description | `Fetch and read web page content`                   |
| category    | `operational`                                       |

**Role assignments** (table: `project_agent_role_permissions`):

| Role      | Gets `web_fetch`? |
|-----------|--------------------|
| Analyst   | Yes                |
| Developer | Yes                |
| Architect | No                 |
| Designer  | No                 |
| Merge Master | No              |

## Validation Rules

- URL must start with `http://` or `https://` (FR-006)
- URL length: 1–2048 characters
- Resolved IP must not be in private/reserved ranges (FR-015)
- Raw response body must not exceed 5 MB (FR-016)
- Extracted content truncated at 100,000 characters (FR-005)

## Error Types

| Error Type | Trigger | Maps To |
|------------|---------|---------|
| InvalidInput | Malformed URL, non-HTTP scheme, empty URL | `CapabilityError::InvalidInput` |
| InvalidInput | SSRF — resolved IP is private/reserved | `CapabilityError::InvalidInput` |
| Transient | Timeout, connection refused, DNS failure | `CapabilityError::Transient` (retry_after_ms: 5000) |
| Transient | HTTP 429 (rate limited) | `CapabilityError::Transient` (retry_after_ms: 10000) |
| Transient | HTTP 5xx (server error) | `CapabilityError::Transient` (retry_after_ms: 5000) |
| Permanent | HTTP 401/403 (auth required) | `CapabilityError::Permanent` |
| Permanent | HTTP 404 (not found) | `CapabilityError::Permanent` |
| Permanent | Binary content type | `CapabilityError::Permanent` |
| Transient | Download size exceeded (>5 MB) | `CapabilityError::Transient` |
