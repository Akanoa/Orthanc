pub mod browserless;

use std::time::Duration;

use async_trait::async_trait;

/// Result from a successful rendering operation.
#[derive(Debug)]
pub struct RenderResult {
    /// Fully rendered HTML after JavaScript execution.
    pub html: String,
    /// Final URL after any JS-initiated redirects.
    pub final_url: String,
}

/// Errors from the rendering service.
#[derive(Debug)]
pub enum RenderError {
    /// Rendering exceeded the timeout.
    Timeout { message: String },
    /// Rendering service is down, unreachable, or unconfigured.
    ServiceUnavailable { message: String },
    /// Rendering service returned an error for this specific page.
    RenderFailed { message: String },
}

/// Pluggable interface for rendering backends.
#[async_trait]
pub trait RenderProvider: Send + Sync {
    /// Unique identifier for this provider (e.g., "browserless").
    fn name(&self) -> &str;

    /// Render a URL by executing its JavaScript and return the fully rendered HTML.
    ///
    /// - `url`: The page URL to render (already SSRF-validated by the caller).
    /// - `timeout`: Maximum time to wait for the page to reach a stable state.
    async fn render(&self, url: &str, timeout: Duration) -> Result<RenderResult, RenderError>;
}

/// Create a render provider based on environment variables.
///
/// Supported values for `RENDER_PROVIDER`:
/// - `"browserless"` — Browserless HTTP API (requires `BROWSERLESS_URL`)
/// - `"none"` — Rendering disabled
///
/// Auto-detection (when `RENDER_PROVIDER` is not set):
/// - If `BROWSERLESS_URL` is set → Browserless
/// - Otherwise → None (rendering disabled, fallback to raw HTML)
pub fn create_render_provider() -> Option<Box<dyn RenderProvider>> {
    match std::env::var("RENDER_PROVIDER").as_deref() {
        Ok("browserless") => {
            let base_url = std::env::var("BROWSERLESS_URL")
                .expect("BROWSERLESS_URL is required when RENDER_PROVIDER=browserless");
            let token = std::env::var("BROWSERLESS_TOKEN").ok();
            Some(Box::new(browserless::BrowserlessProvider::new(
                base_url, token,
            )))
        }
        Ok("none") => None,
        _ => {
            // Auto-detect: Browserless if URL is set, else None
            if let Ok(base_url) = std::env::var("BROWSERLESS_URL") {
                let token = std::env::var("BROWSERLESS_TOKEN").ok();
                Some(Box::new(browserless::BrowserlessProvider::new(
                    base_url, token,
                )))
            } else {
                None
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    /// Global mutex to serialize env-var-dependent tests.
    static ENV_MUTEX: Mutex<()> = Mutex::new(());

    /// Helper: clear all render-related env vars.
    fn clear_render_env() {
        std::env::remove_var("RENDER_PROVIDER");
        std::env::remove_var("BROWSERLESS_URL");
        std::env::remove_var("BROWSERLESS_TOKEN");
    }

    #[test]
    fn test_factory_no_env_vars_returns_none() {
        let _lock = ENV_MUTEX.lock().unwrap();
        clear_render_env();

        let provider = create_render_provider();
        assert!(provider.is_none());
    }

    #[test]
    fn test_factory_render_provider_none_returns_none() {
        let _lock = ENV_MUTEX.lock().unwrap();
        clear_render_env();
        std::env::set_var("RENDER_PROVIDER", "none");

        let provider = create_render_provider();
        assert!(provider.is_none());

        clear_render_env();
    }

    #[test]
    fn test_factory_browserless_url_auto_detects() {
        let _lock = ENV_MUTEX.lock().unwrap();
        clear_render_env();
        std::env::set_var("BROWSERLESS_URL", "http://localhost:3000");

        let provider = create_render_provider();
        assert!(provider.is_some());
        assert_eq!(provider.unwrap().name(), "browserless");

        clear_render_env();
    }

    #[test]
    fn test_factory_explicit_browserless_provider() {
        let _lock = ENV_MUTEX.lock().unwrap();
        clear_render_env();
        std::env::set_var("RENDER_PROVIDER", "browserless");
        std::env::set_var("BROWSERLESS_URL", "http://localhost:3000");

        let provider = create_render_provider();
        assert!(provider.is_some());
        assert_eq!(provider.unwrap().name(), "browserless");

        clear_render_env();
    }

    #[test]
    fn test_factory_unknown_provider_without_url_returns_none() {
        let _lock = ENV_MUTEX.lock().unwrap();
        clear_render_env();
        std::env::set_var("RENDER_PROVIDER", "unknown");

        let provider = create_render_provider();
        assert!(provider.is_none());

        clear_render_env();
    }
}
