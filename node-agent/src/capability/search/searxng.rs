use async_trait::async_trait;
use serde::Deserialize;
use tracing::warn;

use super::{SearchError, SearchProvider, SearchResponse, SearchResult};

const USER_AGENT: &str = "orthanc-agent/0.1";
const TIMEOUT_SECS: u64 = 15;
const MAX_TITLE_LEN: usize = 200;
const MAX_SNIPPET_LEN: usize = 500;
const MAX_URL_LEN: usize = 2048;

pub struct SearxngProvider {
    client: reqwest::Client,
    base_url: String,
    api_key: Option<String>,
}

impl SearxngProvider {
    pub fn new(base_url: String, api_key: Option<String>) -> Self {
        let client = reqwest::Client::builder()
            .user_agent(USER_AGENT)
            .timeout(std::time::Duration::from_secs(TIMEOUT_SECS))
            .build()
            .expect("failed to build reqwest client");
        Self {
            client,
            base_url,
            api_key,
        }
    }

    /// Parse SearXNG JSON API response into search results.
    pub fn parse_response(body: &str, max_results: usize) -> Vec<SearchResult> {
        let response: SearxngApiResponse = match serde_json::from_str(body) {
            Ok(r) => r,
            Err(e) => {
                warn!(
                    error = %e,
                    body_len = body.len(),
                    body_preview = &body[..body.len().min(200)],
                    "failed to parse SearXNG API response"
                );
                return Vec::new();
            }
        };

        response
            .results
            .into_iter()
            .filter(|r| !r.url.is_empty() && !r.title.is_empty())
            .take(max_results)
            .map(|r| SearchResult {
                title: truncate_str(&r.title, MAX_TITLE_LEN),
                url: truncate_str(&r.url, MAX_URL_LEN),
                snippet: truncate_str(&r.content.unwrap_or_default(), MAX_SNIPPET_LEN),
            })
            .collect()
    }
}

#[async_trait]
impl SearchProvider for SearxngProvider {
    fn name(&self) -> &str {
        "searxng"
    }

    async fn search(&self, query: &str, max_results: usize) -> Result<SearchResponse, SearchError> {
        let url = format!("{}/search", self.base_url.trim_end_matches('/'));

        let mut request = self
            .client
            .get(&url)
            .header("Accept", "application/json")
            .query(&[
                ("q", query),
                ("format", "json"),
                ("categories", "general"),
                ("pageno", "1"),
            ]);

        if let Some(ref key) = self.api_key {
            request = request.header("Authorization", format!("Bearer {}", key));
        }

        let response = request.send().await.map_err(|e| {
            if e.is_timeout() {
                SearchError::Transient {
                    message: "SearXNG request timed out after 15 seconds".to_string(),
                }
            } else if e.is_connect() {
                SearchError::Transient {
                    message: format!("Failed to connect to SearXNG instance: {}", e),
                }
            } else {
                SearchError::Transient {
                    message: format!("SearXNG request failed: {}", e),
                }
            }
        })?;

        let status = response.status();

        if status.as_u16() == 401 {
            return Err(SearchError::Transient {
                message: "SearXNG: invalid or missing API key (HTTP 401)".to_string(),
            });
        }
        if status.as_u16() == 403 {
            return Err(SearchError::Transient {
                message:
                    "SearXNG: forbidden — check API key or ensure JSON format is enabled (HTTP 403)"
                        .to_string(),
            });
        }
        if status.as_u16() == 429 {
            return Err(SearchError::Transient {
                message: "SearXNG: rate limited (HTTP 429). Try again later.".to_string(),
            });
        }
        if status.is_client_error() {
            return Err(SearchError::Transient {
                message: format!("SearXNG client error (HTTP {})", status.as_u16()),
            });
        }
        if status.is_server_error() {
            return Err(SearchError::Transient {
                message: format!("SearXNG server error (HTTP {})", status.as_u16()),
            });
        }

        let body = response.text().await.map_err(|e| SearchError::Transient {
            message: format!("Failed to read SearXNG response: {}", e),
        })?;

        let results = Self::parse_response(&body, max_results);

        Ok(SearchResponse {
            results,
            query: query.to_string(),
        })
    }
}

// ── SearXNG API response types (only fields we need) ──

#[derive(Deserialize)]
struct SearxngApiResponse {
    #[serde(default)]
    results: Vec<SearxngApiResult>,
}

#[derive(Deserialize)]
struct SearxngApiResult {
    #[serde(default)]
    title: String,
    #[serde(default)]
    url: String,
    content: Option<String>,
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
    fn test_parse_basic_response() {
        let body = r#"{
            "query": "rust async",
            "number_of_results": 2,
            "results": [
                {"title": "Tokio Runtime", "url": "https://tokio.rs/", "content": "Async Rust runtime", "engine": "google", "score": 9.0},
                {"title": "async-std", "url": "https://async-std.rs/", "content": "Async standard library", "engine": "bing", "score": 8.0}
            ]
        }"#;

        let results = SearxngProvider::parse_response(body, 10);
        assert_eq!(results.len(), 2);
        assert_eq!(results[0].title, "Tokio Runtime");
        assert_eq!(results[0].url, "https://tokio.rs/");
        assert_eq!(results[0].snippet, "Async Rust runtime");
        assert_eq!(results[1].title, "async-std");
        assert_eq!(results[1].url, "https://async-std.rs/");
        assert_eq!(results[1].snippet, "Async standard library");
    }

    #[test]
    fn test_parse_empty_results() {
        let body = r#"{"results": []}"#;
        let results = SearxngProvider::parse_response(body, 10);
        assert!(results.is_empty());
    }

    #[test]
    fn test_parse_malformed_json() {
        let body = "this is not json at all";
        let results = SearxngProvider::parse_response(body, 10);
        assert!(results.is_empty());
    }

    #[test]
    fn test_parse_missing_content() {
        let body = r#"{
            "results": [
                {"title": "No Content", "url": "https://example.com"}
            ]
        }"#;

        let results = SearxngProvider::parse_response(body, 10);
        assert_eq!(results.len(), 1);
        assert_eq!(results[0].snippet, "");
    }

    #[test]
    fn test_parse_respects_max_results() {
        let body = r#"{
            "results": [
                {"title": "A", "url": "https://a.com", "content": "a"},
                {"title": "B", "url": "https://b.com", "content": "b"},
                {"title": "C", "url": "https://c.com", "content": "c"}
            ]
        }"#;

        let results = SearxngProvider::parse_response(body, 2);
        assert_eq!(results.len(), 2);
    }

    #[test]
    fn test_parse_filters_empty_url() {
        let body = r#"{
            "results": [
                {"title": "No URL", "url": "", "content": "skip me"},
                {"title": "Valid", "url": "https://example.com", "content": "keep me"}
            ]
        }"#;

        let results = SearxngProvider::parse_response(body, 10);
        assert_eq!(results.len(), 1);
        assert_eq!(results[0].title, "Valid");
    }

    #[test]
    fn test_parse_truncates_long_snippet() {
        let long_content = "x".repeat(1000);
        let body = format!(
            r#"{{"results": [{{"title": "T", "url": "https://example.com", "content": "{long_content}"}}]}}"#
        );

        let results = SearxngProvider::parse_response(&body, 10);
        assert_eq!(results.len(), 1);
        assert!(results[0].snippet.len() <= MAX_SNIPPET_LEN);
        assert!(results[0].snippet.ends_with("..."));
    }
}
