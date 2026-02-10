# Tasks: Node-to-Control-Plane Communication

**Input**: Design documents from `specs/005-node-comms/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup

**Purpose**: Create the proto directory structure and verify existing contracts are consistent before extending them.

- [x] T001 Create directory `proto/orthanc/node/v1/` for the new `orthanc.node.v1` package
- [x] T002 Verify existing proto field numbers in `proto/orthanc/uruk/v1/uruk_task.proto`, `proto/orthanc/uruk/v1/uruk_execution.proto`, and `proto/orthanc/uruk/v1/uruk_observability.proto` to confirm planned extension field numbers (17, 5, 7, 8, 3, 4) are unused

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Apply backward-compatible proto extensions and create the new node routing package. All user stories depend on these proto changes.

**CRITICAL**: No user story work can begin until this phase is complete.

- [x] T003 [P] Add `string project_id = 17` to `AssignTaskRequest` in `proto/orthanc/uruk/v1/uruk_task.proto` with field comment documenting routing semantics (FR-001, FR-002)
- [x] T004 [P] Add `string project_id = 5` to `SpawnRequest` and `string parent_project_id = 7` to `ChildResultDelivery` in `proto/orthanc/uruk/v1/uruk_execution.proto` with field comments (FR-006, FR-012)
- [x] T005 [P] In `proto/orthanc/uruk/v1/uruk_observability.proto`: add fields `string project_id = 8` to `HeartbeatRequest`, `string project_id = 8` to `ResourceUsage`, `string directive_id = 3` to `Directive`, `string target_task_id = 4` to `Directive`; add enum value `DIRECTIVE_UNENROLL_PROJECT = 4` to `DirectiveType` (FR-010, FR-011, FR-016)
- [x] T006 [P] Create `proto/orthanc/node/v1/node_routing.proto` with `RoutingTableEntry`, `ProjectConnection`, `ProjectConnectionStatus`, and `DispatchResult` types, plus the dispatch pipeline documentation comment block, from `specs/005-node-comms/contracts/node_routing.proto` (FR-004, FR-005)
- [x] T007 Validate all modified protos compile cleanly: run `protoc --proto_path=proto --descriptor_set_out=/dev/null proto/orthanc/uruk/v1/*.proto proto/orthanc/node/v1/*.proto` (or equivalent) to verify no field number conflicts or syntax errors
- [x] T008 Update `proto/orthanc/enrollment/v1/node_enrollment_ext.proto` to cross-reference the new extensions: add a comment noting that `project_id` on `AssignTaskRequest` (field 17), `HeartbeatRequest` (field 8), `ResourceUsage` (field 8), and `DIRECTIVE_UNENROLL_PROJECT` (enum value 4) are now applied in the canonical protos per feature 005

**Checkpoint**: All proto extensions applied. Proto compilation succeeds. User story implementation can begin.

---

## Phase 3: User Story 1 - Control Plane Dispatches a Task to a Specific Uruk (Priority: P1)

**Goal**: Define the complete inbound message dispatch pipeline: control plane sends a task assignment to a node, node authenticates via mTLS, routes via (project_id, task_id) lookup, validates fencing token, and dispatches to the correct Uruk's signal channel.

**Independent Test**: Assign a task from the control plane to a node enrolled in two projects; verify the task is routed to an Uruk in the correct project and rejected for the wrong project.

- [x] T009 [US1] Write ADR-0018 Section 1: "Inbound Message Dispatch Pipeline" in `docs/ADR/0018-node-comms.md` -- define the 6-step dispatch algorithm (authenticate project_id from mTLS cert, extract task_id, routing table lookup, fencing token validation, signal channel dispatch, return DispatchResult), referencing `DispatchResult` enum from `node_routing.proto`; explicitly state that the control plane addresses messages by (node_id, project_id, task_id) and never needs knowledge of the node's internal Uruk topology or signal channel handles (FR-001, FR-002, FR-003, FR-004, FR-005, FR-007, FR-013, FR-014)
- [x] T010 [US1] Write ADR-0018 Section 2: "Routing Table Lifecycle" in `docs/ADR/0018-node-comms.md` -- define entry creation on `AssignTask`, removal on Uruk termination, composite key (project_id, task_id), and concurrent access semantics (FR-004, FR-008, FR-018)
- [x] T011 [US1] Write ADR-0018 Section 3: "Project Connection Model" in `docs/ADR/0018-node-comms.md` -- define per-project gRPC connection established at enrollment using mTLS certificate, connection state machine (CONNECTED → RECONNECTING → DISCONNECTED, CONNECTED → DRAINING → DISCONNECTED), reconnection strategy (FR-001, FR-003, FR-013)
- [x] T012 [US1] Write ADR-0018 Section 4: "Cancellation Routing" in `docs/ADR/0018-node-comms.md` -- define how `CancelTask` RPC is routed to specific Uruk via same dispatch pipeline, and how `RevokeAssignment` targets stale fencing tokens (FR-009, FR-017)

**Checkpoint**: Inbound dispatch pipeline fully defined. A task assignment can be traced from control plane → mTLS auth → routing table → Uruk signal channel.

---

## Phase 4: User Story 2 - Uruk Reports Progress Back to Control Plane (Priority: P1)

**Goal**: Define the outbound message attribution model: every message from a Uruk carries project_id, task_id, and fencing_token for control plane state management and quota accounting.

**Independent Test**: Run a single Uruk through a multi-step task; verify each checkpoint and step-completion message arrives at the control plane with correct project and task attribution.

- [x] T013 [US2] Write ADR-0018 Section 5: "Outbound Message Attribution" in `docs/ADR/0018-node-comms.md` -- define how every Uruk-to-control-plane message (`PersistCheckpoint`, `ReportStepCompletion`, `StoreBlob`) includes project_id, task_id, and fencing_token; define the node's responsibility to inject project_id from the connection context; define control-plane-side audit logging requirement (every inbound Uruk message logged with project_id, task_id, timestamp to audit trail) (FR-006, FR-016)
- [x] T014 [US2] Write ADR-0018 Section 6: "Fencing Token Validation (Control Plane Side)" in `docs/ADR/0018-node-comms.md` -- define how the control plane validates fencing tokens on every inbound Uruk message using PostgreSQL `WHERE fencing_token = $expected`, rejection semantics, and how rejected Uruks enter terminal state (FR-007)
- [x] T015 [US2] Write ADR-0018 Section 7: "Child Result Delivery Routing" in `docs/ADR/0018-node-comms.md` -- define the cross-node flow: child completes on Node-2, control plane uses `parent_project_id` (field 7) and `parent_task_id` (field 1) from `ChildResultDelivery` to route the result to the parent organizer on Node-1 via the correct project connection (FR-012)

**Checkpoint**: Outbound attribution and cross-node result routing fully defined. Bidirectional message flow complete.

---

## Phase 5: User Story 3 - Node Multiplexes Heartbeats Across Projects (Priority: P2)

**Goal**: Define per-project heartbeat independence, directive delivery semantics, and idempotency tracking.

**Independent Test**: Enroll a node in three projects; verify three independent heartbeat streams exist; send a drain directive on one stream and confirm the other two remain active.

- [x] T016 [US3] Write ADR-0018 Section 8: "Per-Project Heartbeat Multiplexing" in `docs/ADR/0018-node-comms.md` -- define how each project enrollment maintains its own bidirectional heartbeat stream on its own gRPC connection, carrying project-scoped `ResourceUsage` and `UrukState`; define independence guarantee: failure of one stream has zero effect on others (FR-010)
- [x] T017 [US3] Write ADR-0018 Section 9: "Directive Delivery and Idempotency" in `docs/ADR/0018-node-comms.md` -- define dual-path delivery (primary RPC + heartbeat fallback), `directive_id` (field 3) for idempotency tracking, `target_task_id` (field 4) for task-specific targeting, and the per-connection `applied_directives` set (FR-011)
- [x] T018 [US3] Write ADR-0018 Section 10: "Per-Project Graceful Draining" in `docs/ADR/0018-node-comms.md` -- define the draining flow triggered by `DIRECTIVE_UNENROLL_PROJECT`: connection transitions to DRAINING, node stops accepting new tasks for that project, in-flight Uruks continue executing to natural completion (no forced checkpoint or early termination), connection transitions to DISCONNECTED when all routing table entries for that project are removed; note that faster eviction requires separate DIRECTIVE_CANCEL_TASK per Uruk (FR-015)

**Checkpoint**: Heartbeat multiplexing, directive delivery, and per-project draining fully defined.

---

## Phase 6: User Story 4 - Node-Side Message Routing Under Load (Priority: P2)

**Goal**: Define concurrency guarantees for the routing table and signal channel dispatch under burst load conditions.

**Independent Test**: Simulate 8 concurrent messages targeting different Uruks on a fully loaded node; verify each message reaches the intended Uruk within 500ms with no head-of-line blocking.

- [x] T019 [US4] Write ADR-0018 Section 11: "Concurrent Dispatch Guarantees" in `docs/ADR/0018-node-comms.md` -- define O(1) hash map routing, per-Uruk signal channels preventing head-of-line blocking, backpressure handling (`DISPATCH_RESULT_CHANNEL_FULL`), and the guarantee that a long-running Uruk does not delay other Uruks' message delivery (FR-008, FR-017)
- [x] T020 [US4] Write ADR-0018 Section 12: "Terminated Uruk Handling" in `docs/ADR/0018-node-comms.md` -- define the race condition between Uruk termination and late-arriving messages: routing table removal is atomic, late messages receive `DISPATCH_RESULT_URUK_TERMINATED`, and the control plane treats this as needing redistribution (FR-005, FR-018)

**Checkpoint**: Concurrency model and edge cases under load fully defined.

---

## Phase 7: User Story 5 - Organizer Spawns Child Uruks via Control Plane (Priority: P3)

**Goal**: Define the spawn-and-collect multi-hop communication pattern for organizer Uruks.

**Independent Test**: Run an organizer that spawns two children (possibly on different nodes); verify spawn requests, child assignments, and result deliveries all flow correctly.

- [x] T021 [US5] Write ADR-0018 Section 13: "Spawn-and-Collect Communication Flow" in `docs/ADR/0018-node-comms.md` -- define the full multi-hop flow: organizer sends `SpawnRequest` with `project_id` (field 5) → control plane validates quota → assigns children to nodes → children execute and complete → control plane delivers `ChildResultDelivery` with `parent_project_id` (field 7) back to organizer's node → node routes to parent Uruk via routing table (FR-012, FR-014)
- [x] T022 [US5] Write ADR-0018 Section 14: "Spawn Rejection and Quota Enforcement" in `docs/ADR/0018-node-comms.md` -- define how `SpawnResponse.approved = false` is communicated back to the organizer, rejection reasons (quota exceeded, no available nodes), and graceful degradation behavior

**Checkpoint**: The most complex communication pattern (multi-hop spawn-and-collect) fully defined.

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: Finalize the ADR with cross-cutting sections, update the ADR index, and validate all artifacts.

- [x] T023 Write ADR-0018 preamble (Status, Context, references to ADR-0010/0013/0014/0017) and Consequences section in `docs/ADR/0018-node-comms.md`
- [x] T024 Write ADR-0018 "Alternatives Considered" section in `docs/ADR/0018-node-comms.md` -- consolidate rejected alternatives from `specs/005-node-comms/research.md` (multiplexed connections, actor-based routing, v2 service package, metadata-based project selection, envelope wrapper)
- [x] T025 Write ADR-0018 "Security Considerations" section in `docs/ADR/0018-node-comms.md` -- consolidate from spec: mTLS project isolation, fencing token validation, no credentials in payloads, audit attribution (Constitution Principle III)
- [x] T026 Write ADR-0018 "Constitution Compliance" table in `docs/ADR/0018-node-comms.md` -- map each of the 5 principles to specific ADR sections with evidence
- [x] T027 [P] Copy finalized protos from `specs/005-node-comms/contracts/` to `proto/orthanc/node/v1/` (production location) -- verify `node_routing.proto` is identical to the version created in T006
- [x] T028 [P] Update `docs/ADR/README.md` -- add ADR-0018 entry to the index table and add a "Node Communication" section with the message flow diagram and contracts table
- [x] T029 Terminology consistency pass across all feature artifacts: verify "routing table", "signal channel", "project connection", "directive", "dispatch" are used consistently in spec.md, data-model.md, contracts/, quickstart.md, and ADR-0018
- [x] T030 Cross-ADR reference validation: verify all ADR cross-references in ADR-0018 (0010, 0013, 0014, 0015, 0016, 0017) use correct file names and section titles
- [x] T031 Update `specs/005-node-comms/quickstart.md` with final ADR file path (`docs/ADR/0018-node-comms.md`) and add SC traceability table mapping SC-001 through SC-008 to ADR-0018 sections
- [x] T032 Constitution compliance review: verify ADR-0018 satisfies all 5 principles -- Incremental Complexity (self-contained increment), Contract-First (protos define boundaries), Security by Default (mTLS + fencing), Technology Agnosticism (language-agnostic protos), Distributed Resilience (failure modes + recovery)
- [x] T033 Mark all task checkboxes as complete in this file

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies -- can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 -- BLOCKS all user stories
- **US1 (Phase 3)**: Depends on Phase 2 -- can start after proto extensions are applied
- **US2 (Phase 4)**: Depends on Phase 2 -- can run in parallel with US1
- **US3 (Phase 5)**: Depends on Phase 2 -- can run in parallel with US1/US2
- **US4 (Phase 6)**: Depends on Phase 2 -- can run in parallel with US1/US2/US3
- **US5 (Phase 7)**: Depends on Phase 2 + benefits from US1/US2 context (routing table and attribution defined)
- **Polish (Phase 8)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: Independent after Phase 2 -- defines inbound dispatch
- **US2 (P1)**: Independent after Phase 2 -- defines outbound attribution. Cross-references US1 for child result routing (Section 7)
- **US3 (P2)**: Independent after Phase 2 -- defines heartbeat multiplexing
- **US4 (P2)**: Independent after Phase 2 -- defines concurrency model. Builds on routing table defined in US1
- **US5 (P3)**: Benefits from US1 (routing table) and US2 (attribution model) being defined first

### Within Each User Story

- ADR sections are written sequentially within a story (they build on each other)
- Proto extensions (Phase 2) must be complete before any ADR section references specific field numbers

### Parallel Opportunities

- T003, T004, T005, T006 can all run in parallel (different proto files)
- US1 through US4 can conceptually start in parallel after Phase 2
- T027 and T028 can run in parallel (different files)

---

## Parallel Example: Phase 2 (Foundational)

```
# Launch all proto extensions together (different files):
Task T003: "Add project_id=17 to AssignTaskRequest in uruk_task.proto"
Task T004: "Add project_id=5 to SpawnRequest, parent_project_id=7 to ChildResultDelivery in uruk_execution.proto"
Task T005: "Add directive fields to uruk_observability.proto"
Task T006: "Create node_routing.proto in proto/orthanc/node/v1/"
```

---

## Implementation Strategy

### MVP First (US1 + US2)

1. Complete Phase 1: Setup
2. Complete Phase 2: Foundational proto extensions
3. Complete Phase 3: US1 -- Inbound dispatch pipeline (ADR Sections 1-4)
4. Complete Phase 4: US2 -- Outbound attribution (ADR Sections 5-7)
5. **STOP and VALIDATE**: The core bidirectional communication model is complete and testable

### Incremental Delivery

1. Setup + Foundational → Proto extensions applied, compiling
2. US1 → Inbound dispatch defined → MVP foundation
3. US2 → Outbound attribution defined → Full bidirectional model
4. US3 → Heartbeat multiplexing → Liveness and directive delivery
5. US4 → Concurrency guarantees → Load handling
6. US5 → Spawn-and-collect → Complex multi-hop pattern
7. Polish → ADR finalized, indexed, cross-validated

---

## Notes

- This is a **contract-first ADR feature** -- tasks produce ADR sections and proto definitions, not source code
- Proto field numbers are coordinated with `node_enrollment_ext.proto` (feature 004) to avoid conflicts
- The ADR number 0018 follows the existing sequence (last was 0017 from feature 004)
- All user stories produce ADR sections in a single file (`docs/ADR/0018-node-comms.md`)
- No test tasks included -- this is a design/specification deliverable, not an implementation deliverable
