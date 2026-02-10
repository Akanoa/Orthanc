# Tasks: Node Enrollment — ADR and Contract Finalization

**Input**: Design documents from `/specs/004-node-enrollment/`
**Prerequisites**: plan.md (complete), spec.md (complete), research.md (complete), data-model.md (complete), contracts/ (complete)

**Organization**: Tasks are grouped by user story to enable independent writing and review of each section within ADR-0017. The deliverables are one Architecture Decision Record (ADR-0017), finalized Protobuf contracts, and an updated ADR index — not application code.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Path Conventions

- ADR: `docs/ADR/0017-node-enrollment.md`
- Contracts: `proto/orthanc/enrollment/v1/*.proto` (finalized from `specs/004-node-enrollment/contracts/`)
- Index: `docs/ADR/README.md`

---

## Phase 1: Setup

**Purpose**: Prepare the ADR and proto directory structure

- [x] T001 Create proto directory structure at `proto/orthanc/enrollment/v1/` for finalized contracts
- [x] T002 [P] Verify existing ADR numbering in `docs/ADR/` — confirm 0016 is the highest accepted ADR and 0017 is the next available number

**Checkpoint**: Directory structure ready for ADR and contract writing

---

## Phase 2: Foundational (Shared Terminology and Cross-ADR References)

**Purpose**: Lock down shared vocabulary and cross-reference structure before ADR writing begins

- [x] T003 Review and finalize entity definitions in `specs/004-node-enrollment/data-model.md` — confirm all field names, types, state machine transitions, and validation rules are internally consistent and match the proto contracts
- [x] T004 Review and finalize the Protobuf contracts in `specs/004-node-enrollment/contracts/` — confirm all message types, enum values, and service RPCs are self-consistent and cross-reference correctly. Verify `node_enrollment_ext.proto` extension fields are compatible with existing `orthanc.uruk.v1` message field numbering
- [x] T005 Create a cross-reference map (working document, not committed) listing which ADR-0017 sections reference which entities, contracts, and existing ADRs (0001-0016) — prevents contradictions during writing

**Checkpoint**: Terminology locked, contracts finalized, cross-reference map ready. ADR writing can begin.

---

## Phase 3: ADR-0017 — Enrollment Token Lifecycle (US1) (Priority: P1)

**Goal**: Define how project owners generate, list, and revoke enrollment tokens. The token carries project identity and desired resource envelope.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand the full token lifecycle without reading other sections.

### Implementation

- [x] T006 [US1] Write ADR-0017 Context section in `docs/ADR/0017-node-enrollment.md` — describe the gap: control-plane and data-plane architecture exist (ADRs 0001-0016) but no mechanism for nodes to securely join projects. Reference the "Project" as a new first-class entity, the GitLab CI runner registration model, and the Constitution mandates (Principle III: Security by Default, Principle V: Distributed Resilience requiring node registration with health-check and heartbeat)
- [x] T007 [US1] Write the Project Entity subsection within ADR-0017 Decision — document the minimal Project definition: UUID, name, owner_id, tenant_id (control-plane internal, invisible to nodes), max_enrolled_nodes. Reference ADR-0007 for owner authentication. Explain the single-owner model and why RBAC is deferred (Constitution Principle I: Incremental Complexity). Reference research.md Topic 5
- [x] T008 [US1] Write the Enrollment Token Model subsection within ADR-0017 Decision — document opaque random tokens (256-bit, base64url), SHA-256 hashing (raw token never stored), database lookup validation, single-use and multi-use modes, configurable expiration (default 24h, max 7d), status lifecycle (ACTIVE → EXPIRED/REVOKED/EXHAUSTED), and the resource envelope carried by the token. Document atomic consumption via `UPDATE ... WHERE status = 'active' AND usage_count < max_uses`. Reference research.md Topic 1 and `node_enrollment.proto` `CreateEnrollmentToken`, `ListEnrollmentTokens`, `RevokeEnrollmentToken` RPCs
- [x] T009 [US1] Write the Token Security subsection — document: tokens are bearer secrets shown once at creation (never retrievable), stored as SHA-256 hashes, transmitted only over TLS, and scoped exclusively to enrollment (FR-014: cannot access operational RPCs). Cover the separation of enrollment tokens from node credentials

**Checkpoint**: Token lifecycle fully documented. Reviewer understands token generation, validation, consumption, revocation, and security properties.

---

## Phase 4: ADR-0017 — Node Enrollment Flow (US2) (Priority: P1)

**Goal**: Define how nodes present enrollment tokens to receive per-project mTLS credentials and become registered members of a project.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand the complete enrollment flow from token presentation through credential issuance.

### Implementation

- [x] T010 [US2] Write the Enrollment Flow subsection within ADR-0017 Decision — document the three-party sequence: project owner generates token (out-of-band delivery to node operator), node presents token + capacity declaration to control plane, control plane validates (token active, project exists and owner matches (FR-017), capacity sufficient (FR-005/FR-009), per-tenant caps met (FR-019)), atomic transaction (insert registration + increment usage + issue certificate), returns credential. Include the sequence diagram from data-model.md. Reference `node_enrollment.proto` `EnrollNode` RPC
- [x] T011 [US2] Write the Node Credential Model subsection within ADR-0017 Decision — document per-project mTLS client certificates: X.509 certs signed by project-scoped intermediate CA, native gRPC integration, certificate serial tracking, one credential per node-per-project. Explain why mTLS was chosen over bearer tokens (native TLS integration, private key never leaves node, no custom interceptor). Reference research.md Topic 2
- [x] T012 [US2] Write the Capacity Validation subsection — document how the control plane enforces resource capacity at enrollment time: sum of existing ACTIVE reservations + requested resources <= node's declared total capacity. Cover all three dimensions (CPU, RAM, disk I/O). Document the comprehensive error message on shortfall (FR-005). Reference data-model.md Validation Rule 2
- [x] T013 [US2] Write the Reconnection After Restart subsection — document how enrolled nodes reconnect using their persisted credential (not the enrollment token). The node stores its per-project mTLS certificate on disk; on restart, it establishes gRPC channels using the stored credential. No re-enrollment needed unless the credential has been revoked

**Checkpoint**: Core enrollment flow fully documented. Reviewer understands token-to-credential conversion, capacity validation, and node reconnection.

---

## Phase 5: ADR-0017 — Multi-Project Enrollment (US3) (Priority: P2)

**Goal**: Define how a single node enrolls in multiple projects with resource quota partitioning.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand multi-project resource partitioning without reading US1/US2 in detail.

### Implementation

- [x] T014 [US3] Write the Multi-Project Resource Partitioning subsection within ADR-0017 Decision — document the control-plane reservation ledger (PostgreSQL `node_registrations` table), per-project Semaphore partitioning on the node side, and how heartbeats are per-project (one credential, one heartbeat stream per enrollment). Reference research.md Topic 3 and Topic 4
- [x] T015 [US3] Write the Per-Project Heartbeat Extension subsection — document the addition of `project_id` to `HeartbeatRequest`, per-project `ResourceUsage` reporting, independent failure detection per project, and the new `DIRECTIVE_UNENROLL_PROJECT` directive. Reference `node_enrollment_ext.proto` and existing `uruk_observability.proto`. Explain backward compatibility (empty `project_id` = legacy single-project mode)
- [x] T016 [US3] Write the Per-Project Task Assignment subsection — document the addition of `project_id` to `AssignTaskRequest` and how the node verifies enrollment before accepting tasks. Reference `node_enrollment_ext.proto`

**Checkpoint**: Multi-project architecture fully documented. Reviewer understands resource partitioning, per-project heartbeats, and task scoping.

---

## Phase 6: ADR-0017 — Unenrollment and Decommissioning (US4) (Priority: P2)

**Goal**: Define how nodes are removed from projects — both owner-initiated and automatic (heartbeat timeout).

**Independent Test**: ADR section can be reviewed standalone. A reader should understand both unenrollment paths and resource release.

### Implementation

- [x] T017 [US4] Write the Owner-Initiated Unenrollment subsection within ADR-0017 Decision — document the `UnenrollNode` RPC flow: project owner triggers unenrollment, control plane transitions registration to DRAINING, node receives drain directive (via `DIRECTIVE_UNENROLL_PROJECT` on heartbeat response or direct RPC), node checkpoints/redistributes in-flight Uruks, control plane transitions to DECOMMISSIONED, reserved resources released. Reference `node_enrollment.proto` `UnenrollNode` RPC
- [x] T018 [US4] Write the Heartbeat-Based Automatic Decommissioning subsection — document how heartbeat timeout triggers per-project decommissioning independently: control plane detects missed heartbeats for a specific project's credential, transitions registration to DRAINING then DECOMMISSIONED, redistributes tasks per ADR-0014, releases reserved resources. Emphasize per-project independence (one project's timeout doesn't affect others). Reference FR-018 and ADR-0013 heartbeat mechanism
- [x] T019 [US4] Write the Resource Release subsection — document that decommissioning releases reserved CPU, RAM, and disk I/O quotas, making them available for new enrollments. Document the SC-003 target (available within 10s excluding drain time)

**Checkpoint**: Unenrollment fully documented. Reviewer understands both owner-initiated and automatic decommissioning, drain semantics, and resource release.

---

## Phase 7: ADR-0017 — Credential Rotation and Revocation (US5) (Priority: P3)

**Goal**: Define per-project credential rotation with grace periods and forcible revocation for security incidents.

**Independent Test**: ADR section can be reviewed standalone. A reader should understand the rotation and revocation flows.

### Implementation

- [x] T020 [US5] Write the Credential Rotation subsection within ADR-0017 Decision — document: rotation issues a new certificate, old certificate enters GRACE_PERIOD (default 1 hour, configurable), both certificates are valid during the grace period, old certificate transitions to REVOKED at grace_deadline. Emphasize per-project isolation (rotation of one project's credential doesn't affect others). Reference `node_enrollment.proto` `RotateCredential` RPC and NodeCredential state machine from data-model.md
- [x] T021 [US5] Write the Forcible Revocation subsection — document: zero-grace-period revocation for security incidents, credential transitions directly to REVOKED, node's heartbeat is rejected on next TLS handshake, control plane detects via heartbeat timeout and redistributes tasks per ADR-0014. Reference `node_enrollment.proto` `RevokeCredential` RPC and FR-013

**Checkpoint**: Credential lifecycle fully documented. Reviewer understands rotation, grace periods, and emergency revocation.

---

## Phase 8: ADR-0017 — Consequences, Alternatives, and Compliance

**Goal**: Complete the ADR with consequences, alternatives considered, and constitution compliance.

### Implementation

- [x] T022 Write ADR-0017 Consequences section — cover: what becomes easier (secure node onboarding, multi-project resource sharing, per-project isolation, credential lifecycle management, audit trail), what becomes harder (mTLS CA management, per-project heartbeat overhead for many-project nodes, enrollment token operational workflows), what contracts are affected (new `NodeEnrollmentService`, extensions to `AssignTaskRequest` and `HeartbeatRequest`)
- [x] T023 Write ADR-0017 Alternatives Considered section — JWT enrollment tokens (rejected: no immediate revocation), bearer token credentials (rejected: no native TLS integration), single shared credential per node (rejected: no per-project isolation), OAuth2 client credentials (rejected: overengineered for closed system), Temporal for enrollment workflow (rejected: duplicate infrastructure). Reference research.md Topics 1-2
- [x] T024 Write ADR-0017 Constitution Compliance section — verify all 5 principles: I (self-contained increment, MVP = US1+US2), II (contracts defined before implementation), III (enrollment tokens as bearer secrets, mTLS credentials, audit trail, token-credential separation), IV (language-agnostic Protobuf contracts), V (heartbeat-based decommissioning, per-project isolation, atomic enrollment). Include the audit trail coverage for FR-015

**Checkpoint**: ADR-0017 complete and ready for review.

---

## Phase 9: Contract Finalization and Index Update

**Purpose**: Finalize all proto contracts in their production location and update the ADR index

- [x] T025 [P] Finalize `proto/orthanc/enrollment/v1/node_enrollment.proto` — copy from `specs/004-node-enrollment/contracts/node_enrollment.proto`, verify all message types referenced in ADR-0017 are present and consistent
- [x] T026 [P] Finalize `proto/orthanc/enrollment/v1/node_enrollment_ext.proto` — copy from `specs/004-node-enrollment/contracts/node_enrollment_ext.proto`, verify extension field numbers don't conflict with existing `orthanc.uruk.v1` messages
- [x] T027 Update `docs/ADR/README.md` — add ADR-0017 to the index table, add a "Node Enrollment" section summarizing how ADR-0017 connects to the existing control-plane (0001-0012) and data-plane (0013-0016) ADRs, and update the architecture diagram to show the enrollment flow

**Checkpoint**: All contracts in production location, ADR index updated.

---

## Phase 10: Polish and Cross-Cutting Concerns

**Purpose**: Final consistency pass, constitution compliance, and documentation

- [x] T028 Constitution compliance review — read ADR-0017 against each of the five constitutional principles. Verify all security requirements: (1) enrollment tokens are hashed and never stored in plaintext, (2) mTLS credentials per project, (3) token-credential separation (FR-014), (4) audit trail (FR-015), (5) all communication over TLS
- [x] T029 [P] Terminology consistency pass — grep ADR-0017 + contracts for inconsistent naming (e.g., "enrollment token" vs "registration token", "node credential" vs "node certificate", "unenroll" vs "deregister"). Normalize all occurrences
- [x] T030 [P] Cross-ADR reference validation — verify all "see ADR-NNNN" references point to correct sections, all proto message references match actual proto definitions, and all data-model.md entity references match actual field names
- [x] T031 Update `specs/004-node-enrollment/quickstart.md` — add final ADR file path, confirm reading order, verify glossary matches actual terminology used in ADR-0017
- [x] T032 Run quickstart.md validation — follow the reading order as a new reader would, verifying all links resolve, all referenced sections exist, and the narrative flows coherently
- [x] T033 [P] Success criteria traceability — map each success criterion (SC-001 through SC-008) to the ADR-0017 section(s) whose design decisions enable meeting that measurable outcome. Add a traceability table to `specs/004-node-enrollment/quickstart.md`
- [x] T034 Mark all task checkboxes in this file as complete
- [x] T035 [P] Document log sanitization requirements in ADR-0017 — enrollment token secrets and credential private keys MUST NOT appear in logs; only opaque identifiers (token_id, certificate serial) are permitted (FR-020). Add to the Security subsection written in T009 or to the Constitution Compliance section in T024. Reference Constitution Principle III

**Checkpoint**: All artifacts consistent, constitution-compliant, and ready for review.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 — BLOCKS all ADR writing
- **US1: Token Lifecycle (Phase 3)**: Depends on Phase 2. Includes ADR Context section — should be written first
- **US2: Enrollment Flow (Phase 4)**: Depends on Phase 2. Can run in parallel with Phase 3 (except Context section)
- **US3: Multi-Project (Phase 5)**: Depends on Phase 2. Can run in parallel with Phases 3-4
- **US4: Unenrollment (Phase 6)**: Depends on Phase 2. Can run in parallel with Phases 3-5
- **US5: Credential Rotation (Phase 7)**: Depends on Phase 2. Can run in parallel with Phases 3-6
- **Consequences/Compliance (Phase 8)**: Depends on Phases 3-7 (needs all Decision subsections)
- **Contract Finalization (Phase 9)**: Depends on Phase 8
- **Polish (Phase 10)**: Depends on Phase 9

### Within Each User Story Phase

- Context/overview section first (only in Phase 3)
- Decision subsections can be written in any order within a phase
- Consequences section last (Phase 8, after all Decision subsections)

### Parallel Opportunities

- Phases 3-7 (US1-US5 Decision subsections) can be written in parallel after Phase 2 completes, except the ADR Context section in T006 should be written first
- Within Phase 9, T025 and T026 can run in parallel
- Within Phase 10, T029, T030, and T033 can run in parallel

---

## Implementation Strategy

### MVP First (US1 + US2 Only)

1. Complete Phase 1: Setup
2. Complete Phase 2: Foundational (terminology + contract review)
3. Complete Phase 3: US1 — Token Lifecycle (includes ADR Context)
4. Complete Phase 4: US2 — Enrollment Flow
5. **STOP and VALIDATE**: Review token + enrollment sections for completeness
6. This delivers the core enrollment architecture: token generation → node enrollment → credential issuance

### Incremental Delivery

1. Setup + Foundational → Ready for writing
2. US1 + US2 (Phases 3-4) → Core enrollment (MVP)
3. US3 (Phase 5) → Multi-project support
4. US4 (Phase 6) → Unenrollment
5. US5 (Phase 7) → Credential rotation
6. Consequences + Compliance (Phase 8) → ADR complete
7. Contract Finalization + Polish (Phases 9-10) → Final review → Merge

### Full Sprint (Parallel)

With multiple agents/writers:
1. Complete Setup + Foundational together
2. One writer handles ADR Context (T006) + US1 (T007-T009)
3. Remaining US phases (4-7) can be written in parallel by separate writers
4. Reconvene for Phase 8 (Consequences — needs all Decision subsections)
5. Finalize contracts and index (Phase 9)
6. Consistency pass (Phase 10)

---

## Notes

- Deliverables are one ADR and finalized contracts, not application code
- **Contract tests** are scoped to the implementation feature, not this design feature
- ADR-0017 follows the existing format in `docs/ADR/` (Context, Decision, Consequences)
- The proto files in `specs/004-node-enrollment/contracts/` are the design-phase drafts; `proto/orthanc/enrollment/v1/` is the production location
- The ADR should be internally consistent and reference existing ADRs (0001-0016) by number
- Constitution compliance (especially Principle II: Contract-First and III: Security by Default) is verified in Phase 10
