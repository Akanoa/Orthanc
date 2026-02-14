# Tasks: ADR Meta-Analysis Remediation

**Input**: Design documents from `/specs/009-adr-remediation/`
**Prerequisites**: plan.md (required), spec.md (required), research.md

**Tests**: Not applicable -- this is a documentation-only remediation. Verification is via the checklist in quickstart.md.

**Organization**: Tasks are grouped by user story to enable independent implementation and review of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

All changes target Markdown files under `docs/ADR/`.

---

## Phase 1: Setup

**Purpose**: No project initialization needed -- this is a documentation remediation on existing files. Phase 1 is empty.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Fix the broken link and add supersession metadata. These are mechanical fixes that must be correct before substantive content changes reference them.

- [x] T001 Fix broken link from `0002-rust-node-agents.md` to `0002-primary-languages.md` in `docs/ADR/0013-uruk-execution-model.md` (line 11) [FR-013]
- [x] T002 [P] Add `**Superseded by** (partial): ADR-0019 (completion signaling — §ReAct Loop steps 2 and 6)` to header of `docs/ADR/0015-capability-model.md` [FR-014]
- [x] T003 [P] Add `**Supersedes** (partial): ADR-0015 (completion signaling — §ReAct Loop steps 2 and 6)` to header of `docs/ADR/0019-uruk-ai-interaction.md` after the `Depends on` line [FR-014]

**Checkpoint**: All internal links resolve. Supersession metadata is in place.

---

## Phase 3: User Story 1 - Resolve Core Runtime Conflicts (Priority: P1) MVP

**Goal**: Make the Uruk lifecycle model and task completion protocol consistent across all ADRs.

**Independent Test**: Read ADR-0013, ADR-0014, ADR-0015, ADR-0018, ADR-0019, ADR-0021 and confirm all sections describe the same lifecycle and completion semantics with no contradictions.

### Implementation for User Story 1

#### Dual-Mode Lifecycle (ADR-0013)

- [x] T004 [US1] Update the "Stateless Worker" introduction (~lines 30-39) in `docs/ADR/0013-uruk-execution-model.md` to qualify that executor Uruks exit after task completion while organizer Uruks remain active and receive subsequent assignments [FR-001]
- [x] T005 [US1] Clarify line 88 in `docs/ADR/0013-uruk-execution-model.md` to distinguish organizer Uruks (long-lived, persist across task assignments) from executor Uruks (task-scoped, exit on completion) [FR-001]
- [x] T006 [US1] Update the Uruk Lifecycle section (~lines 95-123) in `docs/ADR/0013-uruk-execution-model.md` to describe two lifecycle modes: executor (Spawn→Execute→Complete→Exit) and organizer (Spawn→Execute→Complete→Idle→Execute→...→Decommission) [FR-001]
- [x] T007 [US1] Clarify concurrency bounding (~lines 259-264) in `docs/ADR/0013-uruk-execution-model.md`: executor Uruks release Semaphore permit on task exit; organizer Uruks hold permit for full session lifetime, released only on decommission or crash [FR-001]

#### Checkpoint/Redistribution Semantics (ADR-0014)

- [x] T008 [US1] Qualify "Uruks are stateless between tasks" (line 33) in `docs/ADR/0014-task-state-and-working-memory.md` to apply only to executor Uruks; organizer Uruks retain workspace and Uruk-level context but task-specific working memory remains per-task [FR-002]
- [x] T009 [US1] Add a note in the redistribution section (~lines 419-457) of `docs/ADR/0014-task-state-and-working-memory.md` clarifying that organizer Uruk task redistribution follows the same checkpoint-based model; organizer-specific state (workspace, local clone) is reconstructed, not transferred [FR-002]

#### Routing Table (ADR-0018)

- [x] T010 [US1] Update routing table lifecycle (~lines 49-61) in `docs/ADR/0018-node-comms.md` to describe that for organizer Uruks, routing entries are updated (old task entry removed, new task entry created pointing to same signal channel) rather than created/removed per Uruk lifecycle [FR-003]

#### Lifecycle Reference (ADR-0021)

- [x] T011 [US1] Replace the independent lifecycle definition (~lines 85-87) in `docs/ADR/0021-agent-git-interaction.md` with a reference to ADR-0013's dual-mode lifecycle [FR-004]
- [x] T012 [US1] Update FileScope per-task text (~lines 350-353) in `docs/ADR/0021-agent-git-interaction.md` to reference ADR-0013 for the dual-mode lifecycle rather than defining it locally [FR-004]

#### Completion Signaling (ADR-0015)

- [x] T013 [US1] Update ReAct Loop Step 2 (~lines 191-195) in `docs/ADR/0015-capability-model.md`: change "(b) A final text response (signaling completion)" to "(b) A text-only response (no tool calls)" with a note that text-only responses do not signal task completion (see ADR-0019) [FR-005]
- [x] T014 [US1] Update ReAct Loop Step 6 (~lines 209-215) in `docs/ADR/0015-capability-model.md`: change "If the AI signaled completion (final text response): done" to "If the AI signaled completion via `task_complete` tool (ADR-0019): done" [FR-005]
- [x] T015 [US1] Update Structural Template Constraints (~lines 262-265) in `docs/ADR/0015-capability-model.md`: qualify "specific output patterns that signal completion" to clarify they trigger guardrail actions only, not task completion; task completion is exclusively via `task_complete` (ADR-0019) [FR-005]

**Checkpoint**: Uruk lifecycle and completion signaling are now consistent across ADR-0013/0014/0015/0018/0019/0021. No contradictions remain for these two core runtime behaviors.

---

## Phase 4: User Story 2 - Resolve Security Policy Conflicts (Priority: P1)

**Goal**: Make tag protection policy consistent between ADR-0012 and ADR-0021.

**Independent Test**: Read ADR-0012 and ADR-0021 and confirm tag protection policy is stated identically, with ADR-0012 as canonical source.

### Implementation for User Story 2

- [x] T016 [US2] Extend validation rules (~lines 122-124) in `docs/ADR/0012-communication-channels.md`: change `operation = merge` to `operation ∈ {merge, tag}` so that `human_approved = true` is enforced for both merge and tag operations on protected branches [FR-016]
- [x] T017 [US2] Replace tag exemption text (~lines 567-573) in `docs/ADR/0021-agent-git-interaction.md`: change "are not subject to branch protection rules (they are metadata, not branch modifications)" to "On protected branches, tag creation requires `human_approved = true` per the branch protection policy in ADR-0012" [FR-007]

**Checkpoint**: Tag protection policy is consistent across ADR-0012 and ADR-0021. ADR-0012 is the canonical source, ADR-0021 references it.

---

## Phase 5: User Story 3 - Resolve Human Interaction Redistribution Semantics (Priority: P1)

**Goal**: Make ADR-0020 internally consistent on how pending human interaction requests behave during task redistribution.

**Independent Test**: Read ADR-0020 and confirm crash recovery, fencing validation, and consequences sections all describe fencing token rebinding consistently.

### Implementation for User Story 3

- [x] T018 [US3] Add a "Fencing Token Rebinding" subsection in `docs/ADR/0020-human-workflow-interaction.md` (near the fencing validation section) describing the rebinding step: during redistribution, control plane updates `interaction.fencing_token` to match `task.current_fencing_token` for all pending InteractionRequests [FR-008]
- [x] T019 [US3] Update crash recovery text (~lines 200-205) in `docs/ADR/0020-human-workflow-interaction.md` to reference the new fencing token rebinding subsection [FR-008]
- [x] T020 [US3] Update fencing validation step 1 (~lines 344-349) in `docs/ADR/0020-human-workflow-interaction.md` to note that after rebinding, rebound requests pass the token match check (no unconditional rejection) [FR-008]
- [x] T021 [US3] Update consequences text (~lines 649-652) in `docs/ADR/0020-human-workflow-interaction.md`: replace "human's response is rejected (fencing token mismatch)" with "pending interaction requests are rebound to the new fencing token during redistribution, so valid human responses are preserved" [FR-008]

**Checkpoint**: ADR-0020 is internally consistent on redistribution behavior. Crash recovery, fencing validation, and consequences all describe the same rebinding semantics.

---

## Phase 6: User Story 4 - Resolve Ambiguities and Open Questions (Priority: P2)

**Goal**: Clarify the four identified ambiguities so implementers have unambiguous guidance.

**Independent Test**: Read each affected ADR and confirm the ambiguous sections have explicit, unambiguous statements.

### Implementation for User Story 4

- [x] T022 [P] [US4] Clarify branch creation gating (~lines 531-533) in `docs/ADR/0021-agent-git-interaction.md`: state that `git_branch` capability is available to any role with the `create_branch` permission per ADR-0011 (Developer, Merge Master, Architect), not limited to organizer roles [FR-009]
- [x] T023 [P] [US4] Add explicit guidance near cancellation/local state section (~lines 745-748) in `docs/ADR/0021-agent-git-interaction.md`: on task reassignment, uncommitted local git state is discarded; new Uruk reconstructs workspace from remote state and last checkpoint, consistent with ADR-0014 [FR-010]
- [x] T024 [P] [US4] Add clarifying note after WaitReason enum table (~lines 185-187) in `docs/ADR/0020-human-workflow-interaction.md`: `WAIT_REASON_UNSPECIFIED` covers AI-response waiting and other pre-existing causes; new values added only when routing/display/escalation needs to distinguish the cause [FR-011]
- [x] T025 [P] [US4] Add directive deduplication note to intervention handling (~lines 580-585) in `docs/ADR/0020-human-workflow-interaction.md`: Uruk checks `applied_directives` set (ADR-0018) before recording WorkingMemoryEntry; duplicate `directive_id` is silently dropped [FR-012]

**Checkpoint**: All four ambiguities from meta-analysis report 02 are resolved with explicit text in the relevant ADRs.

---

## Phase 7: User Story 5 - Fix Document Governance and Reference Hygiene (Priority: P3)

**Goal**: Ensure ADR corpus is navigable, self-consistent, and has a pre-merge checklist to prevent future inconsistencies.

**Independent Test**: Run the link-check script from quickstart.md and verify all links resolve. Check README for pre-merge checklist.

### Implementation for User Story 5

- [x] T026 [US5] Add "ADR Pre-Merge Checklist" section to `docs/ADR/README.md` with 4 items: cross-reference validation, policy-table-vs-rule consistency, supersession declaration, proto enum conflict check [FR-015]

**Checkpoint**: ADR README has a pre-merge checklist. All governance hygiene items from meta-analysis report 03 are addressed.

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: Final validation across all modified ADRs.

- [x] T027 Run the cross-reference link-check script from `specs/009-adr-remediation/quickstart.md` against all files in `docs/ADR/` and fix any remaining broken links
- [x] T028 Re-read each modified ADR (0012, 0013, 0014, 0015, 0018, 0019, 0020, 0021) end-to-end to verify no new contradictions were introduced by the edits
- [x] T029 Verify the verification checklist in `specs/009-adr-remediation/quickstart.md` passes all items

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: Empty -- no setup needed.
- **Foundational (Phase 2)**: No dependencies -- can start immediately. Fixes broken link and adds metadata that later phases reference.
- **User Story 1 (Phase 3)**: Depends on Phase 2 (supersession metadata must be in place before ADR-0015/0019 content changes).
- **User Story 2 (Phase 4)**: Depends on Phase 2 only. Independent of User Story 1.
- **User Story 3 (Phase 5)**: Depends on Phase 2 only. Independent of User Stories 1 and 2.
- **User Story 4 (Phase 6)**: Depends on Phase 2 only. Independent of User Stories 1-3. Some tasks touch ADR-0020 and ADR-0021 which are also modified in US1-US3, but the edits target different sections.
- **User Story 5 (Phase 7)**: Depends on Phase 2 only. Independent of other stories.
- **Polish (Phase 8)**: Depends on all user stories being complete.

### User Story Dependencies

- **User Story 1 (P1)**: Can start after Phase 2. No dependencies on other stories.
- **User Story 2 (P1)**: Can start after Phase 2. No dependencies on other stories.
- **User Story 3 (P1)**: Can start after Phase 2. No dependencies on other stories.
- **User Story 4 (P2)**: Can start after Phase 2. Some tasks touch files also modified by US1/US3 but in different sections -- can proceed in parallel with care.
- **User Story 5 (P3)**: Can start after Phase 2. Independent of all other stories.

### Within Each User Story

- ADR-0013 changes (T004-T007) should be applied before ADR-0021 reference changes (T011-T012) within US1.
- ADR-0020 rebinding subsection (T018) should be written before the reference updates (T019-T021) within US3.

### Parallel Opportunities

- T002 and T003 (supersession metadata) can run in parallel.
- US2, US3, US4, US5 can all start in parallel after Phase 2 completes.
- T022, T023, T024, T025 (all US4 tasks) can run in parallel -- they edit different sections of different files.

---

## Parallel Example: User Story 4

```text
# All US4 tasks touch different sections of different files -- fully parallelizable:
Task T022: Clarify branch creation gating in docs/ADR/0021-agent-git-interaction.md (~line 531)
Task T023: Add stateless recovery note in docs/ADR/0021-agent-git-interaction.md (~line 745)
Task T024: Add WaitReason clarifying note in docs/ADR/0020-human-workflow-interaction.md (~line 185)
Task T025: Add directive dedup note in docs/ADR/0020-human-workflow-interaction.md (~line 580)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 2: Foundational (broken link + supersession metadata)
2. Complete Phase 3: User Story 1 (lifecycle + completion signaling)
3. **STOP and VALIDATE**: Read ADR-0013/0014/0015/0018/0019/0021 for consistency
4. The core runtime behavior is now documented without contradictions

### Incremental Delivery

1. Phase 2 → Foundation ready
2. User Story 1 → Core runtime conflicts resolved (MVP)
3. User Story 2 → Security policy conflicts resolved
4. User Story 3 → Redistribution semantics resolved
5. User Story 4 → Ambiguities resolved
6. User Story 5 → Governance hygiene fixed
7. Phase 8 → Full cross-ADR validation

### Parallel Strategy

After Phase 2 completes, all 5 user stories can proceed in parallel since they target different sections (with minor overlap on ADR-0020 and ADR-0021, resolvable by coordinating edit sections).

---

## Notes

- All tasks are documentation edits to existing Markdown files -- no code changes.
- [P] tasks target different sections of different files -- safe for parallel editing.
- Each user story resolves a specific class of issue from the meta-analysis reports.
- Commit after each completed user story (one commit per story, or one per phase).
- The research.md file contains the exact text changes for each task -- refer to it during implementation.
- Run the link-check script after all edits to verify SC-002 (zero broken links).
