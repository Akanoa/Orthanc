# Tasks: Agent-Git Interaction — ADR-0021 + Proto Contracts

**Input**: Design documents from `/specs/008-agent-git-interaction/`
**Prerequisites**: plan.md (✓), spec.md (✓), research.md (✓), data-model.md (✓), contracts/ (✓), quickstart.md (✓)

**Organization**: Tasks grouped by phase to enable parallel work and independent reviews. This is a design-phase feature — deliverables are ADR-0021, proto contracts, and documentation. No implementation code.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1–US5)
- Exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Verify prerequisites, create directory structure, confirm ADR numbering

- [x] T001 Verify existing ADR index and confirm next ADR number is 0021 in docs/ADR/README.md
- [x] T002 Create ADR file skeleton with standard section headers (Context, Decision, Consequences, Alternatives Considered, Constitution Compliance) in docs/ADR/0021-agent-git-interaction.md
- [x] T003 [P] Create proto target directory structure at proto/orthanc/git/v1/
- [x] T004 [P] Add documentation-only header to specs/008-agent-git-interaction/contracts/git_operations.proto marking it as non-compilable spec artifact

**Checkpoint**: ADR skeleton exists, directory structure ready, proto documented as spec-only

---

## Phase 2: Foundational — Proto Contract Finalization (Blocking)

**Purpose**: Finalize proto extensions that all ADR sections will reference. MUST complete before user story phases.

**⚠️ CRITICAL**: ADR sections reference specific field numbers and enum values from these protos. This phase blocks all user story work.

- [x] T005 Define extension field numbers for AssignTaskRequest (WorkspaceConfig) by reviewing existing field usage in proto/orthanc/uruk/v1/uruk_task.proto and coordinating with fields from 005-node-comms and 006-uruk-ai-interaction extensions. Document chosen field number in specs/008-agent-git-interaction/contracts/git_operations.proto
- [x] T006 Define extension field number for StepCompletionReport (GitStepResult) by reviewing existing field usage in proto/orthanc/uruk/v1/uruk_execution.proto. Document chosen field number in specs/008-agent-git-interaction/contracts/git_operations.proto
- [x] T007 Define extension enum value for UrukEventType (EVENT_TYPE_GIT_OPERATION) by reviewing existing values in proto/orthanc/uruk/v1/uruk_observability.proto. Document chosen value in specs/008-agent-git-interaction/contracts/git_operations.proto
- [x] T008 Validate proto contract consistency: verify all message references, enum values, and field numbers in specs/008-agent-git-interaction/contracts/git_operations.proto are conflict-free with existing canonical protos under proto/orthanc/

**Checkpoint**: All proto extension points documented with exact field numbers. ADR authoring can proceed.

---

## Phase 3: User Story 1 — Agent Commits Work to a Feature Branch (Priority: P1) — MVP

**Goal**: Define the architecture for a Developer agent to clone a repo, make changes, commit, and push to an assigned feature branch — the most fundamental git operation.

**Independent Test**: ADR-0021 sections covering workspace provisioning, git_commit capability, structured commit messages, and divergence handling are self-contained and reviewable without other user story sections.

### ADR Sections for User Story 1

- [x] T009 [US1] Write ADR-0021 Context section: explain the need for formalized agent-git interaction, reference ADR-0012 (git channel), ADR-0015 (capability model), and the gap this ADR fills. Reference FR-001 through FR-005 and FR-010–FR-015 from spec.md. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T010 [US1] Write ADR-0021 Decision §1 — GitWorkspace Provisioning: document clone strategy (shallow for executors, full for organizers), lazy provisioning sequence, workspace lifecycle tied to Uruk, role-dependent clone depth. Reference research.md R-001 (hybrid git library), R-005 (provisioning sequence), clarification Q1 and Q5. Include WorkspaceConfig proto message reference. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T011 [US1] Write ADR-0021 Decision §2 — Git Library Strategy: document hybrid approach (git2-rs for local reads, git CLI for network/rebase/merge), rationale from Jujutsu/Cargo experience, runtime dependency on git >= 2.30. Reference research.md R-001. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T012 [US1] Write ADR-0021 Decision §3 — Commit Capability (git_commit): document structured commit message format (task_id, correlation_id, agent_role), FileScope enforcement, stage-commit-push sequence, commit SHA linkage to StepCompletionReport (GitStepResult). Reference FR-001, FR-002, FR-003, FR-015, SC-001. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T013 [US1] Write ADR-0021 Decision §4 — Divergence Handling: document fetch+rebase strategy, shallow clone deepening on demand, escalation to organizer on content conflicts. Reference FR-004, SC-002, SC-006, clarification Q2. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T014 [US1] Write ADR-0021 Decision §5 — Credential Injection: document GIT_ASKPASS + Unix socket broker (HTTPS), per-Uruk ssh-agent (SSH), ProvisionCredentials RPC separate from AssignTask, credential rotation, memory safety (secrecy crate, memfd_create). Reference FR-012, SC-005, research.md R-002, CredentialService proto. Write in docs/ADR/0021-agent-git-interaction.md

**Checkpoint**: ADR-0021 covers the full commit lifecycle — workspace provisioning through credential-safe push. Reviewable as standalone MVP.

---

## Phase 4: User Story 2 — Multiple Agents Coordinate on Shared Feature Branch (Priority: P1)

**Goal**: Define how multiple agents commit concurrently to the same branch without losing changes or corrupting state.

**Independent Test**: ADR sections covering FileScope enforcement and concurrent commit coordination are reviewable by verifying they address the acceptance scenarios in spec.md US2.

### ADR Sections for User Story 2

- [x] T015 [US2] Write ADR-0021 Decision §6 — FileScope Enforcement: document glob-based write scoping, deny-overrides, validation at commit time, scope assignment by organizer. Reference FR-003, FR-009, FileScope proto message, data-model.md FileScope entity. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T016 [US2] Write ADR-0021 Decision §7 — Concurrent Commit Coordination: document how non-overlapping file scopes enable safe concurrent commits, how overlapping scopes trigger conflict detection and organizer escalation, the fetch+rebase sequence for same-branch agents. Reference FR-009, SC-002, SC-006, US2 acceptance scenarios. Write in docs/ADR/0021-agent-git-interaction.md

**Checkpoint**: ADR-0021 covers multi-agent collaboration on shared branches. Combined with Phase 3, the two P1 stories are fully documented.

---

## Phase 5: User Story 3 — Merge Master Merges Feature Branch (Priority: P2)

**Goal**: Define the merge protocol including strategy selection, pre-merge checks, human authorization for protected branches, and merge serialization.

**Independent Test**: ADR sections covering merge coordination and branch protection are reviewable by verifying they address US3 acceptance scenarios and edge case #6 (concurrent merges).

### ADR Sections for User Story 3

- [x] T017 [US3] Write ADR-0021 Decision §8 — Merge Capability (git_merge): document merge strategy configuration (ff, merge commit, squash), pre-merge checks (MergePreChecks), MergeCoordinationService flow, control-plane distributed lock for same-target serialization. Reference FR-007, FR-014, research.md R-004, MergeCoordinationService proto. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T018 [US3] Write ADR-0021 Decision §9 — Branch Protection: document protected branch rules, rejection of direct commits to protected branches, human authorization gate via ADR-0020 InteractionRequest, AuthorizationStatus flow. Reference FR-008, SC-004, MergeRequest entity, US3 acceptance scenario 2. Write in docs/ADR/0021-agent-git-interaction.md

**Checkpoint**: Merge lifecycle fully documented — from pre-checks through authorization to completion.

---

## Phase 6: User Story 4 — Architect Creates and Manages Feature Branches (Priority: P2)

**Goal**: Define branch creation, naming conventions, lifecycle management, and branch cleanup after merge.

**Independent Test**: ADR section on branch management is reviewable by verifying it addresses US4 acceptance scenarios (branch creation, naming, scope assignment, cleanup).

### ADR Sections for User Story 4

- [x] T019 [US4] Write ADR-0021 Decision §10 — Branch Management (git_branch): document branch creation from base, naming convention enforcement (BranchPolicy), branch lifecycle (delete/archive/retain after merge), cleanup responsibilities, and tag creation as part of release lifecycle (GitOperationType.TAG). Reference FR-006, FR-016, BranchPolicy proto message, data-model.md BranchPolicy entity. Write in docs/ADR/0021-agent-git-interaction.md

**Checkpoint**: Branch lifecycle fully documented — creation through merge through cleanup.

---

## Phase 7: User Story 5 — Agent Reads Repository State for Context (Priority: P3)

**Goal**: Define how agents read files at specific git refs with snapshot consistency.

**Independent Test**: ADR section on git_read is reviewable by verifying it addresses US5 acceptance scenarios (read at HEAD, read at specific SHA, concurrent read consistency).

### ADR Sections for User Story 5

- [x] T020 [US5] Write ADR-0021 Decision §11 — Read Capability (git_read): document reading files at specific refs (branch HEAD, commit SHA, tag) using git2-rs, snapshot-consistent reads (no torn reads due to local filesystem isolation per Uruk), unscoped read access (any agent can read any file). Reference FR-005, US5 acceptance scenarios. Write in docs/ADR/0021-agent-git-interaction.md

**Checkpoint**: All 5 user stories documented in ADR-0021.

---

## Phase 8: Observability & Cross-Cutting Concerns

**Purpose**: Document observability integration, provider abstraction, and atomic operation guarantees that span all user stories.

- [x] T021 [P] Write ADR-0021 Decision §12 — Git Operation Observability: document GitOperationEvent structure, integration with existing ObservabilityService (uruk_observability.proto), operation types, outcomes, correlation ID propagation. Reference FR-010, SC-003, GitOperationEvent proto message. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T022 [P] Write ADR-0021 Decision §13 — Provider Abstraction: document capability interface abstracting git hosting provider (local, GitHub, GitLab), provider-agnostic remote URL configuration, zero agent-side changes when switching providers. Reference FR-013, SC-007, constitution principle IV (Technology Agnosticism). Write in docs/ADR/0021-agent-git-interaction.md
- [x] T023 Write ADR-0021 Decision §14 — Atomicity & Failure Handling: document (a) atomic operation semantics ensuring no partial state on failure (FR-011), (b) retry with exponential backoff on network partition (edge case #2), (c) cancellation during commit — either completes or rolls back (edge case #1), (d) protected branch bypass prevention and policy violation logging (edge case #3), (e) max commit size rejection via BranchPolicy.max_commit_size_bytes (edge case #4, LFS boundary). Reference FR-011, edge cases from spec.md. Write in docs/ADR/0021-agent-git-interaction.md

**Checkpoint**: All cross-cutting concerns documented. ADR Decision section complete.

---

## Phase 9: Polish & Finalization

**Purpose**: Complete ADR structure, validate consistency, update index, promote proto.

- [x] T024 Write ADR-0021 Consequences section: enumerate what becomes easier (traceable multi-agent collaboration, safe concurrent commits, provider portability) and what becomes harder (git >= 2.30 runtime dependency, credential broker complexity, merge lock contention). Write in docs/ADR/0021-agent-git-interaction.md
- [x] T025 Write ADR-0021 Alternatives Considered section: document rejected alternatives for workspace provisioning (worktrees, shared directory), git library (git2-rs only, CLI only, gitoxide), credential injection (env vars, embedded URLs, credential-cache), divergence handling (merge commits, fail-fast). Reference research.md. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T026 Write ADR-0021 Constitution Compliance section: verify all 5 principles (I. Incremental Complexity, II. Contract-First Design, III. Security by Default, IV. Technology Agnosticism, V. Distributed Resilience) are satisfied with specific references to ADR sections. Write in docs/ADR/0021-agent-git-interaction.md
- [x] T027 Terminology consistency pass: grep ADR-0021 and all spec docs for inconsistent terms (workspace vs. workdir, scope vs. permission, organizer vs. orchestrator). Normalize to canonical terms from spec.md glossary. Update docs/ADR/0021-agent-git-interaction.md
- [x] T028 Create success criteria traceability table mapping each SC-001 through SC-007 to the ADR section(s) that enable meeting that criterion. Append to docs/ADR/0021-agent-git-interaction.md or to specs/008-agent-git-interaction/quickstart.md
- [x] T029 Promote proto contract: copy specs/008-agent-git-interaction/contracts/git_operations.proto to proto/orthanc/git/v1/git_operations.proto, adding compilable syntax/package declarations and removing documentation-only header
- [x] T030 Validate promoted proto compiles: run `protoc --proto_path=proto --descriptor_set_out=/dev/null proto/orthanc/git/v1/git_operations.proto` to verify no syntax errors or import conflicts
- [x] T031 Update ADR index: add ADR-0021 entry to docs/ADR/README.md with title, status, link. Add Agent-Git Interaction section with architecture diagram, contracts table, and dependency references
- [x] T032 Update specs/008-agent-git-interaction/quickstart.md with final ADR file path, verify architecture diagram accuracy, and confirm reading order

**Checkpoint**: ADR-0021 complete and internally consistent. Proto compiles. Index updated. Feature ready for review.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1 — BLOCKS all user story phases
- **Phases 3–7 (User Stories)**: All depend on Phase 2 completion
  - Phase 3 (US1 — P1): Can start after Phase 2. **MVP target.**
  - Phase 4 (US2 — P1): Can start after Phase 2. References divergence handling from Phase 3 (T013) but is independently reviewable.
  - Phase 5 (US3 — P2): Can start after Phase 2. References branch protection concepts independently.
  - Phase 6 (US4 — P2): Can start after Phase 2. Independent of other user stories.
  - Phase 7 (US5 — P3): Can start after Phase 2. Independent of other user stories.
- **Phase 8 (Cross-Cutting)**: Depends on Phases 3–7 (references all Decision sections)
- **Phase 9 (Polish)**: Depends on Phase 8 completion

### User Story Dependencies

- **US1 (P1)**: No dependencies on other stories. MVP.
- **US2 (P1)**: References divergence handling (US1/T013) — write after US1 for coherent narrative, but independently reviewable.
- **US3 (P2)**: Independent of US1/US2. References branch protection independently.
- **US4 (P2)**: Independent. Branch creation/lifecycle is self-contained.
- **US5 (P3)**: Independent. Read capability is the simplest story.

### Within Each Phase

- ADR sections within a user story phase are sequential (each builds on prior context)
- Tasks marked [P] can run in parallel
- Proto finalization (Phase 2) must precede all ADR authoring

### Parallel Opportunities

- Phase 1: T003 and T004 can run in parallel
- Phase 2: T005, T006, T007 require sequential review of existing protos but write to different sections
- Phases 3–7: User stories can be written in parallel by different authors if Phase 2 is complete
- Phase 8: T021 and T022 can run in parallel (different ADR sections)
- Phase 9: T024, T025, T026 are sequential; T029–T032 are sequential

---

## Parallel Example: User Stories (Phases 3–7)

```bash
# After Phase 2 completes, all user stories can start in parallel:
Agent A: "Write ADR-0021 §1-§5 (US1: workspace, library, commit, divergence, credentials)"
Agent B: "Write ADR-0021 §6-§7 (US2: file scope, concurrent commits)"
Agent C: "Write ADR-0021 §8-§9 (US3: merge, branch protection)"
Agent D: "Write ADR-0021 §10 (US4: branch management)"
Agent E: "Write ADR-0021 §11 (US5: read capability)"
```

Note: Since all sections are in the same ADR file, parallel authoring requires careful merge. Sequential execution (P1 → P1 → P2 → P2 → P3) is simpler.

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001–T004)
2. Complete Phase 2: Proto finalization (T005–T008)
3. Complete Phase 3: US1 — commit lifecycle (T009–T014)
4. **STOP and VALIDATE**: ADR-0021 with §1–§5 is a reviewable, self-contained ADR covering the core git interaction architecture
5. If time-constrained, this MVP alone delivers significant value

### Incremental Delivery

1. Setup + Foundational → Proto contracts finalized
2. US1 (Phase 3) → Core commit architecture → Reviewable MVP
3. US2 (Phase 4) → Multi-agent coordination → Incremental addition
4. US3 (Phase 5) → Merge protocol → Incremental addition
5. US4 (Phase 6) → Branch management → Incremental addition
6. US5 (Phase 7) → Read capability → Incremental addition
7. Cross-cutting + Polish → Complete ADR-0021

Each phase adds value without invalidating previous work.

---

## Notes

- This is a **design-phase feature**: deliverables are ADR + proto contracts, not implementation code
- ADR-0021 follows the established pattern from ADR-0018, ADR-0019 (Context → Decision §1–N → Consequences → Alternatives → Constitution Compliance)
- Proto file in specs/contracts/ is documentation-only until T029 promotes it to proto/orthanc/git/v1/
- All ADR sections reference specific functional requirements (FR-XXX) and success criteria (SC-XXX) from spec.md
- Commit message at merge: `docs: add ADR-0021 and specs for agent-git interaction`
