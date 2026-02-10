# Tasks: Uruk Data-Plane — ADRs and Contract Finalization

**Input**: Design documents from `/specs/003-uruk-data-plane/`
**Prerequisites**: plan.md (complete), spec.md (complete), research.md (complete), data-model.md (complete), contracts/ (complete)

**Organization**: Tasks are grouped by ADR (mapped from user stories) to enable independent writing and review of each decision record. The deliverables are Architecture Decision Records (ADRs 0013–0016), finalized Protobuf contracts, and an updated ADR index — not application code.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Path Conventions

- ADRs: `docs/ADR/NNNN-title.md`
- Contracts: `proto/orthanc/uruk/v1/*.proto` (finalized from `specs/003-uruk-data-plane/contracts/`)
- Index: `docs/ADR/README.md`

---

## Phase 1: Setup

**Purpose**: Prepare the ADR and proto directory structure for the data-plane records

- [x] T001 Create proto directory structure at `proto/orthanc/uruk/v1/` for finalized contracts
- [x] T002 [P] Verify existing ADR numbering in `docs/ADR/` — confirm 0012 is the highest accepted ADR and 0013 is the next available number

**Checkpoint**: Directory structure ready for ADR and contract writing

---

## Phase 2: Foundational (Shared Terminology and Cross-ADR References)

**Purpose**: Establish the shared vocabulary and cross-reference structure that all four ADRs will use. This ensures consistency before individual ADRs are written.

**CRITICAL**: All ADRs reference the same entity names, state names, and contract definitions. This phase locks those down.

- [x] T003 Review and finalize entity definitions in `specs/003-uruk-data-plane/data-model.md` — confirm all field names, types, and state machine transitions are internally consistent and match the proto contracts
- [x] T004 Review and finalize the three Protobuf contracts in `specs/003-uruk-data-plane/contracts/` — confirm all message types, enum values, and service RPCs are self-consistent and cross-reference correctly across the three proto files
- [x] T005 Create a shared ADR cross-reference map (working document, not committed) listing which sections of each ADR reference which entities, contracts, and other ADRs — prevents contradictions during parallel writing

**Checkpoint**: Terminology locked, contracts finalized, cross-reference map ready. ADR writing can begin.

---

## Phase 3: ADR-0013 — Uruk Execution Model (US1 + US5)

**Goal**: Define how Uruks are spawned, execute asynchronously via signal-driven wake-up, bound concurrency, and shut down gracefully. Covers the fundamental execution loop (US1: task dispatch → execution → result) and the async model (US5: signal-driven wake-up, sub-linear resource growth).

**Independent Test**: ADR can be reviewed standalone. A reader should understand the Uruk lifecycle, how concurrency is bounded, and how signals wake suspended Uruks — without reading the other ADRs.

### Implementation

- [x] T006 [US1] Write ADR-0013 Context section in `docs/ADR/0013-uruk-execution-model.md` — describe the gap: control-plane architecture exists (ADRs 0001-0012) but no data-plane execution model. Reference the "Uruk" naming decision, the stateless-worker principle, and how the scoped context model from ADR-0011 (FR-010) constrains what context each Uruk receives at assignment time
- [x] T007 [US1] Write ADR-0013 Decision section — document the channel-driven actor pattern: `tokio::spawn` + `mpsc` signal channels + `CancellationToken` hierarchy + `Semaphore`-bounded concurrency + `TaskTracker` for shutdown. Include the `UrukSignal` enum, the `select!` execution loop, and the concurrency bounding model. Document how `NodeResourceEnvelope.memory_limit_mb` (FR-012) limits per-node memory usage alongside the Semaphore-based concurrency cap. Reference research.md Topic 1
- [x] T008 [US5] Write the signal-driven wake-up subsection within ADR-0013 Decision — detail how Uruks suspend when waiting for AI responses or child results and are woken by `UrukSignal` variants. Cover push-based (streaming) and poll-based (timeout) patterns. Reference `uruk_observability.proto` `HeartbeatRequest`
- [x] T009 [US1] Write ADR-0013 Consequences section — cover: what becomes easier (high concurrency per node, graceful cancellation propagation, clean shutdown), what becomes harder (cancellation safety in `select!`, debugging async task trees), what contracts are affected (`uruk_task.proto` `AssignTask`, `uruk_observability.proto` `Heartbeat`). Include a note on how Uruk result reporting aligns with the text channel (responses, escalations) and git channel (commits, branch operations) defined in ADR-0012 (FR-011)
- [x] T010 [US1] Add the Alternatives Considered subsection to ADR-0013 — Actix actors (rejected: own runtime, local restart vs redistribution), Ractor/Kameo (rejected: premature abstraction), bare threads (rejected: I/O-bound work needs cooperative scheduling). Reference research.md Topic 1

**Checkpoint**: ADR-0013 complete. Reviewer can understand Uruk execution model, concurrency, and signal-driven wake-up independently.

---

## Phase 4: ADR-0014 — Task State and Working Memory (US2 + US3)

**Goal**: Define the task lifecycle state machine, working memory structure, step-based checkpointing strategy, and crash recovery via redistribution. Covers failure survival (US2: crash detection, checkpoint resume, max retries) and context accumulation (US3: append-only working memory, multi-step context, windowing).

**Independent Test**: ADR can be reviewed standalone. A reader should understand the 8-state lifecycle, how checkpoints are persisted after each step, and how a failed task is redistributed to a new Uruk on any node.

### Implementation

- [x] T011 [US2] Write ADR-0014 Context section in `docs/ADR/0014-task-state-and-working-memory.md` — describe the problem: tasks take time, AI calls fail, nodes crash. The system needs crash recovery without losing completed work. Reference Constitution Principle V (Distributed Resilience) and the clarification decision (step-based checkpointing, redistribution not rewind)
- [x] T012 [US2] Write the Task State Machine subsection within ADR-0014 Decision — document the 8 states (`pending`, `assigned`, `running`, `waiting`, `checkpointed`, `completed`, `failed`, `cancelled`), valid transitions table, terminal states, the fencing token model, and the validation enforcement mechanism (application-side state machine check before database UPDATE, with CHECK constraint as safety net). Also document the cancellation flow: how `CancelTask` RPC triggers Uruk checkpoint-and-exit, cascade semantics (`CancelTaskRequest.cascade`), fencing token verification on cancellation, and interaction with the task tree. Include a dedicated cancellation contract review: verify `CancelTaskRequest` fields are sufficient for authentication, confirm cascade vs. non-cascade behaviour is well-defined, and document what happens to orphaned children when `cascade=false`. Include the state diagram from data-model.md. Reference `uruk_task.proto` `TaskStatus` enum and `CancelTask` RPC
- [x] T013 [US3] Write the Working Memory subsection within ADR-0014 Decision — document the append-only log structure: `WorkingMemoryEntry` with entry types (`prompt_sent`, `ai_response`, `artifact`, `decision`, `tool_call`, `tool_result`, `child_result`, `error`, `status_update`), metadata fields, and blob storage for large responses. Reference `uruk_task.proto` `WorkingMemoryEntry` message
- [x] T014 [US2] Write the Checkpointing and Redistribution subsection within ADR-0014 Decision — document step-based checkpointing (after every completed capability step), the gRPC `PersistCheckpoint` flow, transactional PostgreSQL writes with fencing token validation, CRC32 integrity checks, and the redistribution model (control plane loads checkpoint, delivers to new Uruk via `AssignTask`). Include a **Split-Brain Resolution** paragraph: describe the scenario where a network-partitioned Uruk continues executing after the control plane has already revoked its assignment and redistributed the task to a new Uruk; document how `RevokeAssignment` RPC invalidates the stale fencing token, how a revoked Uruk's subsequent `PersistCheckpoint` call is rejected by the control plane (fencing token mismatch → `PERMISSION_DENIED`), and the expected Uruk-side behaviour on rejection (log warning, abort execution, release local resources). Reference research.md Topic 2, Topic 4 (fencing tokens), and Martin Kleppmann's fencing token pattern. Cross-reference each spec failure mode to confirm ADR coverage: Uruk process crash (heartbeat timeout → redistribution), AI provider timeout (exponential backoff → error strategy), AI provider rate limit (cooldown suspension), network partition (fencing token resolution), node resource exhaustion (drain), corrupted checkpoint (checksum fallback)
- [x] T015 [US3] Write the Context Windowing subsection within ADR-0014 Decision — document how working memory is truncated/summarized when it exceeds the AI provider's context window: priority ordering of entry types, budget calculation (70% of context window), configurable strategy per capability grade. Reference data-model.md Context Windowing Rules
- [x] T016 [US2] Write ADR-0014 Consequences section — cover: what becomes easier (crash recovery, audit trail, multi-step coherence), what becomes harder (checkpoint write latency on critical path, working memory growth management), what contracts are affected (`uruk_task.proto` `PersistCheckpoint`, `StoreBlob`, `AssignTask` with `TaskCheckpointState`)

**Checkpoint**: ADR-0014 complete. Reviewer can understand task lifecycle, working memory, checkpointing, and redistribution independently.

---

## Phase 5: ADR-0015 — Capability Model (US4)

**Goal**: Define the pluggable capability trait, the registry pattern, and the AI-driven ReAct loop composition within structural templates. Covers extensible operations (US4: capabilities beyond AI calls, workflow composition, new capabilities without engine changes).

**Independent Test**: ADR can be reviewed standalone. A reader should understand how to add a new capability type, how the AI agent selects capabilities at runtime, and how the registry maps to AI tool-calling APIs.

### Implementation

- [x] T017 [US4] Write ADR-0015 Context section in `docs/ADR/0015-capability-model.md` — describe the problem: Uruks need to do more than call AI providers (git, file I/O, shell, tests). A fixed set of operations would require engine changes for every new operation. The system needs an extensible model that also maps to AI tool-calling patterns
- [x] T018 [US4] Write the Capability Trait subsection within ADR-0015 Decision — document the `#[async_trait] Capability` trait (`name`, `description`, `input_schema`, `output_schema`, `execute`), the `CapabilityContext` (working memory handle, scoped FS, credentials, trace span), and the `CapabilityRegistry` (`HashMap<String, Box<dyn Capability>>`). Reference research.md Topic 3
- [x] T019 [US4] Write the AI-Driven Composition subsection within ADR-0015 Decision — document the ReAct loop (prepare prompt with tool_definitions → AI responds with tool call → dispatch to capability → append to working memory → loop). After each capability step, the Uruk calls `PersistCheckpoint` (TaskService) followed by `ReportStepCompletion` (ExecutionService) per the ordering constraint in the validation rules; cross-reference `uruk_execution.proto` `StepCompletionReport`. Explain how structural templates from organizers constrain available capabilities and termination conditions. Reference the clarification decision (hybrid: template + dynamic AI)
- [x] T020 [US4] Write the Built-In Capabilities subsection within ADR-0015 Decision — enumerate the initial capability set: `ai_complete`, `git_commit`, `git_read`, `file_write`, `shell_exec`, `spawn_child`. For each, describe input/output contract and security scope
- [x] T021 [US4] Write ADR-0015 Consequences section — cover: what becomes easier (adding new capabilities, AI tool-calling alignment, per-capability sandboxing), what becomes harder (`serde_json::Value` boundary loses compile-time type safety, schema validation overhead), what contracts are affected (`uruk_execution.proto` `StepCompletionReport`)
- [x] T022 [US4] Add the Alternatives Considered subsection to ADR-0015 — fixed enum (rejected: violates FR-007), scripting/DSL (rejected for MVP: complexity + security surface), `inventory` crate (deferred: premature for 5-10 capabilities), generic trait (rejected: prevents heterogeneous registry). Reference research.md Topic 3

**Checkpoint**: ADR-0015 complete. Reviewer can understand capability extensibility, AI composition, and the tool-calling alignment independently.

---

## Phase 6: ADR-0016 — Task Tree and Quotas (US7)

**Goal**: Define how organizer-grade Uruks spawn child Uruks, how the task tree is structured, how quotas are enforced, and how orphans are handled. Covers intelligent parallelism (US7: spawn requests, quota validation, child result delivery, orphan handling).

**Independent Test**: ADR can be reviewed standalone. A reader should understand how spawn requests work, how quotas prevent runaway, and what happens when a parent Uruk crashes while children are running.

### Implementation

- [x] T023 [US7] Write ADR-0016 Context section in `docs/ADR/0016-task-tree-and-quotas.md` — describe the problem: complex tasks benefit from parallel execution by multiple Uruks. The organizer provides a structural template but the AI may request additional workers. Without quotas, a single task could exhaust cluster resources. Reference the clarification decision (hybrid workflow + spawning + quotas)
- [x] T024 [US7] Write the Task Tree Structure subsection within ADR-0016 Decision — document the PostgreSQL adjacency list (`parent_task_id`, `root_task_id` denormalization), depth tracking, and the `tasks` table schema. Explain how `root_task_id` enables O(1) quota lookups. Reference data-model.md Task entity and research.md Topic 4
- [x] T025 [US7] Write the Spawn Request Flow subsection within ADR-0016 Decision — document the `SpawnRequest` → control plane validation (quota, depth, role) → atomic `UPDATE task_quotas` → child `Task` creation → `AssignTask` to available node → parent notification. Reference `uruk_execution.proto` `RequestSpawn` RPC
- [x] T026 [US7] Write the Quota Enforcement subsection within ADR-0016 Decision — document the `task_quotas` table, atomic increment-with-condition (`UPDATE ... WHERE consumed < max`), three quota dimensions (Uruks, tokens, compute time), and what happens when quota is exhausted (running Uruks continue, no new spawns, parent notified)
- [x] T027 [US7] Write the Orphan Handling subsection within ADR-0016 Decision — document the "let children finish, adopt on recovery" model: children continue when parent crashes, recovered parent discovers children via tree, unrecovered parent's orphans escalate to dispatching organizer. Reference FR-025 and the edge case for parent crash
- [x] T028 [US7] Write ADR-0016 Consequences section — cover: what becomes easier (intelligent parallelism, cost control, observability via tree), what becomes harder (tree coordination complexity, quota accounting on critical spawn path, orphan edge cases), what contracts are affected (`uruk_execution.proto` `RequestSpawn`, `DeliverChildResult`, `GetQuotaStatus`)
- [x] T029 [US7] Add the Alternatives Considered subsection to ADR-0016 — flat task queue (rejected: no parent-child), centralized scheduler (rejected: bottleneck), Redis for quotas (rejected: durability), Temporal (not adopted: duplicate infrastructure). Reference research.md Topic 4

**Checkpoint**: ADR-0016 complete. Reviewer can understand task trees, spawning, quotas, and orphan handling independently.

---

## Phase 7: Observability Cross-Cut (US6)

**Goal**: Ensure observability requirements (US6: fleet status, real-time streaming) are addressed across all ADRs and in the finalized contracts. This is a cross-cutting concern, not a standalone ADR.

**Independent Test**: After this phase, the `uruk_observability.proto` contract is finalized and each ADR references the relevant observability hooks.

### Implementation

- [x] T030 [US6] Review all four ADRs (0013-0016) and add observability cross-references — ensure each ADR's Consequences section mentions the relevant structured log events (FR-026), trace spans (FR-027), and fleet status fields (FR-016) that its decision introduces. Add subsections or bullets as needed. Verify that every `ObservabilityService` RPC (`Heartbeat`, `ReportEvent`, `StreamEvents`, `GetNodeStatus`, `GetFleetStatus`, `SubscribeFleetStatus`) is referenced in at least one ADR section; add references where missing
- [x] T031 [US6] Finalize `proto/orthanc/uruk/v1/uruk_observability.proto` — copy from `specs/003-uruk-data-plane/contracts/uruk_observability.proto`, verify all `UrukEventType` values are referenced by at least one ADR, and confirm the `TraceContext` message aligns with W3C Trace Context format

**Checkpoint**: Observability fully integrated across all ADRs and contracts.

---

## Phase 8: Contract Finalization and Index Update

**Purpose**: Finalize all proto contracts in their production location and update the ADR index

- [x] T032 [P] Finalize `proto/orthanc/uruk/v1/uruk_task.proto` — copy from `specs/003-uruk-data-plane/contracts/uruk_task.proto`, verify all message types referenced in ADR-0013 and ADR-0014 are present and consistent
- [x] T033 [P] Finalize `proto/orthanc/uruk/v1/uruk_execution.proto` — copy from `specs/003-uruk-data-plane/contracts/uruk_execution.proto`, verify all message types referenced in ADR-0015 and ADR-0016 are present and consistent
- [x] T034 Update `docs/ADR/README.md` — add ADR-0013 through ADR-0016 to the index table, update the Agent Interaction Model section to include data-plane Uruk workflow (task dispatch → Uruk execution → checkpoint → result), and add a "Data-Plane Architecture" section summarizing how the four new ADRs relate to each other and to the existing control-plane ADRs

**Checkpoint**: All contracts in production location, ADR index updated, cross-references validated.

---

## Phase 9: Polish and Cross-Cutting Concerns

**Purpose**: Final consistency pass, constitution compliance, and documentation

- [x] T035 Constitution compliance review — read all four ADRs against each of the five constitutional principles. Verify: Principle I (each ADR is self-contained), Principle II (contracts defined before implementation), Principle III (security considerations in each ADR), Principle IV (no provider-specific types leak), Principle V (failure modes and recovery in each ADR). For Principle III, explicitly verify that each of the 5 spec security requirements is addressed in the relevant ADR: (1) working memory encrypted at rest and access-controlled, (2) fencing tokens cryptographically unforgeable, (3) capability execution sandboxed to task scope, (4) AI provider credentials runtime-only and never persisted, (5) heartbeat/status messages authenticated against spoofing
- [x] T036 [P] Terminology consistency pass — grep all four ADRs + contracts for inconsistent naming (e.g., "task_id" vs "taskId", "working memory" vs "working_memory", "fencing token" vs "fence token"). Normalize all occurrences
- [x] T037 [P] Cross-ADR reference validation — verify all "see ADR-NNNN" references point to correct sections, all proto message references match actual proto definitions, and all data-model.md entity references match actual field names
- [x] T038 Update `specs/003-uruk-data-plane/quickstart.md` — add final ADR file paths, confirm reading order, verify glossary matches actual terminology used in the ADRs
- [x] T039 Run quickstart.md validation — follow the reading order in quickstart.md as a new reader would, verifying all links resolve, all referenced sections exist, and the narrative flows coherently from spec → research → data model → contracts → ADRs
- [x] T040 [P] Success criteria traceability — map each success criterion (SC-001 through SC-010) to the ADR section(s) whose design decisions enable meeting that measurable outcome. Produce a traceability table in `specs/003-uruk-data-plane/quickstart.md` or as an appendix to the ADR README. Verify that every SC has at least one supporting ADR design decision

**Checkpoint**: All artifacts consistent, constitution-compliant, and ready for review.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 — BLOCKS all ADR writing
- **ADR Phases (Phase 3–6)**: All depend on Phase 2 completion. Can proceed in parallel or sequentially
- **Observability Cross-Cut (Phase 7)**: Depends on all four ADR phases (3–6) being complete
- **Contract Finalization (Phase 8)**: Depends on Phase 7 (observability review may update contracts)
- **Polish (Phase 9)**: Depends on Phase 8

### ADR Writing Dependencies

- **ADR-0013 (Phase 3)**: Can start after Phase 2. No dependencies on other ADRs
- **ADR-0014 (Phase 4)**: Can start after Phase 2. References ADR-0013 for Uruk lifecycle but can be written in parallel (cross-references added in Phase 9)
- **ADR-0015 (Phase 5)**: Can start after Phase 2. References ADR-0013 for execution loop but can be written in parallel
- **ADR-0016 (Phase 6)**: Can start after Phase 2. References ADR-0013, 0014, 0015 but can be written in parallel (cross-references added in Phase 9)

### Within Each ADR Phase

- Context section first (sets the framing)
- Decision subsections can be written in any order
- Consequences section last (summarizes trade-offs after decision is complete)
- Alternatives Considered can be written in parallel with Decision subsections

### Parallel Opportunities

- All four ADR phases (3–6) can be written in parallel after Phase 2 completes
- Within Phase 8, T032 and T033 can run in parallel
- Within Phase 9, T036 and T037 can run in parallel
- T030 and T031 (Phase 7) can run in parallel

---

## Parallel Example: ADR Writing Sprint

```bash
# After Phase 2 (Foundational) completes, launch all four ADRs in parallel:
Agent A: "Write ADR-0013 (Uruk Execution Model) — Phase 3 tasks T006-T010"
Agent B: "Write ADR-0014 (Task State and Working Memory) — Phase 4 tasks T011-T016"
Agent C: "Write ADR-0015 (Capability Model) — Phase 5 tasks T017-T022"
Agent D: "Write ADR-0016 (Task Tree and Quotas) — Phase 6 tasks T023-T029"

# After all four ADRs complete, run observability cross-cut:
Agent A: "Review observability across all ADRs — Phase 7 tasks T030-T031"

# Then finalize contracts and index:
Agent A: "Finalize contracts — T032 and T033 in parallel"
Agent B: "Update ADR index — T034"
```

---

## Implementation Strategy

### MVP First (ADR-0013 Only)

1. Complete Phase 1: Setup
2. Complete Phase 2: Foundational (terminology + contract review)
3. Complete Phase 3: ADR-0013 (Uruk Execution Model)
4. **STOP and VALIDATE**: Review ADR-0013 for completeness, constitution compliance, and clarity
5. This single ADR delivers value: the fundamental Uruk execution architecture is documented

### Incremental Delivery

1. Setup + Foundational → Ready for writing
2. ADR-0013 → Review → Merge (core execution model)
3. ADR-0014 → Review → Merge (task state, checkpointing)
4. ADR-0015 → Review → Merge (capability extensibility)
5. ADR-0016 → Review → Merge (spawning, quotas)
6. Observability + Contracts + Polish → Final review → Merge all

### Full Sprint (Parallel)

With multiple agents/writers:
1. Complete Setup + Foundational together
2. Split: each writer takes one ADR (Phases 3-6 in parallel)
3. Reconvene for Phase 7 (observability cross-cut)
4. Finalize contracts and index (Phase 8)
5. Consistency pass (Phase 9)

---

## Notes

- Deliverables are ADRs and finalized contracts, not application code
- **Contract tests** (Constitution Principle II) are scoped to the implementation feature, not this design feature. This feature produces the contract definitions; the subsequent implementation feature will produce the corresponding contract tests (e.g., `buf breaking`, gRPC integration tests)
- Each ADR follows the existing format in `docs/ADR/` (Context, Decision, Consequences)
- All four ADRs should be internally consistent and reference each other by number
- Constitution compliance (especially Principle II: Contract-First) is verified in Phase 9
- The proto files in `specs/003-uruk-data-plane/contracts/` are the design-phase drafts; `proto/orthanc/uruk/v1/` is the production location
