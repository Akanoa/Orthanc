# Tasks: Tech Stack Exploration

**Input**: Design documents from `/specs/001-tech-stack-exploration/`
**Prerequisites**: plan.md, spec.md, research.md

**Deliverable**: Architecture Decision Records in `docs/ADR/` at
repository root. Each ADR is a standalone markdown file following a
consistent format (Title, Status, Context, Decision, Consequences).

**Note**: The research and analysis work (Rust vs Scala evaluation,
hybrid architecture analysis, Smithy vs Protobuf analysis) is already
complete in `specs/001-tech-stack-exploration/research*.md`. The
remaining work is to distill those findings into clean, permanent
ADR documents.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to

---

## Phase 1: Setup

**Purpose**: Create ADR directory and numbering convention

- [x] T001 Create docs/ADR/ directory and write docs/ADR/README.md with ADR format template, numbering convention (NNNN-title.md), and index of decisions

**Checkpoint**: ADR directory ready

---

## Phase 2: Architecture Decision Records

**Purpose**: Distill all research findings into permanent ADRs.
All tasks are parallelizable (each writes to a separate file).

- [x] T002 [P] Write docs/ADR/0001-hybrid-architecture.md: Scala control plane + Rust node agents. Context from research.md Section 4 (hybrid analysis, gains/risks, precedents). This is the foundational decision all others build on.
- [x] T003 [P] Write docs/ADR/0002-primary-languages.md: Scala 3.5+/JVM 21 for control plane, Rust stable for node agents. Context from research.md Section 1 (comparison matrix, weighted scores 48 vs 50, rationale).
- [x] T004 [P] Write docs/ADR/0003-cross-language-idl.md: Protobuf/gRPC as the cross-language contract format. Context from research.md Section 5 (Smithy vs Protobuf, three options evaluated, Option A chosen).
- [x] T005 [P] Write docs/ADR/0004-control-plane-web-framework.md: Pekko HTTP + Tapir for control plane REST API. Context from research.md TDR-002.
- [x] T006 [P] Write docs/ADR/0005-persistent-storage.md: ScalikeJDBC + PostgreSQL + Flyway. Context from research.md TDR-003.
- [x] T007 [P] Write docs/ADR/0006-inter-node-transport.md: Pekko gRPC (ScalaPB) + Pekko Cluster Remoting. Context from research.md TDR-004.
- [x] T008 [P] Write docs/ADR/0007-authentication.md: Yubico java-webauthn-server for passkey/WebAuthn. Context from research.md TDR-005.
- [x] T009 [P] Write docs/ADR/0008-frontend.md: Scala.js + Laminar (MVP), migration path to TS/React. Context from research.md TDR-006.
- [x] T010 [P] Write docs/ADR/0009-ai-provider-integration.md: Custom adapter trait + sttp/reqwest per provider. Context from research.md TDR-007.

**Checkpoint**: All 9 ADRs written. Each contains Context, Decision,
and Consequences sections referencing the detailed research in
specs/001-tech-stack-exploration/.

---

## Phase 3: Validation

**Purpose**: Verify completeness and constitution compliance

- [x] T011 Verify all ADRs reference constitution principles where applicable and update docs/ADR/README.md index with final list of decisions
- [x] T012 Verify SC-001 (comparison matrix exists in research.md), SC-002 (each architectural layer has a decision record), SC-004 (ADRs are self-explanatory to an unfamiliar reviewer)

**Checkpoint**: Feature complete. All success criteria validated.

---

## Dependencies & Execution Order

- **Phase 1**: No dependencies -- start immediately
- **Phase 2**: Depends on Phase 1. All T002-T010 are parallel (separate files).
- **Phase 3**: Depends on all Phase 2 ADRs being written.

### Parallel Opportunities

```
Phase 2:
  T002 || T003 || T004 || T005 || T006 || T007 || T008 || T009 || T010
  -- all parallel (9 independent files)

Phase 3:
  T011 -- after all ADRs
  T012 -- after T011
```

---

## Notes

- The research work is already done. Tasks T002-T010 are distillation
  tasks: extract the decision, context, and consequences from the
  existing research documents into clean ADR format.
- US3 (PoC skeleton) is deferred. The skeleton can be a separate
  feature spec if/when the team wants to validate the stack in
  practice. The ADRs are the binding deliverable for this feature.
