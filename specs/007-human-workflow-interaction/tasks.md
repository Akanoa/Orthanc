# Tasks: Human-Workflow Interaction — ADR and Contract Finalization

**Input**: Design documents from `/specs/007-human-workflow-interaction/`
**Prerequisites**: plan.md (complete), spec.md (complete), research.md (complete), data-model.md (complete), contracts/ (complete)

**Organization**: Tasks are grouped by user story (mapped to ADR sections) to enable independent writing and review of each section. The deliverable is Architecture Decision Record ADR-0020, the `orthanc.interaction.v1` proto contract, extensions to existing `orthanc.uruk.v1` contracts, and an updated ADR index — not application code.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Path Conventions

- ADR: `docs/ADR/0020-human-workflow-interaction.md`
- Contracts (design-phase): `specs/007-human-workflow-interaction/contracts/interaction.proto`
- Canonical proto (promoted during implementation): `proto/orthanc/interaction/v1/interaction.proto`
- Index: `docs/ADR/README.md`

---

## Phase 1: Setup

**Purpose**: Verify ADR numbering, review existing contracts, and prepare the ADR file

- [x] T001 Verify existing ADR numbering in `docs/ADR/` — confirm 0019 is the highest accepted ADR and 0020 is the next available number
- [x] T002 [P] Review existing Uruk contracts in `proto/orthanc/uruk/v1/uruk_task.proto` — confirm understanding of TaskStatus enum (TASK_STATUS_WAITING), WorkingMemoryEntryType enum (highest value ENTRY_TYPE_STATUS_UPDATE=9), and the checkpoint/fencing token model that the interaction lifecycle builds upon
- [x] T003 [P] Review existing observability contracts in `proto/orthanc/uruk/v1/uruk_observability.proto` — confirm understanding of DirectiveType enum (highest value DIRECTIVE_UNENROLL_PROJECT=4), UrukEventType enum (highest base value EVENT_TYPE_CONTEXT_WINDOW_APPLIED=14, with 006-uruk-ai-interaction extensions up to 19), and the Directive message structure being extended for intervention
- [x] T004 [P] Review the 006-uruk-ai-interaction extension contract in `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto` — confirm the documentation-only extension pattern and verify EVENT_TYPE values 15-19 are claimed, so this feature starts at 20

**Checkpoint**: ADR numbering confirmed, base contracts understood, extension numbering verified. ADR writing can begin.

---

## Phase 2: Foundational (Cross-Reference Preparation)

**Purpose**: Lock down shared vocabulary and cross-references. Verify data model and proto contract consistency before writing the ADR.

**CRITICAL**: The ADR references entities from data-model.md and messages from interaction.proto. Consistency must be verified first.

- [x] T005 Review and verify entity consistency between `specs/007-human-workflow-interaction/data-model.md` and `specs/007-human-workflow-interaction/contracts/interaction.proto` — confirm all field names, types, enum values, and lifecycle states match between the two artifacts. Specifically: InteractionRequest fields, InteractionStatus enum values (PENDING=1, ACKNOWLEDGED=2, RESOLVED=3, ESCALATED=4, EXPIRED=5), InteractionType values, ApproverTarget oneof variants, and TimeoutAction values
- [x] T006 Review and verify proto field number safety in `specs/007-human-workflow-interaction/contracts/interaction.proto` — confirm no conflicts with existing proto packages, verify the new `orthanc.interaction.v1` package name does not collide with existing packages (enrollment.v1, uruk.v1, node.v1), and confirm documented extensions to uruk.v1 use correct field numbers (WaitReason enum is new, ENTRY_TYPE_HUMAN_DECISION=10 follows ENTRY_TYPE_STATUS_UPDATE=9, DIRECTIVE_HUMAN_INTERVENTION=5 follows DIRECTIVE_UNENROLL_PROJECT=4, EVENT_TYPE values 20-23 follow 19)
- [x] T007 Create a cross-reference map (working document) listing which ADR-0020 sections reference which existing ADRs — specifically: ADR-0012 (dual-channel communication/correlation IDs), ADR-0013 (Uruk execution model/select! loop/signals), ADR-0014 (task state machine/fencing tokens/checkpointing/WAITING state), ADR-0018 (directive delivery mechanism/heartbeat responses), ADR-0019 (working memory entry types/event types/ReAct loop)

**Checkpoint**: Data model and contracts verified consistent, cross-references mapped. ADR writing can begin.

---

## Phase 3: ADR-0020 Core — Authorization Gates (US1) 🎯 MVP

**Goal**: Define how agents request human authorization for restricted operations, how the control plane routes and manages requests, and how the Uruk pauses and resumes around human decisions. This is the foundational interaction pattern that US2-US4 build upon.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand the full authorization flow — from agent encountering a restricted operation, through InteractionRequest creation, routing, human decision, fencing token validation, to Uruk resumption — without reading the clarification, review, or intervention sections.

### Implementation

- [x] T008 [US1] Write ADR-0020 Context section in `docs/ADR/0020-human-workflow-interaction.md` — describe the gap: ADRs 0011-0019 define autonomous agent workflows, but do not specify when and how humans intervene. Protected branch merges (ADR-0012) are mentioned as requiring human approval, but no protocol exists for structured approval requests, routing, escalation, or audit. This ADR fills that gap by defining the human-workflow interaction model. Reference the existing dual-channel architecture (ADR-0012), task state machine (ADR-0014), and directive mechanism (ADR-0018)
- [x] T009 [US1] Write the Interaction Request Entity and Lifecycle subsection within ADR-0020 Decision — document the InteractionRequest entity (all fields from data-model.md), the 5-state lifecycle (PENDING → ACKNOWLEDGED → RESOLVED / ESCALATED → EXPIRED), the state transition table with triggers, and the InteractionAuditEntry that records each transition. Reference research.md section 3 (Lifecycle State Machine) and spec FR-014
- [x] T010 [US1] Write the Task State Integration subsection within ADR-0020 Decision — document how the Uruk creates an InteractionRequest via `InteractionService.RequestInteraction()`, checkpoints its state, transitions to TASK_STATUS_WAITING with WAIT_REASON_HUMAN_INTERACTION, and enters the `select!` loop waiting for `UrukSignal::InteractionResponse`. Document the new WaitReason enum and ENTRY_TYPE_HUMAN_DECISION working memory entry type. Reference research.md section 1 (Task State Machine Integration) and spec FR-003, FR-009
- [x] T011 [US1] Write the Authorization Policy and Routing subsection within ADR-0020 Decision — document the AuthorizationPolicy entity (rules with operation patterns, approver targets, timeout actions), the PolicyRule matching algorithm (first match wins), and the ApproverTarget resolution (UserRef → direct delivery, GroupRef → broadcast with first-response-wins semantics, EscalationChainRef → start at level 0). Reference research.md section 2 (Routing and Escalation) and spec FR-002, FR-013
- [x] T012 [US1] Write the Escalation Chain subsection within ADR-0020 Decision — document the EscalationChain entity (levels with approvers and timeouts), the control-plane-owned escalation timer mechanism (periodic scan of pending requests), the acknowledge-resets-timer configuration, and the exhausted_action behavior (EXPIRE or SUSPEND). Reference research.md section 2 and spec FR-006, FR-010
- [x] T013 [US1] Write the Fencing Token Validation subsection within ADR-0020 Decision — document the 3-step validation on every human response: (1) fencing token match, (2) interaction status is PENDING or ACKNOWLEDGED, (3) task status is WAITING. Document rejection behavior for each failure case. Reference research.md section 5 (Fencing Token Validation) and spec FR-007
- [x] T014 [US1] Write the Duplicate Response Prevention subsection within ADR-0020 Decision — document how group delivery semantics work (first valid response accepted, subsequent responses rejected with notification), and how the RESOLVED terminal state prevents race conditions. Reference spec FR-011

**Checkpoint**: ADR-0020 authorization gate sections complete. Reviewer can understand the full authorization flow, routing, escalation, fencing token validation, and audit trail independently.

---

## Phase 4: ADR-0020 Clarification — Structured Question-Answer Flow (US2)

**Goal**: Define how agents request human clarification with structured questions and suggested options, and how answers are incorporated into working memory.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand how a clarification request differs from authorization (structured questions vs. approve/reject), how partial answers are handled, and how answers become part of the task context.

### Implementation

- [x] T015 [US2] Write the Clarification Request Pattern subsection within ADR-0020 Decision in `docs/ADR/0020-human-workflow-interaction.md` — document how INTERACTION_TYPE_CLARIFICATION requests differ from AUTHORIZATION: the context payload contains structured questions (question_id, question text, suggested options with implications), the response uses ClarificationAnswer (repeated QuestionAnswer with question_id, answer, is_custom_answer). Document partial answer handling (spec acceptance scenario 3: agent proceeds with answered questions, uses defaults for unanswered, notes assumptions). Reference spec FR-008 and contracts/interaction.proto ClarificationAnswer message
- [x] T016 [US2] Write the Working Memory Integration subsection within ADR-0020 Decision — document how the InteractionResponse (for all types: authorization, clarification, review) is recorded as an ENTRY_TYPE_HUMAN_DECISION working memory entry, making the human's decision part of the persistent task context. Document how the prompt assembler includes this entry in subsequent AI conversations (mapped to a user message with a "Human decision:" prefix). Reference spec FR-009 and data-model.md extensions to WorkingMemoryEntryType

**Checkpoint**: Clarification sections complete. Reviewer understands the question-answer flow and working memory integration.

---

## Phase 5: ADR-0020 Review Gates — Deliverable Quality Assurance (US3)

**Goal**: Define how agents submit deliverables for human review, how the review verdict (approve/modify/reject) is handled, and how the modify-feedback-resubmit cycle works.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand how a review request carries the full deliverable, how structured feedback is provided, and how the re-review cycle is bounded.

### Implementation

- [x] T017 [US3] Write the Review Gate Pattern subsection within ADR-0020 Decision in `docs/ADR/0020-human-workflow-interaction.md` — document how INTERACTION_TYPE_REVIEW requests differ from AUTHORIZATION and CLARIFICATION: the context payload contains the full deliverable content (or reference) plus a change summary, the response uses ReviewVerdict with ReviewDecision (APPROVE/MODIFY/REJECT) and optional ReviewFeedbackItem list (section, comment, severity REQUIRED/SUGGESTION). Reference research.md section 6 (Review Gate Design) and contracts/interaction.proto ReviewVerdict message
- [x] T018 [US3] Write the Modify-Feedback-Resubmit Cycle subsection within ADR-0020 Decision — document the agent's handling of MODIFY verdicts: incorporate REQUIRED feedback, optionally incorporate SUGGESTION feedback, produce updated deliverable, submit a new InteractionRequest (fresh ID, fresh lifecycle). Document the configurable re-review limit (default: 3) to prevent infinite modify loops, and the escalation behavior when the limit is reached. Reference research.md section 6 and spec acceptance scenario 3 for US3

**Checkpoint**: Review gate sections complete. Reviewer understands the full review flow including re-review cycles.

---

## Phase 6: ADR-0020 Intervention — Human Override of Running Workflows (US4)

**Goal**: Define how humans intervene in running workflows using the existing directive mechanism.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand that intervention reuses directives (not InteractionRequests), how the guidance is delivered, and how the Uruk incorporates it.

### Implementation

- [x] T019 [US4] Write the Human Intervention via Directives subsection within ADR-0020 Decision in `docs/ADR/0020-human-workflow-interaction.md` — document the new DIRECTIVE_HUMAN_INTERVENTION (value 5) added to the DirectiveType enum, how the directive carries corrective guidance in the `reason` field, how it is delivered via heartbeat response or direct RPC (ADR-0018), and how the Uruk processes it at its next checkpoint boundary (pause, record as ENTRY_TYPE_STATUS_UPDATE in working memory, inject as high-priority user message in next prompt assembly, resume). Document the 4 new UrukEventType values (EVENT_TYPE_INTERACTION_REQUESTED=20 through EVENT_TYPE_HUMAN_INTERVENTION_RECEIVED=23). Reference research.md section 4 (Intervention via Existing Directive Mechanism) and spec FR-012

**Checkpoint**: Intervention section complete. All four interaction patterns (authorization, clarification, review, intervention) are documented.

---

## Phase 7: ADR-0020 Cross-Cuts — Consequences, Alternatives, and Compliance

**Purpose**: Complete the ADR with consequences, rejected alternatives, and constitution compliance verification.

- [x] T020 Write ADR-0020 Consequences section in `docs/ADR/0020-human-workflow-interaction.md` — cover: what becomes easier (structured human oversight without breaking automation, configurable per-project authorization policies, auditable human decisions, escalation handling for approver unavailability), what becomes harder (interaction latency adds human wait time to task execution, escalation chain configuration requires project setup, fencing token expiry rejects valid but late human responses). List affected contracts: new `orthanc.interaction.v1` package (InteractionService with 4 RPCs), extensions to `orthanc.uruk.v1` (WaitReason enum, ENTRY_TYPE_HUMAN_DECISION, DIRECTIVE_HUMAN_INTERVENTION, 4 new UrukEventType values)
- [x] T021 [P] Write ADR-0020 Alternatives Considered section — document rejected alternatives for each major decision: (a) Task state: new TASK_STATUS_AWAITING_HUMAN (rejected: 9th state, identical to WAITING) vs. reuse WAITING + WaitReason (chosen). (b) Escalation: Uruk-managed timers (rejected: violates FR-003, lost on crash) vs. control-plane scheduler (chosen). (c) Intervention: separate RPC (rejected: duplicates directives) vs. InteractionRequest (rejected: wrong direction) vs. directive extension (chosen). (d) Lifecycle: simple 3-state (rejected: no acknowledgment tracking) vs. minimal 2-state (rejected: no escalation) vs. full 5-state (chosen). (e) Review: separate entity (rejected: duplicates infrastructure) vs. shared InteractionRequest with type variant (chosen). Reference research.md sections 1-6
- [x] T022 [P] Write ADR-0020 Constitution Compliance section — verify all 5 principles: I (Incremental Complexity: single InteractionRequest entity shared by 3 types, intervention reuses directives, no new task states), II (Contract-First: new proto package with versioned messages, documented extensions to existing contracts), III (Security by Default: fencing token validation, responder identity, duplicate prevention, per-project policies), IV (Technology Agnosticism: all contracts in Protobuf, no identity provider coupling), V (Distributed Resilience: PostgreSQL persistence, checkpoint-before-wait, escalation survives node failures, partition-tolerant)

**Checkpoint**: ADR-0020 fully written. All sections complete.

---

## Phase 8: Contract Promotion and ADR Index Update

**Purpose**: Promote the proto contract to the canonical location, verify consistency, and update the ADR index.

- [x] T023 Copy the design-phase proto contract from `specs/007-human-workflow-interaction/contracts/interaction.proto` to the canonical location `proto/orthanc/interaction/v1/interaction.proto` — create the `proto/orthanc/interaction/v1/` directory following the existing package hierarchy pattern
- [x] T024 Review and finalize `proto/orthanc/interaction/v1/interaction.proto` — verify all message types referenced in ADR-0020 are present, all enum values match the ADR and data-model.md, and no field numbers conflict with existing contracts. Verify the DOCUMENTATION-ONLY extensions section correctly references field numbers for uruk_task.proto and uruk_observability.proto additions
- [x] T025 Update `docs/ADR/README.md` — add ADR-0020 to the index table with title "Human-Workflow Interaction", status "Accepted", date, and a one-line summary. Add cross-reference notes linking ADR-0020 to the ADRs it builds upon (ADR-0012 dual-channel, ADR-0014 task state, ADR-0018 directives, ADR-0019 working memory)

**Checkpoint**: Contract promoted, ADR index updated.

---

## Phase 9: Polish and Cross-Cutting Concerns

**Purpose**: Final consistency pass, cross-reference validation, and success criteria traceability.

- [x] T026 Cross-ADR reference validation — verify all "see ADR-NNNN" references in ADR-0020 point to correct sections in ADRs 0012, 0013, 0014, 0018, 0019. Verify all proto message references match actual definitions in both the canonical contracts and the extension documentation
- [x] T027 [P] Terminology consistency pass — grep ADR-0020, data-model.md, and interaction.proto for inconsistent naming (e.g., "InteractionRequest" vs "interaction_request", "ACKNOWLEDGED" vs "Acknowledged", "fencing_token" vs "fencing token"). Normalize all occurrences
- [x] T028 [P] Success criteria traceability — map each success criterion (SC-001 through SC-007) from spec.md to the ADR section(s) whose design decisions enable meeting that measurable outcome. Add a traceability note in the ADR's Consequences section or as a final subsection
- [x] T029 Update `specs/007-human-workflow-interaction/quickstart.md` — add the final ADR file path (`docs/ADR/0020-human-workflow-interaction.md`), verify the architecture diagram matches the ADR's decision, confirm the dependencies table is accurate
- [x] T030 Run quickstart.md validation — follow the reading order in quickstart.md as a new reader would, verifying all links resolve, all referenced sections exist, and the narrative flows coherently from spec → research → data model → contracts → ADR

**Checkpoint**: All artifacts consistent, constitution-compliant, and ready for review.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 — BLOCKS all ADR writing
- **Authorization Gates (Phase 3)**: Depends on Phase 2. MUST complete first — US2-US4 reference the core interaction model defined here
- **Clarification (Phase 4)**: Depends on Phase 3 (references InteractionRequest lifecycle and working memory integration)
- **Review Gates (Phase 5)**: Depends on Phase 3 (references InteractionRequest lifecycle). Can run in parallel with Phase 4
- **Intervention (Phase 6)**: Depends on Phase 3 (references Uruk signal handling). Can run in parallel with Phases 4 and 5
- **Cross-Cuts (Phase 7)**: Depends on Phases 3, 4, 5, and 6 (all ADR decision sections must be written)
- **Contract Promotion (Phase 8)**: Depends on Phase 7 (ADR must be complete before final contract review)
- **Polish (Phase 9)**: Depends on Phase 8

### User Story Dependencies

- **US1 (Authorization Gates)**: Core interaction model. All other stories depend on it.
- **US2 (Clarification)**: Builds on US1's InteractionRequest lifecycle. Independent of US3 and US4.
- **US3 (Review Gates)**: Builds on US1's InteractionRequest lifecycle. Independent of US2 and US4.
- **US4 (Intervention)**: Independent of US1's InteractionRequest (uses directives instead). Can start after Phase 2, but placed after Phase 3 for narrative flow.

### Within Each User Story

- Context/overview sections before specific mechanism sections
- Entity definitions before behavior descriptions
- Core flow before edge cases and error handling

### Parallel Opportunities

- T002, T003, T004 (Phase 1) can run in parallel
- T005 and T006 (Phase 2) review different aspects; T007 depends on both
- Phases 4, 5, 6 can run in parallel after Phase 3 completes
- T021 and T022 (Phase 7) can run in parallel with each other
- T027 and T028 (Phase 9) can run in parallel

---

## Parallel Example: ADR Writing Sprint

```bash
# After Phase 2 completes, write the core authorization gate sections:
Agent: "Write ADR-0020 Context + InteractionRequest Lifecycle + Task State Integration + Authorization Policy + Escalation + Fencing Token + Duplicates — T008 through T014"

# Then branch into parallel tracks:
Agent A: "Write Clarification pattern + Working memory integration — T015, T016"
Agent B: "Write Review gate pattern + Modify-resubmit cycle — T017, T018"
Agent C: "Write Intervention via directives — T019"

# After all decision sections complete, write cross-cuts in parallel:
Agent A: "Write Consequences — T020"
Agent B: "Write Alternatives Considered — T021"
Agent C: "Write Constitution Compliance — T022"

# Finalize:
Agent: "Contract promotion + ADR index — T023, T024, T025"
Agent: "Polish pass — T026, T027, T028, T029, T030"
```

---

## Implementation Strategy

### MVP First (Phase 3 Only)

1. Complete Phase 1: Setup
2. Complete Phase 2: Foundational
3. Complete Phase 3: Authorization Gates (US1)
4. **STOP and VALIDATE**: Review the core authorization flow for completeness
5. This delivers the foundational human-workflow interaction architecture

### Incremental Delivery

1. Setup + Foundational → Ready for writing
2. Phase 3: Authorization Gates → Review → The "how do humans approve restricted operations" question is answered
3. Phase 4: Clarification → Review → Structured question-answer pattern documented
4. Phase 5: Review Gates → Review → Deliverable quality assurance pattern documented
5. Phase 6: Intervention → Review → Human override mechanism documented
6. Phase 7-9: Finalization → Contract promotion, ADR index, consistency pass → Ready for merge

---

## Notes

- Deliverables are ADR-0020, the `orthanc.interaction.v1` proto contract, and documented extensions to `orthanc.uruk.v1` — not application code
- The proto contract introduces a new package (`orthanc.interaction.v1`) — the first domain outside the Uruk execution layer
- Extensions to existing proto files follow the documentation-only pattern established by `node_comms_ext.proto` (005-node-comms) and `uruk_ai_interaction.proto` (006-uruk-ai-interaction)
- US4 (Intervention) reuses the directive mechanism rather than InteractionRequest — it is documented separately because the flow direction is reversed (human → agent, not agent → human)
- Constitution compliance is verified in Phase 7 (T022) and cross-checked in Phase 9
