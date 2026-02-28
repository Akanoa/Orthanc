use async_trait::async_trait;
use serde::Deserialize;
use tracing::warn;

use super::{SearchError, SearchProvider, SearchResponse, SearchResult};

const BRAVE_API_URL: &str = "https://api.search.brave.com/res/v1/web/search";
const USER_AGENT: &str = "orthanc-agent/0.1";
const TIMEOUT_SECS: u64 = 15;
const MAX_TITLE_LEN: usize = 200;
const MAX_SNIPPET_LEN: usize = 500;
const MAX_URL_LEN: usize = 2048;

pub struct BraveSearchProvider {
    client: reqwest::Client,
    api_key: String,
}

impl BraveSearchProvider {
    pub fn new(api_key: String) -> Self {
        let client = reqwest::Client::builder()
            .user_agent(USER_AGENT)
            .timeout(std::time::Duration::from_secs(TIMEOUT_SECS))
            .build()
            .expect("failed to build reqwest client");
        Self { client, api_key }
    }

    /// Parse Brave Search API JSON response into search results.
    pub fn parse_response(body: &str, max_results: usize) -> Vec<SearchResult> {
        let response: BraveApiResponse = match serde_json::from_str(body) {
            Ok(r) => r,
            Err(e) => {
                warn!(
                    error = %e,
                    body_len = body.len(),
                    body_preview = &body[..body.len().min(200)],
                    "failed to parse Brave Search API response"
                );
                return Vec::new();
            }
        };

        let web = match response.web {
            Some(w) => w,
            None => {
                warn!("Brave Search API response has no 'web' field");
                return Vec::new();
            }
        };

        web.results
            .into_iter()
            .filter(|r| !r.url.is_empty() && !r.title.is_empty())
            .take(max_results)
            .map(|r| SearchResult {
                title: truncate_str(&r.title, MAX_TITLE_LEN),
                url: truncate_str(&r.url, MAX_URL_LEN),
                snippet: truncate_str(&r.description.unwrap_or_default(), MAX_SNIPPET_LEN),
            })
            .collect()
    }
}

#[async_trait]
impl SearchProvider for BraveSearchProvider {
    fn name(&self) -> &str {
        "brave"
    }

    async fn search(&self, query: &str, max_results: usize) -> Result<SearchResponse, SearchError> {
        let count = max_results.min(20);

        let response = self
            .client
            .get(BRAVE_API_URL)
            .header("Accept", "application/json")
            .header("X-Subscription-Token", &self.api_key)
            .query(&[
                ("q", query),
                ("count", &count.to_string()),
                ("text_decorations", "false"),
            ])
            .send()
            .await
            .map_err(|e| {
                if e.is_timeout() {
                    SearchError::Transient {
                        message: "Brave Search request timed out after 15 seconds".to_string(),
                    }
                } else if e.is_connect() {
                    SearchError::Transient {
                        message: format!("Failed to connect to Brave Search API: {}", e),
                    }
                } else {
                    SearchError::Transient {
                        message: format!("Brave Search request failed: {}", e),
                    }
                }
            })?;

        let status = response.status();

        if status.as_u16() == 401 {
            return Err(SearchError::Transient {
                message: "Brave Search API: invalid or missing API key (HTTP 401)".to_string(),
            });
        }
        if status.as_u16() == 429 {
            return Err(SearchError::Transient {
                message: "Brave Search API: rate limited (HTTP 429). Try again later.".to_string(),
            });
        }
        if status.is_client_error() {
            return Err(SearchError::Transient {
                message: format!("Brave Search API client error (HTTP {})", status.as_u16()),
            });
        }
        if status.is_server_error() {
            return Err(SearchError::Transient {
                message: format!("Brave Search API server error (HTTP {})", status.as_u16()),
            });
        }

        let body = response.text().await.map_err(|e| SearchError::Transient {
            message: format!("Failed to read Brave Search response: {}", e),
        })?;

        let results = Self::parse_response(&body, max_results);

        Ok(SearchResponse {
            results,
            query: query.to_string(),
        })
    }
}

// ── Brave API response types (only fields we need) ──

#[derive(Deserialize)]
struct BraveApiResponse {
    web: Option<BraveWebResults>,
}

#[derive(Deserialize)]
struct BraveWebResults {
    results: Vec<BraveWebResult>,
}

#[derive(Deserialize)]
struct BraveWebResult {
    title: String,
    url: String,
    description: Option<String>,
}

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
    fn test_parse_brave_response_basic() {
        let body = r#"{
            "web": {
                "results": [
                    {"title": "Tokio Runtime", "url": "https://tokio.rs/", "description": "Async Rust runtime"},
                    {"title": "async-std", "url": "https://async-std.rs/", "description": "Async standard library"}
                ]
            }
        }"#;

        let results = BraveSearchProvider::parse_response(body, 10);
        assert_eq!(results.len(), 2);
        assert_eq!(results[0].title, "Tokio Runtime");
        assert_eq!(results[0].url, "https://tokio.rs/");
        assert_eq!(results[0].snippet, "Async Rust runtime");
        assert_eq!(results[1].title, "async-std");
    }

    #[test]
    fn test_parse_brave_response_respects_max_results() {
        let body = r#"{
            "web": {
                "results": [
                    {"title": "A", "url": "https://a.com", "description": "a"},
                    {"title": "B", "url": "https://b.com", "description": "b"},
                    {"title": "C", "url": "https://c.com", "description": "c"}
                ]
            }
        }"#;

        let results = BraveSearchProvider::parse_response(body, 2);
        assert_eq!(results.len(), 2);
    }

    #[test]
    fn test_parse_brave_response_no_web() {
        let body = r#"{"query": {"original": "test"}}"#;
        let results = BraveSearchProvider::parse_response(body, 10);
        assert!(results.is_empty());
    }

    #[test]
    fn test_parse_brave_response_empty_results() {
        let body = r#"{"web": {"results": []}}"#;
        let results = BraveSearchProvider::parse_response(body, 10);
        assert!(results.is_empty());
    }

    #[test]
    fn test_parse_brave_response_missing_description() {
        let body = r#"{
            "web": {
                "results": [
                    {"title": "No Desc", "url": "https://example.com"}
                ]
            }
        }"#;

        let results = BraveSearchProvider::parse_response(body, 10);
        assert_eq!(results.len(), 1);
        assert_eq!(results[0].snippet, "");
    }

    #[test]
    fn test_parse_brave_response_skips_empty_url() {
        let body = r#"{
            "web": {
                "results": [
                    {"title": "No URL", "url": "", "description": "skip me"},
                    {"title": "Valid", "url": "https://example.com", "description": "keep me"}
                ]
            }
        }"#;

        let results = BraveSearchProvider::parse_response(body, 10);
        assert_eq!(results.len(), 1);
        assert_eq!(results[0].title, "Valid");
    }

    #[test]
    fn test_parse_brave_response_truncates_long_snippet() {
        let long_desc = "x".repeat(1000);
        let body = format!(
            r#"{{"web": {{"results": [{{"title": "T", "url": "https://example.com", "description": "{long_desc}"}}]}}}}"#
        );

        let results = BraveSearchProvider::parse_response(&body, 10);
        assert_eq!(results.len(), 1);
        assert!(results[0].snippet.len() <= 500);
        assert!(results[0].snippet.ends_with("..."));
    }
}
