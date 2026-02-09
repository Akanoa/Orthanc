# Tasks: Agent Roles & Communication Architecture

**Input**: Design documents from `specs/002-agent-roles-communication/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Tests**: Not applicable -- deliverables are ADRs/RFCs (design documents), not code.

**Organization**: Tasks are grouped by user story. Each user story produces one ADR.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

Deliverables are markdown documents in `docs/ADR/` and `docs/RFC/`.

---

## Phase 1: Setup

**Purpose**: Verify prerequisites and prepare ADR scaffolding

- [x] T001 Verify existing ADR numbering is consistent in docs/ADR/README.md (highest is 0009, next is 0010)
- [x] T002 Confirm research.md, data-model.md, and contracts/README.md are complete and internally consistent in specs/002-agent-roles-communication/

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Establish shared terminology and structure used across all ADRs

**CRITICAL**: No ADR writing can begin until this phase is complete.

- [x] T003 Define the canonical glossary of terms (capability grade, context ingestion profile, executor, organizer, role, text channel, git channel, pertinence grading, preset) and verify consistent usage across spec.md, research.md, data-model.md, and contracts/README.md
- [x] T004 Draft the ADR template preamble shared across all three ADRs: standard Context section referencing the constitution, the spec, and the research in specs/002-agent-roles-communication/

**Checkpoint**: Terminology locked. ADR writing can begin.

---

## Phase 3: User Story 1 - Define Agent Tiers (Priority: P1)

**Goal**: Produce ADR-0010 defining executor and organizer as capability grades (presets, not bindings).

**Independent Test**: ADR-0010 can be read standalone and passes constitution compliance review against all 5 principles. A reader can determine how to classify any new role into a tier.

### Implementation for User Story 1

- [x] T005 [US1] Write Context section of docs/ADR/0010-agent-tiers.md: explain why Orthanc needs capability grades, reference constitution Principle IV, summarize prior art from specs/002-agent-roles-communication/research.md section 1
- [x] T006 [US1] Write Decision section of docs/ADR/0010-agent-tiers.md: define executor and organizer grades with context_scope, reasoning_depth, and pertinence criteria from specs/002-agent-roles-communication/data-model.md CapabilityGrade entity
- [x] T007 [US1] Write Consequences section of docs/ADR/0010-agent-tiers.md: what becomes easier (cost optimization, flexibility), what becomes harder (no enforcement means user must choose wisely), anti-patterns from specs/002-agent-roles-communication/research.md section 4. Include organizer failure/crash recovery scenario (spec.md edge case 2, Constitution Principle V)
- [x] T008 [US1] Add constitution compliance check to docs/ADR/0010-agent-tiers.md verifying all 5 principles
- [x] T009 [US1] Review ADR-0010 against acceptance scenarios from spec.md User Story 1 (tier boundaries clear, Principle IV compliant, new roles classifiable)

**Checkpoint**: ADR-0010 complete. Agent tiers are defined.

---

## Phase 4: User Story 2 - Establish Role Taxonomy (Priority: P1)

**Goal**: Produce ADR-0011 defining the three initial roles (architect, merge master, developer) as context ingestion profiles with an extensibility mechanism.

**Independent Test**: ADR-0011 can be read standalone. A reader can describe how to add a "security auditor" role without modifying orchestration logic.

### Implementation for User Story 2

- [x] T010 [US2] Write Context section of docs/ADR/0011-agent-roles.md: explain why Orthanc needs a role taxonomy, reference constitution Architectural Constraints (extensibility requirement), summarize prior art from specs/002-agent-roles-communication/research.md section 2
- [x] T011 [US2] Write Decision section of docs/ADR/0011-agent-roles.md: define Role as context ingestion profile (ContextProfile + PermissionSet + default CapabilityGrade) using specs/002-agent-roles-communication/data-model.md Role, ContextProfile, and PermissionSet entities
- [x] T012 [US2] Document the three initial roles (architect, merge master, developer) in docs/ADR/0011-agent-roles.md with responsibilities, authority boundaries, default grades, and peer communication rules from specs/002-agent-roles-communication/research.md section 2 role table. Address whether a single agent can hold multiple roles simultaneously and which tier applies (spec.md edge case 5)
- [x] T013 [US2] Document the role extensibility mechanism in docs/ADR/0011-agent-roles.md: how to add a new role via configuration, referencing the data model schema
- [x] T014 [US2] Document authority conflict resolution in docs/ADR/0011-agent-roles.md: what happens when architect and merge master have overlapping authority
- [x] T015 [US2] Write Consequences section of docs/ADR/0011-agent-roles.md and add constitution compliance check
- [x] T016 [US2] Review ADR-0011 against acceptance scenarios from spec.md User Story 2 (three roles defined, extensibility clear, conflict resolution documented)

**Checkpoint**: ADR-0011 complete. Role taxonomy is defined.

---

## Phase 5: User Story 3 - Define Communication Channels (Priority: P2)

**Goal**: Produce ADR-0012 defining the dual-channel architecture (text + git) with routing rules, message schemas, and branch protection.

**Independent Test**: ADR-0012 can be read standalone. A reader can trace the communication flow for any agent interaction and determine which channel to use.

### Implementation for User Story 3

- [x] T017 [US3] Write Context section of docs/ADR/0012-communication-channels.md: explain why Orthanc needs two channels, reference constitution Principles II and III, summarize prior art from specs/002-agent-roles-communication/research.md section 3
- [x] T018 [US3] Write Decision section -- text channel in docs/ADR/0012-communication-channels.md: define Message schema from specs/002-agent-roles-communication/contracts/README.md, routing rules (organizer↔executor, organizer↔organizer, no executor↔executor), validation rules
- [x] T019 [US3] Write Decision section -- git channel in docs/ADR/0012-communication-channels.md: define GitOperation schema from specs/002-agent-roles-communication/contracts/README.md, branch protection rules, human approval gate for protected branches
- [x] T020 [US3] Document cross-channel references in docs/ADR/0012-communication-channels.md: how a text message references a git commit, correlation ID shared across both channels
- [x] T021 [US3] Write Consequences section of docs/ADR/0012-communication-channels.md and add constitution compliance check
- [x] T022 [US3] Review ADR-0012 against acceptance scenarios from spec.md User Story 3 (channels defined, routing clear, executor and organizer flows documented)

**Checkpoint**: ADR-0012 complete. Communication channels are defined.

---

## Phase 6: User Story 4 - Interaction Model (Priority: P3)

**Goal**: Produce a cross-cutting interaction matrix showing how tiers, roles, and channels work together. This can be a section within one of the ADRs or a standalone summary.

**Independent Test**: A reader can trace a complete workflow (user request → architect design → developer implement → merge master merge → human approve) through the model with no ambiguous steps.

### Implementation for User Story 4

- [x] T023 [US4] Create the interaction matrix (role x channel x operation) as a section in docs/ADR/0012-communication-channels.md or as a summary in docs/ADR/README.md, referencing ADR-0010, ADR-0011, ADR-0012
- [x] T024 [US4] Document the end-to-end workflow example from specs/002-agent-roles-communication/research.md section 4 (10-step feature request flow) in the interaction matrix, mapping each step to role + tier + channel
- [x] T025 [US4] Verify the interaction matrix has no gaps: every role has at least one channel for every operation it needs to perform, per specs/002-agent-roles-communication/data-model.md PermissionSet definitions
- [x] T026 [US4] Review interaction model against acceptance scenarios from spec.md User Story 4 (matrix complete, workflow traceable, no contradictions)

**Checkpoint**: Interaction model complete. All four user stories delivered.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Finalize ADR index, update documentation, validate completeness

- [x] T027 [P] Update docs/ADR/README.md index table to add ADR-0010, ADR-0011, ADR-0012 with correct titles and statuses
- [x] T028 [P] Run constitution compliance review across all three ADRs (5 principles x 3 ADRs = 15 checks)
- [x] T029 Verify success criteria from spec.md: SC-001 (>=2 ADRs), SC-002 (constitution compliance), SC-003 (extensibility), SC-004 (end-to-end workflow), SC-005 (cost optimization rationale)
- [x] T030 Run specs/002-agent-roles-communication/quickstart.md validation: confirm all links resolve, ADR titles match, example workflow matches interaction matrix

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies -- can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 -- BLOCKS all ADR writing
- **US1: Agent Tiers (Phase 3)**: Depends on Phase 2
- **US2: Role Taxonomy (Phase 4)**: Depends on Phase 2. References ADR-0010 (Phase 3) but can be written in parallel if tier definitions are stable
- **US3: Communication Channels (Phase 5)**: Depends on Phase 2. References ADR-0010 and ADR-0011 for routing rules
- **US4: Interaction Model (Phase 6)**: Depends on Phases 3, 4, 5 (synthesizes all three ADRs)
- **Polish (Phase 7)**: Depends on all ADR phases complete

### User Story Dependencies

- **US1 (P1)**: Independent after Phase 2
- **US2 (P1)**: Independent after Phase 2 (can parallel with US1)
- **US3 (P2)**: Best after US1 and US2 (routing rules reference tiers and roles)
- **US4 (P3)**: Depends on US1 + US2 + US3

### Parallel Opportunities

- T001 and T002 can run in parallel (Phase 1)
- T003 and T004 can run in parallel (Phase 2)
- **US1 (Phase 3) and US2 (Phase 4) can run in parallel** -- they are independent P1 stories on different files
- T027 and T028 can run in parallel (Phase 7)

---

## Parallel Example: US1 + US2

```
# These two stories can be worked in parallel (different ADR files):
Story 1: T005-T009 → writes docs/ADR/0010-agent-tiers.md
Story 2: T010-T016 → writes docs/ADR/0011-agent-roles.md
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T002)
2. Complete Phase 2: Foundational (T003-T004)
3. Complete Phase 3: US1 - Agent Tiers (T005-T009)
4. **STOP and VALIDATE**: ADR-0010 passes constitution compliance
5. This alone delivers value: the tier system is defined

### Incremental Delivery

1. Setup + Foundational → terminology locked
2. US1 (ADR-0010) → tiers defined
3. US2 (ADR-0011) → roles defined
4. US3 (ADR-0012) → channels defined
5. US4 (interaction matrix) → everything connected
6. Polish → index updated, all checks pass

### Parallel Strategy

1. Complete Setup + Foundational together
2. Split US1 and US2 in parallel (different ADR files)
3. US3 after US1+US2 converge
4. US4 after US3
5. Polish after US4

---

## Notes

- No code is produced. All tasks write or review markdown documents.
- Each ADR follows the standard format: Context, Decision, Consequences.
- Constitution compliance is the "test suite" for this feature.
- Commit after each completed ADR (atomic commits per ADR).
