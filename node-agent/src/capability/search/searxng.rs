use async_trait::async_trait;

use super::{SearchError, SearchProvider, SearchResponse};

pub struct SearxngProvider;

impl Default for SearxngProvider {
    fn default() -> Self {
        Self::new()
    }
}

impl SearxngProvider {
    pub fn new() -> Self {
        Self
    }
}

#[async_trait]
impl SearchProvider for SearxngProvider {
    fn name(&self) -> &str {
        "searxng"
    }

    async fn search(
        &self,
        _query: &str,
        _max_results: usize,
    ) -> Result<SearchResponse, SearchError> {
        Err(SearchError::Transient {
            message: "SearXNG provider not yet implemented".to_string(),
        })
    }
}
