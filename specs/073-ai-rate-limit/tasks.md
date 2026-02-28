# Tasks: AI Provider Rate Limit Handling

**Input**: Design documents from `/specs/073-ai-rate-limit/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Create the module structure and prepare the codebase for rate limit handling.

- [ ] T001 Add `pub mod retry;` and `pub mod rate_limit;` to `node-agent/src/ai/mod.rs`. Create empty `node-agent/src/ai/retry.rs` (with `//! AI provider HTTP 429 retry with exponential backoff.`) and `node-agent/src/ai/rate_limit.rs` (with `//! Proactive token bucket rate limiter for AI providers.`). Verify `cargo check` passes.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Define shared types that multiple user stories depend on.

**CRITICAL**: No user story work can begin until this phase is complete.

- [ ] T002 Define `RetryPolicy` struct in `node-agent/src/ai/retry.rs` with fields: `max_retries: u32`, `base_delay: Duration`, `max_delay: Duration`, `multiplier: f64`. Implement `Default` trait (5 retries, 1s base, 60s max, 2.0 multiplier). Implement `pub fn from_env() -> Self` that reads `AI_RETRY_MAX_ATTEMPTS` and `AI_RETRY_MAX_DELAY_SECS` env vars, falling back to defaults. Follow the contract in `specs/073-ai-rate-limit/contracts/retry-policy.md`
- [ ] T003 [P] Define `RetryOutcome` struct (`response: reqwest::Response`, `attempts: u32`, `total_wait: Duration`) and `RetryError` enum (`RateLimitExhausted { attempts: u32, total_wait: Duration, provider: String }`, `Transport { message: String, retryable: bool }`) in `node-agent/src/ai/retry.rs`. Derive `Debug` on both

**Checkpoint**: Foundation ready — retry types available for US1 implementation.

---

## Phase 3: User Story 1 — Automatic Retry on Rate Limit (Priority: P1) MVP

**Goal**: When an AI provider returns HTTP 429, the system automatically waits and retries the request without human intervention, using `Retry-After` header or exponential backoff.

**Independent Test**: Send requests to a mock endpoint returning 429, verify the system retries with increasing delays, and eventually succeeds or reports exhaustion after max retries.

### Implementation for User Story 1

- [ ] T004 [US1] Implement `parse_retry_after()` function in `node-agent/src/ai/retry.rs` — parse the `Retry-After` response header supporting two formats: (1) delay-seconds as integer (e.g., `"120"` → `Duration::from_secs(120)`), (2) HTTP-date per RFC 7231 (e.g., `"Fri, 28 Feb 2026 12:30:00 GMT"` → duration from now until that time). Return `Option<Duration>`. Return `None` for missing, empty, or unparseable values. Do NOT cap the value here — the caller caps at `max_delay`
- [ ] T005 [US1] Implement `backoff_delay()` function in `node-agent/src/ai/retry.rs` — compute `min(base_delay_ms * multiplier^attempt, max_delay_ms)` with ±20% pseudo-random jitter. Use the same jitter approach as `heartbeat.rs:100` (`retry_count.wrapping_mul(7919) % range`) but additionally mix in `Instant::now().elapsed()` or similar for better decorrelation across concurrent tasks. Return `Duration`
- [ ] T006 [US1] Implement `send_with_retry()` async function in `node-agent/src/ai/retry.rs` per the contract in `specs/073-ai-rate-limit/contracts/retry-policy.md`. Takes `client: &reqwest::Client`, `url: &str`, `headers: &[(String, String)]`, `body: &str`, `policy: &RetryPolicy`, `provider_name: &str`. Retry loop: (1) build POST request with Content-Type and auth headers, (2) send, (3) on network error return `RetryError::Transport`, (4) on 429 parse Retry-After or fall back to `backoff_delay()`, cap at `max_delay`, log with `tracing::warn!` (provider, attempt, max_attempts, wait_secs, retry_after_used), sleep via `tokio::time::sleep`, retry, (5) on max retries exhausted log with `tracing::error!` and return `RetryError::RateLimitExhausted`, (6) on any non-429 status return `Ok(RetryOutcome)` with the response for the caller to handle
- [ ] T007 [US1] Integrate `send_with_retry()` into `execute_chat_task()` in `node-agent/src/chat.rs`. Replace the direct `request.send().await` block (lines ~292-324) with: (1) create `RetryPolicy::from_env()` once before the multi-turn loop, (2) inside the loop, call `send_with_retry(&client, &url, &auth_headers, &body, &retry_policy, &assignment.provider_type)`, (3) handle `RetryError::RateLimitExhausted` by calling `send_error(&tx, &task_id, &format!("AI provider rate limit exceeded after {} attempts ({:.1}s total wait)", attempts, total_wait.as_secs_f64()), true)`, (4) handle `RetryError::Transport` by calling `send_error(&tx, &task_id, &message, retryable)`, (5) on `Ok(outcome)` proceed with `outcome.response` into the existing status check (401/403/etc.) and streaming logic
- [ ] T008 [P] [US1] Add unit tests for `parse_retry_after()` in `node-agent/src/ai/retry.rs` `#[cfg(test)] mod tests`: (1) `Retry-After: 30` → `Some(Duration::from_secs(30))`, (2) `Retry-After: 0` → `Some(Duration::ZERO)`, (3) valid HTTP-date in the future → `Some(positive duration)`, (4) HTTP-date in the past → `Some(Duration::ZERO)` or `None`, (5) no Retry-After header → `None`, (6) non-numeric non-date value → `None`
- [ ] T009 [P] [US1] Add unit tests for `backoff_delay()` in `node-agent/src/ai/retry.rs`: (1) attempt 0 with default policy → value within 800ms..1200ms (1000 ±20%), (2) attempt 1 → within 1600ms..2400ms, (3) attempt 4 → within 12800ms..19200ms, (4) attempt 10 with max_delay=60s → value ≤ 60s, (5) values for same attempt but different calls are not always identical (jitter produces variation)
- [ ] T010 [P] [US1] Add unit tests for `send_with_retry()` in `node-agent/src/ai/retry.rs` using `mockito` mock HTTP server: (1) server returns 200 → `Ok(RetryOutcome { attempts: 1, total_wait: 0 })`, (2) server returns 429 once then 200 → `Ok(RetryOutcome { attempts: 2 })`, (3) server returns 429 with `Retry-After: 1` then 200 → `Ok(RetryOutcome)` with total_wait ≈ 1s, (4) server always returns 429, max_retries=2 → `Err(RateLimitExhausted { attempts: 2 })`, (5) server returns 401 → `Ok(RetryOutcome { attempts: 1 })` with 401 response (pass-through), (6) server returns 429 with `Retry-After: 3600`, max_delay=2s → wait capped at 2s. Use short delays (base_delay=10ms) in tests to avoid slow test runs

**Checkpoint**: At this point, 429 errors from AI providers are automatically retried with exponential backoff. Agent tasks that hit rate limits recover instead of failing.

---

## Phase 4: User Story 2 — Proactive Request Pacing (Priority: P2)

**Goal**: The system tracks request rates per AI provider and proactively delays requests to stay within configured rate limits, reducing 429 errors before they occur.

**Independent Test**: Set a low rate limit (e.g., 10 RPM), run multiple concurrent requests, verify they are spaced to avoid exceeding the limit.

### Implementation for User Story 2

- [ ] T011 [P] [US2] Implement `TokenBucket` struct in `node-agent/src/ai/rate_limit.rs` per the contract in `specs/073-ai-rate-limit/contracts/rate-limiter.md`: fields `capacity: f64`, `tokens: f64`, `refill_rate: f64`, `last_refill: Instant`. Constructor `new(requests_per_minute: f64)` sets capacity=rpm, tokens=rpm, refill_rate=rpm/60.0. Method `refill()` adds `elapsed_secs * refill_rate` tokens capped at capacity. Method `try_acquire() -> Result<(), Duration>` calls refill, then if tokens >= 1.0 decrement and return Ok, else return Err with duration until next token
- [ ] T012 [US2] Implement `ProviderRateConfig` struct and `RateLimiter` struct in `node-agent/src/ai/rate_limit.rs`: `RateLimiter` holds `HashMap<String, TokenBucket>`. Constructor `from_env() -> Option<Self>` reads all env vars matching `AI_RATE_LIMIT_*` pattern (e.g., `AI_RATE_LIMIT_ANTHROPIC=60`), creates a TokenBucket per provider. Method `pub async fn acquire(&self, provider_name: &str)` wrapped in `Arc<tokio::sync::Mutex<Self>>` — locks mutex, calls try_acquire on the provider's bucket, drops lock, if Err(wait) then log proactive delay with `tracing::info!` (provider, delay_secs) and `tokio::time::sleep(wait)`, re-lock and retry. If provider has no bucket, return immediately
- [ ] T013 [US2] Integrate `RateLimiter` into the chat channel in `node-agent/src/chat.rs`: (1) in `chat_channel_loop()` create `let rate_limiter = ai::rate_limit::RateLimiter::from_env().map(|rl| Arc::new(tokio::sync::Mutex::new(rl)));`, (2) pass `rate_limiter.clone()` to each spawned `execute_chat_task()` call, (3) update `execute_chat_task()` signature to accept `rate_limiter: Option<Arc<tokio::sync::Mutex<ai::rate_limit::RateLimiter>>>`, (4) before `send_with_retry()` in the multi-turn loop, call `if let Some(rl) = &rate_limiter { rl.lock().await.acquire(&assignment.provider_type).await; }` — NOTE: the acquire method needs to work with the mutex properly (lock, try_acquire, unlock, sleep, retry pattern from contract)
- [ ] T014 [P] [US2] Add unit tests for `TokenBucket` in `node-agent/src/ai/rate_limit.rs`: (1) new bucket(60.0) has 60 tokens, capacity 60, refill_rate 1.0, (2) try_acquire on full bucket → Ok and tokens decremented, (3) exhaust all tokens then try_acquire → Err(Duration > 0), (4) after sleeping the returned duration, try_acquire succeeds, (5) refill does not exceed capacity, (6) bucket with 1 RPM: try_acquire, then immediate try_acquire → Err with ~60s wait
- [ ] T015 [P] [US2] Add unit tests for `RateLimiter` in `node-agent/src/ai/rate_limit.rs`: (1) `from_env()` with `AI_RATE_LIMIT_ANTHROPIC=60` set → Some(RateLimiter) with anthropic bucket, (2) `from_env()` with no env vars → None, (3) acquire for provider without configured bucket → returns immediately (no delay), (4) acquire for "anthropic" depletes anthropic bucket but "openai" bucket remains full (independence per FR-012). Use `std::sync::Mutex` or serial test attribute for env var tests

**Checkpoint**: Requests to AI providers are proactively paced to stay within configured rate limits. Combined with US1, the system both prevents and recovers from 429 errors.

---

## Phase 5: User Story 3 — Rate Limit Visibility (Priority: P3)

**Goal**: Operators can see rate limiting activity (retries, proactive delays, exhaustion) through structured logs to diagnose throughput bottlenecks.

**Independent Test**: Trigger rate limit conditions and verify log output includes provider name, wait durations, retry counts, and Retry-After header presence.

### Implementation for User Story 3

- [ ] T016 [US3] Review and harden structured logging in `node-agent/src/ai/retry.rs`: verify every `tracing::warn!` for retry attempts includes fields: `provider`, `attempt`, `max_attempts`, `wait_secs`, `retry_after_used`. Verify `tracing::error!` for exhaustion includes: `provider`, `total_attempts`, `total_wait_secs`. Add any missing fields. Ensure `provider_name` is never logged alongside API keys (security check per Constitution §III)
- [ ] T017 [P] [US3] Review and harden structured logging in `node-agent/src/ai/rate_limit.rs`: verify `tracing::info!` for proactive delay includes fields: `provider`, `delay_secs`. Add any missing fields

**Checkpoint**: All retry and pacing activity is visible in logs with structured fields for filtering and alerting.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Code quality, backward compatibility, formatting.

- [ ] T018 Run `cargo fmt` on all modified and new files in `node-agent/`
- [ ] T019 Run `cargo clippy` on `node-agent/` and fix any warnings
- [ ] T020 Verify all existing tests in `node-agent/` pass without modification (backward compatibility — the changes to `chat.rs` must not break existing behavior for non-429 responses)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup completion — BLOCKS all user stories
- **User Story 1 (Phase 3)**: Depends on Foundational phase (T002, T003)
- **User Story 2 (Phase 4)**: Depends on US1 T007 (chat.rs integration must exist before rate limiter is wired in)
- **User Story 3 (Phase 5)**: Depends on US1 (T006) and US2 (T012) — reviews logging in both modules
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Can start after Foundational (Phase 2) — No dependencies on other stories
- **User Story 2 (P2)**: T011 (TokenBucket) can start in parallel with US1 (different file). T013 (chat.rs integration) depends on US1 T007 being complete
- **User Story 3 (P3)**: Depends on US1 T006 and US2 T012 being complete (reviews their logging)

### Within Each User Story

- Types/structs before functions that use them (T002/T003 before T004/T005)
- Helper functions before main function (T004/T005 before T006)
- Implementation before integration (T006 before T007)
- Implementation before tests (T006 before T008/T009/T010)

### Parallel Opportunities

- T002 and T003 can run in parallel (different structs in same file, but can be done as one task)
- T011 (TokenBucket in rate_limit.rs) can run in parallel with any US1 task (different file)
- T008, T009, T010 can all run in parallel (independent test functions in same test module)
- T014, T015 can run in parallel (independent test functions)
- T016, T017 can run in parallel (different files)

---

## Parallel Example: User Story 1

```bash
# After Phase 2 is complete, launch implementation:
# T004 → T005 → T006 (sequential — same file, each builds on previous)
# T007 (sequential after T006 — integrates into chat.rs)

# After T006 and T007 complete, launch tests in parallel:
Task: "Unit tests for parse_retry_after()"       # T008
Task: "Unit tests for backoff_delay()"            # T009
Task: "Unit tests for send_with_retry()"          # T010

# Meanwhile, T011 (TokenBucket) can run alongside US1 (different file)
Task: "Implement TokenBucket in rate_limit.rs"    # T011
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001)
2. Complete Phase 2: Foundational (T002, T003)
3. Complete Phase 3: User Story 1 (T004–T010)
4. **STOP and VALIDATE**: Test with a real AI provider — trigger 429 and verify automatic retry with backoff
5. Deploy/demo if ready

### Incremental Delivery

1. Complete Setup + Foundational → Foundation ready
2. Add User Story 1 → Test independently → Deploy/Demo (MVP!)
3. Add User Story 2 → Verify proactive pacing → Deploy/Demo
4. Add User Story 3 → Verify logging completeness → Deploy/Demo
5. Polish → Final quality pass

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- Tests use short delays (e.g., base_delay=10ms) to avoid slow test execution
- The `mockito` crate is already used in the project for HTTP mocking
- `RetryPolicy::from_env()` is created once per task in chat.rs (not shared state)
- `RateLimiter` is shared via `Arc<Mutex<...>>` across all concurrent chat tasks
- Existing `backoff_duration()` in heartbeat.rs is NOT reused (per research.md R2 — avoids coupling)
- All logging uses `tracing` with structured fields (existing dependency)
