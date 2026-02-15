# Feature Specification: TLA+ Human Interaction Workflow and Escalation Chain Verification

**Feature Branch**: `016-tlaplus-human-interaction`
**Created**: 2026-02-15
**Status**: Clarified
**Input**: User description: "Let's pursue with the remaining state machines to verify"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Verify Interaction Request Lifecycle (Priority: P1)

A contributor modifying the human interaction workflow (ADR-0020) needs confidence that the 5-state lifecycle (PENDING, ACKNOWLEDGED, ESCALATED, RESOLVED, EXPIRED) has only valid transitions and that every request eventually reaches a terminal state (RESOLVED or EXPIRED). The TLA+ specification models the full interaction lifecycle: request creation, human acknowledgment, response submission, timeout-driven escalation, and expiry. The TLC model checker exhaustively verifies that no invalid state transition occurs and that no request remains permanently stuck.

**Why this priority**: This is the core safety property of the human interaction workflow. Without it, agent tasks could block indefinitely waiting for human input that never resolves.

**Independent Test**: Run `java -cp tla2tools.jar tlc2.TLC -deadlock -config HumanInteraction.cfg HumanInteraction` -- TLC reports zero violations for all safety invariants and the EventuallyTerminated liveness property.

**Acceptance Scenarios**:

1. **Given** a request in PENDING state, **When** a human views it, **Then** the request transitions to ACKNOWLEDGED (and no other state).
2. **Given** a request in ACKNOWLEDGED state, **When** the human submits a response, **Then** the request transitions to RESOLVED (terminal).
3. **Given** a request in PENDING or ACKNOWLEDGED state, **When** the escalation timeout fires and no more escalation levels exist, **Then** the request transitions to EXPIRED (terminal).
4. **Given** a request in any terminal state (RESOLVED or EXPIRED), **When** any action is attempted, **Then** the state does not change (terminal states are absorbing).

---

### User Story 2 - Verify Escalation Chain Bounded Progress (Priority: P1)

A contributor needs assurance that the escalation chain mechanism guarantees bounded progress: when a request times out at one escalation level, it advances to the next level (ESCALATED -> PENDING at new level), and when all levels are exhausted, it expires. The specification models an N-level escalation chain with configurable timeouts and verifies that no infinite escalation loop is possible and that every request reaches a terminal state within a bounded number of escalation steps.

**Why this priority**: Escalation drives the liveness of the entire interaction workflow. Without bounded escalation, requests can loop indefinitely through escalation levels. Co-priority P1 with the lifecycle.

**Independent Test**: TLC reports zero violations for the BoundedEscalation invariant (escalation level never exceeds chain length) and the EventuallyTerminated liveness property.

**Acceptance Scenarios**:

1. **Given** a request at escalation level K with K < MAX_LEVEL, **When** the timeout fires, **Then** the escalation level advances to K+1 and the request re-enters PENDING.
2. **Given** a request at escalation level MAX_LEVEL, **When** the timeout fires, **Then** the request transitions to EXPIRED (no further escalation).
3. **Given** any number of escalation cycles, **When** the system runs under fairness, **Then** every request eventually reaches RESOLVED or EXPIRED.

---

### User Story 3 - Verify Fencing Token Rebinding on Redistribution (Priority: P2)

A contributor needs verification that when a task is redistributed (agent crash), all pending interaction requests for that task are correctly rebound to the new fencing token. This prevents stale responses from a previous agent execution from being accepted. The specification models concurrent task redistribution and interaction resolution, verifying that no response is accepted with an outdated fencing token.

**Why this priority**: Fencing token rebinding prevents corrupted task state from stale human decisions. Less frequent than normal escalation flow but critical for correctness during failures.

**Independent Test**: TLC reports zero violations for the NoStaleResponse invariant across all interleavings of redistribution and response submission.

**Acceptance Scenarios**:

1. **Given** a pending interaction request with fencing token T1, **When** the task is redistributed with new token T2, **Then** the request's fencing token is updated to T2.
2. **Given** a human submits a response referencing old fencing token T1, **When** the request now has token T2, **Then** the response is rejected (token mismatch).
3. **Given** a task is redistributed while a request is in ACKNOWLEDGED state, **When** the human submits a valid response with the new token, **Then** the response is accepted and the request transitions to RESOLVED.

---

### User Story 4 - Verify Audit Trail Completeness (Priority: P2)

A contributor needs assurance that every state transition in the interaction lifecycle produces an audit entry. The specification models an append-only audit log and verifies that no transition occurs without a corresponding audit record.

**Why this priority**: ADR-0020 SC-003 mandates 100% audit coverage. This is a safety property that ensures accountability.

**Independent Test**: TLC reports zero violations for the AuditCompleteness invariant (audit log length equals transition count).

**Acceptance Scenarios**:

1. **Given** any state transition occurs, **When** the audit log is checked, **Then** the log contains an entry for that transition with the correct source state, target state, and timestamp.
2. **Given** a request that reaches RESOLVED after 3 escalations, **When** the audit log is inspected, **Then** it contains exactly the number of entries matching the number of transitions taken.

---

### User Story 5 - Mutation Test for Interaction Bugs (Priority: P3)

A contributor needs a buggy variant that demonstrates TLC's ability to detect an interaction protocol violation. The buggy variant removes the escalation level bound check, allowing infinite escalation loops. This serves as a regression gate.

**Why this priority**: Validates that verification properties are strong enough to catch real bugs.

**Independent Test**: Run TLC on the buggy variant -- it must exit with non-zero code and produce a counterexample.

**Acceptance Scenarios**:

1. **Given** a buggy spec that allows escalation beyond MAX_LEVEL, **When** TLC runs, **Then** it reports a BoundedEscalation invariant violation with a counterexample showing escalation past the chain boundary.

---

### Edge Cases

- What happens when a request is created with an empty escalation chain (no levels)? It should timeout directly to EXPIRED without any escalation.
- What happens when a human acknowledges a request and then the escalation timeout fires? If acknowledge_resets_timer is modeled, the timer restarts; otherwise, escalation proceeds.
- What happens when task redistribution occurs while a request is in ESCALATED (transitional) state? The fencing token is rebound and the request continues to the next PENDING level with the new token.
- What happens when multiple interaction requests exist for the same task? Each request has its own independent lifecycle and escalation state.
- What happens when a request reaches RESOLVED at the same instant the timeout fires? The RESOLVED transition takes priority (terminal state is absorbing).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The specification MUST model the 5-state interaction request lifecycle: PENDING, ACKNOWLEDGED, ESCALATED, RESOLVED, EXPIRED, with only the transitions defined in ADR-0020.
- **FR-002**: The specification MUST model an N-level escalation chain where each level has a timeout. When the timeout fires at level K < N, the request escalates to level K+1. When K = N, the request expires.
- **FR-003**: The specification MUST verify a ValidTransitions invariant: only transitions allowed by the ADR-0020 state machine can occur.
- **FR-004**: The specification MUST verify a BoundedEscalation invariant: the escalation level of any request never exceeds the length of its escalation chain.
- **FR-005**: The specification MUST verify an EventuallyTerminated liveness property: every request eventually reaches RESOLVED or EXPIRED under fairness.
- **FR-006**: The specification MUST model fencing token rebinding: when a task is redistributed, all pending interaction requests for that task receive the new fencing token.
- **FR-007**: The specification MUST verify a NoStaleResponse invariant: no response is accepted with a fencing token that does not match the request's current token.
- **FR-008**: The specification MUST model an append-only audit log that records every state transition, and verify an AuditCompleteness invariant: the number of audit entries equals the total number of transitions taken across all requests.
- **FR-009**: The specification MUST include a buggy variant with an intentional defect (escalation beyond MAX_LEVEL allowed) and verify that TLC detects the BoundedEscalation violation.
- **FR-010**: The specification MUST be runnable as a single command with exit code 0 for the correct variant and non-zero for the buggy variant.
- **FR-011**: Every transition action in the specification MUST include a traceability comment referencing the corresponding ADR-0020 protocol step.
- **FR-012**: The specification MUST integrate into the existing CI pipeline (`.gitlab-ci.yml`) as additional parallel TLC jobs.

### Key Entities

- **InteractionRequest**: A request for human input (authorization, clarification, or review). Has a state (5-state lifecycle), escalation level, fencing token, and response slot.
- **EscalationChain**: An ordered list of escalation levels with timeout thresholds. Bounds the maximum number of escalation steps.
- **Fencing Token**: A monotonically increasing integer inherited from the owning task. Rebound on task redistribution. Guards response acceptance.
- **Audit Log**: An append-only sequence of transition records. Each entry captures the request ID, source state, target state, and action type.
- **Human**: An external actor who can acknowledge requests (PENDING -> ACKNOWLEDGED) and submit responses (ACKNOWLEDGED -> RESOLVED).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: TLC reports zero violations for all safety invariants (ValidTransitions, BoundedEscalation, NoStaleResponse, AuditCompleteness) across the full state space at verification bounds.
- **SC-002**: TLC reports zero violations for the EventuallyTerminated liveness property under fairness.
- **SC-003**: The buggy variant produces a counterexample trace showing escalation beyond the chain boundary (TLC exit code non-zero).
- **SC-004**: The correct specification is runnable via a single command (`java -cp tla2tools.jar tlc2.TLC -deadlock -config HumanInteraction.cfg HumanInteraction`) that exits with code 0.
- **SC-005**: CI pipeline jobs for HumanInteraction pass in the GitLab pipeline alongside existing TaskLifecycle and CheckpointRecovery jobs.

## Assumptions

- The task lifecycle and checkpoint recovery state machines are already verified in `TaskLifecycle.tla` and `CheckpointRecovery.tla` (features 014 and 015). This specification focuses on the human interaction workflow that operates alongside those state machines.
- TLC is available via `docs/verification/tlaplus/tla2tools.jar` and the CI pipeline (`.gitlab-ci.yml`) already exists with TLA+ verification jobs.
- Bounded model checking is acceptable. Primary bounds: 1 interaction request, MAX_LEVEL = 3 (levels 0-2), 1-2 humans, 1 task with fencing token. A safety-only config with 2 requests or MAX_LEVEL = 4 may be added if the state space is tractable.
- The escalation chain is modeled as a bounded constant (MAX_LEVEL) rather than a dynamic data structure. All levels have the same abstract timeout (non-deterministic firing) rather than modeling real-time durations.
- The three interaction types (AUTHORIZATION, CLARIFICATION, REVIEW) share the same state machine. The specification does not distinguish between them.
- The acknowledge_resets_timer behavior is modeled as a non-deterministic choice: timeout can fire from either PENDING or ACKNOWLEDGED state.
- Task redistribution is modeled as an external action that updates fencing tokens. The full task lifecycle is out of scope (already verified separately).
- Working memory entries for human decisions are out of scope -- only the interaction lifecycle and escalation chain are modeled.
- The specification is a single combined module (`HumanInteraction.tla`) covering both the interaction lifecycle and the escalation chain. The escalation chain is a mechanism that drives transitions within the interaction lifecycle, not an independent state machine.

## Clarifications

### Session 2026-02-15

- Q: Should the interaction lifecycle and escalation chain be modeled in one combined TLA+ module or two separate modules? → A: Single combined module `HumanInteraction.tla`. The escalation chain drives transitions within the interaction lifecycle and is not independent.
- Q: How many concurrent interaction requests should be modeled? → A: 1 request for liveness config; optionally 2 for safety-only config if state space is tractable. Per-request lifecycle has no shared mutable state, so 1 request covers the core properties.
- Q: How many escalation levels should be modeled? → A: MAX_LEVEL = 3 (levels 0-2). Exercises start, middle escalation, and final expiry. Safety-only config may increase to 4 if tractable.
