# Cross-Artifact Consistency Analysis: Uruk–AI Agent Interaction

**Feature Branch**: `006-uruk-ai-interaction`
**Date**: 2026-02-11
**Status**: Analysis complete — all findings resolved
**Artifacts Analyzed**: spec.md, plan.md, tasks.md, research.md, data-model.md, contracts/uruk_ai_interaction.proto, quickstart.md, checklists/requirements.md

---

## 1. Findings

### 1.1 Defects (must fix before implementation)

| ID | Severity | Artifact(s) | Finding | Resolution |
|----|----------|-------------|---------|------------|
| D-001 | **HIGH** | contracts/uruk_ai_interaction.proto | **Incorrect EVENT_TYPE value reference**: Comment stated "EVENT_TYPE_CONTEXT_WINDOW_APPLIED (value 17)" but the actual value in `uruk_observability.proto` is **14**. | **FIXED**: Corrected comment to reference value 14. Added explicit provenance comment citing `uruk_observability.proto` in 003-uruk-data-plane. |
| D-002 | **MEDIUM** | contracts/uruk_ai_interaction.proto | **Unexplained enum value gap**: UrukEventType jumped from 14 (base) to 18 (this extension). Values 15-17 were unaccounted for. | **FIXED**: Renumbered event types to start at 15, closing the gap. New values: CONTEXT_SUMMARIZED=15, STUCK_LOOP_DETECTED=16, TOKEN_QUOTA_EXHAUSTED=17, TASK_COMPLETE_INVOKED=18, SUMMARIZATION_FALLBACK=19. |
| D-003 | **LOW** | research.md § 6 (Stuck Loop Detection) | **Self-contradictory stuck loop example**: First example showed "valid call → invalid call → same invalid call → same invalid call" as triggering detection, but that's only 2 consecutive identical invalid calls (threshold is 3). | **FIXED**: Rewrote examples to be unambiguous. Trigger example: "invalid call A → same A → same A" (3 consecutive). Non-trigger example: "invalid A → valid B → invalid A → invalid A" (only 2 after reset). |

### 1.2 Inconsistencies (should fix)

| ID | Severity | Artifact(s) | Finding | Resolution |
|----|----------|-------------|---------|------------|
| I-001 | **MEDIUM** | contracts/uruk_ai_interaction.proto | **Ambiguous event detail field name**: `EVENT_TYPE_STUCK_LOOP_DETECTED` details JSON included `consecutive_count` which doesn't clarify it counts only invalid calls. | **FIXED**: Renamed to `consecutive_invalid_count` in the proto comment. |
| I-002 | **LOW** | quickstart.md | **Flowchart error/empty branch ambiguity**: The retry→fail path was visually ambiguous — "Fail step if retries exhausted" appeared to loop back to "Send to AI provider". | **FIXED**: Reworked the flowchart to show explicit "Retries left?" decision with Yes→retry (loops back) and No→FAIL STEP (exits loop). |
| I-003 | **LOW** | research.md § 2, tasks.md T010 | **`ai_complete` capability referenced but never defined or cross-referenced**: Research § 2 mentions "Uruk calls `ai_complete` capability" without saying where it comes from. | **FIXED**: Added cross-reference in research.md ("defined by the AI provider adapter trait in ADR-0009"). Updated T010 to explicitly require defining `ai_complete` as the built-in capability from ADR-0009. |

### 1.3 Ambiguities (consider clarifying)

| ID | Artifact(s) | Finding | Resolution |
|----|-------------|---------|------------|
| A-001 | spec.md FR-017 | **Token estimation method unspecified**: FR-017 says "calculate the total context size" without specifying estimation method. | Accepted as-is. Spec Assumptions section already says "Token counting is approximate." This is an implementation detail appropriate for the ADR to acknowledge and defer. |
| A-002 | spec.md US2 AS-1 vs. FR-008 | **Minor wording tension**: US2 AS-1 says "dispatches both" which could be read as parallel; FR-008 clarifies sequential. | Accepted as-is. FR-008 unambiguously specifies sequential dispatch. The acceptance scenario's "dispatches both" is shorthand for "dispatches both (sequentially)", and the FR takes precedence. |
| A-003 | spec.md FR-018 vs. research.md § 4 | **Prior summary not explicitly protected in spec**: Research § 4 step 3 protects the "most recent prior summary" but FR-018 only mentions "3 most recent working memory entries". | **FIXED**: Added FR-030 requiring the most recent prior summary to be preserved during summarization. Spec and research are now aligned. |

### 1.4 Recommendations (nice to have)

| ID | Artifact(s) | Recommendation | Resolution |
|----|-------------|----------------|------------|
| R-001 | spec.md | **Add an FR for summarization token accounting**: The Assumptions section says "The summarization AI call consumes tokens from the task's quota" but no FR required it. | **FIXED**: Added FR-031 requiring summarization AI call tokens to be accounted against the task's token quota. |
| R-002 | tasks.md | **T010 missing `ai_complete` cross-reference**: T010 didn't ask the writer to define or cross-reference the `ai_complete` capability origin. | **FIXED**: Updated T010 to include "Define the `ai_complete` capability as the built-in capability (from the AI provider adapter trait, ADR-0009)". |
| R-003 | contracts/uruk_ai_interaction.proto | **ConversationConfig.max_token_budget overlaps with TaskQuota**: Unclear whether this is a sub-quota or redundant. | **FIXED**: Updated the proto comment to explicitly state `max_token_budget` is a conversation-level sub-quota of the tree-wide `TaskQuota.token_budget`. Either limit terminates the conversation. |

---

## 2. Coverage Summary

### 2.1 Requirement → Task Traceability

| Requirement | Covered By Task(s) | Status |
|-------------|-------------------|--------|
| FR-001 (prompt assembly components) | T008 | Covered |
| FR-002 (system message content) | T008 | Covered |
| FR-003 (scoped context labeling) | T008 | Covered |
| FR-004 (tool definitions format) | T008 | Covered |
| FR-005 (grade-based scoping) | T008 | Covered |
| FR-006 (ReAct loop) | T010 | Covered |
| FR-007 (response classification) | T010 | Covered |
| FR-008 (sequential tool dispatch) | T010 | Covered |
| FR-009 (WM append for tool calls) | T010 | Covered |
| FR-010 (error returned to AI) | T010 | Covered |
| FR-011 (schema validation) | T019 | Covered |
| FR-012 (whitelist enforcement) | T019 | Covered |
| FR-013 (history reconstruction) | T012 | Covered |
| FR-014 (provider-agnostic format) | T009 | Covered |
| FR-015 (checkpoint resume) | T012 | Covered |
| FR-016 (child result incorporation) | T012 | Covered |
| FR-017 (context budget calculation) | T013 | Covered |
| FR-018 (summarization trigger) | T013 | Covered |
| FR-019 (priority ranking) | T014 | Covered |
| FR-020 (summarization AI call) | T015 | Covered |
| FR-021 (summary storage) | T015 | Covered |
| FR-022 (incremental summarization) | T016 | Covered |
| FR-023 (fallback truncation) | T017 | Covered |
| FR-024 (streaming support) | T018 | Covered |
| FR-025 (streaming tool-call buffering) | T018 | Covered |
| FR-026 (token quota enforcement) | T019 | Covered |
| FR-027 (stuck loop detection) | T019 | Covered |
| FR-028 (step timeout) | T019 | Covered |
| FR-029 (no max-turns limit) | T019 | Covered |
| FR-030 (prior summary protection) | T016 | Covered |
| FR-031 (summarization token accounting) | T019 | Covered |

**Coverage**: 31/31 functional requirements mapped to tasks (100%)

### 2.2 User Story → Task Traceability

| User Story | Task(s) | Status |
|------------|---------|--------|
| US1 (prompt assembly) | T007, T008, T009 | Covered |
| US2 (multi-turn ReAct) | T010, T011 | Covered |
| US3 (history reconstruction) | T012 | Covered |
| US4 (context summarization) | T013, T014, T015, T017 | Covered |
| US5 (streaming) | T018 | Covered |
| US6 (guardrails) | T019 | Covered |
| US7 (multi-round summarization) | T016 | Covered |

**Coverage**: 7/7 user stories mapped to tasks (100%)

### 2.3 Success Criteria → Design Traceability

| SC | Enabled By | Status |
|----|-----------|--------|
| SC-001 (10-turn coherence) | FR-013, FR-009, T010, T012 | Covered |
| SC-002 (post-summarization awareness) | FR-019, FR-020, FR-022, FR-030, T014, T015, T016 | Covered |
| SC-003 (cross-provider resume) | FR-014, FR-015, T009, T012 | Covered |
| SC-004 (50-turn context management) | FR-017, FR-018, FR-022, T013, T016 | Covered |
| SC-005 (guardrail responsiveness) | FR-026, FR-027, T019 | Covered |
| SC-006 (validation completeness) | FR-011, T019 | Covered |
| SC-007 (3-provider support) | FR-014, FR-024, T009, T018 | Covered |

**Coverage**: 7/7 success criteria traceable to design decisions and tasks (100%)

### 2.4 Edge Cases → Spec/Design Coverage

| Edge Case | Addressed In | Status |
|-----------|-------------|--------|
| Empty AI response | spec.md edge case #1, FR-010 | Covered |
| Non-whitelisted capability | spec.md edge case #2, FR-012 | Covered |
| Summarization call failure | spec.md edge case #3, FR-023, T017 | Covered |
| Oversized summary | spec.md edge case #4 | Covered |
| Step timeout | spec.md edge case #5, FR-028 | Covered |
| Repeated invalid tool calls | spec.md edge case #6, FR-027, T019 | Covered |
| Provider change on resume | spec.md edge case #7, FR-014, FR-015 | Covered |
| Budget threshold equality | spec.md edge case #8, FR-017 | Covered |

**Coverage**: 8/8 edge cases addressed (100%)

---

## 3. Constitution Alignment

| Principle | Assessment | Notes |
|-----------|-----------|-------|
| **I. Incremental Complexity** | PASS | No new abstractions beyond what's needed. Prompt assembler, conversation manager, and context summarizer are internal to the Uruk — no new services or infrastructure. `task_complete` is one new capability added to an existing registry. |
| **II. Contract-First Design** | PASS | Proto extension contract defined before implementation. All new messages (SummarizationConfig, ConversationConfig, ConversationTurnReport) and event types documented with field numbers and semantics. |
| **III. Security by Default** | PASS | Whitelist enforcement (FR-012), schema validation (FR-011), credentials via CapabilityContext (never persisted). No new attack surface. |
| **IV. Technology Agnosticism** | PASS | Provider-agnostic working memory format (FR-014). ConversationMessage stores logical content, not wire format. Adapter trait handles translation (ADR-0009). |
| **V. Distributed Resilience** | PASS | Full conversation reconstructable from checkpointed working memory (FR-015). Summary entries persisted like any other entry. Any Uruk on any node can resume. |

---

## 4. Contract Consistency

### 4.1 Field Number Audit

| Message | Base Fields | 005-node-comms | 006-uruk-ai-interaction | Conflict? |
|---------|-------------|----------------|------------------------|-----------|
| AssignTaskRequest | 1-16 | 17 | 18, 19 | No |
| StepCompletionReport | 1-5 | — | 6 | No |
| UrukEventType (enum) | 0-14 | — | 15-19 | No (contiguous) |

All field numbers and enum values are conflict-free and contiguous.

---

## 5. Cross-Artifact Consistency Matrix

| Check | Result | Notes |
|-------|--------|-------|
| spec.md ↔ research.md terminology | PASS | Consistent use of "task_complete", "ReAct loop", "provider-agnostic", "incremental summarization" |
| spec.md ↔ data-model.md entities | PASS | All entities in data-model.md trace to spec requirements |
| spec.md ↔ contracts field semantics | PASS | Proto messages match spec requirements (SummarizationConfig ↔ FR-017/FR-020, ConversationConfig ↔ FR-026/FR-027) |
| research.md ↔ data-model.md structures | PASS | ConversationMessage, ToolCallRecord, StuckLoopTracker, TaskCompleteResult all consistent |
| data-model.md ↔ contracts types | PASS | SummarizationConfig fields match between data-model.md and proto |
| tasks.md ↔ spec.md requirement coverage | PASS | All 31 FRs covered (see § 2.1) |
| tasks.md ↔ plan.md phase structure | PASS | Tasks organized by phases matching plan.md implementation strategy |
| quickstart.md ↔ all artifacts | PASS | Files table includes all artifacts; flowchart is unambiguous |
| plan.md constitution check ↔ spec.md | PASS | All 5 principles verified |
| checklists/requirements.md ↔ spec.md | PASS | All checklist items pass |

---

## 6. Summary

### Resolution Counts

| Category | Found | Resolved |
|----------|-------|----------|
| Defects (must fix) | 3 (1 HIGH, 1 MEDIUM, 1 LOW) | 3/3 |
| Inconsistencies (should fix) | 3 (1 MEDIUM, 2 LOW) | 3/3 |
| Ambiguities (consider) | 3 | 1 fixed (A-003 → FR-030), 2 accepted as-is |
| Recommendations | 3 | 3/3 |

### Overall Assessment

All findings have been resolved. The artifacts are **fully consistent and ready for ADR writing**.

### Changes Made

1. **contracts/uruk_ai_interaction.proto**: Corrected EVENT_TYPE_CONTEXT_WINDOW_APPLIED value (17→14), renumbered event types (18-22→15-19) to close enum gap, renamed `consecutive_count` to `consecutive_invalid_count`, clarified `max_token_budget` as sub-quota of `TaskQuota.token_budget`
2. **research.md**: Fixed stuck loop detection examples, added `ai_complete` cross-reference to ADR-0009
3. **spec.md**: Added FR-030 (prior summary protection during summarization), added FR-031 (summarization token accounting)
4. **tasks.md**: Updated T010 with `ai_complete` capability definition requirement, updated T023 with corrected event type numbers
5. **quickstart.md**: Clarified error/empty flowchart branch, added tasks.md to Files table

### Next Action

Proceed with `/speckit.implement` (T001-T029) — all artifacts are consistent and ready for ADR-0019 writing.
