# Tasks: Dafny Critical Verification Modules

**Input**: Design documents from `specs/018-dafny-critical-verification/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, quickstart.md

**Organization**: Tasks are grouped by user story (module). Each module is independently verifiable, compilable, and executable.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1=FencingToken, US2=TaskLifecycle, US3=CheckpointRecovery)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Verify prerequisites and environment

- [x] T001 Verify Dafny 4.11.0 is available (Docker or local) and JDK 21+ is installed
- [x] T002 Verify existing Dafny CI jobs pass on main branch (dafny:verify, dafny:verify-buggy, dafny:compile-java)

---

## Phase 2: Foundational (CI Generalization)

**Purpose**: Generalize the `dafny:verify-buggy` CI job from hardcoded single file to wildcard loop — MUST complete before adding new buggy variants

**CRITICAL**: No new buggy variants can be added until the CI loop is in place, otherwise the pipeline would miss verifying them.

- [x] T003 Generalize `dafny:verify-buggy` job in `.gitlab-ci.yml` to loop over all `*Buggy*.dfy` files with inverted exit code pattern (replace hardcoded `MonotonicCounterBuggy.dfy` reference)
- [x] T004 Verify existing MonotonicCounterBuggy.dfy still passes under the new loop structure (local Docker test)

**Checkpoint**: CI infrastructure ready for new modules — all existing jobs still pass

---

## Phase 3: User Story 1 — Fencing Token Validation (Priority: P1, Mandatory)

**Goal**: Verified fencing token generator and validator proving monotonicity and WriteExclusion invariant

**Independent Test**: `dafny verify FencingToken.dfy` exits 0; `dafny verify FencingTokenBuggy.dfy` exits non-zero; compiled Java prints correct token generation and validation output

- [x] T005 [US1] Write FencingToken.dfy module in `docs/verification/dafny/src/FencingToken.dfy` with: FencingTokenGenerator class (nat counter, ghost history seq), Generate() method with monotonicity contracts, ValidateWrite function returning bool (candidate == current), Main method exercising all operations with printed output
- [x] T006 [US1] Verify FencingToken.dfy locally — `dafny verify` must exit 0 with 0 errors
- [x] T007 [US1] Write FencingTokenBuggy.dfy in `docs/verification/dafny/src/FencingTokenBuggy.dfy` with weakened ValidateWrite accepting candidate <= current while keeping strict postcondition
- [x] T008 [US1] Verify FencingTokenBuggy.dfy locally — `dafny verify` must exit non-zero (contract violation detected)
- [x] T009 [US1] Translate and compile FencingToken.dfy to Java locally — run and verify printed output shows correct behavior

**Checkpoint**: Fencing token module fully verified, mutation test effective, Java compilation works

---

## Phase 4: User Story 2 — Task Lifecycle State Machine (Priority: P2, Recommended)

**Goal**: Verified state transition validator for the 8-state task lifecycle with 13 legal transitions and retry guard

**Independent Test**: `dafny verify TaskLifecycle.dfy` exits 0; `dafny verify TaskLifecycleBuggy.dfy` exits non-zero; compiled Java prints legal/illegal transition results

- [x] T010 [P] [US2] Write TaskLifecycle.dfy module in `docs/verification/dafny/src/TaskLifecycle.dfy` with: TaskState datatype (8 variants), Transition datatype (13 named transitions), IsTerminal function, IsLegalTransition function (match-based transition table), ApplyTransition method with retry guard for redistribute, Main method exercising legal and illegal transitions with printed output
- [x] T011 [US2] Verify TaskLifecycle.dfy locally — `dafny verify` must exit 0 with 0 errors
- [x] T012 [P] [US2] Write TaskLifecycleBuggy.dfy in `docs/verification/dafny/src/TaskLifecycleBuggy.dfy` with removed retry guard on redistribute while keeping postcondition that terminal states are absorbing
- [x] T013 [US2] Verify TaskLifecycleBuggy.dfy locally — `dafny verify` must exit non-zero (contract violation detected)
- [x] T014 [US2] Translate and compile TaskLifecycle.dfy to Java locally — run and verify printed output

**Checkpoint**: Task lifecycle module fully verified, mutation test effective, Java compilation works

---

## Phase 5: User Story 3 — Checkpoint Recovery Algorithm (Priority: P3, Recommended)

**Goal**: Verified LastValidStep function proving correctness, maximality, and corruption fallback

**Independent Test**: `dafny verify CheckpointRecovery.dfy` exits 0; `dafny verify CheckpointRecoveryBuggy.dfy` exits non-zero; compiled Java prints correct log scanning results

- [x] T015 [P] [US3] Write CheckpointRecovery.dfy module in `docs/verification/dafny/src/CheckpointRecovery.dfy` with: CheckpointEntry datatype (step: nat, token: nat, valid: bool), LastValidStep function scanning seq for max step among valid entries (returns 0 if none), contracts proving correctness and maximality, Main method exercising empty/valid/corrupted/mixed logs with printed output
- [x] T016 [US3] Verify CheckpointRecovery.dfy locally — `dafny verify` must exit 0 with 0 errors
- [x] T017 [P] [US3] Write CheckpointRecoveryBuggy.dfy in `docs/verification/dafny/src/CheckpointRecoveryBuggy.dfy` with LastValidStep ignoring validity flag while keeping postcondition that result is from a valid entry
- [x] T018 [US3] Verify CheckpointRecoveryBuggy.dfy locally — `dafny verify` must exit non-zero (contract violation detected)
- [x] T019 [US3] Translate and compile CheckpointRecovery.dfy to Java locally — run and verify printed output

**Checkpoint**: Checkpoint recovery module fully verified, mutation test effective, Java compilation works

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Documentation, CI validation, and cross-reference checks

- [x] T020 Update `docs/verification/QUICKSTART.md` with sections for all three new modules (verify, verify-buggy, compile+run instructions)
- [x] T021 Verify all 3 correct modules + 3 buggy variants work in the CI Docker image locally (full end-to-end with `xtrm0/dafny:4.11.0`)
- [x] T022 Run quickstart.md cross-reference check: verify FencingToken contracts match ADR-0014, TaskLifecycle transitions match ADR-0014 13-row table, CheckpointRecovery invariants match TLA+ spec
- [x] T023 Validate `.gitlab-ci.yml` YAML syntax
- [x] T024 Commit, push, and verify all CI jobs pass (dafny:verify, dafny:verify-buggy, dafny:compile-java)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 — BLOCKS all user stories (CI must be generalized before adding buggy variants)
- **User Stories (Phase 3-5)**: All depend on Phase 2 completion; can proceed in parallel with each other
- **Polish (Phase 6)**: Depends on all three user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: FencingToken — can start after Phase 2, no dependencies on other stories
- **User Story 2 (P2)**: TaskLifecycle — can start after Phase 2, no dependencies on other stories
- **User Story 3 (P3)**: CheckpointRecovery — can start after Phase 2, no dependencies on other stories

### Within Each User Story

- Write correct module → verify → write buggy variant → verify buggy → compile+run
- Correct module must verify before writing buggy variant (need working contracts to mutate)

### Parallel Opportunities

- T005 and T010 and T015 can run in parallel (different modules, different files)
- T007 and T012 and T017 can run in parallel (different buggy variants)
- All three user stories (Phases 3-5) can proceed in parallel after Phase 2

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup verification
2. Complete Phase 2: Generalize CI buggy job
3. Complete Phase 3: FencingToken (mandatory per ADR-0022)
4. **STOP and VALIDATE**: Verify FencingToken independently — this alone satisfies the mandatory Dafny policy
5. Push and verify CI passes

### Incremental Delivery

1. Setup + Foundational → CI ready
2. FencingToken → Verify + Compile + Run → Push (MVP — mandatory policy satisfied)
3. TaskLifecycle → Verify + Compile + Run → Push (recommended policy)
4. CheckpointRecovery → Verify + Compile + Run → Push (recommended policy)
5. Polish → QUICKSTART update, cross-reference validation, final CI check

---

## Notes

- Each module is self-contained — no cross-module imports
- Follow MonotonicCounter.dfy patterns from feature 017
- Use `function` (compiled) not `function method` (deprecated in Dafny 4.x) — see research.md R6
- Use `ghost function` for specification-only properties
- All modules must have Main methods that print output (established pattern)
- Commit after each completed user story phase
