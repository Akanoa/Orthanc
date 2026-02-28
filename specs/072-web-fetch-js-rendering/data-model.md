# Data Model: Web Fetch JS Rendering

**Feature**: 072-web-fetch-js-rendering
**Date**: 2026-02-28

## Overview

This feature introduces no new persistent entities. It adds an in-memory provider abstraction for rendering services and extends the existing `FetchResult` with a rendering metadata field.

## Entities

### RenderProvider (Trait — In-Memory)

Pluggable interface for rendering backends, following the `SearchProvider` pattern.

| Method | Return Type | Description |
|--------|------------|-------------|
| `name()` | `&str` | Unique provider identifier (e.g., `"browserless"`) |
| `render(url, timeout)` | `Result<RenderResult, RenderError>` | Render a URL and return the fully rendered HTML |

### RenderResult (Struct — In-Memory)

Result from a successful rendering operation.

| Field | Type | Description |
|-------|------|-------------|
| `html` | `String` | Fully rendered HTML after JavaScript execution |
| `final_url` | `String` | Final URL after any JS-initiated redirects |

### RenderError (Enum — In-Memory)

Errors from the rendering service.

| Variant | Fields | Description |
|---------|--------|-------------|
| `Timeout` | `message: String` | Rendering exceeded the timeout (page too slow to hydrate) |
| `ServiceUnavailable` | `message: String` | Rendering service is down, unreachable, or unconfigured |
| `RenderFailed` | `message: String` | Rendering service returned an error for this specific page |

### FetchResult (Extended — In-Memory)

Existing struct, extended with one new field.

| Field | Type | Description | New? |
|-------|------|-------------|------|
| `content` | `String` | Page content (Markdown or raw text) | Existing |
| `final_url` | `String` | Final URL after redirects | Existing |
| `content_type` | `String` | Original Content-Type header | Existing |
| `truncated` | `bool` | Whether content was truncated | Existing |
| `content_length` | `usize` | Length of returned content | Existing |
| `rendered` | `bool` | Whether JS rendering was applied | **New** |

## Relationships

```text
WebFetchCapability ──uses──> fetch_url()
                                │
                                ├──> RenderProvider (optional, for HTML pages)
                                │       ├── BrowserlessProvider
                                │       └── (future providers)
                                │
                                └──> html2md::rewrite_html() (always, on final HTML)
```

## State Transitions

No stateful entities — all operations are stateless request/response cycles.

## Database Changes

None. This feature is entirely within the Rust node agent with no persistent storage.
