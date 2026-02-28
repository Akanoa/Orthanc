use std::time::Duration;

use async_trait::async_trait;
use reqwest::header::{HeaderValue, AUTHORIZATION, CONTENT_TYPE};
use serde_json::json;
use tracing::debug;

use super::{RenderError, RenderProvider, RenderResult};

/// Browserless headless Chrome rendering provider.
///
/// Calls the Browserless `/content` endpoint to render a URL with full
/// JavaScript execution and returns the rendered HTML.
pub struct BrowserlessProvider {
    base_url: String,
    token: Option<String>,
    client: reqwest::Client,
}

impl BrowserlessProvider {
    pub fn new(base_url: String, token: Option<String>) -> Self {
        let client = reqwest::Client::builder()
            .timeout(Duration::from_secs(30))
            .build()
            .expect("failed to create reqwest client for BrowserlessProvider");
        Self {
            base_url: base_url.trim_end_matches('/').to_string(),
            token,
            client,
        }
    }

    /// Build the request body for the Browserless `/content` endpoint.
    fn build_request_body(url: &str, timeout: Duration) -> serde_json::Value {
        json!({
            "url": url,
            "gotoOptions": {
                "waitUntil": "networkidle2",
                "timeout": timeout.as_millis() as u64
            }
        })
    }
}

#[async_trait]
impl RenderProvider for BrowserlessProvider {
    fn name(&self) -> &str {
        "browserless"
    }

    async fn render(&self, url: &str, timeout: Duration) -> Result<RenderResult, RenderError> {
        let endpoint = format!("{}/content", self.base_url);
        let body = Self::build_request_body(url, timeout);
        let body_bytes = serde_json::to_vec(&body).map_err(|e| RenderError::RenderFailed {
            message: format!("Failed to serialize request body: {e}"),
        })?;

        debug!(
            provider = "browserless",
            url = url,
            endpoint = %endpoint,
            "Sending render request"
        );

        let mut request = self
            .client
            .post(&endpoint)
            .header(CONTENT_TYPE, HeaderValue::from_static("application/json"))
            .body(body_bytes);

        if let Some(ref token) = self.token {
            let auth_value = format!("Bearer {token}");
            request = request.header(
                AUTHORIZATION,
                HeaderValue::from_str(&auth_value).map_err(|e| RenderError::RenderFailed {
                    message: format!("Invalid authorization token: {e}"),
                })?,
            );
        }

        let response = request.send().await.map_err(|e: reqwest::Error| {
            if e.is_timeout() {
                RenderError::Timeout {
                    message: format!("Browserless request timed out: {e}"),
                }
            } else if e.is_connect() {
                RenderError::ServiceUnavailable {
                    message: format!("Cannot connect to Browserless at {endpoint}: {e}"),
                }
            } else {
                RenderError::ServiceUnavailable {
                    message: format!("Browserless request failed: {e}"),
                }
            }
        })?;

        let status = response.status();
        debug!(
            provider = "browserless",
            url = url,
            status = %status,
            "Received render response"
        );

        match status.as_u16() {
            200 => {
                let html = response.text().await.map_err(|e: reqwest::Error| {
                    RenderError::RenderFailed {
                        message: format!("Failed to read Browserless response body: {e}"),
                    }
                })?;
                Ok(RenderResult {
                    html,
                    final_url: url.to_string(),
                })
            }
            408 => Err(RenderError::Timeout {
                message: "Page did not reach stable state within timeout (HTTP 408)".to_string(),
            }),
            500 => {
                let body: String = response.text().await.unwrap_or_default();
                Err(RenderError::RenderFailed {
                    message: format!("Browserless internal error (HTTP 500): {body}"),
                })
            }
            503 => Err(RenderError::ServiceUnavailable {
                message: "Browserless service unavailable (HTTP 503): queue full or overloaded"
                    .to_string(),
            }),
            other => Err(RenderError::RenderFailed {
                message: format!("Unexpected Browserless response (HTTP {other})"),
            }),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_build_request_body_structure() {
        let body =
            BrowserlessProvider::build_request_body("https://example.com", Duration::from_secs(15));
        assert_eq!(body["url"], "https://example.com");
        assert_eq!(body["gotoOptions"]["waitUntil"], "networkidle2");
        assert_eq!(body["gotoOptions"]["timeout"], 15000);
    }

    #[test]
    fn test_build_request_body_custom_timeout() {
        let body = BrowserlessProvider::build_request_body(
            "https://spa.example.com",
            Duration::from_secs(30),
        );
        assert_eq!(body["gotoOptions"]["timeout"], 30000);
    }

    #[test]
    fn test_provider_name() {
        let provider = BrowserlessProvider::new("http://localhost:3000".to_string(), None);
        assert_eq!(provider.name(), "browserless");
    }

    #[test]
    fn test_base_url_trailing_slash_trimmed() {
        let provider = BrowserlessProvider::new("http://localhost:3000/".to_string(), None);
        assert_eq!(provider.base_url, "http://localhost:3000");
    }

    #[test]
    fn test_token_stored() {
        let provider = BrowserlessProvider::new(
            "http://localhost:3000".to_string(),
            Some("my-secret-token".to_string()),
        );
        assert_eq!(provider.token.as_deref(), Some("my-secret-token"));
    }

    #[test]
    fn test_no_token() {
        let provider = BrowserlessProvider::new("http://localhost:3000".to_string(), None);
        assert!(provider.token.is_none());
    }
}
