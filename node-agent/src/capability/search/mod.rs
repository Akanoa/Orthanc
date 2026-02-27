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
/// Returns `DuckDuckGoProvider` by default, or `SearxngProvider` for `"searxng"`.
pub fn create_search_provider() -> Box<dyn SearchProvider> {
    match std::env::var("SEARCH_PROVIDER").as_deref() {
        Ok("searxng") => Box::new(searxng::SearxngProvider::new()),
        _ => Box::new(duckduckgo::DuckDuckGoProvider::new()),
    }
}
