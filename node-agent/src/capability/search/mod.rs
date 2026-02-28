pub mod brave;
pub mod duckduckgo;
pub mod searxng;

use async_trait::async_trait;

/// A single search result returned by a provider.
#[derive(Debug, Clone)]
pub struct SearchResult {
    pub title: String,
    pub url: String,
    pub snippet: String,
}

/// Response from a search provider.
#[derive(Debug, Clone)]
pub struct SearchResponse {
    pub results: Vec<SearchResult>,
    pub query: String,
}

/// Errors returned by search providers.
#[derive(Debug)]
pub enum SearchError {
    /// Network/timeout/rate-limit error — agent may retry.
    Transient { message: String },
    /// Invalid query (empty, too long).
    InvalidQuery { message: String },
}

/// Pluggable interface for search backends.
#[async_trait]
pub trait SearchProvider: Send + Sync {
    /// Unique identifier for this provider (e.g., "duckduckgo", "searxng").
    fn name(&self) -> &str;

    /// Perform a web search and return results.
    async fn search(&self, query: &str, max_results: usize) -> Result<SearchResponse, SearchError>;
}

/// Create a search provider based on the `SEARCH_PROVIDER` environment variable.
///
/// Supported values:
/// - `"brave"` — Brave Search API (requires `BRAVE_SEARCH_API_KEY`)
/// - `"duckduckgo"` — DuckDuckGo HTML scraping (no key needed, may be rate-limited on datacenter IPs)
/// - `"searxng"` — SearXNG self-hosted meta-search (requires `SEARXNG_URL`, optional `SEARXNG_API_KEY`)
///
/// Auto-detection priority (when `SEARCH_PROVIDER` is not set):
/// 1. Brave (if `BRAVE_SEARCH_API_KEY` is set)
/// 2. SearXNG (if `SEARXNG_URL` is set)
/// 3. DuckDuckGo (fallback)
pub fn create_search_provider() -> Box<dyn SearchProvider> {
    match std::env::var("SEARCH_PROVIDER").as_deref() {
        Ok("brave") => {
            let api_key = std::env::var("BRAVE_SEARCH_API_KEY")
                .expect("BRAVE_SEARCH_API_KEY is required when SEARCH_PROVIDER=brave");
            Box::new(brave::BraveSearchProvider::new(api_key))
        }
        Ok("duckduckgo") => Box::new(duckduckgo::DuckDuckGoProvider::new()),
        Ok("searxng") => {
            let url = std::env::var("SEARXNG_URL")
                .expect("SEARXNG_URL is required when SEARCH_PROVIDER=searxng");
            let api_key = std::env::var("SEARXNG_API_KEY").ok();
            Box::new(searxng::SearxngProvider::new(url, api_key))
        }
        _ => {
            // Auto-detect: Brave > SearXNG > DuckDuckGo
            if let Ok(api_key) = std::env::var("BRAVE_SEARCH_API_KEY") {
                Box::new(brave::BraveSearchProvider::new(api_key))
            } else if let Ok(url) = std::env::var("SEARXNG_URL") {
                let api_key = std::env::var("SEARXNG_API_KEY").ok();
                Box::new(searxng::SearxngProvider::new(url, api_key))
            } else {
                Box::new(duckduckgo::DuckDuckGoProvider::new())
            }
        }
    }
}
