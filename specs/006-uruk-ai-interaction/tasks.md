# Tasks: Uruk–AI Agent Interaction — ADR and Contract Finalization

**Input**: Design documents from `/specs/006-uruk-ai-interaction/`
**Prerequisites**: plan.md (complete), spec.md (complete), research.md (complete), data-model.md (complete), contracts/ (complete)

**Organization**: Tasks are grouped by ADR section (mapped from user stories) to enable independent writing and review of each section. The deliverable is Architecture Decision Record ADR-0019, contract extensions, and an updated ADR index — not application code.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Path Conventions

- ADR: `docs/ADR/0019-uruk-ai-interaction.md`
- Contracts: `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto` (design-phase draft)
- Index: `docs/ADR/README.md`

---

## Phase 1: Setup

**Purpose**: Verify ADR numbering, review existing contracts, and prepare the ADR file

- [ ] T001 Verify existing ADR numbering in `docs/ADR/` — confirm 0018 is the highest accepted ADR and 0019 is the next available number
- [ ] T002 [P] Review existing Uruk data-plane contracts in `specs/003-uruk-data-plane/contracts/` — confirm understanding of `uruk_task.proto` (AssignTaskRequest, WorkingMemoryEntry, WorkingMemoryEntryType), `uruk_execution.proto` (StepCompletionReport), and `uruk_observability.proto` (UrukEventType) as the base contracts being extended
- [ ] T003 [P] Review node-comms extension contract in `specs/005-node-comms/contracts/node_comms_ext.proto` — confirm the documentation-only extension pattern used for backward-compatible field additions (this ADR follows the same pattern)

**Checkpoint**: ADR numbering confirmed, base contracts understood, extension pattern reviewed. ADR writing can begin.

---

## Phase 2: Foundational (Cross-Reference Preparation)

**Purpose**: Lock down the shared vocabulary and cross-references between this ADR and existing ADRs. Ensure the data model and contracts are internally consistent before writing the ADR.

**CRITICAL**: The ADR references entities from data-model.md and messages from the proto contract. Consistency must be verified first.

- [ ] T004 Review and finalize runtime structures in `specs/006-uruk-ai-interaction/data-model.md` — confirm all field names, types, and enum values are internally consistent and match the proto extensions in `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto`
- [ ] T005 Review and finalize the proto extension contract in `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto` — confirm all message types (SummarizationConfig, ConversationConfig, ConversationTurnReport) and event types are consistent with the data model and do not conflict with existing proto field numbers in the base contracts
- [ ] T006 Create a cross-reference map (working document, not committed) listing which ADR sections reference which existing ADRs, entities, and contracts — specifically: ADR-0009 (AI adapter trait), ADR-0011 (agent roles/scoped context), ADR-0013 (Uruk execution model/select! loop), ADR-0014 (working memory/checkpointing/context windowing), ADR-0015 (capability model/ReAct loop/registry)

**Checkpoint**: Data model and contracts finalized, cross-references mapped. ADR writing can begin.

---

## Phase 3: ADR-0019 Core — Prompt Assembly and Conversation Lifecycle (US1 + US2 + US3)

**Goal**: Define how the Uruk assembles prompts from scoped context, working memory, and tool definitions, and how the multi-turn ReAct conversation loop operates. Covers context assembly (US1), multi-turn conversation (US2), and conversation history reconstruction (US3).

**Independent Test**: ADR section can be reviewed standalone. A reader should understand how a prompt is built, how the ReAct loop works, how `task_complete` signals completion, and how conversation history is reconstructed from working memory — without reading the summarization sections.

### Implementation

- [ ] T007 [US1] Write ADR-0019 Context section in `docs/ADR/0019-uruk-ai-interaction.md` — describe the gap: ADRs 0013-0015 define the Uruk execution engine, capability model, and working memory, but do not specify how the Uruk actually communicates with the AI agent. This ADR fills that gap by defining the prompt assembly pipeline, the multi-turn conversation lifecycle, and the context summarization strategy. Reference the boundary between the Uruk execution loop (ADR-0013), the AI provider adapter (ADR-0009), and the capability model (ADR-0015)
- [ ] T008 [US1] Write the Prompt Assembly Pipeline subsection within ADR-0019 Decision — document the four-component prompt structure: (1) system message (role identity from ADR-0011, behavioral constraints, `task_complete` usage instructions), (2) task definition (from organizer's order), (3) scoped context documents (labeled with path/type, respecting grade-based scoping from ADR-0011), (4) tool definitions (from CapabilityRegistry filtered by whitelist, with `task_complete` always included). Document first-turn vs. subsequent-turn assembly differences. Reference research.md section 5 (Prompt Assembly Pipeline) and spec FR-001 through FR-005
- [ ] T009 [US1] Write the Provider-Agnostic Conversation Format subsection within ADR-0019 Decision — document the `ConversationMessage` structure (role, content, tool_calls, tool_call_id, metadata), the `ConversationRole` enum (system, user, assistant, tool_result), and the `ToolCallRecord` structure (id, name, arguments). Explain how this format maps to Claude, GPT, and Gemini conversation formats. Document that the adapter trait handles bidirectional translation. Reference research.md section 1 (Provider-Agnostic Conversation Format) and data-model.md ConversationMessage entity. Reference spec FR-014 (provider-agnostic storage)
- [ ] T010 [US2] Write the ReAct Conversation Loop subsection within ADR-0019 Decision — document the conversation lifecycle: ai_complete capability call → response classification (tool calls / text-only / error) → sequential tool dispatch → working memory append → checkpoint → loop. Detail how `task_complete` is the sole completion mechanism (text-only responses continue the loop). Explain how the ReAct loop integrates with the Uruk's `select!` loop from ADR-0013 (each conversation turn is a capability step). Define the `ai_complete` capability as the built-in capability (from the AI provider adapter trait, ADR-0009) that wraps a single prompt→response round-trip. Reference research.md section 2 (ReAct Loop Integration) and spec FR-006 through FR-012
- [ ] T011 [US2] Write the `task_complete` Tool subsection within ADR-0019 Decision — document the built-in capability: its input schema (summary, artifacts, status enum [success/partial/blocked], blockers), its behavior (captures structured result in working memory, signals loop exit, transitions task toward completion), and its registration (always present in tool definitions regardless of whitelist). Reference research.md section 3 (task_complete Tool Design) and spec clarification Q2
- [ ] T012 [US3] Write the Conversation History Reconstruction subsection within ADR-0019 Decision — document how working memory entries are mapped back to ConversationMessage instances at prompt assembly time (the mapping table from data-model.md). Cover the resume case: a new Uruk loads checkpoint working memory and reconstructs the full conversation history, producing a prompt functionally equivalent to what the original Uruk would have sent. Cover child result incorporation: child_result entries are injected as labeled user messages. Reference spec FR-013 through FR-016 and data-model.md Working Memory Entry Mapping table

**Checkpoint**: ADR-0019 core sections complete. Reviewer can understand prompt assembly, the ReAct loop, task_complete, and history reconstruction independently of summarization.

---

## Phase 4: ADR-0019 Summarization — Context Windowing and Incremental Summarization (US4 + US7)

**Goal**: Define the context summarization strategy: when summarization is triggered, how entries are prioritized, how the summarization AI call works, and how incremental summarization prevents progressive information loss. Covers context summarization (US4) and multi-round preservation (US7).

**Independent Test**: ADR section can be reviewed standalone. A reader should understand when summarization triggers, the priority ranking, the incremental strategy, and the fallback — without needing to re-read the conversation loop section.

### Implementation

- [ ] T013 [US4] Write the Context Budget and Summarization Trigger subsection within ADR-0019 Decision in `docs/ADR/0019-uruk-ai-interaction.md` — document the budget calculation (provider context window × configurable ratio, default 0.7), the trigger condition (total context strictly exceeds budget), and the protected elements (system message, task definition, 3 most recent entries always preserved). Reference spec FR-017, FR-018 and data-model.md SummarizationConfig entity
- [ ] T014 [US4] Write the Priority-Based Entry Ranking subsection within ADR-0019 Decision — document the 9-level priority ranking (decision > error > tool_result > child_result > ai_response > tool_call > artifact > status_update > prompt_sent), how entries are partitioned into "retain" and "summarize" sets, and the rationale for each priority level (decisions and errors are most consequential; prompt_sent entries are least because the task definition already captures the core intent). Reference spec FR-019 and ADR-0014 Context Windowing Rules
- [ ] T015 [US4] Write the Summarization AI Call subsection within ADR-0019 Decision — document how the "summarize" set is condensed via a dedicated AI call: the summarization prompt instructs the AI to preserve decisions, errors, key results, and task progression. Document the configurable summarization provider (defaults to task's primary provider, overridable to a lighter/cheaper model via SummarizationConfig). Document the resulting summary entry (type ai_response, capability_type context_summarization). Reference research.md section 4 (Context Summarization Strategy) and spec FR-020, FR-021. Reference spec clarification Q1 (configurable override)
- [ ] T016 [US7] Write the Incremental Summarization subsection within ADR-0019 Decision — document how each new summarization takes the most recent prior summary as input (not all originals), plus entries created since that summary. Explain why this prevents progressive information loss (each summary builds on the prior one). Document how the prompt is assembled after multiple rounds: task definition + most recent summary + entries since summary + 3 most recent (no duplicates). Document that the most recent prior summary is always preserved during summarization (FR-030). Reference spec FR-022, FR-030 and research.md section 4
- [ ] T017 [US4] Write the Summarization Fallback subsection within ADR-0019 Decision — document the deterministic truncation fallback when the summarization AI call fails: retain task definition, 3 most recent entries, all decision entries, all error entries; drop everything else. This is a degraded but safe mode. Reference spec FR-023 and the edge case "summarization AI call fails"

**Checkpoint**: ADR-0019 summarization sections complete. Reviewer can understand the full context management strategy.

---

## Phase 5: ADR-0019 Cross-Cuts — Streaming, Guardrails, and Operational Concerns (US5 + US6)

**Goal**: Document streaming response handling, conversation guardrails, and operational considerations. These are cross-cutting concerns that affect the conversation loop and summarization.

**Independent Test**: ADR sections can be reviewed independently. A reader should understand streaming behavior and the guardrail mechanisms without needing to re-read the core loop.

### Implementation

- [ ] T018 [US5] Write the Streaming Response Handling subsection within ADR-0019 Decision in `docs/ADR/0019-uruk-ai-interaction.md` — document how the Uruk handles streaming vs. non-streaming AI responses: streaming chunks are buffered until a complete tool-call structure is received, text chunks emit progress events via the observability system, behavior is identical regardless of streaming mode. Reference the adapter trait's `stream()` method (ADR-0009) and the `UrukSignal::ProviderResponse` signal (ADR-0013). Reference spec FR-024, FR-025
- [ ] T019 [US6] Write the Guardrails and Termination subsection within ADR-0019 Decision — document the three termination mechanisms: (1) token quota enforcement (tracked cumulatively, task terminated when exhausted; summarization AI calls also count against the quota per FR-031), (2) stuck loop detection (3 consecutive identical invalid tool calls, ring buffer tracker), (3) organizer-initiated cancellation via control plane. Document that there is no fixed max-turns limit (spec clarification Q4). Document the schema validation guardrail (FR-011) and whitelist enforcement (FR-012). Reference research.md section 6 (Stuck Loop Detection) and spec FR-026 through FR-031
- [ ] T020 Write ADR-0019 Consequences section — cover: what becomes easier (multi-turn coherent AI interaction, cross-provider task resumption, intelligent context management, explicit completion signaling), what becomes harder (prompt assembly latency adds to each turn, summarization cost counted against quota, provider-agnostic format requires translation), what contracts are affected (enumerate: SummarizationConfig and ConversationConfig on AssignTaskRequest, ConversationTurnReport on StepCompletionReport, 5 new UrukEventType values). Reference the proto extension contract in `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto`
- [ ] T021 [P] Write ADR-0019 Alternatives Considered section — document rejected alternatives for each major decision: (a) Prompt assembly: raw provider format storage (rejected: cross-provider incompatible) vs. common-subset format (rejected: loses provider features) vs. provider-agnostic with adapter translation (chosen). (b) Completion signaling: text-only response (rejected: ambiguous) vs. special marker (rejected: fragile) vs. task_complete tool (chosen). (c) Summarization: naive truncation (rejected: loses decisions) vs. sliding window (rejected: loses early context) vs. full re-summarization (rejected: quadratic cost) vs. embedding-based RAG (deferred: too complex for MVP) vs. incremental summarization (chosen). (d) Tool execution: parallel (rejected: adds complexity, parallelism at task-tree level) vs. sequential (chosen). Reference research.md sections 1-6
- [ ] T022 [P] Write ADR-0019 Constitution Compliance section — verify all 5 principles: I (Incremental Complexity: no new abstractions beyond what's needed), II (Contract-First: proto extensions defined before implementation), III (Security by Default: whitelist enforcement, schema validation, credentials never persisted), IV (Technology Agnosticism: provider-agnostic format, adapter-based translation), V (Distributed Resilience: conversation reconstructed from checkpointed working memory, any Uruk can resume any task)

**Checkpoint**: ADR-0019 fully written. All sections complete and ready for cross-cutting review.

---

## Phase 6: Contract Review and ADR Index Update

**Purpose**: Verify the proto extension contract is complete and consistent, and update the ADR index

- [ ] T023 Review and finalize `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto` — verify all message types referenced in ADR-0019 are present, field numbers do not conflict with base contracts (AssignTaskRequest fields 18-19 after 005-node-comms field 17; StepCompletionReport field 6 after base fields 1-5), and all new UrukEventType values (EVENT_TYPE_CONTEXT_SUMMARIZED=15, EVENT_TYPE_STUCK_LOOP_DETECTED=16, EVENT_TYPE_TOKEN_QUOTA_EXHAUSTED=17, EVENT_TYPE_TASK_COMPLETE_INVOKED=18, EVENT_TYPE_SUMMARIZATION_FALLBACK=19, continuing from base value 14) are documented with their details JSON payloads
- [ ] T024 Update `docs/ADR/README.md` — add ADR-0019 to the index table with title "Uruk–AI Agent Interaction", status "Accepted", date, and a one-line summary. Add a cross-reference note linking ADR-0019 to the data-plane ADRs (0013-0016) it builds upon

**Checkpoint**: Contract finalized, ADR index updated.

---

## Phase 7: Polish and Cross-Cutting Concerns

**Purpose**: Final consistency pass, constitution compliance verification, and cross-reference validation

- [ ] T025 Cross-ADR reference validation — verify all "see ADR-NNNN" references in ADR-0019 point to correct sections in ADRs 0009, 0011, 0013, 0014, 0015, 0016. Verify all proto message references match actual definitions in both the base contracts and the extension contract
- [ ] T026 [P] Terminology consistency pass — grep ADR-0019, data-model.md, and the proto contract for inconsistent naming (e.g., "task_complete" vs "TaskComplete", "conversation turn" vs "conversation_turn", "context budget" vs "context_budget"). Normalize all occurrences
- [ ] T027 [P] Success criteria traceability — map each success criterion (SC-001 through SC-007) from spec.md to the ADR section(s) whose design decisions enable meeting that measurable outcome. Add a traceability note in the ADR's Consequences section or as a final subsection
- [ ] T028 Update `specs/006-uruk-ai-interaction/quickstart.md` — add the final ADR file path (`docs/ADR/0019-uruk-ai-interaction.md`), verify the architecture diagram matches the ADR's decision, confirm the dependencies table is accurate
- [ ] T029 Run quickstart.md validation — follow the reading order in quickstart.md as a new reader would, verifying all links resolve, all referenced sections exist, and the narrative flows coherently from spec → research → data model → contracts → ADR

**Checkpoint**: All artifacts consistent, constitution-compliant, and ready for review.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 — BLOCKS all ADR writing
- **Core ADR (Phase 3)**: Depends on Phase 2. Must complete before Phase 4 (summarization references the conversation loop)
- **Summarization ADR (Phase 4)**: Depends on Phase 3 (references prompt assembly and conversation loop)
- **Cross-Cuts ADR (Phase 5)**: Depends on Phase 3 (references conversation loop). Can run in parallel with Phase 4
- **Contract Review (Phase 6)**: Depends on Phases 3, 4, and 5 (all ADR sections must be written)
- **Polish (Phase 7)**: Depends on Phase 6

### ADR Section Dependencies

- **Context + Prompt Assembly (T007-T009)**: Foundation for everything. Write first
- **ReAct Loop + task_complete (T010-T011)**: References prompt assembly. Write second
- **History Reconstruction (T012)**: References both prompt assembly and ReAct loop. Can run in parallel with T010-T011
- **Summarization (T013-T017)**: References prompt assembly and working memory. Can start after T008-T009
- **Streaming (T018)**: References ReAct loop. Can start after T010
- **Guardrails (T019)**: References ReAct loop. Can start after T010
- **Consequences + Alternatives + Compliance (T020-T022)**: After all decision sections are written

### Parallel Opportunities

- T002 and T003 (Phase 1) can run in parallel
- T004, T005, T006 (Phase 2) can run sequentially but T004 and T005 review different files
- T018 and T019 (Phase 5) can run in parallel with Phase 4 (T013-T017) after Phase 3 completes
- T021 and T022 (Phase 5) can run in parallel with each other
- T026 and T027 (Phase 7) can run in parallel

---

## Parallel Example: ADR Writing Sprint

```bash
# After Phase 2 completes, write core conversation sections:
Agent: "Write ADR-0019 Context + Prompt Assembly + Provider Format — T007, T008, T009"

# Then branch into parallel tracks:
Agent A: "Write ReAct loop + task_complete + History Reconstruction — T010, T011, T012"
Agent B: "Write Summarization sections — T013, T014, T015, T016, T017"

# After both complete, write cross-cuts in parallel:
Agent A: "Write Streaming + Guardrails — T018, T019"
Agent B: "Write Consequences + Alternatives + Compliance — T020, T021, T022"

# Finalize:
Agent: "Contract review + ADR index — T023, T024"
Agent: "Polish pass — T025, T026, T027, T028, T029"
```

---

## Implementation Strategy

### MVP First (Phase 3 Only)

1. Complete Phase 1: Setup
2. Complete Phase 2: Foundational
3. Complete Phase 3: Core ADR sections (prompt assembly, ReAct loop, task_complete, history reconstruction)
4. **STOP and VALIDATE**: Review the core conversation lifecycle sections for completeness and clarity
5. This delivers the fundamental Uruk–AI interaction architecture

### Incremental Delivery

1. Setup + Foundational → Ready for writing
2. Phase 3: Core conversation lifecycle → Review → The "how does an Uruk talk to an AI" question is answered
3. Phase 4: Summarization → Review → Context management strategy documented
4. Phase 5: Cross-cuts → Review → Streaming, guardrails, consequences documented
5. Phase 6-7: Finalization → Contract review, ADR index, consistency pass → Ready for merge

---

## Notes

- Deliverables are ADR-0019 and the proto extension contract, not application code
- This ADR is a single decision record (not 4 like 003-uruk-data-plane) because all decisions relate to one cohesive topic: how the Uruk talks to an AI agent
- The proto extension contract follows the documentation-only pattern established by `node_comms_ext.proto` (005-node-comms) — fields will be added to canonical proto files during implementation
- Constitution compliance is verified in Phase 5 (T022) and cross-checked in Phase 7
- Summarization token costs count against the task's quota — this is an operational concern, not an implementation concern for this ADR
