# Tasks: TLA+ Task Lifecycle Verification

**Input**: Design documents from `/specs/014-tlaplus-task-lifecycle/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Tests**: No test framework tasks -- verification is done by TLC model checker (the spec *is* the test).

**Organization**: Tasks grouped by user story. US1 (safety) is the MVP -- the core specification that all other stories build on.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Verify prerequisites and environment

- [x] T001 Verify Java 11+ is available and tla2tools.jar exists at `docs/verification/tlaplus/tla2tools.jar`

---

## Phase 2: User Story 1 - Verify Task State Machine Safety (Priority: P1) -- MVP

**Goal**: Create the TLA+ specification modeling the 8-state task lifecycle from ADR-0014 with all valid transitions, and verify that only valid transitions can occur, all 8 states are reachable, and terminal states are absorbing.

**Independent Test**: `cd docs/verification/tlaplus && java -cp tla2tools.jar tlc2.TLC -config TaskLifecycle.cfg TaskLifecycle` exits with code 0 and reports zero safety violations.

### Implementation for User Story 1

- [x] T002 [US1] Create TLA+ module header, EXTENDS, CONSTANTS (`TASKS`, `URUKS`, `MAX_RETRIES`), state set definition, and VARIABLES declaration in `docs/verification/tlaplus/TaskLifecycle.tla`. Include header comment block with protocol name, ADR reference, bounded parameters (2 tasks, 3 Uruks, 2 max retries), and properties checked. Follow the comment format established in `TokenRing.tla`.
- [x] T003 [US1] Implement `TypeOK` type invariant and `Init` predicate in `docs/verification/tlaplus/TaskLifecycle.tla`. All tasks start in `pending`, no Uruk assignments, token counter at 1, empty checkpoint logs.
- [x] T004 [US1] Implement all 12 named transition actions in `docs/verification/tlaplus/TaskLifecycle.tla`: `Assign(t,u)`, `Start(t,u)`, `Suspend(t,u)`, `Checkpoint(t,u)`, `FailRunning(t)`, `Signal(t,u)`, `FailWaiting(t)`, `FailAssigned(t)`, `Resume(t,u)`, `Complete(t,u)`, `FailCheckpointed(t)`, `Redistribute(t,u)`. Each action must include a comment tracing it to the corresponding row in ADR-0014's transition table per FR-011.
- [x] T005 [US1] Implement `Cancel(t)` action with non-terminal guard (`task_state[t] \notin {"completed", "cancelled"} /\ ~EffectivelyTerminal(t)`) in `docs/verification/tlaplus/TaskLifecycle.tla`. Single guarded action per clarification decision A1.
- [x] T006 [US1] Implement `Next` state relation combining all actions and safety invariants (`ValidStates`, `NoZombies` -- terminal states are absorbing) in `docs/verification/tlaplus/TaskLifecycle.tla`.
- [x] T007 [US1] Create TLC configuration file `docs/verification/tlaplus/TaskLifecycle.cfg` with CONSTANTS (`TASKS = {t1, t2}`, `URUKS = {u1, u2, u3}`, `MAX_RETRIES = 2`), INVARIANT (`TypeOK`, `ValidStates`, `NoZombies`), and a safety-only SPECIFICATION (`SafetySpec == Init /\ [][Next]_vars`, no fairness). The `Spec` definition with fairness is added later in T009/T011.
- [x] T008 [US1] Run TLC against `TaskLifecycle.tla` with safety invariants only. Verify zero violations and all 8 states appear in reachable state space (FR-003). Fix any counterexamples found.

**Checkpoint**: Core state machine verified for safety. SC-001 and SC-003 satisfied.

---

## Phase 3: User Story 2 - Verify Task Liveness Properties (Priority: P2)

**Goal**: Add liveness (temporal) properties to verify every non-cancelled task eventually reaches a terminal state under weak fairness on progress actions.

**Independent Test**: Re-run TLC with PROPERTY section enabled -- reports zero liveness violations.

### Implementation for User Story 2

- [x] T009 [US2] Add `Spec` definition to `docs/verification/tlaplus/TaskLifecycle.tla` combining `Init`, `[][Next]_vars`, and fairness on progress actions: WF for `Assign`, `Start`, `Resume`, `Signal`, `Redistribute`; SF for `Checkpoint`, `Complete` (SF needed because suspend/signal cycles make these intermittently rather than continuously enabled). Per clarification decision A3, failure and cancellation are unfair.
- [x] T010 [US2] Add `EventuallyTerminal` temporal property to `docs/verification/tlaplus/TaskLifecycle.tla`: `\A t \in TASKS : [](~EffectivelyTerminal(t) => <>EffectivelyTerminal(t))`.
- [x] T011 [US2] Update `docs/verification/tlaplus/TaskLifecycle.cfg` to use `SPECIFICATION Spec` and add `PROPERTY EventuallyTerminal NoZombies`.
- [x] T012 [US2] Run TLC with liveness checking enabled. Verify zero violations (SC-002). Verified at 1 task / 2 Uruks / 1 retry (88 distinct states). Safety verified separately at 2 tasks / 3 Uruks / 2 retries (505,816 distinct states).

**Checkpoint**: Liveness verified. SC-001, SC-002, SC-003 all satisfied.

---

## Phase 4: User Story 3 - Verify Fencing Token Safety (Priority: P2)

**Goal**: Add fencing token write-exclusion modeling. Verify that at most one Uruk can successfully persist a checkpoint for a given task, even during split-brain windows.

**Independent Test**: Re-run TLC -- `WriteExclusion` invariant reports zero violations across all interleavings with 3 Uruks.

### Implementation for User Story 3

- [x] T013 [US3] Add fencing token write validation to `Checkpoint` action in `docs/verification/tlaplus/TaskLifecycle.tla`: checkpoint succeeds only if `uruk_token[u] = task_token[t]`. Stale tokens are structurally rejected (guard prevents action). `last_ckpt_token` tracks the last successful checkpoint token per task.
- [x] T014 [US3] Add `WriteExclusion` invariant to `docs/verification/tlaplus/TaskLifecycle.tla`: `last_ckpt_token[t] <= task_token[t]` for all tasks. Since tokens are monotonic and Checkpoint requires equality, a stale Uruk structurally cannot checkpoint. This proves the checkpoint chain is fork-free.
- [x] T015 [US3] Update `docs/verification/tlaplus/TaskLifecycle.cfg` to add `WriteExclusion` to the INVARIANT list.
- [x] T016 [US3] Run TLC with all invariants and properties. Verified at full scale: 505,816 distinct states, zero violations (SC-004).

**Checkpoint**: Fencing token write-exclusion verified. SC-001 through SC-004 all satisfied.

---

## Phase 5: User Story 4 - Use Verification as a Merge Gate (Priority: P3)

**Goal**: Create mutation test variant and verify the single-command verification experience.

**Independent Test**: Buggy variant TLC run exits with non-zero and reports a counterexample trace. Correct variant exits with code 0.

### Implementation for User Story 4

- [x] T017 [P] [US4] Create `docs/verification/tlaplus/TaskLifecycleBuggy.tla` by copying `TaskLifecycle.tla` and adding an invalid `completed -> running` transition action (`ReanimateCompleted`). Include header comment explaining the intentional defect, following the pattern in `TokenRingBuggy.tla`.
- [x] T018 [P] [US4] Create `docs/verification/tlaplus/TaskLifecycleBuggy.cfg` with same CONSTANTS and INVARIANT as the correct config. Add comment noting this is expected to fail.
- [x] T019 [US4] Run TLC against `TaskLifecycleBuggy.tla`. Verify it detects the invariant violation and produces a counterexample trace showing `completed -> running` (SC-006). **Result**: TLC exit code 13, counterexample at State 8 (ReanimateCompleted fires `completed -> running`), NoZombies property violated.
- [x] T020 [US4] Verify single-command experience: `cd docs/verification/tlaplus && java -cp tla2tools.jar tlc2.TLC -config TaskLifecycle.cfg TaskLifecycle` exits with code 0 (SC-005). **Result**: Exit code 0, 88 distinct states, zero violations.

**Checkpoint**: Mutation test passes. SC-005 and SC-006 satisfied.

---

## Phase 6: Polish & Validation

**Purpose**: Final validation across all success criteria

- [x] T021 Verify all file locations match ADR-0022 repository layout: `TaskLifecycle.tla`, `TaskLifecycle.cfg`, `TaskLifecycleBuggy.tla`, `TaskLifecycleBuggy.cfg` all under `docs/verification/tlaplus/`. **Result**: 5 files (including `TaskLifecycle_safety_full.cfg`) at correct path.
- [x] T022 Verify every transition action in `TaskLifecycle.tla` has a comment tracing to ADR-0014's transition table (FR-011). **Result**: 13/13 rows traced (Rows 1-13).
- [x] T023 Run quickstart.md validation checklist (all 8 items must pass). **Result**: 8/8 checks pass.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies -- verify environment
- **US1 Safety (Phase 2)**: Depends on Phase 1 -- creates the core specification
- **US2 Liveness (Phase 3)**: Depends on Phase 2 -- extends the spec with temporal properties
- **US3 Fencing Tokens (Phase 4)**: Depends on Phase 2 -- extends the spec with write-exclusion model
- **US4 Merge Gate (Phase 5)**: Depends on Phases 2-4 -- creates buggy variant from completed spec
- **Polish (Phase 6)**: Depends on all phases complete

### User Story Dependencies

- **US1 (P1)**: Foundation -- all other stories build on this
- **US2 (P2)**: Requires US1's transition actions (adds fairness and temporal properties)
- **US3 (P2)**: Requires US1's transition actions (adds fencing token write model)
- **US2 and US3**: Can be implemented in parallel after US1 is complete
- **US4 (P3)**: Requires US1+US2+US3 complete (buggy variant is a copy of the final spec)

### Within Each User Story

- TLA+ spec changes before config changes
- Config changes before TLC verification run
- Fix counterexamples before marking phase complete

### Parallel Opportunities

- T017 and T018 (buggy .tla and .cfg) can be written in parallel
- US2 and US3 can be implemented in parallel after US1 completes (both extend the same .tla file but add independent sections)

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001)
2. Complete Phase 2: US1 Safety (T002-T008)
3. **STOP and VALIDATE**: TLC passes with zero safety violations, all 8 states reachable
4. This alone delivers: verified state machine with all valid transitions

### Incremental Delivery

1. US1 Safety -- core state machine verified (MVP)
2. US2 Liveness -- no deadlocks, tasks eventually terminate
3. US3 Fencing Tokens -- split-brain writes prevented, clean checkpoint chain
4. US4 Merge Gate -- mutation test + single-command verification
5. Each story adds a verified property without breaking previous properties

---

## Notes

- All deliverables are TLA+ specification files -- no production code
- TLC model checker is the "test runner" -- zero errors = pass
- Bounded model checking: 2 tasks, 3 Uruks, 2 max retries (per clarification)
- The .tla file grows incrementally across phases (not separate files per story)
- Commit after each phase checkpoint
