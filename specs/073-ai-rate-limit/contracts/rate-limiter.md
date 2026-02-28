# Contract: Token Bucket Rate Limiter

Internal Rust module contract for proactive AI provider request pacing.

## Module

`node-agent/src/ai/rate_limit.rs`

## Types

```rust
/// Token bucket rate limiter for a single AI provider.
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

/// Per-provider rate limit configuration.
pub struct ProviderRateConfig {
    /// Maximum sustained request rate (requests per minute).
    pub requests_per_minute: f64,
}

/// Shared rate limiter tracking all configured AI providers.
/// Thread-safe via Arc<tokio::sync::Mutex<...>>.
pub struct RateLimiter {
    /// Map of provider name → token bucket.
    buckets: HashMap<String, TokenBucket>,
}
```

## Functions

### `TokenBucket`

```rust
impl TokenBucket {
    /// Create a new token bucket from a rate limit in requests per minute.
    ///
    /// - capacity = requests_per_minute (allows full-minute burst)
    /// - refill_rate = requests_per_minute / 60.0 (tokens per second)
    /// - tokens = capacity (starts full)
    pub fn new(requests_per_minute: f64) -> Self;

    /// Try to acquire one token. Returns:
    /// - Ok(()) if a token was available (consumed immediately)
    /// - Err(Duration) with the time to wait until a token becomes available
    pub fn try_acquire(&mut self) -> Result<(), Duration>;

    /// Refill tokens based on elapsed time since last refill.
    /// Called internally by try_acquire().
    fn refill(&mut self);
}
```

### `RateLimiter`

```rust
impl RateLimiter {
    /// Create a rate limiter from environment variable configuration.
    ///
    /// Reads `AI_RATE_LIMIT_<PROVIDER>=<rpm>` environment variables.
    /// Returns None if no rate limit env vars are set.
    pub fn from_env() -> Option<Self>;

    /// Acquire permission to send a request to the named provider.
    ///
    /// If the provider has a configured rate limit and the token bucket is
    /// depleted, this method sleeps until a token becomes available.
    /// If no rate limit is configured for the provider, returns immediately.
    ///
    /// Logs proactive delays via tracing::info! (FR-011, US3 scenario 2).
    pub async fn acquire(&self, provider_name: &str);
}
```

## Environment Variables

| Variable | Required | Default | Description |
|----------|----------|---------|-------------|
| `AI_RATE_LIMIT_ANTHROPIC` | No | None (no pacing) | Max requests per minute for Anthropic |
| `AI_RATE_LIMIT_OPENAI` | No | None (no pacing) | Max requests per minute for OpenAI |
| `AI_RATE_LIMIT_GEMINI` | No | None (no pacing) | Max requests per minute for Gemini |
| `AI_RATE_LIMIT_<PROVIDER>` | No | None (no pacing) | Max requests per minute for any provider (provider name uppercased) |

The env var name is derived from the provider type string used in `get_adapter()` (e.g., `"anthropic"` → `AI_RATE_LIMIT_ANTHROPIC`).

## Token Bucket Parameterization

For a configured rate of `R` requests per minute:
- **Capacity**: `R` tokens (allows a full-minute burst after idle period)
- **Refill rate**: `R / 60.0` tokens per second
- **Initial tokens**: `R` (bucket starts full)

Example: `AI_RATE_LIMIT_ANTHROPIC=60`
- Capacity: 60 tokens
- Refill rate: 1.0 token/second
- At steady state: 1 request/second sustained
- After idle: can burst up to 60 requests immediately

## Logging Contract (US3, FR-011)

Proactive delay MUST emit a `tracing::info!` with:

```text
provider = %provider_name,
delay_secs = wait_duration.as_secs_f64(),
"Proactively delaying request to stay within rate limit"
```

## Thread Safety

The `RateLimiter` is wrapped in `Arc<tokio::sync::Mutex<RateLimiter>>` at the call site. The `acquire()` method:
1. Locks the mutex
2. Calls `try_acquire()` on the provider's bucket
3. Drops the lock
4. If waiting is needed, sleeps **outside** the lock (the lock is NOT held during sleep)
5. After sleep, re-acquires the lock and retries

This ensures the mutex is never held across `.await` points.
