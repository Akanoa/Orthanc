# Tasks: Formal Verification Tooling RFCs

**Input**: Design documents from `/specs/010-formal-verification-rfc/`
**Prerequisites**: plan.md (required), spec.md (required), research.md

**Tests**: Not applicable — this is a documentation-only feature. Verification is via the checklist in quickstart.md.

**Organization**: Tasks are grouped by user story. US1 produces the 7 individual tool RFCs. US2 produces the summary RFC. US3 enriches the summary with adoption costs.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

All deliverables are Markdown files in `docs/RFC/`.

---

## Phase 1: Setup

**Purpose**: No project initialization needed — RFC files are created directly. Phase 1 is empty.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: No foundational infrastructure needed. The tool RFCs can be written directly from research.md findings.

---

## Phase 3: User Story 1 - Evaluate Each Tool Independently (Priority: P1) MVP

**Goal**: Create 7 individual tool RFC documents, each self-contained and using an identical section structure.

**Independent Test**: Each tool RFC can be read in isolation. Verify all 6 evaluation dimensions (description, verification approach, strengths, weaknesses, learning curve, industry adoption) are present in each. Verify each includes the Orthanc protocol mapping table and adoption cost table.

### Implementation for User Story 1

All 7 tool RFCs are independent (different files, no cross-dependencies) and can be written in parallel.

- [x] T001 [P] [US1] Write TLA+ evaluation RFC in `docs/RFC/0009-formal-verification-tlaplus.md` using the per-tool RFC section template from plan.md and research findings from research.md Section 1 [FR-001, FR-002, FR-003, FR-004, FR-005, FR-006]
- [x] T002 [P] [US1] Write Coq evaluation RFC in `docs/RFC/0010-formal-verification-coq.md` using the per-tool RFC section template from plan.md and research findings from research.md Section 2 [FR-001, FR-002, FR-003, FR-004, FR-005, FR-006]
- [x] T003 [P] [US1] Write Alloy evaluation RFC in `docs/RFC/0011-formal-verification-alloy.md` using the per-tool RFC section template from plan.md and research findings from research.md Section 3 [FR-001, FR-002, FR-003, FR-004, FR-005, FR-006]
- [x] T004 [P] [US1] Write Isabelle/HOL evaluation RFC in `docs/RFC/0012-formal-verification-isabelle.md` using the per-tool RFC section template from plan.md and research findings from research.md Section 4 [FR-001, FR-002, FR-003, FR-004, FR-005, FR-006]
- [x] T005 [P] [US1] Write P (Microsoft) evaluation RFC in `docs/RFC/0013-formal-verification-p.md` using the per-tool RFC section template from plan.md and research findings from research.md Section 5 [FR-001, FR-002, FR-003, FR-004, FR-005, FR-006]
- [x] T006 [P] [US1] Write Spin/Promela evaluation RFC in `docs/RFC/0014-formal-verification-spin.md` using the per-tool RFC section template from plan.md and research findings from research.md Section 6 [FR-001, FR-002, FR-003, FR-004, FR-005, FR-006]
- [x] T007 [P] [US1] Write Dafny evaluation RFC in `docs/RFC/0015-formal-verification-dafny.md` using the per-tool RFC section template from plan.md and research findings from research.md Section 7 [FR-001, FR-002, FR-003, FR-004, FR-005, FR-006]

**Checkpoint**: All 7 tool RFCs exist with consistent structure. Each is self-contained and independently readable.

---

## Phase 4: User Story 2 - Compare Tools and Recommend (Priority: P1)

**Goal**: Create the summary RFC that aggregates findings into a comparison matrix and provides a clear recommendation.

**Independent Test**: The summary RFC contains a scored comparison matrix with 5+ dimensions, a protocol-to-tool mapping covering 5 protocols, and a primary recommendation with 3+ supporting arguments.

### Implementation for User Story 2

- [x] T008 [US2] Write the summary RFC in `docs/RFC/0016-formal-verification-summary.md` using the summary RFC structure from plan.md: context section, links to all 7 tool RFCs, scored comparison matrix (5+ dimensions with methodology), consolidated protocol-to-tool mapping, primary recommendation with 3+ supporting arguments, optional secondary recommendation, and multi-tool considerations [FR-008, FR-009, FR-010, FR-011, FR-012]

**Checkpoint**: Summary RFC exists and cross-references all 7 tool RFCs. Comparison matrix and recommendation are complete.

---

## Phase 5: User Story 3 - Adoption Strategy and Costs (Priority: P2)

**Goal**: Enrich the summary RFC with a detailed adoption strategy section including time-to-productivity, team prerequisites, and maintenance costs.

**Independent Test**: The summary RFC's adoption strategy section includes time ranges in weeks/months for each recommended tool, distinguishes specialist hiring vs. upskilling, and describes a phased rollout approach.

### Implementation for User Story 3

- [x] T009 [US3] Add adoption strategy section to `docs/RFC/0016-formal-verification-summary.md` with: time-to-productivity ranges for each recommended tool, team skill prerequisites, specialist hiring assessment, ongoing maintenance burden, and a phased rollout plan [SC-006]

**Checkpoint**: Summary RFC includes actionable adoption guidance with measurable time and cost estimates.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation across all 8 RFC documents.

- [x] T010 Verify all 7 tool RFCs use identical section structure by comparing heading sets across `docs/RFC/0009-formal-verification-tlaplus.md` through `docs/RFC/0015-formal-verification-dafny.md`
- [x] T011 Run the cross-reference link-check from `specs/010-formal-verification-rfc/quickstart.md` against all 8 RFC files in `docs/RFC/` and fix any broken links
- [x] T012 Re-read each RFC end-to-end to verify no jargon is used without definition (SC-007: self-contained for readers with no formal methods background)
- [x] T013 Run the full quickstart.md verification checklist against all deliverables

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: Empty — no setup needed.
- **Foundational (Phase 2)**: Empty — no foundation needed.
- **User Story 1 (Phase 3)**: No dependencies — can start immediately. All 7 tool RFCs are independent.
- **User Story 2 (Phase 4)**: Depends on User Story 1 (summary RFC references and aggregates tool RFC content).
- **User Story 3 (Phase 5)**: Depends on User Story 2 (adds a section to the summary RFC).
- **Polish (Phase 6)**: Depends on all user stories being complete.

### User Story Dependencies

- **User Story 1 (P1)**: No dependencies. All 7 tasks (T001-T007) are fully parallel.
- **User Story 2 (P1)**: Depends on US1 completion (needs tool RFC content to aggregate).
- **User Story 3 (P2)**: Depends on US2 completion (adds to the summary RFC).

### Within Each User Story

- **US1**: All 7 tool RFCs are independent — fully parallelizable.
- **US2**: Single task (T008) — no internal dependencies.
- **US3**: Single task (T009) — no internal dependencies.

### Parallel Opportunities

- T001 through T007 (all US1 tasks) are fully parallel — they write to 7 different files with no cross-dependencies. This is the highest-leverage parallelization opportunity.

---

## Parallel Example: User Story 1

```text
# All 7 tool RFCs can be written simultaneously:
Task T001: Write TLA+ RFC         → docs/RFC/0009-formal-verification-tlaplus.md
Task T002: Write Coq RFC          → docs/RFC/0010-formal-verification-coq.md
Task T003: Write Alloy RFC        → docs/RFC/0011-formal-verification-alloy.md
Task T004: Write Isabelle/HOL RFC → docs/RFC/0012-formal-verification-isabelle.md
Task T005: Write P RFC            → docs/RFC/0013-formal-verification-p.md
Task T006: Write Spin/Promela RFC → docs/RFC/0014-formal-verification-spin.md
Task T007: Write Dafny RFC        → docs/RFC/0015-formal-verification-dafny.md
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Write all 7 tool RFCs (T001-T007) in parallel
2. **STOP and VALIDATE**: Each RFC is self-contained and independently readable
3. The tool evaluations already provide value before the summary exists

### Incremental Delivery

1. User Story 1 → 7 tool RFCs ready for review (MVP)
2. User Story 2 → Summary RFC with comparison matrix and recommendation
3. User Story 3 → Adoption strategy enriches the summary
4. Polish → Full cross-RFC validation

### Parallel Strategy

All 7 tool RFCs (T001-T007) should be written in parallel — they are completely independent. After US1 completes, US2 and US3 are sequential (each builds on the previous).

---

## Notes

- All tasks are documentation (Markdown RFC files) — no code changes.
- [P] tasks target different files — safe for parallel execution.
- Each tool RFC follows the identical section template from plan.md for consistency.
- The research.md file contains the evaluation data for each tool — refer to it during implementation.
- Commit after each completed user story (one commit per story, or one per phase).
- Run the quickstart.md checklist after all edits to verify all success criteria.
