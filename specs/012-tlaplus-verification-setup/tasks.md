# Tasks: TLA+ Verification Setup

**Input**: Design documents from `/specs/012-tlaplus-verification-setup/`
**Prerequisites**: plan.md (required), spec.md (required), research.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2)
- Include exact file paths in descriptions

## Phase 1: Setup

**Purpose**: Create directory structure and download toolchain

- [x] T001 Create verification directory structure per ADR-0022 layout: `docs/verification/tlaplus/` and `docs/verification/`
- [x] T002 Download `tla2tools.jar` from tlaplus/tlaplus GitHub releases and verify it runs (`java -jar tla2tools.jar --help`); document the version used

**Checkpoint**: Directory structure exists, TLC runs from command line

---

## Phase 2: User Story 1 - First TLA+ Specification (Priority: P1)

**Goal**: Write a token ring sample specification with safety/liveness properties and a buggy variant; verify both with TLC

**Independent Test**: Run TLC on the correct spec (all properties pass) and the buggy spec (counterexample trace produced)

### Implementation for User Story 1

- [x] T003 [US1] Write correct token ring PlusCal specification in `docs/verification/tlaplus/TokenRing.tla` with header comment (protocol name, purpose, bounded parameters, properties checked), 3-node token ring modeling token passing, safety invariant (at most one token holder), and liveness property (every node eventually holds token)
- [x] T004 [US1] Write TLC configuration for correct spec in `docs/verification/tlaplus/TokenRing.cfg` with SPECIFICATION, INVARIANT, and PROPERTY directives
- [x] T005 [US1] Run TLC on `TokenRing.tla` and verify all properties pass within 60 seconds; record number of states explored
- [x] T006 [US1] Write buggy token ring variant in `docs/verification/tlaplus/TokenRingBuggy.tla` with header comment; introduce token duplication defect (node sets own has_token to TRUE while also setting next node's has_token to TRUE)
- [x] T007 [US1] Write TLC configuration for buggy spec in `docs/verification/tlaplus/TokenRingBuggy.cfg` with same invariant as correct spec
- [x] T008 [US1] Run TLC on `TokenRingBuggy.tla` and verify it produces a counterexample trace showing the safety invariant violation; confirm trace is readable (state variable values visible at each step)

**Checkpoint**: Both specs verified — correct passes, buggy produces counterexample

---

## Phase 3: User Story 2 - Repository Integration (Priority: P2)

**Goal**: Establish repository conventions and contributor documentation

**Independent Test**: A new contributor can find specs, understand conventions, and run TLC by following docs alone

### Implementation for User Story 2

- [x] T009 [US2] Write `docs/verification/tlaplus/README.md` documenting: directory purpose, file naming conventions (`<Protocol>.tla` + `<Protocol>.cfg`), header comment format, how to run TLC from command line, link to ADR-0022
- [x] T010 [US2] Write `docs/verification/QUICKSTART.md` covering: JVM prerequisite check, `tla2tools.jar` download instructions, VS Code extension installation (optional), step-by-step walkthrough running TLC on `TokenRing.tla` (pass case), step-by-step walkthrough running TLC on `TokenRingBuggy.tla` (counterexample case), how to read TLC output, how to read a counterexample trace, brief token ring protocol explanation, links to learning resources (learntla.com, Lamport video course, Specifying Systems textbook), edge case: adjusting bounded parameters if TLC exhausts memory

**Checkpoint**: Documentation complete — a new contributor can follow QUICKSTART.md end-to-end

---

## Phase 4: Polish & Cross-Cutting Concerns

**Purpose**: Validation and cleanup

- [x] T011 [P] Verify all `.tla` files have correct header comments per FR-006 (protocol name, purpose, bounded parameters, properties checked)
- [x] T012 [P] Verify all file paths referenced in `QUICKSTART.md` and `README.md` match actual file locations in the repository
- [x] T013 Run quickstart.md validation checklist from `specs/012-tlaplus-verification-setup/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **User Story 1 (Phase 2)**: Depends on Phase 1 (directory + toolchain)
- **User Story 2 (Phase 3)**: Depends on Phase 2 (specs must exist before documenting them)
- **Polish (Phase 4)**: Depends on all previous phases

### Within Each Phase

- T001 → T002 (directory before toolchain verification)
- T003 → T004 → T005 (write spec, write config, run TLC)
- T006 → T007 → T008 (write buggy spec, write config, run TLC)
- T003-T005 and T006-T008 can run in parallel (different files)
- T009 and T010 can run in parallel (different files)
- T011 and T012 can run in parallel (different validation targets)

### Parallel Opportunities

```text
# After Phase 1, launch both spec chains in parallel:
Chain A: T003 → T004 → T005 (correct spec)
Chain B: T006 → T007 → T008 (buggy spec)

# After Phase 2, launch both docs in parallel:
T009 (README.md) | T010 (QUICKSTART.md)

# Phase 4 polish:
T011 | T012 (then T013 after both)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (directory + toolchain)
2. Complete Phase 2: User Story 1 (token ring specs + TLC verification)
3. **STOP and VALIDATE**: TLC passes on correct spec, fails on buggy spec
4. This alone delivers the core experimentation value

### Incremental Delivery

1. Phase 1 → Toolchain ready
2. Phase 2 → Sample specs verified (MVP!)
3. Phase 3 → Documentation for other contributors
4. Phase 4 → Polish and validation
