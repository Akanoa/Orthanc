# Data Model: AI Provider Rate Limit Handling

**Feature**: 073-ai-rate-limit
**Date**: 2026-02-28

## Overview

This feature introduces no new persistent entities. All state is ephemeral and held in-memory, resetting on node agent restart. The data model consists of configuration structs and runtime state for retry logic and proactive rate limiting.

## Entities

### RetryPolicy (Struct — In-Memory)

Configuration for retry behavior on HTTP 429 responses. One instance per node agent (shared by all tasks).

| Field | Type | Default | Description |
|-------|------|---------|-------------|
| `max_retries` | `u32` | `5` | Maximum number of retry attempts per request (FR-005) |
| `base_delay` | `Duration` | `1s` | Initial delay before the first retry when no Retry-After header is present (FR-003) |
| `max_delay` | `Duration` | `60s` | Maximum wait time between retries, also caps Retry-After header values (FR-004) |
| `multiplier` | `f64` | `2.0` | Exponential backoff multiplier (FR-003) |

### RetryOutcome (Struct — In-Memory)

Result of a successful request after zero or more retries.

| Field | Type | Description |
|-------|------|-------------|
| `response` | `reqwest::Response` | The successful HTTP response |
| `attempts` | `u32` | Total number of attempts (1 = no retries) |
| `total_wait` | `Duration` | Total time spent waiting between retries |

### RetryError (Enum — In-Memory)

Error from the retry layer.

| Variant | Fields | Description |
|---------|--------|-------------|
| `RateLimitExhausted` | `attempts: u32, total_wait: Duration, provider: String` | All retry attempts exhausted on repeated 429 responses (FR-006) |
| `Transport` | `message: String, retryable: bool` | Network/connection error during request send |

### TokenBucket (Struct — In-Memory)

Token bucket rate limiter tracking capacity for a single AI provider.

| Field | Type | Description |
|-------|------|-------------|
| `capacity` | `f64` | Maximum number of tokens (= max burst size) |
| `tokens` | `f64` | Current available tokens |
| `refill_rate` | `f64` | Tokens replenished per second |
| `last_refill` | `Instant` | Timestamp of last token refill calculation |

**Behavior**:
- `try_acquire()`: If `tokens >= 1.0`, decrement and return `Ok(())`. Otherwise return the `Duration` until a token is available.
- `refill()`: On each access, calculate elapsed time since `last_refill` and add `elapsed_secs * refill_rate` tokens (capped at `capacity`).

### RateLimiter (Struct — In-Memory, Shared)

Per-provider rate limit tracker. Wrapped in `Arc<tokio::sync::Mutex<...>>` for safe concurrent access.

| Field | Type | Description |
|-------|------|-------------|
| `buckets` | `HashMap<String, TokenBucket>` | Map of provider name → token bucket |
| `configs` | `HashMap<String, ProviderRateConfig>` | Map of provider name → configured rate limit |

### ProviderRateConfig (Struct — In-Memory)

Per-provider rate limit configuration, loaded from environment variables at startup.

| Field | Type | Description |
|-------|------|-------------|
| `requests_per_minute` | `f64` | Maximum sustained request rate for this provider (FR-009) |

**Environment Variable Format**: `AI_RATE_LIMIT_<PROVIDER>=<rpm>`

Examples:
- `AI_RATE_LIMIT_ANTHROPIC=60` → 60 requests/minute for Anthropic
- `AI_RATE_LIMIT_OPENAI=90` → 90 requests/minute for OpenAI

When no config is set for a provider, proactive pacing is disabled for that provider (only reactive retry applies).

## Relationships

```text
Node Agent Startup
  └── creates RateLimiter (shared, Arc<Mutex<...>>)
        └── holds HashMap<provider, TokenBucket>

execute_chat_task()
  ├── rate_limiter.acquire(provider)     ← proactive pacing (US2)
  └── send_with_retry(client, ...)       ← reactive retry (US1)
        ├── RetryPolicy (configuration)
        ├── parse_retry_after(headers)   ← Retry-After header parsing
        └── backoff_delay(attempt, policy) ← exponential backoff fallback
              └── RetryOutcome | RetryError
```

## State Transitions

### Token Bucket State

```text
             refill (elapsed * rate)
   [Available] ←──────────────────── [Depleted]
       │                                  ↑
       │ acquire (tokens -= 1)            │
       └──────────────────────────────────┘
                tokens < 1.0
```

- **Available**: `tokens >= 1.0`. Requests proceed immediately.
- **Depleted**: `tokens < 1.0`. Requests wait until `(1.0 - tokens) / refill_rate` seconds elapse.
- **Refill**: Tokens are added on every access: `tokens = min(capacity, tokens + elapsed * refill_rate)`.

### Retry State Machine

```text
   [Send Request]
       │
       ├── 2xx → [Success] → return RetryOutcome
       │
       ├── 429 + attempts < max → [Wait] → [Send Request]
       │         │
       │         ├── Has Retry-After → wait min(retry_after, max_delay)
       │         └── No Retry-After  → wait min(base * mult^attempt + jitter, max_delay)
       │
       ├── 429 + attempts >= max → [Exhausted] → return RetryError::RateLimitExhausted
       │
       ├── Other status → [Pass Through] → return Ok(response) for caller to handle
       │
       └── Network error → [Transport Error] → return RetryError::Transport
```

## Database Changes

None. This feature is entirely within the Rust node agent with no persistent storage. All rate limit state is ephemeral and resets on restart (per spec assumption).
