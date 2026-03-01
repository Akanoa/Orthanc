# Implementation Plan: AI Provider Rate Limit Handling

**Branch**: `073-ai-rate-limit` | **Date**: 2026-02-28 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/073-ai-rate-limit/spec.md`

## Summary

AI provider HTTP 429 errors currently terminate agent tasks immediately. This feature adds a retry layer with exponential backoff (respecting `Retry-After` headers) and an optional proactive token bucket rate limiter to prevent 429s before they occur. All retry/pacing activity is logged for operator visibility. Changes are confined to the Rust node agent — no control plane modifications needed.

## Technical Context

**Language/Version**: Rust stable (node-agent only — no control plane changes)
**Primary Dependencies**: reqwest 0.12 (existing), tokio 1 (existing, full features), tracing (existing), async-trait (existing)
**Storage**: N/A — all state is ephemeral in-memory, resets on restart
**Testing**: cargo test (unit tests with mock HTTP server via `mockito`)
**Target Platform**: Linux server (node agent)
**Project Type**: Single (existing `node-agent` crate)
**Performance Goals**: <5 min max latency per request across all retries (SC-003); 95% of 429 errors auto-resolved (SC-001)
**Constraints**: No new crate dependencies required. Existing `backoff_duration` pattern in `heartbeat.rs` provides a proven formula to adapt. `rand` crate not available — jitter uses lightweight pseudo-random approach or `Instant`-based entropy.
**Scale/Scope**: Per-node agent, multiple concurrent conversations sharing a single provider API key

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | US1 (retry) is a self-contained MVP delivering immediate user value. US2 (pacing) and US3 (visibility) are additive. No premature abstraction — retry module serves a concrete, immediate need. |
| II. Contract-First Design | PASS | Internal module within node-agent. Constitution states: "Internal module boundaries within a single service do not require formal contracts, but public APIs MUST be documented." Public API contracts documented in `contracts/`. No cross-boundary changes — `AiAdapter` trait unchanged. |
| III. Security by Default | PASS | No new attack surface. API keys are never logged. `Retry-After` values are validated and capped at `max_delay` to prevent denial-of-service via malicious headers. |
| IV. Technology Agnosticism | PASS | Rate limiting is provider-agnostic. Same retry mechanism applies to Anthropic, OpenAI, Gemini, and all other providers. Provider-specific behavior (Retry-After header presence) is handled transparently. |
| V. Distributed Resilience | PASS | This feature directly improves resilience — gracefully handling transient failures (429s) instead of failing immediately. Ephemeral state is acceptable per spec (rate limit windows are short-lived). |
| VI. Formal Verification | PASS (de minimis) | No distributed protocol state transitions affected. Token bucket and exponential backoff are well-known algorithms with straightforward correctness properties. No fencing tokens, checkpoint recovery, or cross-node coordination involved. |

All gates pass. No violations to justify.

## Project Structure

### Documentation (this feature)

```text
specs/073-ai-rate-limit/
├── spec.md              # Feature specification
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── contracts/
│   ├── retry-policy.md  # Retry layer contract
│   └── rate-limiter.md  # Token bucket rate limiter contract
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/src/
├── ai/
│   ├── mod.rs              # MODIFY: add `pub mod retry;` and `pub mod rate_limit;`
│   ├── retry.rs            # NEW: RetryPolicy, parse_retry_after(), send_with_retry()
│   ├── rate_limit.rs       # NEW: TokenBucket, RateLimiter, ProviderRateConfig
│   ├── anthropic.rs        # UNCHANGED
│   ├── openai.rs           # UNCHANGED
│   ├── gemini.rs           # UNCHANGED
│   ├── azure.rs            # UNCHANGED
│   ├── ollama.rs           # UNCHANGED
│   └── openai_compat.rs    # UNCHANGED
├── chat.rs                 # MODIFY: wrap HTTP send with retry layer + rate limiter
└── main.rs                 # MODIFY: create RateLimiter at startup, pass to chat tasks

node-agent/tests/
└── retry_test.rs           # NEW: integration tests for retry + rate limiting
```

**Structure Decision**: All new code lives in the existing `ai/` module since rate limiting is specific to AI provider HTTP calls. No new top-level modules. The retry layer (`retry.rs`) handles reactive 429 retry; the rate limiter (`rate_limit.rs`) handles proactive pacing. Both are used by `chat.rs`.

## Key Architecture Decisions

### 1. Retry Layer Placement

The retry loop wraps the HTTP request **within** each multi-turn loop iteration in `chat.rs` (line 301). On 429, the same request body is retried. The iteration counter does not advance until a non-429 response is received.

```text
Multi-turn loop (iteration 0..MAX)
  → Build request body
  → rate_limiter.acquire(provider)        ← NEW (US2)
  → send_with_retry(client, url, ...)     ← NEW (US1)
      → Send request
      → 429? Parse Retry-After, sleep, retry (up to max_retries)
      → Success? Return response
      → Exhausted? Return error
  → Check status (401, 403, etc.)
  → Stream response
  → Process tool calls
```

### 2. Retry-After as Primary Signal

`Retry-After` header is parsed first (both `delay-seconds` and `HTTP-date` formats per RFC 7231). Exponential backoff is only used as a fallback when the header is absent. The parsed delay is capped at `max_delay` (default 60s) per FR-004.

### 3. Shared Rate Limiter

The `RateLimiter` is `Arc<Mutex<HashMap<String, TokenBucket>>>` — created once at node agent startup, shared across all concurrent chat tasks. Each provider gets an independent token bucket. The rate limiter is optional — when no per-provider rate config is set, proactive pacing is disabled (only reactive retry applies).

### 4. Reuse of Existing Backoff Pattern

The `backoff_duration()` function in `heartbeat.rs` (line 94) already implements the exact formula specified in FR-003 (base 1s, 2x multiplier, cap 60s, ±20% jitter). The retry module will implement a similar function with configurable parameters rather than calling the heartbeat function directly, to avoid coupling between unrelated modules.

### 5. No New Dependencies

All required functionality is achievable with existing dependencies:
- `tokio::time::sleep` for delays
- `reqwest` response headers for `Retry-After` parsing
- `tracing` for structured logging
- `std::collections::HashMap` + `tokio::sync::Mutex` for per-provider state
- `std::time::Instant` for token bucket timing

## Post-Design Constitution Re-Check

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Two new files (`retry.rs`, `rate_limit.rs`), minimal changes to `chat.rs` and `main.rs`. No premature abstraction — each module serves a single concrete purpose. |
| II. Contract-First Design | PASS | Public APIs documented in `contracts/retry-policy.md` and `contracts/rate-limiter.md`. Internal module — no cross-boundary changes. `AiAdapter` trait unchanged. |
| III. Security by Default | PASS | `Retry-After` values capped at `max_delay` to prevent DoS via header manipulation. API keys never exposed in retry logs. No new endpoints or surfaces. |
| IV. Technology Agnosticism | PASS | `send_with_retry()` accepts generic HTTP parameters — no provider-specific logic. `RateLimiter` keys by provider name string, not provider-specific types. |
| V. Distributed Resilience | PASS | Per-node ephemeral state is appropriate — rate limit windows are seconds/minutes, and nodes operate independently. No cross-node coordination needed. |
| VI. Formal Verification | PASS (de minimis) | Token bucket is a well-known single-node data structure. Retry logic is a simple state machine (send → check → wait → retry). Neither alters distributed protocol invariants. |

All gates pass post-design. No new violations introduced.
