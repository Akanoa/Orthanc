# Tasks: Formal Verification Tooling ADR

**Input**: Design documents from `/specs/011-formal-verification-adr/`
**Prerequisites**: plan.md (required), spec.md (required), research.md

**Tests**: Not applicable — this is a documentation-only feature. Verification is via the checklist in quickstart.md.

**Organization**: Tasks are grouped by user story. US1 and US2 produce the ADR content. US3 enriches it with integration architecture details.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

All deliverables are Markdown files in `docs/ADR/`.

---

## Phase 1: Setup

**Purpose**: No project initialization needed — ADR file is created directly. Phase 1 is empty.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: No foundational infrastructure needed. The ADR can be written directly from the RFC findings and plan.md.

---

## Phase 3: User Story 1 — Ratify Formal Verification Tooling Decision (Priority: P1) MVP

**Goal**: Write ADR-0022 with the Context and Decision sections, formally adopting TLA+ as primary and Dafny as secondary verification tools.

**Independent Test**: ADR-0022 exists at `docs/ADR/0022-formal-verification-tooling.md`, follows the established ADR format, contains Context and Decision sections, and references the RFC evaluation series (RFC-0009 through RFC-0016).

### Implementation for User Story 1

- [x] T001 [US1] Write ADR-0022 Context section in `docs/ADR/0022-formal-verification-tooling.md`: header (Status: Accepted, Date, Feature: 011-formal-verification-adr, Depends on: ADR-0013, ADR-0014, ADR-0020), motivation for formal verification, summary of the RFC evaluation process (7 tools evaluated, RFC-0009 through RFC-0016), the 5 protocols requiring verification with their key correctness properties [FR-001, FR-002, FR-003, FR-010]
- [x] T002 [US1] Write ADR-0022 Decision section — Tool Selection subsection: TLA+ as primary (model checking for protocol design, 5 supporting arguments from RFC-0016), Dafny as secondary (verification-aware implementation, 4 supporting arguments from RFC-0016), Alloy as optional complementary tool (design exploration, not mandated) [FR-001, FR-002]

**Checkpoint**: ADR-0022 exists with Context and Decision/Tool Selection. The core decision is documented.

---

## Phase 4: User Story 2 — Establish Verification Policies (Priority: P1)

**Goal**: Add verification policies, repository layout, and update discipline to the Decision section.

**Independent Test**: The ADR contains a verification policy table mapping all 5 protocols to mandatory/recommended requirements for both TLA+ and Dafny, specifies repository paths for verification artifacts, and defines the verification update policy.

### Implementation for User Story 2

- [x] T003 [US2] Write ADR-0022 Decision section — Verification Policies subsection in `docs/ADR/0022-formal-verification-tooling.md`: policy table mapping each of the 5 protocols (task lifecycle, fencing tokens, checkpoint recovery, human interaction, escalation chains) to their TLA+ and Dafny requirements (mandatory/recommended/optional), using the policy framework from plan.md [FR-004, FR-005]
- [x] T004 [US2] Write ADR-0022 Decision section — Repository Layout subsection in `docs/ADR/0022-formal-verification-tooling.md`: TLA+ specs at `docs/verification/tlaplus/`, Dafny modules at `verification/dafny/src/`, build integration notes [FR-006]
- [x] T005 [US2] Write ADR-0022 Decision section — Verification Update Policy subsection in `docs/ADR/0022-formal-verification-tooling.md`: rules for updating TLA+ specs when protocol ADRs are amended, TLC re-verification requirement, Dafny module re-verification requirement [FR-009]

**Checkpoint**: ADR-0022 Decision section is complete with tool selection, policies, layout, and update discipline.

---

## Phase 5: User Story 3 — Document Integration Architecture (Priority: P2)

**Goal**: Add integration architecture, Consequences, Alternatives Considered, and Constitution Compliance sections.

**Independent Test**: The ADR describes the Dafny → Java → JVM integration path, the Rust gRPC delegation strategy, lists positive/negative/neutral consequences, references all 7 rejected tools with reasons, and includes a constitution compliance assessment.

### Implementation for User Story 3

- [x] T006 [US3] Write ADR-0022 Decision section — Integration Architecture subsection in `docs/ADR/0022-formal-verification-tooling.md`: Dafny → Java → JVM interop for Scala control plane, Rust node agent delegation via gRPC, proto contracts as verification boundaries, explicit rejection of Dafny → C → Rust FFI [FR-007, FR-008]
- [x] T007 [US3] Write ADR-0022 Consequences section in `docs/ADR/0022-formal-verification-tooling.md`: Positive (design-time bug detection, mathematical correctness, CI-integrated verification), Negative (learning investment, maintenance overhead, spec-code synchronization for TLA+), Neutral (no impact on Rust agents, Alloy left optional)
- [x] T008 [US3] Write ADR-0022 Alternatives Considered section in `docs/ADR/0022-formal-verification-tooling.md`: reference RFC-0010 through RFC-0014 for the 5 rejected/not-recommended tools (Coq, Alloy as primary, Isabelle, P, Spin) with concise reasons for rejection
- [x] T009 [US3] Write ADR-0022 Constitution Compliance section in `docs/ADR/0022-formal-verification-tooling.md`: assess all 5 constitutional principles (Incremental Complexity, Contract-First Design, Security by Default, Technology Agnosticism, Distributed Resilience) with pass/fail status

**Checkpoint**: ADR-0022 is complete with all required sections.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation and cross-references.

- [x] T010 Update `docs/ADR/README.md` to include ADR-0022 in the listing
- [x] T011 Run the full quickstart.md verification checklist from `specs/011-formal-verification-adr/quickstart.md` against `docs/ADR/0022-formal-verification-tooling.md`
- [x] T012 Re-read ADR-0022 end-to-end for self-containedness (SC-005): a reader should understand the decision without reading the full RFC series

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: Empty — no setup needed.
- **Foundational (Phase 2)**: Empty — no foundation needed.
- **User Story 1 (Phase 3)**: No dependencies — can start immediately. Creates the ADR file with Context and Decision/Tool Selection.
- **User Story 2 (Phase 4)**: Depends on US1 (adds subsections to the Decision section in the same file).
- **User Story 3 (Phase 5)**: Depends on US2 (adds remaining sections after Decision).
- **Polish (Phase 6)**: Depends on all user stories being complete.

### User Story Dependencies

- **User Story 1 (P1)**: No dependencies. Creates the file and writes the first two sections.
- **User Story 2 (P1)**: Depends on US1 (appends to the Decision section).
- **User Story 3 (P2)**: Depends on US2 (adds Consequences, Alternatives, Constitution Compliance after Decision).

### Within Each User Story

- US1: T001 creates the file, T002 adds to it → sequential.
- US2: T003, T004, T005 add subsections to Decision → sequential (same file).
- US3: T006 through T009 add successive sections → sequential (same file).

### Parallel Opportunities

- Limited parallelism since all tasks target the same file (`docs/ADR/0022-formal-verification-tooling.md`).
- T010 (README update) could run in parallel with T011-T012 (different file).

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Write Context and Decision/Tool Selection (T001-T002)
2. **STOP and VALIDATE**: The core decision is documented and readable
3. The ADR already provides value as a ratified tool selection

### Incremental Delivery

1. User Story 1 → Core decision documented (MVP)
2. User Story 2 → Verification policies and repository layout added
3. User Story 3 → Integration architecture, consequences, alternatives, constitution compliance
4. Polish → README update and full verification

### Sequential Execution

All tasks are sequential (single target file). Expected total effort: one implementation session.

---

## Notes

- All tasks are documentation (single Markdown ADR file) — no code changes.
- Tasks are sequential because they all target the same file.
- The ADR must reference RFC-0009 through RFC-0016 but should be self-contained.
- Commit after each completed user story (one commit per story, or one at the end).
- Run the quickstart.md checklist after all edits to verify all success criteria.
