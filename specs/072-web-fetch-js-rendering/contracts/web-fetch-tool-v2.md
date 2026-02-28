# Contract: web_fetch Tool (v2 — with JS Rendering)

Extends the existing web_fetch contract from feature 071. Changes are marked with **(NEW)**.

## Tool Definition (sent to AI model)

```json
{
  "name": "web_fetch",
  "description": "Fetch a web page and return its content as Markdown (for HTML) or raw text (for JSON, XML, CSV, plain text). JavaScript-rendered pages are fully rendered before content extraction. Use this to read the full content of a URL you already know. Supports only public http:// and https:// pages.",
  "input_schema": {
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
}
```

**(NEW)** `render` parameter added with default `true`.

## Output Schema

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

**(NEW)** `rendered` field added to output.

## Error Responses

All existing error responses from v1 remain unchanged. No new error types — rendering failures are handled internally via fallback to raw HTML.

| Condition | Error Type | Message Pattern |
|-----------|-----------|-----------------|
| Malformed URL | InvalidInput | `"Invalid URL: {reason}"` |
| Non-HTTP scheme | InvalidInput | `"Only http:// and https:// URLs are supported"` |
| SSRF blocked | InvalidInput | `"URL resolves to a private/internal address (blocked)"` |
| Timeout | Transient | `"Request timed out after 15 seconds"` |
| Connection refused | Transient | `"Failed to connect to {host}: {error}"` |
| DNS failure | Transient | `"Failed to resolve hostname: {host}"` |
| HTTP 429 | Transient | `"Rate limited by {host}. Try again later."` |
| HTTP 5xx | Transient | `"Server error (HTTP {status})"` |
| HTTP 401/403 | Permanent | `"Access denied (HTTP {status}). Page may require authentication."` |
| HTTP 404 | Permanent | `"Page not found (HTTP 404)"` |
| Binary content | Permanent | `"Unsupported content type: {content_type}..."` |
| Download too large | Transient | `"Response body exceeds 5 MB limit"` |

## Content-Type Routing

Unchanged from v1. Rendering is only attempted for HTML content types.

| Content-Type | Action |
|-------------|--------|
| `text/html` | **Render (if enabled)** → Convert to Markdown via fast_html2md |
| `application/xhtml+xml` | **Render (if enabled)** → Convert to Markdown via fast_html2md |
| `text/plain` | Return as-is (no rendering) |
| `application/json` | Return as-is (no rendering) |
| `text/xml`, `application/xml` | Return as-is (no rendering) |
| `text/csv` | Return as-is (no rendering) |
| Everything else | Reject with Permanent error |

## Rendering Behavior

| Scenario | `rendered` output | Behavior |
|----------|-------------------|----------|
| `render: true` (default), rendering service available, HTML page | `true` | Full JS rendering → Markdown |
| `render: true`, rendering service unavailable or unconfigured | `false` | Fallback to raw HTML → Markdown (no error) |
| `render: true`, rendering times out for this page | `false` | Fallback to raw HTML → Markdown (no error) |
| `render: true`, non-HTML content type | `false` | No rendering attempted, content returned as-is |
| `render: false` | `false` | Raw HTML → Markdown (current v1 behavior) |
