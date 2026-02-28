use async_trait::async_trait;
use scraper::Html;
use serde::Deserialize;

use super::{SearchError, SearchProvider, SearchResponse, SearchResult};

const DDG_HOME: &str = "https://duckduckgo.com/";
const DDG_LINKS: &str = "https://links.duckduckgo.com/d.js";
const USER_AGENT: &str = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const TIMEOUT_SECS: u64 = 15;
const MAX_TITLE_LEN: usize = 200;
const MAX_SNIPPET_LEN: usize = 500;
const MAX_URL_LEN: usize = 2048;

pub struct DuckDuckGoProvider {
    client: reqwest::Client,
}

impl Default for DuckDuckGoProvider {
    fn default() -> Self {
        Self::new()
    }
}

impl DuckDuckGoProvider {
    pub fn new() -> Self {
        let client = reqwest::Client::builder()
            .user_agent(USER_AGENT)
            .timeout(std::time::Duration::from_secs(TIMEOUT_SECS))
            .cookie_store(true)
            .redirect(reqwest::redirect::Policy::limited(5))
            .build()
            .expect("failed to build reqwest client");
        Self { client }
    }

    /// Obtain a VQD session token from DuckDuckGo by initiating a search.
    async fn get_vqd(&self, query: &str) -> Result<String, SearchError> {
        let response = self
            .client
            .get(DDG_HOME)
            .header(
                "Accept",
                "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            )
            .header("Accept-Language", "en-US,en;q=0.9")
            .query(&[("q", query)])
            .send()
            .await
            .map_err(map_reqwest_error)?;

        let status = response.status();

        // Only reject hard failures (403, 5xx). Accept 200 and 202 — DDG may serve
        // the page (including the VQD token) with a 202 status on some IPs.
        if status.as_u16() == 403 {
            return Err(SearchError::Transient {
                message: "Blocked by search provider (HTTP 403). Try again later.".to_string(),
            });
        }
        if status.is_server_error() {
            return Err(SearchError::Transient {
                message: format!("Search provider server error (HTTP {})", status.as_u16()),
            });
        }

        let body = response.text().await.map_err(|e| SearchError::Transient {
            message: format!("Failed to read VQD response: {}", e),
        })?;

        // Try to extract VQD regardless of status code — DDG may embed it even in 202 responses
        extract_vqd(&body).ok_or_else(|| SearchError::Transient {
            message: format!(
                "Could not extract VQD session token from DuckDuckGo (HTTP {})",
                status.as_u16()
            ),
        })
    }

    /// Parse the d.js JSON response into search results.
    pub fn parse_djs_response(body: &str, max_results: usize) -> Vec<SearchResult> {
        // The d.js endpoint returns JSONP: DDG.pageLayout.load('d',[{...},{...},...]);
        // We need to extract the JSON array between the first '[' and last ']'
        let json_str = extract_json_array(body);
        let json_str = match json_str {
            Some(s) => s,
            None => return Vec::new(),
        };

        let entries: Vec<DjsEntry> = match serde_json::from_str(json_str) {
            Ok(v) => v,
            Err(_) => return Vec::new(),
        };

        let mut results = Vec::new();
        for entry in entries {
            if results.len() >= max_results {
                break;
            }
            // Skip ad results, navigation entries, and empty results
            let url = entry.u.unwrap_or_default();
            let title = entry.t.unwrap_or_default();
            if url.is_empty() || title.is_empty() {
                continue;
            }

            let snippet = entry.a.unwrap_or_default();
            let snippet = strip_html_tags(&snippet);

            results.push(SearchResult {
                title: truncate_str(&strip_html_tags(&title), MAX_TITLE_LEN),
                url: truncate_str(&url, MAX_URL_LEN),
                snippet: truncate_str(&snippet, MAX_SNIPPET_LEN),
            });
        }

        results
    }

    /// Parse DuckDuckGo HTML response into search results (fallback for lite endpoint).
    pub fn parse_html(html: &str, max_results: usize) -> Vec<SearchResult> {
        let document = Html::parse_document(html);
        let result_selector = scraper::Selector::parse(".result__body")
            .unwrap_or_else(|_| scraper::Selector::parse("*").unwrap());
        let title_selector = scraper::Selector::parse(".result__a")
            .unwrap_or_else(|_| scraper::Selector::parse("*").unwrap());
        let snippet_selector = scraper::Selector::parse(".result__snippet")
            .unwrap_or_else(|_| scraper::Selector::parse("*").unwrap());

        let mut results = Vec::new();

        for element in document.select(&result_selector) {
            if results.len() >= max_results {
                break;
            }

            let title = element
                .select(&title_selector)
                .next()
                .map(|el| strip_html_tags(&el.inner_html()))
                .unwrap_or_default();

            let url = element
                .select(&title_selector)
                .next()
                .and_then(|el| el.value().attr("href"))
                .map(decode_ddg_url)
                .unwrap_or_default();

            let snippet = element
                .select(&snippet_selector)
                .next()
                .map(|el| strip_html_tags(&el.inner_html()))
                .unwrap_or_default();

            if title.is_empty() || url.is_empty() {
                continue;
            }

            results.push(SearchResult {
                title: truncate_str(&title, MAX_TITLE_LEN),
                url: truncate_str(&url, MAX_URL_LEN),
                snippet: truncate_str(&snippet, MAX_SNIPPET_LEN),
            });
        }

        results
    }
}

#[async_trait]
impl SearchProvider for DuckDuckGoProvider {
    fn name(&self) -> &str {
        "duckduckgo"
    }

    async fn search(&self, query: &str, max_results: usize) -> Result<SearchResponse, SearchError> {
        // Step 1: Get VQD session token
        let vqd = self.get_vqd(query).await?;

        // Step 2: Query the JSON endpoint with the VQD token
        let response = self
            .client
            .get(DDG_LINKS)
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "https://duckduckgo.com/")
            .query(&[
                ("q", query),
                ("vqd", &vqd),
                ("kl", "wt-wt"),
                ("l", "wt-wt"),
                ("s", "0"),
                ("df", ""),
                ("ex", "-1"),
            ])
            .send()
            .await
            .map_err(map_reqwest_error)?;

        check_status(&response)?;

        let body = response.text().await.map_err(|e| SearchError::Transient {
            message: format!("Failed to read search response body: {}", e),
        })?;

        let results = Self::parse_djs_response(&body, max_results);

        Ok(SearchResponse {
            results,
            query: query.to_string(),
        })
    }
}

/// A single entry from the d.js JSONP response.
#[derive(Deserialize)]
struct DjsEntry {
    /// URL
    u: Option<String>,
    /// Title (may contain HTML)
    t: Option<String>,
    /// Snippet/abstract (may contain HTML)
    a: Option<String>,
}

/// Extract the JSON array from a d.js JSONP response.
/// Format: `DDG.pageLayout.load('d',[{...},...]);`
fn extract_json_array(body: &str) -> Option<&str> {
    let start = body.find('[')?;
    let end = body.rfind(']')?;
    if end > start {
        Some(&body[start..=end])
    } else {
        None
    }
}

/// Extract VQD token from DuckDuckGo response body.
fn extract_vqd(body: &str) -> Option<String> {
    // Pattern 1: vqd="token"
    if let Some(start) = body.find("vqd=\"") {
        let rest = &body[start + 5..];
        if let Some(end) = rest.find('"') {
            return Some(rest[..end].to_string());
        }
    }
    // Pattern 2: vqd='token'
    if let Some(start) = body.find("vqd='") {
        let rest = &body[start + 5..];
        if let Some(end) = rest.find('\'') {
            return Some(rest[..end].to_string());
        }
    }
    // Pattern 3: vqd=token& or vqd=token"
    if let Some(start) = body.find("vqd=") {
        let rest = &body[start + 4..];
        // Skip if it's the patterns we already tried
        if !rest.starts_with('"') && !rest.starts_with('\'') {
            let end = rest
                .find(|c: char| !c.is_alphanumeric() && c != '-' && c != '_')
                .unwrap_or(rest.len());
            if end > 0 {
                return Some(rest[..end].to_string());
            }
        }
    }
    None
}

/// Map reqwest errors to SearchError.
fn map_reqwest_error(e: reqwest::Error) -> SearchError {
    if e.is_timeout() {
        SearchError::Transient {
            message: "Search request timed out after 15 seconds".to_string(),
        }
    } else if e.is_connect() {
        SearchError::Transient {
            message: format!("Failed to connect to search provider: {}", e),
        }
    } else {
        SearchError::Transient {
            message: format!("Search request failed: {}", e),
        }
    }
}

/// Check HTTP response status and return appropriate errors.
fn check_status(response: &reqwest::Response) -> Result<(), SearchError> {
    let status = response.status();

    if status.as_u16() == 202 {
        return Err(SearchError::Transient {
            message: "Rate limited by search provider (HTTP 202). Try again later.".to_string(),
        });
    }
    if status.as_u16() == 403 {
        return Err(SearchError::Transient {
            message: "Blocked by search provider (HTTP 403). Try again later.".to_string(),
        });
    }
    if status.is_server_error() {
        return Err(SearchError::Transient {
            message: format!("Search provider server error (HTTP {})", status.as_u16()),
        });
    }
    if !status.is_success() {
        return Err(SearchError::Transient {
            message: format!("Unexpected HTTP status from search provider: {}", status),
        });
    }
    Ok(())
}

/// Strip HTML tags from a string, returning only text content.
fn strip_html_tags(html: &str) -> String {
    let fragment = Html::parse_fragment(html);
    let mut text = String::new();
    for node in fragment.root_element().text() {
        text.push_str(node);
    }
    text.trim().to_string()
}

/// Decode DuckDuckGo redirect URLs.
/// DDG wraps URLs like: //duckduckgo.com/l/?uddg=https%3A%2F%2Ftokio.rs%2F&rut=...
fn decode_ddg_url(href: &str) -> String {
    if let Some(start) = href.find("uddg=") {
        let encoded = &href[start + 5..];
        let end = encoded.find('&').unwrap_or(encoded.len());
        let encoded = &encoded[..end];
        urldecode(encoded)
    } else {
        href.to_string()
    }
}

/// Simple percent-decoding for URLs.
fn urldecode(s: &str) -> String {
    let mut result = String::with_capacity(s.len());
    let mut chars = s.bytes();
    while let Some(b) = chars.next() {
        if b == b'%' {
            let hi = chars.next().unwrap_or(b'0');
            let lo = chars.next().unwrap_or(b'0');
            let hex = [hi, lo];
            if let Ok(s) = std::str::from_utf8(&hex) {
                if let Ok(val) = u8::from_str_radix(s, 16) {
                    result.push(val as char);
                    continue;
                }
            }
            result.push('%');
            result.push(hi as char);
            result.push(lo as char);
        } else if b == b'+' {
            result.push(' ');
        } else {
            result.push(b as char);
        }
    }
    result
}

/// Truncate a string to `max_len` characters, appending "..." if truncated.
fn truncate_str(s: &str, max_len: usize) -> String {
    if s.len() <= max_len {
        s.to_string()
    } else {
        let truncated: String = s.chars().take(max_len.saturating_sub(3)).collect();
        format!("{}...", truncated)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_strip_html_tags() {
        assert_eq!(strip_html_tags("<b>Hello</b> world"), "Hello world");
        assert_eq!(strip_html_tags("plain text"), "plain text");
        assert_eq!(strip_html_tags("<a href=\"x\">link</a>"), "link");
    }

    #[test]
    fn test_decode_ddg_url_with_uddg() {
        let href = "//duckduckgo.com/l/?uddg=https%3A%2F%2Ftokio.rs%2F&rut=abc";
        assert_eq!(decode_ddg_url(href), "https://tokio.rs/");
    }

    #[test]
    fn test_decode_ddg_url_direct() {
        assert_eq!(decode_ddg_url("https://example.com"), "https://example.com");
    }

    #[test]
    fn test_truncate_str() {
        assert_eq!(truncate_str("short", 100), "short");
        let long = "a".repeat(600);
        let truncated = truncate_str(&long, 500);
        assert!(truncated.len() <= 500);
        assert!(truncated.ends_with("..."));
    }

    #[test]
    fn test_extract_vqd_double_quotes() {
        let body = r#"something vqd="abc123-def" rest"#;
        assert_eq!(extract_vqd(body), Some("abc123-def".to_string()));
    }

    #[test]
    fn test_extract_vqd_single_quotes() {
        let body = "something vqd='xyz789' rest";
        assert_eq!(extract_vqd(body), Some("xyz789".to_string()));
    }

    #[test]
    fn test_extract_vqd_bare() {
        let body = "something vqd=token123&other=stuff";
        assert_eq!(extract_vqd(body), Some("token123".to_string()));
    }

    #[test]
    fn test_extract_vqd_missing() {
        let body = "no token here";
        assert_eq!(extract_vqd(body), None);
    }

    #[test]
    fn test_extract_json_array() {
        let body = "DDG.pageLayout.load('d',[{\"u\":\"https://example.com\"}]);";
        let arr = extract_json_array(body).unwrap();
        assert_eq!(arr, "[{\"u\":\"https://example.com\"}]");
    }

    #[test]
    fn test_extract_json_array_missing() {
        assert_eq!(extract_json_array("no array here"), None);
    }

    #[test]
    fn test_parse_djs_response() {
        let body = r#"DDG.pageLayout.load('d',[{"u":"https://tokio.rs/","t":"Tokio Runtime","a":"Async <b>Rust</b> runtime"},{"u":"https://async-std.rs/","t":"async-std","a":"Async standard library"},{"u":"","t":"","a":""}]);"#;
        let results = DuckDuckGoProvider::parse_djs_response(body, 10);
        assert_eq!(results.len(), 2);
        assert_eq!(results[0].title, "Tokio Runtime");
        assert_eq!(results[0].url, "https://tokio.rs/");
        assert_eq!(results[0].snippet, "Async Rust runtime");
        assert_eq!(results[1].title, "async-std");
        assert_eq!(results[1].url, "https://async-std.rs/");
    }

    #[test]
    fn test_parse_djs_response_respects_max_results() {
        let body = r#"DDG.pageLayout.load('d',[{"u":"https://a.com","t":"A","a":"a"},{"u":"https://b.com","t":"B","a":"b"},{"u":"https://c.com","t":"C","a":"c"}]);"#;
        let results = DuckDuckGoProvider::parse_djs_response(body, 2);
        assert_eq!(results.len(), 2);
    }

    #[test]
    fn test_parse_djs_response_empty() {
        let body = "DDG.pageLayout.load('d',[]);";
        let results = DuckDuckGoProvider::parse_djs_response(body, 10);
        assert!(results.is_empty());
    }
}
