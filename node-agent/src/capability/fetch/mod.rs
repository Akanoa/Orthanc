pub mod ssrf;

use std::net::SocketAddr;
use std::time::Duration;

use reqwest::header::{HeaderValue, CONTENT_TYPE, USER_AGENT};
use tracing::{debug, warn};

use super::render::RenderProvider;

/// Errors from the fetch module, mapped to CapabilityError variants by the caller.
#[derive(Debug)]
pub enum FetchError {
    InvalidInput(String),
    Transient {
        message: String,
        retry_after_ms: u64,
    },
    Permanent(String),
}

/// Successful fetch result.
#[derive(Debug)]
pub struct FetchResult {
    pub content: String,
    pub final_url: String,
    pub content_type: String,
    pub truncated: bool,
    pub content_length: usize,
    /// Whether JS rendering was applied to the returned content.
    pub rendered: bool,
}

const DEFAULT_MAX_DOWNLOAD_BYTES: usize = 5_242_880; // 5 MB
const DEFAULT_MAX_CONTENT_CHARS: usize = 100_000;
const REQUEST_TIMEOUT: Duration = Duration::from_secs(15);
const MAX_REDIRECTS: usize = 10;
const AGENT_USER_AGENT: &str = "orthanc-agent/0.1 (web_fetch capability)";
const RENDER_TIMEOUT: Duration = Duration::from_secs(15);

/// Fetch a URL and return its content as Markdown (for HTML) or raw text.
///
/// Performs:
/// 1. URL validation (scheme, length)
/// 2. DNS pre-resolution + SSRF check
/// 3. Optional JS rendering via external service (for HTML pages)
/// 4. HTTP request with pinned IP (fallback or primary for non-rendered pages)
/// 5. Content-type routing (HTML→Markdown, text→as-is, binary→reject)
/// 6. Download size enforcement (5 MB)
/// 7. Content truncation (max_content_chars)
pub async fn fetch_url(
    url: &str,
    max_content_chars: Option<usize>,
    render_provider: Option<&dyn RenderProvider>,
    render: bool,
) -> Result<FetchResult, FetchError> {
    let max_chars = max_content_chars
        .unwrap_or(DEFAULT_MAX_CONTENT_CHARS)
        .min(DEFAULT_MAX_CONTENT_CHARS);

    // 1. Validate URL
    let parsed = validate_url(url)?;

    // 2. DNS pre-resolution + SSRF check
    let host = parsed
        .host_str()
        .ok_or_else(|| FetchError::InvalidInput("URL has no host".to_string()))?;
    let port = parsed.port_or_known_default().unwrap_or(443);
    let resolved_addr = resolve_and_check_ssrf(host, port).await?;

    // 3. Build HTTP client with pinned IP and make request
    let client = reqwest::Client::builder()
        .timeout(REQUEST_TIMEOUT)
        .redirect(reqwest::redirect::Policy::limited(MAX_REDIRECTS))
        .user_agent(AGENT_USER_AGENT)
        .resolve(host, resolved_addr)
        .build()
        .map_err(|e| FetchError::Transient {
            message: format!("Failed to create HTTP client: {e}"),
            retry_after_ms: 5000,
        })?;

    let response = client
        .get(url)
        .header(USER_AGENT, HeaderValue::from_static(AGENT_USER_AGENT))
        .send()
        .await
        .map_err(|e| {
            if e.is_timeout() {
                FetchError::Transient {
                    message: "Request timed out after 15 seconds".to_string(),
                    retry_after_ms: 5000,
                }
            } else if e.is_connect() {
                FetchError::Transient {
                    message: format!("Failed to connect to {host}: {e}"),
                    retry_after_ms: 5000,
                }
            } else {
                FetchError::Transient {
                    message: format!("Request failed: {e}"),
                    retry_after_ms: 5000,
                }
            }
        })?;

    // 4. Check HTTP status
    let final_url = response.url().to_string();
    let status = response.status();

    if status == reqwest::StatusCode::TOO_MANY_REQUESTS {
        return Err(FetchError::Transient {
            message: format!("Rate limited by {host}. Try again later."),
            retry_after_ms: 10_000,
        });
    }
    if status.is_server_error() {
        return Err(FetchError::Transient {
            message: format!("Server error (HTTP {status})"),
            retry_after_ms: 5000,
        });
    }
    if status == reqwest::StatusCode::UNAUTHORIZED || status == reqwest::StatusCode::FORBIDDEN {
        return Err(FetchError::Permanent(format!(
            "Access denied (HTTP {status}). Page may require authentication."
        )));
    }
    if status == reqwest::StatusCode::NOT_FOUND {
        return Err(FetchError::Permanent(
            "Page not found (HTTP 404)".to_string(),
        ));
    }
    if status.is_client_error() {
        return Err(FetchError::Permanent(format!(
            "Client error (HTTP {status})"
        )));
    }

    // 5. Content-type routing
    let content_type = response
        .headers()
        .get(CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream")
        .to_string();

    let mime_essence = content_type
        .split(';')
        .next()
        .unwrap_or("")
        .trim()
        .to_lowercase();

    let is_html = matches!(mime_essence.as_str(), "text/html" | "application/xhtml+xml");
    let is_text = matches!(
        mime_essence.as_str(),
        "text/plain" | "application/json" | "text/xml" | "application/xml" | "text/csv"
    );

    if !is_html && !is_text {
        return Err(FetchError::Permanent(format!(
            "Unsupported content type: {mime_essence}. Only HTML and text formats are supported."
        )));
    }

    // 6. Download body with size limit
    let body_bytes = download_with_limit(response, DEFAULT_MAX_DOWNLOAD_BYTES).await?;

    let body_text = String::from_utf8_lossy(&body_bytes).to_string();
    debug!(
        url = url,
        content_type = mime_essence,
        body_size = body_bytes.len(),
        "Fetched page content"
    );

    // 7. Attempt JS rendering for HTML pages (if enabled and provider available)
    let (html_for_conversion, rendered) = if is_html && render {
        if let Some(provider) = render_provider {
            match provider.render(url, RENDER_TIMEOUT).await {
                Ok(render_result) => {
                    debug!(
                        provider = provider.name(),
                        url = url,
                        "JS rendering succeeded"
                    );
                    (render_result.html, true)
                }
                Err(e) => {
                    warn!(
                        provider = provider.name(),
                        url = url,
                        error = ?e,
                        "JS rendering failed, falling back to raw HTML"
                    );
                    (body_text.clone(), false)
                }
            }
        } else {
            (body_text.clone(), false)
        }
    } else {
        (body_text.clone(), false)
    };

    // 8. Convert HTML to Markdown or return raw text
    let extracted = if is_html {
        html2md::rewrite_html(&html_for_conversion, false)
    } else {
        body_text
    };

    // 9. Truncate if needed
    let (content, truncated) = truncate_content(&extracted, max_chars);

    Ok(FetchResult {
        content_length: content.len(),
        content,
        final_url,
        content_type,
        truncated,
        rendered,
    })
}

/// Validate URL: must be http/https, reasonable length, parseable.
fn validate_url(url: &str) -> Result<reqwest::Url, FetchError> {
    let trimmed = url.trim();
    if trimmed.is_empty() {
        return Err(FetchError::InvalidInput(
            "Invalid URL: URL cannot be empty".to_string(),
        ));
    }
    if trimmed.len() > 2048 {
        return Err(FetchError::InvalidInput(
            "Invalid URL: exceeds maximum length of 2048 characters".to_string(),
        ));
    }
    if trimmed.len() < 10 {
        return Err(FetchError::InvalidInput(
            "Invalid URL: too short to be a valid URL".to_string(),
        ));
    }

    let parsed = reqwest::Url::parse(trimmed)
        .map_err(|e| FetchError::InvalidInput(format!("Invalid URL: {e}")))?;

    match parsed.scheme() {
        "http" | "https" => {}
        _ => {
            return Err(FetchError::InvalidInput(
                "Only http:// and https:// URLs are supported".to_string(),
            ));
        }
    }

    if parsed.host_str().is_none() {
        return Err(FetchError::InvalidInput(
            "Invalid URL: missing hostname".to_string(),
        ));
    }

    Ok(parsed)
}

/// Resolve hostname and check all resolved IPs against the SSRF blocklist.
/// Returns a `SocketAddr` suitable for pinning with `reqwest::resolve()`.
async fn resolve_and_check_ssrf(host: &str, port: u16) -> Result<SocketAddr, FetchError> {
    let lookup_target = format!("{host}:{port}");
    let addrs: Vec<SocketAddr> = tokio::net::lookup_host(&lookup_target)
        .await
        .map_err(|e| FetchError::Transient {
            message: format!("Failed to resolve hostname: {host} ({e})"),
            retry_after_ms: 5000,
        })?
        .collect();

    if addrs.is_empty() {
        return Err(FetchError::Transient {
            message: format!("Failed to resolve hostname: {host}"),
            retry_after_ms: 5000,
        });
    }

    // Check ALL resolved IPs — block if ANY is in a blocked range
    for addr in &addrs {
        if ssrf::is_blocked_ip(&addr.ip()) {
            warn!(
                host = host,
                ip = %addr.ip(),
                "SSRF blocked: URL resolves to private/internal address"
            );
            return Err(FetchError::InvalidInput(
                "URL resolves to a private/internal address (blocked)".to_string(),
            ));
        }
    }

    // Use the first non-blocked address for pinning
    Ok(addrs[0])
}

/// Stream-download the response body, aborting if the download exceeds the byte limit.
async fn download_with_limit(
    response: reqwest::Response,
    max_bytes: usize,
) -> Result<Vec<u8>, FetchError> {
    // Check Content-Length header first (optimization: skip download if declared too large)
    if let Some(cl) = response.content_length() {
        if cl as usize > max_bytes {
            return Err(FetchError::Transient {
                message: format!(
                    "Response body exceeds {max_bytes} byte limit (Content-Length: {cl})"
                ),
                retry_after_ms: 0,
            });
        }
    }

    let bytes = response.bytes().await.map_err(|e| FetchError::Transient {
        message: format!("Failed to read response body: {e}"),
        retry_after_ms: 5000,
    })?;

    if bytes.len() > max_bytes {
        return Err(FetchError::Transient {
            message: format!("Response body exceeds {} byte limit", max_bytes),
            retry_after_ms: 0,
        });
    }

    Ok(bytes.to_vec())
}

/// Truncate content to at most `max_chars` characters, trying to break at a
/// whitespace boundary for cleaner output. Returns `(content, was_truncated)`.
fn truncate_content(text: &str, max_chars: usize) -> (String, bool) {
    if text.len() <= max_chars {
        return (text.to_string(), false);
    }

    // Try to find a whitespace boundary near the limit
    let boundary = text[..max_chars]
        .rfind(char::is_whitespace)
        .unwrap_or(max_chars);

    let truncated = &text[..boundary];
    (
        format!("{truncated}\n\n[Content truncated at {boundary} characters]"),
        true,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_validate_url_valid_https() {
        assert!(validate_url("https://example.com").is_ok());
    }

    #[test]
    fn test_validate_url_valid_http() {
        assert!(validate_url("http://example.com/path?q=1").is_ok());
    }

    #[test]
    fn test_validate_url_empty() {
        let err = validate_url("").unwrap_err();
        matches!(err, FetchError::InvalidInput(_));
    }

    #[test]
    fn test_validate_url_too_short() {
        let err = validate_url("http://a").unwrap_err();
        matches!(err, FetchError::InvalidInput(_));
    }

    #[test]
    fn test_validate_url_too_long() {
        let long = format!("https://example.com/{}", "a".repeat(2100));
        let err = validate_url(&long).unwrap_err();
        matches!(err, FetchError::InvalidInput(_));
    }

    #[test]
    fn test_validate_url_ftp_rejected() {
        let err = validate_url("ftp://example.com/file.txt").unwrap_err();
        match err {
            FetchError::InvalidInput(msg) => {
                assert!(msg.contains("http://") || msg.contains("https://"));
            }
            _ => panic!("Expected InvalidInput"),
        }
    }

    #[test]
    fn test_validate_url_file_rejected() {
        let err = validate_url("file:///etc/passwd").unwrap_err();
        match err {
            FetchError::InvalidInput(msg) => {
                assert!(msg.contains("http://") || msg.contains("https://"));
            }
            _ => panic!("Expected InvalidInput"),
        }
    }

    #[test]
    fn test_truncate_content_no_truncation() {
        let text = "Hello, world!";
        let (result, truncated) = truncate_content(text, 100);
        assert_eq!(result, text);
        assert!(!truncated);
    }

    #[test]
    fn test_truncate_content_at_whitespace() {
        let text = "Hello world this is a test of truncation behavior";
        let (result, truncated) = truncate_content(text, 20);
        assert!(truncated);
        // Should start with content up to a whitespace boundary
        assert!(result.starts_with("Hello world"));
        assert!(result.contains("[Content truncated"));
        // The original content portion (before marker) should be shorter than max_chars
        assert!(!result.starts_with(text));
    }

    #[test]
    fn test_truncate_content_exact_boundary() {
        let text = "Hello";
        let (result, truncated) = truncate_content(text, 5);
        assert_eq!(result, "Hello");
        assert!(!truncated);
    }

    #[test]
    fn test_html_to_markdown_basic() {
        let html = "<h1>Title</h1><p>Paragraph text.</p>";
        let md = html2md::rewrite_html(html, false);
        assert!(md.contains("Title"));
        assert!(md.contains("Paragraph text."));
    }

    #[test]
    fn test_html_to_markdown_strips_scripts() {
        let html = "<p>Visible</p><script>alert('xss')</script><p>Also visible</p>";
        let md = html2md::rewrite_html(html, false);
        assert!(md.contains("Visible"));
        assert!(md.contains("Also visible"));
        assert!(!md.contains("alert"));
        assert!(!md.contains("script"));
    }

    #[test]
    fn test_html_to_markdown_strips_styles() {
        let html = "<style>body{color:red}</style><p>Content</p>";
        let md = html2md::rewrite_html(html, false);
        assert!(md.contains("Content"));
        assert!(!md.contains("color:red"));
    }

    #[test]
    fn test_html_to_markdown_preserves_links() {
        let html = r#"<a href="https://example.com">Click here</a>"#;
        let md = html2md::rewrite_html(html, false);
        assert!(md.contains("Click here"));
        assert!(md.contains("https://example.com"));
    }

    #[test]
    fn test_html_to_markdown_preserves_headings() {
        let html = "<h1>H1</h1><h2>H2</h2><h3>H3</h3>";
        let md = html2md::rewrite_html(html, false);
        assert!(md.contains("# H1") || md.contains("#H1"));
        assert!(md.contains("## H2") || md.contains("##H2"));
    }

    #[test]
    fn test_html_to_markdown_preserves_lists() {
        let html = "<ul><li>One</li><li>Two</li><li>Three</li></ul>";
        let md = html2md::rewrite_html(html, false);
        assert!(md.contains("One"));
        assert!(md.contains("Two"));
        assert!(md.contains("Three"));
    }

    #[test]
    fn test_html_to_markdown_preserves_tables() {
        let html =
            "<table><tr><th>Name</th><th>Value</th></tr><tr><td>A</td><td>1</td></tr></table>";
        let md = html2md::rewrite_html(html, false);
        assert!(md.contains("Name"));
        assert!(md.contains("Value"));
        assert!(md.contains("A"));
        assert!(md.contains("1"));
    }
}
