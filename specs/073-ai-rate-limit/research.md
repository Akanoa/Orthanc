# Research: AI Provider Rate Limit Handling

**Feature**: 073-ai-rate-limit
**Date**: 2026-02-28

## Overview

No NEEDS CLARIFICATION items existed in the technical context. This document captures the research findings that inform implementation decisions.

## R1: Retry-After Header Parsing

**Decision**: Parse both `delay-seconds` (integer) and `HTTP-date` (RFC 7231) formats.

**Rationale**: RFC 7231 §7.1.3 defines two valid formats for `Retry-After`:
- `Retry-After: 120` — delay in seconds (integer)
- `Retry-After: Fri, 28 Feb 2026 12:30:00 GMT` — absolute timestamp (HTTP-date)

Anthropic always sends `delay-seconds` format. Other providers may vary. Supporting both ensures maximum compatibility.

**Alternatives considered**:
- Parse only `delay-seconds`: Simpler, but would silently ignore valid HTTP-date values from some providers.
- Use a crate (`http-date`, `httpdate`): Would add a dependency. The HTTP-date format is `%a, %d %b %Y %H:%M:%S GMT` — parseable with `chrono` if available, or with a simple manual parser. Since `chrono` is not a current dependency, a minimal manual parser is preferred.

## R2: Existing Backoff Implementation

**Decision**: Implement a new configurable backoff function in `ai/retry.rs` rather than reusing `heartbeat::backoff_duration()`.

**Rationale**: The existing `backoff_duration()` in `heartbeat.rs` (line 94) has hardcoded parameters (base 1s, factor 2, cap 60s). The spec requires configurable parameters (FR-004 configurable max delay, FR-005 configurable max retries). Calling into `heartbeat` would create an inappropriate dependency between unrelated modules. The implementation follows the same proven formula.

**Alternatives considered**:
- Extract `backoff_duration()` to a shared utility module: Would require refactoring heartbeat.rs in a feature about rate limiting. Scope creep per Constitution §I.
- Make `backoff_duration()` configurable and move to a shared module: Good long-term but only two uses exist. Constitution §I prohibits premature abstraction (extract only when three or more concrete uses exist).
- Use the `backoff` crate: Adds a dependency for trivial logic. The function is ~15 lines.

## R3: Jitter Implementation

**Decision**: Use the same pseudo-random jitter approach as `heartbeat.rs` — `retry_count.wrapping_mul(7919) % range` with `Instant`-based entropy mixing.

**Rationale**: The `rand` crate is not a current dependency. True randomness is not required for jitter — the goal is to prevent exact synchronization of retries across agents. Since different agents are at different retry counts and experience different network latencies, pseudo-random jitter is sufficient. Adding `Instant::now()` as an additional entropy source improves decorrelation for agents at the same retry count.

**Alternatives considered**:
- Add `rand` crate: Full randomness but adds a dependency for one function. Not justified.
- No jitter: Violates FR-007 (thundering herd prevention).

## R4: Token Bucket vs Fixed Window

**Decision**: Token bucket algorithm for proactive pacing.

**Rationale**: Anthropic (primary provider) uses token bucket internally — capacity replenishes continuously, not at fixed intervals. Matching the provider's model allows more accurate pacing. Token bucket also has smoother throughput characteristics (no burst-at-window-boundary spikes).

**Alternatives considered**:
- Fixed window counter: Simpler but creates burst-at-reset spikes. Does not match Anthropic's actual behavior.
- Sliding window log: More accurate than fixed window but higher memory overhead (stores timestamps of all requests). Overkill for the expected request rates.
- Leaky bucket: Similar to token bucket but only allows fixed-rate output. Token bucket allows bursts up to bucket capacity, which matches real-world API usage patterns.

## R5: Rate Limiter Concurrency Model

**Decision**: `Arc<tokio::sync::Mutex<HashMap<String, TokenBucket>>>` shared across concurrent tasks.

**Rationale**: Multiple chat tasks may run concurrently on the same node, sharing a single API key for a provider. The rate limiter must be shared to accurately track the aggregate request rate. `tokio::sync::Mutex` is appropriate because the critical section is minimal (check/decrement a counter) and the lock is never held across `.await` points.

**Alternatives considered**:
- Per-task rate limiter: Would not prevent aggregate rate limit violations across concurrent tasks.
- `std::sync::Mutex`: Also viable since the critical section is non-async, but `tokio::sync::Mutex` is already in scope and avoids potential footguns with holding across await boundaries (even though we wouldn't).
- Actor-based (tokio channel): More complex than needed. A mutex on a HashMap is sufficient for the expected concurrency level (handful of concurrent tasks per node).

## R6: Cross-Provider Rate Limit Header Comparison

**Decision**: Use `Retry-After` as the universal retry signal. Provider-specific rate limit headers are informational only (logged but not used for pacing decisions in US1).

**Rationale**: Research across providers shows:

| Provider | Retry-After | Provider-Specific Headers |
|----------|-------------|--------------------------|
| Anthropic | Always on 429 | `anthropic-ratelimit-requests-limit`, `anthropic-ratelimit-requests-remaining`, `anthropic-ratelimit-requests-reset` |
| OpenAI | Not documented | `x-ratelimit-limit-requests`, `x-ratelimit-remaining-requests`, `x-ratelimit-reset-requests` (+ token equivalents) |
| Gemini | Limited docs | `x-ratelimit-remaining` (unconfirmed) |
| Mistral | Present (community) | Limited documentation |

`Retry-After` is the only header with cross-provider reliability. Using it as the primary signal with exponential backoff as fallback covers all providers without provider-specific code.

**Alternatives considered**:
- Parse provider-specific headers for proactive rate detection: Would require provider-aware logic in a module designed to be provider-agnostic. Better suited for a future feature if needed.
