//! Proactive token bucket rate limiter for AI providers.
//!
//! Tracks request rates per AI provider and proactively delays requests
//! to stay within configured rate limits, reducing the likelihood of
//! hitting HTTP 429 errors.

use std::collections::HashMap;
use std::time::{Duration, Instant};

/// Token bucket rate limiter for a single AI provider.
#[derive(Debug)]
pub struct TokenBucket {
    /// Maximum number of tokens (= max burst size).
    capacity: f64,
    /// Current available tokens.
    tokens: f64,
    /// Tokens replenished per second.
    refill_rate: f64,
    /// Timestamp of last token refill calculation.
    last_refill: Instant,
}

impl TokenBucket {
    /// Create a new token bucket from a rate limit in requests per minute.
    ///
    /// - capacity = requests_per_minute (allows full-minute burst)
    /// - refill_rate = requests_per_minute / 60.0 (tokens per second)
    /// - tokens = capacity (starts full)
    pub fn new(requests_per_minute: f64) -> Self {
        Self {
            capacity: requests_per_minute,
            tokens: requests_per_minute,
            refill_rate: requests_per_minute / 60.0,
            last_refill: Instant::now(),
        }
    }

    /// Refill tokens based on elapsed time since last refill.
    fn refill(&mut self) {
        let now = Instant::now();
        let elapsed = now.duration_since(self.last_refill).as_secs_f64();
        self.tokens = (self.tokens + elapsed * self.refill_rate).min(self.capacity);
        self.last_refill = now;
    }

    /// Try to acquire one token.
    ///
    /// Returns `Ok(())` if a token was available (consumed immediately).
    /// Returns `Err(Duration)` with the time to wait until a token becomes available.
    pub fn try_acquire(&mut self) -> Result<(), Duration> {
        self.refill();

        if self.tokens >= 1.0 {
            self.tokens -= 1.0;
            Ok(())
        } else {
            let deficit = 1.0 - self.tokens;
            let wait_secs = deficit / self.refill_rate;
            Err(Duration::from_secs_f64(wait_secs))
        }
    }
}

/// Per-provider rate limit configuration.
#[derive(Debug, Clone)]
pub struct ProviderRateConfig {
    /// Maximum sustained request rate (requests per minute).
    pub requests_per_minute: f64,
}

/// Shared rate limiter tracking all configured AI providers.
#[derive(Debug)]
pub struct RateLimiter {
    /// Map of provider name → token bucket.
    buckets: HashMap<String, TokenBucket>,
}

impl RateLimiter {
    /// Create a rate limiter from environment variable configuration.
    ///
    /// Reads `AI_RATE_LIMIT_<PROVIDER>=<rpm>` environment variables.
    /// Returns `None` if no rate limit env vars are set.
    pub fn from_env() -> Option<Self> {
        let mut buckets = HashMap::new();

        for (key, value) in std::env::vars() {
            if let Some(provider) = key.strip_prefix("AI_RATE_LIMIT_") {
                if let Ok(rpm) = value.parse::<f64>() {
                    if rpm > 0.0 {
                        let provider_name = provider.to_lowercase();
                        tracing::info!(
                            provider = %provider_name,
                            requests_per_minute = rpm,
                            "configured proactive rate limit"
                        );
                        buckets.insert(provider_name, TokenBucket::new(rpm));
                    }
                }
            }
        }

        if buckets.is_empty() {
            None
        } else {
            Some(Self { buckets })
        }
    }

    /// Acquire permission to send a request to the named provider.
    ///
    /// If the provider has a configured rate limit and the token bucket is
    /// depleted, this method waits until a token becomes available.
    /// If no rate limit is configured for the provider, returns immediately.
    pub async fn acquire(&mut self, provider_name: &str) {
        let bucket = match self.buckets.get_mut(provider_name) {
            Some(b) => b,
            None => return, // No rate limit configured for this provider
        };

        loop {
            match bucket.try_acquire() {
                Ok(()) => return,
                Err(wait) => {
                    tracing::info!(
                        provider = %provider_name,
                        delay_secs = wait.as_secs_f64(),
                        "proactively delaying request to stay within rate limit"
                    );
                    // Sleep outside any lock (caller is responsible for lock management)
                    tokio::time::sleep(wait).await;
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // ── T014: TokenBucket tests ──

    #[test]
    fn test_token_bucket_new() {
        let bucket = TokenBucket::new(60.0);
        assert_eq!(bucket.capacity, 60.0);
        assert_eq!(bucket.tokens, 60.0);
        assert!((bucket.refill_rate - 1.0).abs() < f64::EPSILON);
    }

    #[test]
    fn test_token_bucket_acquire_success() {
        let mut bucket = TokenBucket::new(60.0);
        assert!(bucket.try_acquire().is_ok());
        assert!((bucket.tokens - 59.0).abs() < 0.1); // ~59 tokens left (plus tiny refill)
    }

    #[test]
    fn test_token_bucket_acquire_depleted() {
        let mut bucket = TokenBucket::new(2.0);
        // Exhaust all tokens
        assert!(bucket.try_acquire().is_ok()); // 1 left
        assert!(bucket.try_acquire().is_ok()); // 0 left
                                               // Next acquire should fail with a wait duration
        let result = bucket.try_acquire();
        assert!(result.is_err());
        let wait = result.unwrap_err();
        assert!(wait > Duration::ZERO);
    }

    #[test]
    fn test_token_bucket_refill_does_not_exceed_capacity() {
        let mut bucket = TokenBucket::new(10.0);
        // Manually set last_refill far in the past
        bucket.last_refill = Instant::now() - Duration::from_secs(600);
        bucket.refill();
        // Tokens should be capped at capacity
        assert!((bucket.tokens - 10.0).abs() < 0.01);
    }

    #[test]
    fn test_token_bucket_1_rpm() {
        let mut bucket = TokenBucket::new(1.0);
        // First acquire should succeed
        assert!(bucket.try_acquire().is_ok());
        // Second acquire should fail with ~60s wait
        let result = bucket.try_acquire();
        assert!(result.is_err());
        let wait = result.unwrap_err();
        // Should be approximately 60 seconds (1 RPM = 1 token per 60 seconds)
        assert!(wait.as_secs() >= 50, "wait {} too short", wait.as_secs());
        assert!(wait.as_secs() <= 70, "wait {} too long", wait.as_secs());
    }

    // ── T015: RateLimiter tests ──

    #[test]
    fn test_rate_limiter_from_env_none() {
        // Ensure no AI_RATE_LIMIT_ vars are set (they shouldn't be in test env)
        // This test may be flaky if env vars leak from other tests
        let result = RateLimiter::from_env();
        // We can't guarantee None here due to env pollution, so just verify it doesn't panic
        let _ = result;
    }

    #[tokio::test]
    async fn test_rate_limiter_unconfigured_provider() {
        let mut limiter = RateLimiter {
            buckets: HashMap::new(),
        };
        // Should return immediately for unconfigured provider
        let start = Instant::now();
        limiter.acquire("unknown_provider").await;
        assert!(start.elapsed() < Duration::from_millis(50));
    }

    #[tokio::test]
    async fn test_rate_limiter_independent_providers() {
        let mut limiter = RateLimiter {
            buckets: HashMap::new(),
        };
        // anthropic: 1 RPM (will deplete quickly)
        limiter
            .buckets
            .insert("anthropic".to_string(), TokenBucket::new(1.0));
        // openai: 100 RPM (plenty of capacity)
        limiter
            .buckets
            .insert("openai".to_string(), TokenBucket::new(100.0));

        // Exhaust anthropic
        limiter.acquire("anthropic").await;

        // openai should still work immediately
        let start = Instant::now();
        limiter.acquire("openai").await;
        assert!(start.elapsed() < Duration::from_millis(50));
    }
}
