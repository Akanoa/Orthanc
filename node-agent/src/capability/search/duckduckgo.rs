use async_trait::async_trait;
use scraper::{Html, Selector};

use super::{SearchError, SearchProvider, SearchResponse, SearchResult};

const DDG_URL: &str = "https://html.duckduckgo.com/html/";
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
            .build()
            .expect("failed to build reqwest client");
        Self { client }
    }

    /// Parse DuckDuckGo HTML response into search results.
    pub fn parse_html(html: &str, max_results: usize) -> Vec<SearchResult> {
        let document = Html::parse_document(html);
        let result_selector =
            Selector::parse(".result__body").unwrap_or_else(|_| Selector::parse("*").unwrap());
        let title_selector =
            Selector::parse(".result__a").unwrap_or_else(|_| Selector::parse("*").unwrap());
        let snippet_selector =
            Selector::parse(".result__snippet").unwrap_or_else(|_| Selector::parse("*").unwrap());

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

            // Skip results with no title or URL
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
        let response = self
            .client
            .post(DDG_URL)
            .header(
                "Accept",
                "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            )
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "https://html.duckduckgo.com/")
            .header("Origin", "https://html.duckduckgo.com")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .body(format!("q={}&b=", urlencod(query)))
            .send()
            .await
            .map_err(|e| {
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
            })?;

        let status = response.status();

        // HTTP 202 = DuckDuckGo rate limit
        if status.as_u16() == 202 {
            return Err(SearchError::Transient {
                message: "Rate limited by search provider (HTTP 202). Try again later.".to_string(),
            });
        }

        // HTTP 403 = blocked
        if status.as_u16() == 403 {
            return Err(SearchError::Transient {
                message: "Blocked by search provider (HTTP 403). Try again later.".to_string(),
            });
        }

        // 5xx = server error
        if status.is_server_error() {
            return Err(SearchError::Transient {
                message: format!("Search provider server error (HTTP {})", status.as_u16()),
            });
        }

        // Other non-success
        if !status.is_success() {
            return Err(SearchError::Transient {
                message: format!("Unexpected HTTP status from search provider: {}", status),
            });
        }

        let html = response.text().await.map_err(|e| SearchError::Transient {
            message: format!("Failed to read search response body: {}", e),
        })?;

        let results = Self::parse_html(&html, max_results);

        Ok(SearchResponse {
            results,
            query: query.to_string(),
        })
    }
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

/// Percent-encode a string for use in application/x-www-form-urlencoded bodies.
fn urlencod(s: &str) -> String {
    let mut result = String::with_capacity(s.len() * 2);
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                result.push(b as char);
            }
            b' ' => result.push('+'),
            _ => {
                result.push('%');
                result.push_str(&format!("{:02X}", b));
            }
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
}
