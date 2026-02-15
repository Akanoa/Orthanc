# Tasks: TLA+ Checkpoint Recovery Verification

**Input**: Design documents from `/specs/015-tlaplus-checkpoint-recovery/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Tests**: No test framework tasks -- verification is done by TLC model checker (the spec *is* the test).

**Organization**: Tasks grouped by user story. US1+US2 (safety) form the MVP -- the core specification with consistent resume and stale write rejection. US3 adds corruption fallback. US4 adds the mutation test.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Verify prerequisites and environment

- [x] T001 Verify Java 21+ is available and tla2tools.jar exists at `docs/verification/tlaplus/tla2tools.jar`

---

## Phase 2: User Stories 1 & 2 - Consistent Resume and Stale Write Rejection (Priority: P1) -- MVP

**Goal**: Create the standalone TLA+ specification modeling the checkpoint recovery protocol from ADR-0014. Verify that after crash-and-redistribute, the new Uruk resumes from a consistent checkpoint (ConsistentResume), no duplicate steps are executed (NoDuplicateStep), and stale Uruks cannot corrupt checkpoint state (NoStaleWrite).

**Independent Test**: `cd docs/verification/tlaplus && java -XX:+UseParallelGC -cp tla2tools.jar tlc2.TLC -deadlock -config CheckpointRecovery.cfg CheckpointRecovery` exits with code 0 and reports zero safety violations.

### Implementation for User Stories 1 & 2

- [x] T002 [US1] Create TLA+ module header, EXTENDS, CONSTANTS (`TASKS`, `URUKS`, `MAX_RETRIES`, `MAX_STEPS`), state set definition (`idle`, `running`, `checkpointed`, `failed`, `completed`), checkpoint entry record, and VARIABLES declaration (10 variables) in `docs/verification/tlaplus/CheckpointRecovery.tla`. Include header comment block with protocol name, ADR references (ADR-0013, ADR-0014, ADR-0022), bounded parameters, and properties checked.
- [x] T003 [US1] Implement `TypeOK` type invariant and `Init` predicate in `docs/verification/tlaplus/CheckpointRecovery.tla`. All tasks start `idle`, empty checkpoint logs, token counter at 1, step counters at 0.
- [x] T004 [US1] Implement `Assign(t, u)` action (idle -> running) with new fencing token generation, and `ExecuteStep(t, u)` action (advances `uruk_step` without checkpointing, modeling in-flight work) in `docs/verification/tlaplus/CheckpointRecovery.tla`. Each action must trace to ADR-0014 per FR-011.
- [x] T005 [US1] Implement `PersistCheckpoint(t, u)` action (running -> checkpointed) in `docs/verification/tlaplus/CheckpointRecovery.tla`. Guard: `uruk_token[u] = task_token[t]` (fencing token validation). Appends `[step |-> uruk_step[u], token |-> uruk_token[u], valid |-> TRUE]` to `ckpt_log[t]`, advances `task_step[t]`.
- [x] T006 [US1] Implement `Resume(t, u)` (checkpointed -> running) and `Complete(t, u)` (checkpointed -> completed when `task_step[t] = MAX_STEPS`) actions in `docs/verification/tlaplus/CheckpointRecovery.tla`.
- [x] T007 [US1] Implement crash actions `CrashRunning(t)` and `CrashCheckpointed(t)` (transition to failed, release Uruk ownership) in `docs/verification/tlaplus/CheckpointRecovery.tla`.
- [x] T008 [US1] Implement `Redistribute(t, u)` action (failed -> idle) in `docs/verification/tlaplus/CheckpointRecovery.tla`. Must: generate new fencing token, increment retry count, scan `ckpt_log[t]` backwards for last valid checkpoint, set `task_step[t]` and `uruk_step[u]` to that checkpoint's step (or 0 if no valid checkpoint). This is the core recovery logic.
- [x] T009 [US2] Model stale Uruk continued execution: after redistribution, the old Uruk (with stale token) can still call `ExecuteStep` and attempt `PersistCheckpoint`. The fencing token guard in `PersistCheckpoint` must reject the attempt. Verify this is structurally enforced in `docs/verification/tlaplus/CheckpointRecovery.tla`.
- [x] T010 [US1] Implement `Next` state relation combining all actions, and safety invariants (`TypeOK`, `ConsistentResume`, `NoStaleWrite`, `NoDuplicateStep`, `AtMostOneStepLoss`) in `docs/verification/tlaplus/CheckpointRecovery.tla`. Define `SafetySpec == Init /\ [][Next]_vars`.
- [x] T011 [US1] Implement liveness: `EventuallyCompleted` temporal property and `Spec` definition with fairness (WF on Assign, Resume; SF on PersistCheckpoint, Complete; WF on Redistribute) in `docs/verification/tlaplus/CheckpointRecovery.tla`.
- [x] T012 [US1] Create TLC configuration file `docs/verification/tlaplus/CheckpointRecovery.cfg` with SPECIFICATION Spec, CONSTANTS (`TASKS = {t1}`, `URUKS = {u1, u2}`, `MAX_RETRIES = 1`, `MAX_STEPS = 4`), INVARIANT (TypeOK, ConsistentResume, NoStaleWrite, NoDuplicateStep, AtMostOneStepLoss), PROPERTY (EventuallyCompleted).
- [x] T013 [US1] Run TLC against `CheckpointRecovery.tla` with liveness config. Verify zero violations. Fix any counterexamples found. If temporal checking exceeds 60 seconds, reduce MAX_STEPS to 3 and re-run.
- [x] T014 [US1] Create safety-only config `docs/verification/tlaplus/CheckpointRecovery_safety.cfg` with SPECIFICATION SafetySpec and larger bounds (2 tasks, 2 Uruks, 1 retry, 4 steps) if tractable. Run TLC and verify zero violations.

**Checkpoint**: Core checkpoint recovery verified for safety and liveness. SC-001, SC-002, SC-005 satisfied.

---

## Phase 3: User Story 3 - Checkpoint Integrity Fallback (Priority: P2)

**Goal**: Add corruption modeling and verify the fallback protocol: when a checkpoint is corrupted, redistribution falls back to the previous valid checkpoint.

**Independent Test**: Re-run TLC with FallbackConsistency invariant -- reports zero violations when corruption is modeled.

### Implementation for User Story 3

- [x] T015 [US3] Add `CorruptCheckpoint(t, i)` action to `docs/verification/tlaplus/CheckpointRecovery.tla`: non-deterministically marks any valid checkpoint in `ckpt_log[t]` as invalid (`valid' = FALSE`). Always enabled when valid checkpoints exist.
- [x] T016 [US3] Add `FallbackConsistency` invariant to `docs/verification/tlaplus/CheckpointRecovery.tla`: after redistribute, `task_step[t]` equals the step of the most recent valid checkpoint in `ckpt_log[t]` (or 0 if all corrupted).
- [x] T017 [US3] Update `Next` relation to include `CorruptCheckpoint`. Add `FallbackConsistency` to INVARIANT in `docs/verification/tlaplus/CheckpointRecovery.cfg` and `CheckpointRecovery_safety.cfg`.
- [x] T018 [US3] Run TLC with corruption modeling enabled. Verify zero violations for all invariants including FallbackConsistency (SC-003). Fix any counterexamples. Tune bounds if state space grows significantly.

**Checkpoint**: Corruption fallback verified. SC-001, SC-002, SC-003, SC-005 all satisfied.

---

## Phase 4: User Story 4 - Mutation Test (Priority: P3)

**Goal**: Create a buggy variant that removes the fencing token guard from PersistCheckpoint, allowing stale writes. Verify TLC detects the violation.

**Independent Test**: TLC exits with non-zero code and produces a counterexample trace showing a stale checkpoint write.

### Implementation for User Story 4

- [x] T019 [P] [US4] Create `docs/verification/tlaplus/CheckpointRecoveryBuggy.tla` by copying `CheckpointRecovery.tla` and removing the fencing token guard (`uruk_token[u] = task_token[t]`) from `PersistCheckpoint`. Include header comment explaining the intentional defect and expected failure.
- [x] T020 [P] [US4] Create `docs/verification/tlaplus/CheckpointRecoveryBuggy.cfg` with same CONSTANTS and INVARIANT as the correct config. Add comment noting expected NoStaleWrite violation.
- [x] T021 [US4] Run TLC against `CheckpointRecoveryBuggy.tla`. Verify it detects the NoStaleWrite invariant violation and produces a counterexample trace (SC-004).
- [x] T022 [US4] Verify single-command experience: correct variant exits with code 0 (SC-005), buggy variant exits non-zero.

**Checkpoint**: Mutation test passes. SC-004 and SC-005 satisfied.

---

## Phase 5: CI Integration & Polish

**Purpose**: Add CI pipeline jobs and final validation

- [x] T023 Update `.gitlab-ci.yml` to add parallel TLC jobs for CheckpointRecovery: `tlc:checkpoint-recovery-liveness` (liveness config), `tlc:checkpoint-recovery-safety` (safety config), and `tlc:checkpoint-recovery-buggy` (mutation test with inverted exit code). Follow the same pattern as existing TaskLifecycle jobs.
- [x] T024 Verify all file locations match ADR-0022 repository layout: all CheckpointRecovery files under `docs/verification/tlaplus/`
- [x] T025 Verify every transition action in `CheckpointRecovery.tla` has a comment tracing to ADR-0014 (FR-011)
- [x] T026 Run quickstart.md validation checklist (all 11 items must pass) (SC-006)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies -- verify environment
- **US1+US2 Safety (Phase 2)**: Depends on Phase 1 -- creates the core specification
- **US3 Corruption Fallback (Phase 3)**: Depends on Phase 2 -- extends spec with corruption modeling
- **US4 Mutation Test (Phase 4)**: Depends on Phases 2-3 -- creates buggy variant from completed spec
- **CI & Polish (Phase 5)**: Depends on all phases complete

### User Story Dependencies

- **US1+US2 (P1)**: Foundation -- consistent resume + stale write rejection (combined because they share the same state machine core)
- **US3 (P2)**: Requires US1+US2 complete (adds corruption to existing checkpoint log)
- **US4 (P3)**: Requires US1+US2+US3 complete (buggy variant is a copy of the final spec)

### Within Each Phase

- TLA+ spec changes before config changes
- Config changes before TLC verification run
- Fix counterexamples before marking phase complete

### Parallel Opportunities

- T019 and T020 (buggy .tla and .cfg) can be written in parallel
- T023 (CI update) can start as soon as Phase 4 is complete

---

## Implementation Strategy

### MVP First (User Stories 1 & 2 Only)

1. Complete Phase 1: Setup (T001)
2. Complete Phase 2: US1+US2 Safety (T002-T014)
3. **STOP and VALIDATE**: TLC passes with zero violations, consistent resume and stale write rejection verified
4. This alone delivers: verified checkpoint recovery with fencing token mutual exclusion

### Incremental Delivery

1. US1+US2 Safety -- core checkpoint recovery verified (MVP)
2. US3 Corruption Fallback -- corrupted checkpoint resilience verified
3. US4 Mutation Test -- property strength validated
4. CI Integration -- automated merge gate
5. Each story adds a verified property without breaking previous properties

---

## Notes

- All deliverables are TLA+ specification files -- no production code
- TLC model checker is the "test runner" -- zero errors = pass
- Bounded model checking: 1 task, 2 Uruks, 1 retry, MAX_STEPS = 4 (per clarification)
- The .tla file grows incrementally across phases (not separate files per story)
- Commit after each phase checkpoint
- If temporal checking at MAX_STEPS = 4 exceeds 60 seconds, reduce to 3
