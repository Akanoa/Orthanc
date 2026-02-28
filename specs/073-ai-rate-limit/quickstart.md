# Quickstart: AI Provider Rate Limit Handling

**Feature**: 073-ai-rate-limit
**Date**: 2026-02-28

## What This Feature Does

When an AI provider (Anthropic, OpenAI, Gemini, etc.) returns HTTP 429 "Too Many Requests", the node agent automatically waits and retries instead of failing the conversation. Optionally, the agent can proactively pace requests to avoid hitting rate limits in the first place.

## Quick Setup

### US1: Automatic Retry (Zero Configuration)

Works out of the box with default settings:
- Up to 5 retry attempts per request
- Respects `Retry-After` header from the provider
- Exponential backoff (1s, 2s, 4s, 8s, 16s) when no header is present
- Maximum 60-second wait between retries

No environment variables needed.

### US2: Proactive Pacing (Optional)

Set per-provider rate limits via environment variables:

```bash
# Limit Anthropic to 60 requests/minute
export AI_RATE_LIMIT_ANTHROPIC=60

# Limit OpenAI to 90 requests/minute
export AI_RATE_LIMIT_OPENAI=90
```

When set, the agent proactively delays requests to stay within the configured rate.

### Tuning Retry Behavior (Optional)

```bash
# Max retry attempts (default: 5)
export AI_RETRY_MAX_ATTEMPTS=3

# Max wait between retries in seconds (default: 60)
export AI_RETRY_MAX_DELAY_SECS=30
```

## Verification Scenarios

### Scenario 1: Verify Retry on 429

1. Configure an AI provider with a very low rate limit (or use a mock endpoint)
2. Start a multi-turn agent conversation
3. Trigger a 429 by sending rapid requests
4. **Expected**: Log shows retry attempts with wait durations; conversation continues after rate limit clears

```text
WARN provider="anthropic" attempt=1 max_attempts=5 wait_secs=1.2 retry_after_used=true "AI provider rate limited (HTTP 429), retrying"
WARN provider="anthropic" attempt=2 max_attempts=5 wait_secs=2.0 retry_after_used=false "AI provider rate limited (HTTP 429), retrying"
```

### Scenario 2: Verify Retry Exhaustion

1. Configure `AI_RETRY_MAX_ATTEMPTS=2`
2. Send requests to an endpoint that always returns 429
3. **Expected**: After 2 retries, the error is reported to the agent:

```text
ERROR provider="anthropic" total_attempts=2 total_wait_secs=3.2 "AI provider rate limit retries exhausted"
```

### Scenario 3: Verify Proactive Pacing

1. Set `AI_RATE_LIMIT_ANTHROPIC=10` (10 req/min)
2. Run multiple concurrent agent conversations using Anthropic
3. **Expected**: Requests are spaced ~6 seconds apart; no 429 errors observed

```text
INFO provider="anthropic" delay_secs=5.8 "Proactively delaying request to stay within rate limit"
```

### Scenario 4: Verify Retry-After Header Respected

1. Configure a mock endpoint that returns 429 with `Retry-After: 3`
2. Send a request
3. **Expected**: The agent waits exactly ~3 seconds (not the exponential backoff default of 1s) before retrying

### Scenario 5: Verify Multi-Provider Independence

1. Set `AI_RATE_LIMIT_ANTHROPIC=10` (low) and no limit for OpenAI
2. Run conversations on both providers
3. **Expected**: Anthropic requests are paced; OpenAI requests proceed without delay

## Unit Test Scenarios

### Retry Module (`ai/retry.rs`)

| Test | Input | Expected |
|------|-------|----------|
| `test_parse_retry_after_seconds` | Header: `Retry-After: 30` | `Some(Duration::from_secs(30))` |
| `test_parse_retry_after_http_date` | Header: `Retry-After: Fri, 28 Feb 2026 12:30:00 GMT` | `Some(duration_until_that_time)` |
| `test_parse_retry_after_missing` | No Retry-After header | `None` |
| `test_parse_retry_after_invalid` | Header: `Retry-After: abc` | `None` |
| `test_backoff_delay_sequence` | Attempts 0..4 with default policy | ~1s, ~2s, ~4s, ~8s, ~16s (±20% jitter) |
| `test_backoff_delay_capped` | Attempt 10, max_delay=60s | `<= 60s` |
| `test_send_with_retry_success_first_try` | Mock 200 response | `RetryOutcome { attempts: 1, total_wait: 0 }` |
| `test_send_with_retry_429_then_success` | Mock 429, then 200 | `RetryOutcome { attempts: 2, total_wait: ~1s }` |
| `test_send_with_retry_429_with_retry_after` | Mock 429 + `Retry-After: 2`, then 200 | `RetryOutcome { attempts: 2, total_wait: ~2s }` |
| `test_send_with_retry_exhausted` | Mock 429 always, max_retries=2 | `Err(RateLimitExhausted { attempts: 2 })` |
| `test_send_with_retry_non_429_error` | Mock 401 response | `Ok(RetryOutcome)` with 401 response (caller handles) |
| `test_send_with_retry_network_error` | Connection refused | `Err(Transport { retryable: true })` |
| `test_retry_after_capped_at_max_delay` | `Retry-After: 3600`, max_delay=60s | Wait capped at 60s |

### Rate Limiter Module (`ai/rate_limit.rs`)

| Test | Input | Expected |
|------|-------|----------|
| `test_token_bucket_immediate_acquire` | New bucket (60 RPM), acquire 1 | `Ok(())` |
| `test_token_bucket_depleted` | Exhaust all tokens, acquire 1 | `Err(Duration)` > 0 |
| `test_token_bucket_refill` | Exhaust tokens, wait, acquire | `Ok(())` after sufficient wait |
| `test_rate_limiter_from_env` | Set `AI_RATE_LIMIT_ANTHROPIC=60` | Limiter with Anthropic bucket |
| `test_rate_limiter_no_env` | No env vars | `None` |
| `test_rate_limiter_unconfigured_provider` | Acquire for provider without config | Returns immediately |
| `test_rate_limiter_independent_providers` | Exhaust Anthropic, acquire OpenAI | OpenAI succeeds independently |
