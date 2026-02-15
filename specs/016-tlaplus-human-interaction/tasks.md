# Tasks: TLA+ Human Interaction Workflow and Escalation Chain Verification

**Input**: Design documents from `/specs/016-tlaplus-human-interaction/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Tests**: No test framework tasks -- verification is done by TLC model checker (the spec *is* the test).

**Organization**: Tasks grouped by user story. US1+US2 (lifecycle + escalation) form the MVP -- the core specification. US3 adds fencing token rebinding. US4 adds audit trail. US5 adds the mutation test.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Verify prerequisites and environment

- [x] T001 Verify Java 21+ is available and tla2tools.jar exists at `docs/verification/tlaplus/tla2tools.jar`

---

## Phase 2: User Stories 1 & 2 - Interaction Lifecycle and Escalation Chain (Priority: P1) -- MVP

**Goal**: Create the standalone TLA+ specification modeling the human interaction workflow (5-state lifecycle) and bounded escalation chain from ADR-0020. Verify that only valid transitions occur, escalation is bounded, and every request eventually terminates.

**Independent Test**: `cd docs/verification/tlaplus && java -XX:+UseParallelGC -cp tla2tools.jar tlc2.TLC -deadlock -config HumanInteraction.cfg HumanInteraction` exits with code 0 and reports zero violations.

### Implementation for User Stories 1 & 2

- [x] T002 [US1] Create TLA+ module header, EXTENDS, CONSTANTS (`REQUESTS`, `HUMANS`, `MAX_LEVEL`, `TASK_TOKEN`), state set definition (`"pending"`, `"acknowledged"`, `"escalated"`, `"resolved"`, `"expired"`), and VARIABLES declaration (8 variables: `req_state`, `req_level`, `req_token`, `req_response`, `task_token`, `next_token`, `audit_count`, `transition_count`) in `docs/verification/tlaplus/HumanInteraction.tla`. Include header comment block with protocol name, ADR references (ADR-0020, ADR-0022), bounded parameters, and properties checked.
- [x] T003 [US1] Implement `TypeOK` type invariant and `Init` predicate in `docs/verification/tlaplus/HumanInteraction.tla`. All requests start `"pending"` at level 0, `req_response` = `"NONE"`, `req_token` = `TASK_TOKEN`, `task_token` = `TASK_TOKEN`, `next_token` = `TASK_TOKEN + 1`, audit and transition counts at 0.
- [x] T004 [US1] Implement `CreateRequest(r)` action (initialize request in pending state with fencing token from task) in `docs/verification/tlaplus/HumanInteraction.tla`. Trace to ADR-0020 Section 1.
- [x] T005 [US1] Implement `Acknowledge(r, h)` action (`"pending"` -> `"acknowledged"`, record acknowledger in `req_response`) in `docs/verification/tlaplus/HumanInteraction.tla`. Trace to ADR-0020 Section 1.
- [x] T006 [US1] Implement `Respond(r, h)` action (`"acknowledged"` -> `"resolved"`, guard: `req_token[r] = task_token` for fencing token check) in `docs/verification/tlaplus/HumanInteraction.tla`. Trace to ADR-0020 Section 1.
- [x] T007 [US2] Implement `EscalatePending(r)` and `EscalateAcknowledged(r)` actions (advance escalation level, re-enter `"pending"` at next level) in `docs/verification/tlaplus/HumanInteraction.tla`. Guard: `req_level[r] < MAX_LEVEL - 1`. Trace to ADR-0020 Section 4.
- [x] T008 [US2] Implement `ExpirePending(r)` and `ExpireAcknowledged(r)` actions (transition to `"expired"` when at final escalation level) in `docs/verification/tlaplus/HumanInteraction.tla`. Guard: `req_level[r] = MAX_LEVEL - 1`. Trace to ADR-0020 Section 4.
- [x] T009 [US1] Implement `Next` state relation combining all actions (CreateRequest, Acknowledge, Respond, EscalatePending, EscalateAcknowledged, ExpirePending, ExpireAcknowledged), and safety invariants (`TypeOK`, `ValidTransitions`, `BoundedEscalation`) in `docs/verification/tlaplus/HumanInteraction.tla`. Define `vars` tuple and `SafetySpec == Init /\ [][Next]_vars`.
- [x] T010 [US1] Implement liveness: `EventuallyTerminated` temporal property (`<>[] (req_state[r] \in {"resolved", "expired"})` for all r) and `Spec` definition with weak fairness on all progress actions (CreateRequest, Acknowledge, Respond, EscalatePending, EscalateAcknowledged, ExpirePending, ExpireAcknowledged). No fairness on Redistribute. In `docs/verification/tlaplus/HumanInteraction.tla`.
- [x] T011 [US1] Create TLC configuration file `docs/verification/tlaplus/HumanInteraction.cfg` with SPECIFICATION Spec, CONSTANTS (`REQUESTS = {r1}`, `HUMANS = {h1, h2}`, `MAX_LEVEL = 3`, `TASK_TOKEN = 1`), INVARIANT (TypeOK, ValidTransitions, BoundedEscalation), PROPERTY (EventuallyTerminated).
- [x] T012 [US1] Run TLC against `HumanInteraction.tla` with liveness config. Verify zero violations. Fix any counterexamples found. If liveness fails due to Redistribute fairness, apply NextCore/Next split (exclude Redistribute from liveness spec, include in safety spec only).
- [x] T013 [US1] Create safety-only config `docs/verification/tlaplus/HumanInteraction_safety.cfg` with SPECIFICATION SafetySpec, same CONSTANTS and INVARIANT as liveness config but no PROPERTY. Run TLC and verify zero violations.

**Checkpoint**: Core interaction lifecycle and escalation chain verified for safety and liveness. SC-001, SC-002, SC-004 satisfied.

---

## Phase 3: User Story 3 - Fencing Token Rebinding (Priority: P2)

**Goal**: Add task redistribution modeling and verify that stale responses are rejected after fencing token rebinding.

**Independent Test**: Re-run TLC with NoStaleResponse invariant -- reports zero violations when redistribution is modeled.

### Implementation for User Story 3

- [x] T014 [US3] Add `Redistribute` action to `docs/verification/tlaplus/HumanInteraction.tla`: generate new fencing token (`next_token' = next_token + 1`), update `task_token' = next_token`, rebind `req_token` for all non-terminal requests to the new token. Terminal requests (`"resolved"`, `"expired"`) keep their old token. Trace to ADR-0020 Section 5.
- [x] T015 [US3] Add `NoStaleResponse` invariant to `docs/verification/tlaplus/HumanInteraction.tla`: for all resolved requests r, the response was accepted when `req_token[r]` matched the task token at the time of response. Verify the fencing token guard in `Respond` (T006) enforces this.
- [x] T016 [US3] Update `Next` relation to include `Redistribute`. Add `NoStaleResponse` to INVARIANT in both `docs/verification/tlaplus/HumanInteraction.cfg` and `docs/verification/tlaplus/HumanInteraction_safety.cfg`.
- [x] T017 [US3] Run TLC with redistribution modeling enabled. Verify zero violations for all invariants including NoStaleResponse (SC-001). Fix any counterexamples.

**Checkpoint**: Fencing token rebinding verified. SC-001 fully satisfied.

---

## Phase 4: User Story 4 - Audit Trail Completeness (Priority: P2)

**Goal**: Add audit tracking and verify that every state transition produces an audit entry.

**Independent Test**: Re-run TLC with AuditCompleteness invariant -- reports zero violations.

### Implementation for User Story 4

- [x] T018 [US4] Add audit tracking to all transition actions in `docs/verification/tlaplus/HumanInteraction.tla`: increment `audit_count[r]` and `transition_count[r]` on each state change. Actions that don't change request state (e.g., Redistribute rebinding tokens without state change) increment neither counter. Ensure UNCHANGED for audit/transition counts on non-transitioning requests.
- [x] T019 [US4] Add `AuditCompleteness` invariant to `docs/verification/tlaplus/HumanInteraction.tla`: `\A r \in REQUESTS : audit_count[r] = transition_count[r]`.
- [x] T020 [US4] Add `AuditCompleteness` to INVARIANT in both `docs/verification/tlaplus/HumanInteraction.cfg` and `docs/verification/tlaplus/HumanInteraction_safety.cfg`. Run TLC on both configs and verify zero violations (SC-001).

**Checkpoint**: Audit trail completeness verified. SC-001 fully satisfied with all invariants.

---

## Phase 5: User Story 5 - Mutation Test (Priority: P3)

**Goal**: Create a buggy variant that removes the escalation level bound check, allowing infinite escalation loops. Verify TLC detects the violation.

**Independent Test**: TLC exits with non-zero code and produces a counterexample trace showing escalation past MAX_LEVEL.

### Implementation for User Story 5

- [x] T021 [P] [US5] Create `docs/verification/tlaplus/HumanInteractionBuggy.tla` by copying `HumanInteraction.tla` and removing the escalation level bound check (`req_level[r] < MAX_LEVEL - 1`) from `EscalatePending` and `EscalateAcknowledged`, allowing escalation at any level including MAX_LEVEL-1. Include header comment explaining the intentional defect (unbounded escalation) and expected BoundedEscalation violation.
- [x] T022 [P] [US5] Create `docs/verification/tlaplus/HumanInteractionBuggy.cfg` with same CONSTANTS and INVARIANT as the correct config (including BoundedEscalation). Add comment noting expected BoundedEscalation violation.
- [x] T023 [US5] Run TLC against `HumanInteractionBuggy.tla` with `HumanInteractionBuggy.cfg`. Verify it detects the BoundedEscalation invariant violation and produces a counterexample trace (SC-003). If TLC exits 0, strengthen the mutation or add a stronger invariant.
- [x] T024 [US5] Verify single-command experience: correct variant exits with code 0 (SC-004), buggy variant exits non-zero (SC-003).

**Checkpoint**: Mutation test passes. SC-003 and SC-004 satisfied.

---

## Phase 6: CI Integration & Polish

**Purpose**: Add CI pipeline jobs and final validation

- [x] T025 Update `.gitlab-ci.yml` to add parallel TLC jobs for HumanInteraction: `tlc:human-interaction-liveness` (liveness config), `tlc:human-interaction-safety` (safety config), and `tlc:human-interaction-buggy` (mutation test with inverted exit code). Follow the same pattern as existing TaskLifecycle and CheckpointRecovery jobs (SC-005).
- [x] T026 Verify all file locations match ADR-0022 repository layout: all HumanInteraction files under `docs/verification/tlaplus/` (FR-012).
- [x] T027 Verify every transition action in `docs/verification/tlaplus/HumanInteraction.tla` has a comment tracing to ADR-0020 (FR-011).
- [x] T028 Run quickstart.md validation checklist (all 11 items must pass) (SC-005).

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies -- verify environment
- **US1+US2 Lifecycle + Escalation (Phase 2)**: Depends on Phase 1 -- creates the core specification
- **US3 Fencing Token Rebinding (Phase 3)**: Depends on Phase 2 -- extends spec with redistribution
- **US4 Audit Trail (Phase 4)**: Depends on Phase 2 -- adds audit tracking to existing actions. Can run in parallel with US3.
- **US5 Mutation Test (Phase 5)**: Depends on Phases 2-4 -- creates buggy variant from completed spec
- **CI & Polish (Phase 6)**: Depends on all phases complete

### User Story Dependencies

- **US1+US2 (P1)**: Foundation -- interaction lifecycle + escalation chain (combined because escalation drives lifecycle transitions)
- **US3 (P2)**: Requires US1+US2 complete (adds redistribution to existing state machine)
- **US4 (P2)**: Requires US1+US2 complete (adds audit tracking to existing actions). Can run in parallel with US3.
- **US5 (P3)**: Requires US1+US2+US3+US4 complete (buggy variant is a copy of the final spec)

### Within Each Phase

- TLA+ spec changes before config changes
- Config changes before TLC verification run
- Fix counterexamples before marking phase complete

### Parallel Opportunities

- T021 and T022 (buggy .tla and .cfg) can be written in parallel
- US3 and US4 can be implemented in parallel (different aspects of the spec)
- T025 (CI update) can start as soon as Phase 5 is complete

---

## Parallel Example: User Stories 3 & 4

```text
# US3 and US4 can proceed in parallel after Phase 2 checkpoint:

# Agent A (US3 - Fencing Token Rebinding):
T014: Add Redistribute action to HumanInteraction.tla
T015: Add NoStaleResponse invariant
T016: Update Next relation and .cfg files
T017: Run TLC verification

# Agent B (US4 - Audit Trail):
T018: Add audit tracking to all transition actions
T019: Add AuditCompleteness invariant
T020: Update .cfg files and run TLC verification
```

---

## Implementation Strategy

### MVP First (User Stories 1 & 2 Only)

1. Complete Phase 1: Setup (T001)
2. Complete Phase 2: US1+US2 Lifecycle + Escalation (T002-T013)
3. **STOP and VALIDATE**: TLC passes with zero violations, interaction lifecycle and bounded escalation verified
4. This alone delivers: verified human interaction workflow with escalation

### Incremental Delivery

1. US1+US2 Lifecycle + Escalation -- core interaction verified (MVP)
2. US3 Fencing Token Rebinding -- redistribution resilience verified
3. US4 Audit Trail -- completeness verified
4. US5 Mutation Test -- property strength validated
5. CI Integration -- automated merge gate
6. Each story adds a verified property without breaking previous properties

---

## Notes

- All deliverables are TLA+ specification files -- no production code
- TLC model checker is the "test runner" -- zero errors = pass
- Bounded model checking: 1 request, MAX_LEVEL = 3, 2 humans, 1 task token (TASK_TOKEN = 1)
- The .tla file grows incrementally across phases (not separate files per story)
- Commit after each phase checkpoint
- If liveness fails due to Redistribute being unfairly enabled, apply the NextCore/Next split pattern from CheckpointRecovery (feature 015): exclude Redistribute from the liveness Spec, include it only in SafetySpec
- Audit counters (audit_count, transition_count) can optionally be woven into Phase 2 actions as they're written, then Phase 4 only adds the AuditCompleteness invariant
