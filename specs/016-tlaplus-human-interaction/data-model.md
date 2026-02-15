# Data Model: TLA+ Human Interaction Workflow and Escalation Chain

**Feature**: 016-tlaplus-human-interaction
**Date**: 2026-02-15

## Constants

| Name | Type | Description | Bounds |
|------|------|-------------|--------|
| REQUESTS | Set | Interaction request identifiers | {r1} (liveness), {r1, r2} (safety) |
| HUMANS | Set | Human actor identifiers | {h1, h2} |
| MAX_LEVEL | Nat | Maximum escalation level (0-indexed) | 3 (levels 0, 1, 2) |
| TASK_TOKEN | Nat | Initial fencing token for the owning task | 1 |

## Variables (8 total)

| Variable | Type | Description |
|----------|------|-------------|
| req_state | REQUESTS -> States | Current lifecycle state of each request |
| req_level | REQUESTS -> 0..MAX_LEVEL | Current escalation level |
| req_token | REQUESTS -> Nat | Fencing token (inherited from task, updated on redistribution) |
| req_response | REQUESTS -> {"NONE"} \cup HUMANS | Which human responded (or NONE) |
| task_token | Nat | Current valid fencing token for the owning task |
| next_token | Nat | Monotonic token counter |
| audit_count | REQUESTS -> Nat | Number of audit entries per request |
| transition_count | REQUESTS -> Nat | Number of transitions actually taken per request |

## States

```
PENDING -> ACKNOWLEDGED -> RESOLVED (terminal)
    |           |
    v           v
ESCALATED (transitional) -> PENDING (next level)
    |
    v (if at MAX_LEVEL)
EXPIRED (terminal)
```

| State | Terminal | Description |
|-------|----------|-------------|
| PENDING | No | Request created or re-entered after escalation, awaiting human action |
| ACKNOWLEDGED | No | Human has viewed the request |
| ESCALATED | Transitional | Timeout triggered; immediately transitions to PENDING (next level) or EXPIRED |
| RESOLVED | Yes | Human submitted a response |
| EXPIRED | Yes | All escalation levels exhausted |

## Transitions (7 total)

| # | Action | From | To | Guard | ADR Ref |
|---|--------|------|----|-------|---------|
| 1 | CreateRequest | (new) | PENDING | Request not yet created | ADR-0020 S1 |
| 2 | Acknowledge(r, h) | PENDING | ACKNOWLEDGED | Request exists, human available | ADR-0020 S1 |
| 3 | Respond(r, h) | ACKNOWLEDGED | RESOLVED | Human is acknowledger, token matches | ADR-0020 S1 |
| 4 | EscalatePending(r) | PENDING | PENDING (level+1) | req_level < MAX_LEVEL - 1, timeout fires | ADR-0020 S4 |
| 5 | EscalateAcknowledged(r) | ACKNOWLEDGED | PENDING (level+1) | req_level < MAX_LEVEL - 1, timeout fires | ADR-0020 S4 |
| 6 | ExpirePending(r) | PENDING | EXPIRED | req_level = MAX_LEVEL - 1, timeout fires | ADR-0020 S4 |
| 7 | ExpireAcknowledged(r) | ACKNOWLEDGED | EXPIRED | req_level = MAX_LEVEL - 1, timeout fires | ADR-0020 S4 |
| 8 | Redistribute | - | - | Updates task_token and all non-terminal req_token | ADR-0020 S5 |

Note: Transitions 4-5 atomically pass through ESCALATED state (transitional). The model may represent this as a direct level increment with an intermediate state marker for audit purposes.

## Invariants (5 total)

| # | Name | Property | Type |
|---|------|----------|------|
| 1 | TypeOK | All variables within declared types | Safety |
| 2 | ValidTransitions | req_state only takes values in States; transitions follow ADR-0020 | Safety |
| 3 | BoundedEscalation | req_level[r] < MAX_LEVEL for all requests | Safety |
| 4 | NoStaleResponse | Response accepted only when req_token matches task_token | Safety |
| 5 | AuditCompleteness | audit_count[r] = transition_count[r] for all requests | Safety |

## Temporal Properties (1 total)

| # | Name | Property | Type |
|---|------|----------|------|
| 1 | EventuallyTerminated | Every request eventually reaches RESOLVED or EXPIRED | Liveness |

## Fairness

- **WF**: CreateRequest, Acknowledge, Respond, EscalatePending, EscalateAcknowledged, ExpirePending, ExpireAcknowledged
- **No fairness**: Redistribute (external event, not guaranteed)
- **No fairness**: Timeout firing is modeled via non-deterministic escalation/expiry actions with WF
