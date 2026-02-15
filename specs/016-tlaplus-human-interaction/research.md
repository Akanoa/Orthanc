# Research: TLA+ Human Interaction Workflow and Escalation Chain Verification

**Feature**: 016-tlaplus-human-interaction
**Date**: 2026-02-15

## Decision 1: Module Structure

**Decision**: Single combined module `HumanInteraction.tla`
**Rationale**: The escalation chain is not an independent state machine but a mechanism that drives transitions within the interaction lifecycle (PENDING/ACKNOWLEDGED -> ESCALATED -> PENDING at next level). Separating them would require cross-module coordination and add complexity without verification benefit.
**Alternatives considered**: Two separate modules (InteractionLifecycle.tla + EscalationChain.tla). Rejected because escalation transitions are tightly coupled to the request lifecycle state.

## Decision 2: State Machine Simplification

**Decision**: Model the 5 ADR-0020 states directly (PENDING, ACKNOWLEDGED, ESCALATED, RESOLVED, EXPIRED) with ESCALATED as a transitional state that immediately re-enters PENDING at the next level.
**Rationale**: ESCALATED is an intermediate state in ADR-0020 (not a resting state). In the TLA+ model, the Escalate action atomically transitions through ESCALATED to PENDING at the next level, or to EXPIRED if at MAX_LEVEL. This captures the real protocol semantics without extra stuttering states.
**Alternatives considered**: Modeling ESCALATED as a full resting state with a separate AdvanceLevel action. Rejected because it adds states without catching additional bugs -- the transition is atomic in the real system.

## Decision 3: Timeout Modeling

**Decision**: Non-deterministic timeout actions (Timeout fires from PENDING or ACKNOWLEDGED without real-time modeling)
**Rationale**: TLA+ model checking is state-based, not time-based. Modeling real-time durations would require a clock variable and dramatically increase state space. Non-deterministic timeout captures the key property: timeout CAN fire at any point from PENDING or ACKNOWLEDGED, and the system must handle it correctly. The acknowledge_resets_timer flag is modeled implicitly: timeout is always enabled from both PENDING and ACKNOWLEDGED states.
**Alternatives considered**: Real-time modeling with discrete clock ticks. Rejected due to state space explosion with no additional property coverage.

## Decision 4: Fencing Token Rebinding Model

**Decision**: Model task redistribution as an external action that atomically updates the fencing token on all pending requests for that task. Response submission checks token equality.
**Rationale**: The full task lifecycle is already verified in TaskLifecycle.tla. Here we only need to model the effect of redistribution on interaction requests: fencing token changes, and stale responses must be rejected. This keeps the model focused.
**Alternatives considered**: Importing or extending TaskLifecycle.tla. Rejected because cross-module composition in TLC adds complexity and the task lifecycle is orthogonal to the interaction lifecycle.

## Decision 5: Audit Log Model

**Decision**: Model audit log as an integer counter (transition_count) rather than a full sequence of records. AuditCompleteness checks counter equals expected transitions.
**Rationale**: The audit completeness property only needs to verify that every transition produces a log entry. A counter is sufficient to check this without modeling the full record structure (source state, target state, timestamp). This keeps the state space minimal.
**Alternatives considered**: Full sequence of audit records. May be used if we want to verify ordering or specific content, but the spec only requires completeness (count-based).
