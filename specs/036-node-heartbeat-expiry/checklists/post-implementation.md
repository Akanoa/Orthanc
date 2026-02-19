# Post-Implementation Requirements Quality Checklist: Node Heartbeat Expiry

**Purpose**: Validate that spec requirements were complete, clear, and consistent enough to drive implementation — evaluated after tasks are done
**Created**: 2026-02-19
**Feature**: [spec.md](../spec.md)
**Depth**: Standard | **Audience**: Reviewer (PR) | **Focus**: Completeness, Edge Case Coverage, State Machine Consistency

## Requirement Completeness

- [ ] CHK001 Are all valid state transitions explicitly enumerated (ACTIVE→STALE, STALE→ACTIVE, STALE→DRAINING, STALE→DECOMMISSIONED)? [Completeness, Spec §FR-001/FR-003/Edge Cases]
- [ ] CHK002 Are invalid state transitions explicitly prohibited (e.g., STALE→STALE, DECOMMISSIONED→STALE)? [Gap]
- [ ] CHK003 Is the sweep's transactional isolation level specified (e.g., what happens if a heartbeat arrives during the sweep UPDATE)? [Gap, Spec §FR-001]
- [ ] CHK004 Are requirements defined for what happens when the Cluster Singleton migrates to another node mid-sweep? [Gap, Spec §FR-008]
- [ ] CHK005 Is the behavior specified when the DB is temporarily unreachable during a sweep cycle? [Gap, Spec §FR-001]
- [ ] CHK006 Are requirements for staleness configuration validation documented (e.g., threshold must be > 0, sweep interval must be > 0)? [Gap, Spec §FR-002/FR-008]

## Requirement Clarity

- [ ] CHK007 Is "within one sweep cycle" (SC-001) precisely defined — does it mean the sweep that starts after the threshold is exceeded, or the one already in progress? [Clarity, Spec §SC-001]
- [ ] CHK008 Is "under 2 seconds" (SC-002) measured from heartbeat send, heartbeat receive, or DB commit? [Clarity, Spec §SC-002]
- [ ] CHK009 Is "noticeable delay" (SC-004) quantified with a specific latency or throughput metric? [Ambiguity, Spec §SC-004]
- [ ] CHK010 Is "structured log lines" (FR-010) defined with a specific format (JSON fields, log level, logger name)? [Clarity, Spec §FR-010]
- [ ] CHK011 Is "configurable" (FR-002, FR-008) specified in terms of mechanism — runtime-changeable or restart-required? [Ambiguity, Spec §FR-002]

## State Machine Consistency

- [ ] CHK012 Are the preconditions for each state transition consistently stated across FR-001, FR-003, FR-004, and the edge cases section? [Consistency]
- [ ] CHK013 Does FR-004 ("STALE status MUST NOT be re-evaluated by the sweep") align with the implementation where the sweep only targets ACTIVE nodes? [Consistency, Spec §FR-004]
- [ ] CHK014 Is the priority between concurrent operations defined — e.g., if an operator unenrolls a node at the same moment the sweep marks it STALE? [Gap]
- [ ] CHK015 Are the STALE→ACTIVE recovery requirements (FR-003, FR-009) consistent with each other — both state "immediately during heartbeat processing"? [Consistency, Spec §FR-003/FR-009]

## Edge Case Coverage

- [ ] CHK016 Are requirements defined for a node that is enrolled but never starts heartbeating and then the operator unenrolls it before it goes STALE? [Coverage, Edge Case]
- [ ] CHK017 Is the behavior specified when a STALE node sends a heartbeat but the heartbeat is rejected (e.g., mTLS cert expired)? [Coverage, Edge Case]
- [ ] CHK018 Are requirements defined for the interaction between STALE recovery and the DRAINING directive — what if a STALE node heartbeats but a DRAINING directive was queued? [Coverage, Edge Case]
- [ ] CHK019 Is the behavior specified for clock skew between control plane nodes affecting the threshold comparison? [Coverage, Edge Case]
- [ ] CHK020 Are requirements defined for what happens when the staleness threshold is set shorter than the sweep interval? [Coverage, Edge Case, Spec §FR-002/FR-008]

## Acceptance Criteria Quality

- [ ] CHK021 Can SC-001 ("within one sweep cycle") be objectively measured in an automated test? [Measurability, Spec §SC-001]
- [ ] CHK022 Can SC-004 ("10,000 nodes without noticeable delay") be verified without a load testing framework? [Measurability, Spec §SC-004]
- [ ] CHK023 Are acceptance scenarios for US3 sufficient — do they cover the case where a STALE node sends multiple rapid heartbeats? [Coverage, Spec §US3]

## Non-Functional Requirements

- [ ] CHK024 Are performance requirements specified for the sweep query itself (e.g., max execution time, index usage)? [Gap, NFR]
- [ ] CHK025 Is the observability requirement (FR-010) specified for both directions (ACTIVE→STALE log includes count of affected nodes per sweep)? [Completeness, Spec §FR-010]
- [ ] CHK026 Are requirements defined for monitoring the sweep actor's health (e.g., what if the sweep silently stops running)? [Gap, NFR]

## Dependencies & Assumptions

- [ ] CHK027 Is the assumption "10-second heartbeat interval" validated against the actual node-agent configuration? [Assumption, Spec §Assumptions]
- [ ] CHK028 Is the assumption "administrative actions work the same way on STALE nodes as on ACTIVE nodes" explicitly tested for all admin operations (unenroll, decommission)? [Assumption, Spec §Assumptions]
- [ ] CHK029 Is the dependency on Pekko Cluster Singleton documented in terms of failure modes (split-brain, network partition)? [Dependency, Gap]

## Notes

- This checklist evaluates requirements quality post-implementation, complementing the pre-planning `requirements.md` checklist.
- Focus areas derived from feature domain: state machine transitions + distributed system edge cases.
- Items marked [Gap] indicate requirements that may need to be added to the spec for future maintenance.
