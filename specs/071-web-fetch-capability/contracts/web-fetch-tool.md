# Contract: web_fetch Tool

## Tool Definition (sent to AI model)

```json
{
  "name": "web_fetch",
  "description": "Fetch a web page and return its content as Markdown (for HTML) or raw text (for JSON, XML, CSV, plain text). Use this to read the full content of a URL you already know. Supports only public http:// and https:// pages.",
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
      }
    },
    "required": ["url"],
    "additionalProperties": false
  }
}
```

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
    }
  },
  "required": ["content", "url", "content_type", "truncated", "content_length"]
}
```

## Error Responses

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
| Binary content | Permanent | `"Unsupported content type: {content_type}. Only HTML and text formats are supported."` |
| Download too large | Transient | `"Response body exceeds 5 MB limit"` |

## Content-Type Routing

| Content-Type | Action |
|-------------|--------|
| `text/html` | Convert to Markdown via fast_html2md |
| `application/xhtml+xml` | Convert to Markdown via fast_html2md |
| `text/plain` | Return as-is |
| `application/json` | Return as-is |
| `text/xml`, `application/xml` | Return as-is |
| `text/csv` | Return as-is |
| Everything else | Reject with Permanent error |
