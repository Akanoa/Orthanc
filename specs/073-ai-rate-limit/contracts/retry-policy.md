# Contract: Retry Policy & send_with_retry

Internal Rust module contract for the AI provider retry layer.

## Module

`node-agent/src/ai/retry.rs`

## Types

```rust
/// Configuration for retry behavior on HTTP 429 responses.
pub struct RetryPolicy {
    /// Maximum number of retry attempts per request. Default: 5.
    pub max_retries: u32,
    /// Initial delay before the first retry when no Retry-After header is present. Default: 1s.
    pub base_delay: Duration,
    /// Maximum wait time between retries. Also caps Retry-After header values. Default: 60s.
    pub max_delay: Duration,
    /// Exponential backoff multiplier. Default: 2.0.
    pub multiplier: f64,
}

/// Result of a successful request after zero or more retries.
pub struct RetryOutcome {
    /// The successful (non-429) HTTP response.
    pub response: reqwest::Response,
    /// Total number of attempts (1 = succeeded on first try, no retries).
    pub attempts: u32,
    /// Total time spent waiting between retries.
    pub total_wait: Duration,
}

/// Error from the retry layer.
pub enum RetryError {
    /// All retry attempts exhausted on repeated 429 responses.
    RateLimitExhausted {
        attempts: u32,
        total_wait: Duration,
        provider: String,
    },
    /// Network/connection error during request send.
    Transport {
        message: String,
        retryable: bool,
    },
}
```

## Functions

### `send_with_retry`

```rust
/// Send an HTTP request with automatic retry on 429 responses.
///
/// On HTTP 429:
///   1. Parse `Retry-After` header (delay-seconds or HTTP-date format)
///   2. If present, wait min(retry_after_value, policy.max_delay)
///   3. If absent, wait min(base_delay * multiplier^attempt + jitter, policy.max_delay)
///   4. Retry up to policy.max_retries times
///
/// On non-429 HTTP status: return Ok(RetryOutcome) — caller handles status code
/// On network error: return Err(RetryError::Transport)
/// On retries exhausted: return Err(RetryError::RateLimitExhausted)
///
/// Each retry attempt and its wait duration are logged via `tracing` (FR-011).
pub async fn send_with_retry(
    client: &reqwest::Client,
    url: &str,
    headers: &[(String, String)],
    body: &str,
    policy: &RetryPolicy,
    provider_name: &str,
) -> Result<RetryOutcome, RetryError>;
```

### `parse_retry_after`

```rust
/// Parse a `Retry-After` header value into a Duration.
///
/// Supports two formats per RFC 7231 §7.1.3:
///   - delay-seconds: `"120"` → Duration::from_secs(120)
///   - HTTP-date: `"Fri, 28 Feb 2026 12:30:00 GMT"` → duration until that time
///
/// Returns None if the header is missing, empty, or unparseable.
/// The caller is responsible for capping the returned duration at max_delay.
pub fn parse_retry_after(headers: &reqwest::header::HeaderMap) -> Option<Duration>;
```

### `backoff_delay`

```rust
/// Compute exponential backoff delay with jitter for a given attempt number.
///
/// Formula: min(base_delay * multiplier^attempt, max_delay) ± 20% jitter
///
/// Jitter uses a lightweight pseudo-random approach (no `rand` dependency)
/// to prevent thundering herd when multiple agents retry simultaneously.
pub fn backoff_delay(attempt: u32, policy: &RetryPolicy) -> Duration;
```

## Default Policy

```rust
impl Default for RetryPolicy {
    fn default() -> Self {
        Self {
            max_retries: 5,
            base_delay: Duration::from_secs(1),
            max_delay: Duration::from_secs(60),
            multiplier: 2.0,
        }
    }
}
```

## Environment Variables

| Variable | Required | Default | Description |
|----------|----------|---------|-------------|
| `AI_RETRY_MAX_ATTEMPTS` | No | `5` | Maximum retry attempts per request |
| `AI_RETRY_MAX_DELAY_SECS` | No | `60` | Maximum wait time between retries (seconds) |

## Logging Contract (FR-011)

Each retry attempt MUST emit a `tracing::warn!` with these structured fields:

```text
provider = %provider_name,
attempt = attempt_number,
max_attempts = policy.max_retries,
wait_secs = wait_duration.as_secs_f64(),
retry_after_used = has_retry_after_header,
"AI provider rate limited (HTTP 429), retrying"
```

On exhaustion, MUST emit a `tracing::error!` with:

```text
provider = %provider_name,
total_attempts = attempts,
total_wait_secs = total_wait.as_secs_f64(),
"AI provider rate limit retries exhausted"
```
