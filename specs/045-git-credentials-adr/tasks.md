# Tasks: ADR — Git Credential Sharing

**Input**: Design documents from `/specs/045-git-credentials-adr/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, quickstart.md

**Tests**: Not applicable — this feature produces an ADR document, not code.

**Organization**: Tasks are grouped by user story (US1=Delivery Protocol, US2=Lifecycle, US3=Cross-Platform Broker).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different sections, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2, US3)
- All tasks target `docs/ADR/0024-git-credential-sharing.md`

---

## Phase 1: Setup

**Purpose**: Create the ADR file with metadata and context section

- [X] T001 Create ADR file with metadata header (title, status, date, depends-on) in docs/ADR/0024-git-credential-sharing.md
- [X] T002 Write Context section explaining gaps in ADR-0021 §5 that this ADR fills in docs/ADR/0024-git-credential-sharing.md

**Checkpoint**: ADR file exists with proper metadata and context.

---

## Phase 2: Foundational (Alternatives Analysis)

**Purpose**: Write the Alternatives Considered section — this MUST be complete before the Decision sections (US1–US3) since they reference the chosen alternative.

- [X] T003 Write Alternatives Considered section with 4 alternatives (A: Push-on-Provision, B: Pull-on-Demand, C: Hybrid, D: Heartbeat-Embedded) including scoring matrix in docs/ADR/0024-git-credential-sharing.md

**Checkpoint**: Alternatives section complete with scoring table. Alternative C (Hybrid) identified as chosen.

---

## Phase 3: User Story 1 — Credential Delivery Protocol (Priority: P1)

**Goal**: Write the core Decision sections covering delivery protocol, multi-repo dispatch, and security invariants.

**Independent Test**: ADR has §1 (Delivery Protocol), §3 (Multi-Repository Dispatch), and §6 (Security Invariants) sections complete with enough detail for an implementor to build the system.

### Implementation for User Story 1

- [X] T004 [US1] Write §1 — Credential Delivery Protocol section: describe Hybrid approach (pre-task provision + on-demand renewal), fencing token correlation between ProvisionCredentials and AssignTask, include sequence diagram for happy-path provision+use in docs/ADR/0024-git-credential-sharing.md
- [X] T005 [P] [US1] Write §3 — Multi-Repository Dispatch section: URL-based credential routing, longest-prefix match, multi-credential ProvisionCredentials payload in docs/ADR/0024-git-credential-sharing.md
- [X] T006 [P] [US1] Write §6 — Security Invariants section: enumerate 5 invariants (no-log, no-checkpoint, no-env, no-working-memory, encrypted-in-transit) with enforcement mechanism for each in docs/ADR/0024-git-credential-sharing.md

**Checkpoint**: Core delivery protocol, multi-repo dispatch, and security invariants documented. An implementor could build the ProvisionCredentials flow from this.

---

## Phase 4: User Story 2 — Credential Lifecycle (Priority: P2)

**Goal**: Write the lifecycle sections covering the credential lease model and drain-based revocation.

**Independent Test**: ADR has §2 (Credential Lease Model) and §4 (Credential Lifecycle) sections with sequence diagrams for provision, renewal, and drain-wipe.

### Implementation for User Story 2

- [X] T007 [US2] Write §2 — Credential Lease Model section: in-memory lease entity, fencing token binding, state transitions (ACTIVE → RENEWING → WIPED) in docs/ADR/0024-git-credential-sharing.md
- [X] T008 [US2] Write §4 — Credential Lifecycle section: provision before AssignTask, proactive renewal at 80% TTL, reactive renewal on 401/403, drain-wipe on DIRECTIVE_DRAIN_NODE/DIRECTIVE_UNENROLL_PROJECT; include sequence diagrams for renewal and drain-wipe in docs/ADR/0024-git-credential-sharing.md

**Checkpoint**: Full credential lifecycle documented with state machine and sequence diagrams. Drain-based revocation clearly tied to existing directive infrastructure.

---

## Phase 5: User Story 3 — Cross-Platform Broker (Priority: P3)

**Goal**: Write the cross-platform broker section covering Linux and Windows IPC.

**Independent Test**: ADR has §5 (Cross-Platform Broker) section specifying both Unix socket and Windows named pipe designs with access control models.

### Implementation for User Story 3

- [X] T009 [US3] Write §5 — Cross-Platform Credential Broker section: Unix domain socket path + permissions, Windows named pipe path + ACL, GIT_ASKPASS helper binary design, trait abstraction for IPC transport in docs/ADR/0024-git-credential-sharing.md

**Checkpoint**: Broker design covers both platforms with concrete IPC paths and access control mechanisms.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Complete the ADR with consequences, constitution compliance, and index update.

- [X] T010 Write Consequences section (what becomes easier, what becomes harder) in docs/ADR/0024-git-credential-sharing.md
- [X] T011 [P] Write Constitution Compliance section mapping to Principles I–VI in docs/ADR/0024-git-credential-sharing.md
- [X] T012 [P] Update ADR index in docs/ADR/README.md to include ADR-0024
- [X] T013 Review full ADR against quickstart.md validation checklist and fix any gaps in docs/ADR/0024-git-credential-sharing.md

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — creates the ADR file
- **Foundational (Phase 2)**: Depends on Setup — writes alternatives that Decision sections reference
- **US1 (Phase 3)**: Depends on Phase 2 — references chosen alternative in delivery protocol
- **US2 (Phase 4)**: Depends on Phase 2 — references chosen alternative in lifecycle design
- **US3 (Phase 5)**: Depends on Phase 2 — references chosen alternative for broker design
- **Polish (Phase 6)**: Depends on Phases 3–5 — consequences and compliance review the complete ADR

### User Story Dependencies

- **US1 (P1)**: Can start after Phase 2. No dependency on US2 or US3.
- **US2 (P2)**: Can start after Phase 2. References §1 from US1 but can be written in parallel since both derive from research.md.
- **US3 (P3)**: Can start after Phase 2. Independent of US1 and US2.

### Parallel Opportunities

- T005 and T006 can run in parallel within US1 (different ADR sections)
- US1, US2, and US3 can all proceed in parallel after Phase 2 (different §N sections)
- T011 and T012 can run in parallel in the Polish phase

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001–T002)
2. Complete Phase 2: Alternatives (T003)
3. Complete Phase 3: US1 — Delivery Protocol (T004–T006)
4. **STOP and VALIDATE**: ADR has context, alternatives, and core delivery protocol
5. This is already a reviewable ADR draft

### Incremental Delivery

1. Setup + Alternatives → ADR skeleton
2. Add US1 → Core delivery protocol documented
3. Add US2 → Full lifecycle coverage
4. Add US3 → Cross-platform completeness
5. Polish → Constitution compliance, consequences, index update

---

## Notes

- All tasks target a single file (`docs/ADR/0024-git-credential-sharing.md`) except T012 (README.md index)
- Since this is a documentation feature, "parallel" means different sections can be drafted independently
- Sequence diagrams should use ASCII art (consistent with existing ADRs in the project)
- Commit after each phase completion for clean review history
