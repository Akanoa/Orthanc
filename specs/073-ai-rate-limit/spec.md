# Feature Specification: AI Provider Rate Limit Handling

**Feature Branch**: `073-ai-rate-limit`
**Created**: 2026-02-28
**Status**: Draft
**Input**: User description: "ai provider has rate limit included which leads to 429 errors, we need to slow down our requests"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Automatic Retry on Rate Limit (Priority: P1)

An AI agent is executing a multi-turn conversation with an AI provider (Anthropic, OpenAI, Gemini). The provider returns HTTP 429 because the request rate exceeds the account's limit. Instead of failing the task immediately, the system automatically waits and retries the request, allowing the conversation to continue without human intervention.

**Why this priority**: This is the core problem — 429 errors currently terminate the agent's work. Automatic retry with backoff is the minimum viable fix that unblocks all affected users.

**Independent Test**: Send requests to an AI provider endpoint that returns HTTP 429, verify the system waits and retries automatically, and eventually succeeds when the provider accepts the request again.

**Acceptance Scenarios**:

1. **Given** an AI provider returns HTTP 429, **When** the system receives this response, **Then** it waits before retrying the same request automatically without user intervention.
2. **Given** an AI provider returns HTTP 429 with a `Retry-After` header, **When** the system receives this response, **Then** it respects the `Retry-After` value as the minimum wait time before retrying.
3. **Given** an AI provider returns HTTP 429 without a `Retry-After` header, **When** the system receives this response, **Then** it applies exponential backoff starting from a reasonable base delay.
4. **Given** an AI provider returns HTTP 429 repeatedly, **When** the maximum retry count is exhausted, **Then** the system reports the rate limit error to the agent with a clear message.

---

### User Story 2 - Proactive Request Pacing (Priority: P2)

The system tracks its request rate to each AI provider and proactively spaces out requests to stay below known rate limits, reducing the likelihood of hitting 429 errors in the first place. Providers like Anthropic use a token bucket algorithm where capacity replenishes continuously rather than resetting at fixed intervals — the pacing model should match this behavior.

**Why this priority**: Reactive retry (US1) fixes the immediate failure, but proactive pacing prevents the problem from occurring. This improves throughput for multi-agent workloads that share a single API key.

**Independent Test**: Run multiple concurrent agent conversations against the same AI provider, verify the system spaces requests to avoid 429 responses.

**Acceptance Scenarios**:

1. **Given** multiple agents are using the same AI provider, **When** they send requests concurrently, **Then** the system paces requests to stay within the provider's rate limit.
2. **Given** the token bucket for a provider is depleted, **When** a new request is queued, **Then** the system delays it until enough capacity has replenished rather than sending it and receiving a 429.
3. **Given** a configurable rate limit is set for a provider, **When** agents send requests, **Then** the system enforces that limit regardless of the provider's actual threshold.

---

### User Story 3 - Rate Limit Visibility (Priority: P3)

Operators can see when rate limiting is occurring — both reactive retries and proactive pacing — through logs and metrics, enabling them to diagnose throughput bottlenecks and adjust their provider plans or configuration.

**Why this priority**: Observability is important but the system must work correctly first (US1, US2). Visibility helps operators tune configuration and justify plan upgrades.

**Independent Test**: Trigger rate limit conditions, verify that logs include retry attempts, wait durations, and provider identification.

**Acceptance Scenarios**:

1. **Given** a request is retried due to HTTP 429, **When** the retry occurs, **Then** the system logs the provider name, wait duration, retry attempt number, and whether a `Retry-After` header was present.
2. **Given** a request is proactively delayed, **When** the delay occurs, **Then** the system logs the provider name and the delay duration.
3. **Given** retries are exhausted and the request fails, **When** the error is reported, **Then** the log entry includes the total number of attempts and total wait time.

---

### Edge Cases

- What happens when the `Retry-After` header contains an unreasonably large value (e.g., 3600 seconds)? The system should cap the wait time at a configurable maximum (default: 60 seconds) and fail after that rather than blocking indefinitely.
- What happens when a 429 occurs mid-stream during an SSE response? The system should retry the entire request from the beginning since partial streaming responses cannot be resumed.
- What happens when multiple providers have different rate limits? Each provider's rate limit tracking and backoff should be independent.
- What happens when the system restarts? Rate limit state (request counts, backoff state) is ephemeral and resets on restart. This is acceptable since rate limit windows are short-lived.
- What happens when HTTP 429 is returned by a proxy or load balancer rather than the AI provider? The system should treat all 429 responses identically regardless of source.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST automatically retry requests that receive HTTP 429 responses from AI providers.
- **FR-002**: System MUST parse and respect the `Retry-After` response header (both delay-seconds and HTTP-date formats) when present in a 429 response. This is the primary signal — providers like Anthropic always include it.
- **FR-003**: System MUST apply exponential backoff when no `Retry-After` header is present, starting from a base delay of 1 second with a multiplier of 2 (1s, 2s, 4s, 8s...). This is a fallback for providers that do not include the header.
- **FR-004**: System MUST cap the maximum wait time between retries at a configurable limit (default: 60 seconds).
- **FR-005**: System MUST limit the number of retry attempts per request to a configurable maximum (default: 5 attempts).
- **FR-006**: System MUST report a clear error to the agent when all retry attempts are exhausted.
- **FR-007**: System MUST add jitter to backoff delays to prevent thundering herd when multiple agents retry simultaneously.
- **FR-008**: System MUST track request rates per AI provider to enable proactive pacing.
- **FR-009**: System MUST support configurable rate limits per provider (requests per minute).
- **FR-010**: System MUST proactively delay requests when the tracked rate approaches the configured limit.
- **FR-011**: System MUST log each retry attempt with provider name, attempt number, wait duration, and whether `Retry-After` was used.
- **FR-012**: System MUST maintain independent rate limit tracking per provider — a rate limit on one provider must not affect requests to other providers.

### Key Entities

- **Rate Limiter**: Tracks request capacity per AI provider using a token bucket model (matching provider behavior — e.g., Anthropic). Tokens replenish continuously at a configured rate. Controls when requests are allowed to proceed.
- **Retry Policy**: Defines the backoff strategy for a given provider — base delay, multiplier, max delay, max attempts, and jitter range.
- **Provider Rate Config**: Per-provider configuration specifying the maximum requests per time window. Can be set via environment variables or left to auto-detect from 429 responses.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 95% of AI provider 429 errors are resolved automatically through retry without requiring human intervention or task failure.
- **SC-002**: Agent tasks that encounter rate limits complete successfully (with delay) rather than failing, provided the rate limit is temporary.
- **SC-003**: The maximum additional latency introduced by rate limit handling does not exceed 5 minutes per request (across all retries).
- **SC-004**: Multi-agent workloads sharing a single provider API key experience fewer than 10% 429 errors compared to unthrottled baseline when proactive pacing is enabled.
- **SC-005**: Every retry attempt and proactive delay is logged with sufficient detail to diagnose throughput issues.

## Assumptions

- AI provider rate limits are temporary and requests will eventually succeed if retried after a sufficient delay.
- Providers use a token bucket algorithm where capacity replenishes continuously, not at fixed intervals. Short waits are usually sufficient.
- The `Retry-After` header is the primary retry signal. Anthropic always includes it on 429 responses. Other providers may or may not.
- Rate limit state does not need to persist across system restarts.
- Each node agent manages its own rate limiting independently (no cross-node coordination needed at this stage).

## Out of Scope

- Cross-node rate limit coordination (distributing a global rate limit budget across multiple node agents).
- Automatic provider failover (switching to a different AI provider when one is rate-limited).
- Cost-based throttling (limiting requests based on API cost rather than rate).
- Modifying the control plane's SSE streaming to support mid-stream retry negotiation.
