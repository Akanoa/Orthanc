# Tasks: Project Skeleton

**Input**: Design documents from `/specs/013-project-skeleton/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, quickstart.md

**Tests**: Not requested — no test tasks generated.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Create the directory structure for new deliverables

- [x] T001 Create `docs/architecture/` directory

---

## Phase 2: User Story 2 - Understand Licensing Terms (Priority: P1)

**Goal**: Provide a valid BSD 3-Clause license file at the repository root so developers and legal teams can instantly determine licensing compatibility.

**Independent Test**: Verify `LICENSE` exists at root, contains valid BSD 3-Clause text with "Copyright (c) 2026 Noa", and matches the SPDX-compliant template.

### Implementation

- [x] T002 [US2] Create BSD 3-Clause license file at `LICENSE` using SPDX-compliant text with copyright line "Copyright (c) 2026 Noa" (no file extension, plain text, per research.md R-004)

**Checkpoint**: LICENSE file exists and would be detected as BSD-3-Clause by automated tools.

---

## Phase 3: User Story 3 - Understand the Architecture and Philosophy (Priority: P1)

**Goal**: Provide three architecture documents in `docs/architecture/` that synthesize the 22 ADRs into a coherent narrative covering system architecture, agent model, and design philosophy. Each document must cross-reference relevant ADRs by number and title.

**Independent Test**: Read the three architecture documents and verify a technical reader can understand the system's decomposition, agent model, and design principles without prior ADR knowledge. Verify every document contains at least one ADR cross-reference with a working relative link.

### Implementation

- [x] T003 [P] [US3] Write system architecture overview at `docs/architecture/00-overview.md` — cover hybrid architecture (Scala/Pekko control plane + Rust/Tokio node agents), communication (gRPC/Protobuf), storage (PostgreSQL), authentication (passkey/WebAuthn). Include Mermaid diagrams (flowchart syntax, not experimental C4). Cross-reference ADR-0001 through ADR-0007 and ADR-0009 using inline links per research.md R-005.
- [x] T004 [P] [US3] Write agent model document at `docs/architecture/01-agent-model.md` — cover capability grades (Executor/Organizer), role taxonomy (Architect, Merge Master, Developer, etc.), communication channels (text + git), task lifecycle (8-state machine), task trees and quotas, human-workflow interaction patterns, AI provider adapter model. Cross-reference ADR-0010 through ADR-0016, ADR-0019 through ADR-0021.
- [x] T005 [P] [US3] Write design philosophy document at `docs/architecture/02-design-philosophy.md` — present the six constitutional principles (Incremental Complexity, Contract-First Design, Security by Default, Technology Agnosticism, Distributed Resilience, Formal Verification) as external-facing narrative. Draw from `.specify/memory/constitution.md` but do not link to it publicly. Cross-reference ADR-0017, ADR-0018, ADR-0022. Link to 00-overview.md and 01-agent-model.md for concrete examples.

**Checkpoint**: Three architecture documents exist in `docs/architecture/`, each with ADR cross-references. A reader can understand the system without reading individual ADRs.

---

## Phase 4: User Story 1 - Discover the Project via README (Priority: P1)

**Goal**: Provide a comprehensive README.md at the repository root that serves as the project's front door — explaining purpose, vision, status, key concepts, technology decisions, directory structure, and linking to architecture docs and ADRs.

**Independent Test**: A new visitor with no prior context reads the README and can answer: "What is Orthanc?", "What problem does it solve?", "How is the project organized?", "What is its current status?"

**Why after US2/US3**: The README links to the LICENSE and architecture docs, so those must exist first.

### Implementation

- [x] T006 [US1] Write comprehensive README at `README.md` — include sections per research.md R-001: (1) title + tagline, (2) status badge (Pre-Alpha / Design Phase), (3) vision / what is Orthanc, (4) key concepts (virtual company, agents, nodes, orchestrator), (5) architecture summary with links to `docs/architecture/00-overview.md`, `01-agent-model.md`, `02-design-philosophy.md`, (6) technology decisions table with ADR links, (7) repository directory structure map (verify accuracy against actual repo layout — include `docs/`, `proto/`, `specs/`, `docs/ADR/`, `docs/RFC/`, `docs/architecture/`, `docs/verification/`), (8) project status and roadmap, (9) contributing guidance, (10) license reference pointing to `LICENSE`.

**Checkpoint**: README exists, links to architecture docs and LICENSE resolve, directory structure matches reality.

---

## Phase 5: User Story 4 - Navigate the Repository Structure (Priority: P2)

**Goal**: Ensure the documented repository structure in the README accurately reflects the actual directory layout, and that `docs/architecture/` is discoverable.

**Independent Test**: Compare the README's directory structure section against the actual repository layout. Every listed directory exists and every existing top-level directory is listed.

### Implementation

- [x] T007 [US4] Verify and update the directory structure section in `README.md` — list every actual top-level directory and `docs/` subdirectory with brief explanations. Remove any stale `nul` file artifacts from the repository (Windows bug — see MEMORY.md). Ensure no directory is missing or misrepresented.

**Checkpoint**: README directory map is 100% accurate. `docs/architecture/` is listed and navigable.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation across all deliverables

- [x] T008 [P] Validate all internal Markdown links across `README.md`, `docs/architecture/00-overview.md`, `01-agent-model.md`, `02-design-philosophy.md` — ensure no broken relative links to ADRs or between documents
- [x] T009 [P] Verify Mermaid diagrams in architecture docs render correctly in GitLab-flavored Markdown preview
- [x] T010 Run quickstart.md validation checklist against all deliverables

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **US2 - LICENSE (Phase 2)**: Depends on Phase 1 (trivially — just needs repo root)
- **US3 - Architecture (Phase 3)**: Depends on Phase 1 (`docs/architecture/` directory). T003, T004, T005 can all run in parallel.
- **US1 - README (Phase 4)**: Depends on Phase 2 (LICENSE exists) and Phase 3 (architecture docs exist to link to)
- **US4 - Navigation (Phase 5)**: Depends on Phase 4 (README exists to verify)
- **Polish (Phase 6)**: Depends on all previous phases

### User Story Dependencies

- **US2 (LICENSE)**: Independent — no dependencies on other stories
- **US3 (Architecture)**: Independent — no dependencies on other stories
- **US1 (README)**: Depends on US2 and US3 (links to their deliverables)
- **US4 (Navigation)**: Depends on US1 (verifies README accuracy)

### Parallel Opportunities

- T003, T004, T005 (three architecture docs) can all run in parallel — different files, no dependencies
- T002 (LICENSE) can run in parallel with T003/T004/T005 (architecture docs)
- T008, T009 (link validation, Mermaid validation) can run in parallel

### Parallel Example: Phase 2 + Phase 3

```
# These 4 tasks can all run simultaneously:
T002: Create LICENSE file
T003: Write docs/architecture/00-overview.md
T004: Write docs/architecture/01-agent-model.md
T005: Write docs/architecture/02-design-philosophy.md
```

---

## Implementation Strategy

### MVP First (US2 + US3 + US1)

1. Complete Phase 1: Setup (create directory)
2. Complete Phase 2 + Phase 3 in parallel: LICENSE + Architecture docs
3. Complete Phase 4: README (links to everything)
4. **STOP and VALIDATE**: All P1 stories are complete
5. Proceed to Phase 5 + 6 for polish

### Incremental Delivery

1. Phase 1 → Directory exists
2. Phase 2 → LICENSE available (project is legally usable)
3. Phase 3 → Architecture is documented (project is understandable)
4. Phase 4 → README ties everything together (project is discoverable)
5. Phase 5 → Navigation verified (project is navigable)
6. Phase 6 → All links and diagrams validated (project is polished)

---

## Notes

- This is a documentation-only feature: all tasks produce Markdown files, no code
- Architecture docs must synthesize ADRs, not duplicate them — cross-reference only
- README must reflect actual repo state at time of writing (verify directory structure)
- Mermaid diagrams: use flowchart/sequence syntax, avoid experimental C4 syntax
- Clean up any `nul` file artifacts (Windows protoc bug) during US4
