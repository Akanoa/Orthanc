# Contract: Render Provider Trait

Internal Rust trait contract for rendering service backends.

## Trait Definition

```rust
#[async_trait]
pub trait RenderProvider: Send + Sync {
    /// Unique identifier for this provider (e.g., "browserless").
    fn name(&self) -> &str;

    /// Render a URL by executing its JavaScript and return the fully rendered HTML.
    ///
    /// - `url`: The page URL to render (already SSRF-validated by the caller).
    /// - `timeout`: Maximum time to wait for the page to reach a stable state.
    ///
    /// Returns the rendered HTML and the final URL (after any JS redirects).
    async fn render(
        &self,
        url: &str,
        timeout: Duration,
    ) -> Result<RenderResult, RenderError>;
}
```

## Types

```rust
pub struct RenderResult {
    /// Fully rendered HTML after JavaScript execution.
    pub html: String,
    /// Final URL after any JS-initiated redirects.
    pub final_url: String,
}

pub enum RenderError {
    /// Rendering exceeded the timeout.
    Timeout { message: String },
    /// Rendering service is down, unreachable, or unconfigured.
    ServiceUnavailable { message: String },
    /// Rendering service returned an error for this specific page.
    RenderFailed { message: String },
}
```

## Factory Function

```rust
/// Create a render provider based on environment variables.
///
/// - `RENDER_PROVIDER=browserless` → BrowserlessProvider (requires BROWSERLESS_URL)
/// - `RENDER_PROVIDER=none` → None (rendering disabled)
/// - Unset → auto-detect: if BROWSERLESS_URL is set, use Browserless; else None
pub fn create_render_provider() -> Option<Box<dyn RenderProvider>> { ... }
```

## Environment Variables

| Variable | Required | Description |
|----------|----------|-------------|
| `RENDER_PROVIDER` | No | Explicit provider selection: `"browserless"`, `"none"`. Auto-detects if unset. |
| `BROWSERLESS_URL` | When provider=browserless | URL of the Browserless instance (e.g., `http://browserless:3000`) |
| `BROWSERLESS_TOKEN` | No | Optional API token for authenticated Browserless instances |

## Browserless Provider — HTTP API Contract

### POST `{BROWSERLESS_URL}/content`

**Request**:
```json
{
  "url": "https://example.com/spa-page",
  "gotoOptions": {
    "waitUntil": "networkidle2",
    "timeout": 15000
  }
}
```

**Headers**:
- `Content-Type: application/json`
- `Authorization: Bearer {BROWSERLESS_TOKEN}` (if token is configured)

**Response (200 OK)**:
- `Content-Type: text/html`
- Body: Fully rendered HTML of the page

**Error Responses**:
- `408 Request Timeout`: Page did not reach stable state within timeout → `RenderError::Timeout`
- `500 Internal Server Error`: Browser crashed or rendering failed → `RenderError::RenderFailed`
- `503 Service Unavailable`: Queue full or service overloaded → `RenderError::ServiceUnavailable`
- Connection refused / timeout: Service unreachable → `RenderError::ServiceUnavailable`
