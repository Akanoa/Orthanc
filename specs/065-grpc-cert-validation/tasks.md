# Tasks: gRPC mTLS Certificate Identity Validation

**Input**: Design documents from `/specs/065-grpc-cert-validation/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md

**Organization**: US3 (shared extraction utility) is a foundational prerequisite for both US1 and US2, so it is placed in the Foundational phase. US1 and US2 are then independent and can be implemented in parallel.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2)

## Phase 1: Setup

**Purpose**: Enable pekko-http SSL session attribute (config change required before any cert extraction works)

- [x] T001 Enable SSL session attribute in control-plane/src/main/resources/application.conf — add `pekko.http.parsing.ssl-session-attribute = on` to the existing pekko config block

---

## Phase 2: Foundational — Shared Certificate Identity Extraction (US3)

**Purpose**: Create the shared PeerCertificateExtractor utility and GrpcRoutes header injection. This MUST be complete before US1 or US2 can validate identities.

- [x] T002 Create PeerCertificateExtractor in control-plane/src/main/scala/com/orthanc/controlplane/grpc/PeerCertificateExtractor.scala — implement `case class PeerIdentity(nodeId: UUID, projectId: UUID)`, `extractPeerIdentity(request: HttpRequest): Option[PeerIdentity]` that reads `AttributeKeys.sslSession` attribute, gets peer X509Certificate, parses CN (`node-<uuid>`) and OU (`project-<uuid>`) from X500Principal DN (RFC2253 format), returns structured PeerIdentity or None
- [x] T003 Modify GrpcRoutes.nativeHandler in control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcRoutes.scala — wrap the inner `ServiceHandler.concatOrNotFound(...)` handler: before delegating, call `PeerCertificateExtractor.extractPeerIdentity(request)` and inject `x-peer-node-id` and `x-peer-project-id` as `RawHeader`s on the enriched request. If extraction returns None (no cert / not mTLS port), pass request through unchanged.
- [x] T004 Add PeerCertificateExtractor unit tests in control-plane/src/test/scala/com/orthanc/controlplane/grpc/PeerCertificateExtractorSpec.scala — test DN parsing: valid `CN=node-<uuid>,OU=project-<uuid>,O=orthanc` returns correct PeerIdentity; malformed CN (missing `node-` prefix) returns None; missing OU returns None; empty DN returns None; UUID parsing failure returns None
- [x] T005 Run `sbt compile` — verify main + test sources compile

**Checkpoint**: PeerCertificateExtractor is implemented and tested. Identity headers are injected into gRPC requests. Service implementations can now read them from Metadata.

---

## Phase 3: User Story 1 — Prevent Cross-Project Credential Theft via Chat Channel (Priority: P1)

**Goal**: Validate certificate identity on ChatChannel NodeReady. Reject mismatched identity before any task assignment occurs.

**Independent Test**: Open a chat channel with cert for (nodeA, projectA) but NodeReady claiming projectB — must be rejected with PERMISSION_DENIED.

- [x] T006 [US1] Modify ChatExecutionServiceImpl.chatChannel in control-plane/src/main/scala/com/orthanc/controlplane/grpc/ChatExecutionServiceImpl.scala — in the `NodeReady` handler (Event.Ready case), read `metadata.getText("x-peer-node-id")` and `metadata.getText("x-peer-project-id")`. Compare against `ready.nodeId` and `ready.projectId`. If mismatch: log WARN with claimed vs cert identities (no secrets), send a `ControlPlaneChatEvent` with error status through the queue, and complete the queue (close stream). Do NOT call `chatNodeManager.registerNode`. If match or if headers are absent (non-mTLS port / enrollment): proceed as before.
- [x] T007 [US1] Add identity mismatch tests to ChatExecutionServiceSpec in control-plane/src/test/scala/com/orthanc/controlplane/grpc/ChatExecutionServiceSpec.scala — add tests: (1) NodeReady with matching cert headers → registration succeeds (existing behavior), (2) NodeReady with mismatched project → stream closes, node NOT registered in ChatNodeManager, (3) NodeReady with mismatched nodeId → stream closes
- [x] T008 [US1] Run `sbt test` — verify all existing + new ChatExecutionServiceSpec tests pass

**Checkpoint**: Chat channel identity spoofing is blocked. A node cannot register for a foreign project.

---

## Phase 4: User Story 2 — Prevent Heartbeat Identity Spoofing (Priority: P2)

**Goal**: Validate certificate identity on heartbeat requests. Reject mismatched identity before any state mutation.

**Independent Test**: Send a heartbeat with cert for (nodeA, projectA) but request claiming (nodeB, projectB) — must be rejected with PERMISSION_DENIED.

- [x] T009 [US2] Modify HeartbeatServiceImpl.heartbeat in control-plane/src/main/scala/com/orthanc/controlplane/grpc/HeartbeatServiceImpl.scala — at the start of the heartbeat method, read `metadata.getText("x-peer-node-id")` and `metadata.getText("x-peer-project-id")`. Compare against `request.nodeId` and `request.projectId`. If mismatch: log WARN with claimed vs cert identities, return a Future.failed with gRPC `PERMISSION_DENIED` status. If match or if headers are absent: proceed as before.
- [x] T010 [US2] Add identity mismatch tests to HeartbeatServiceSpec in control-plane/src/test/scala/com/orthanc/controlplane/grpc/HeartbeatServiceSpec.scala — add tests: (1) heartbeat with matching cert headers → processed normally, (2) heartbeat with mismatched nodeId → PERMISSION_DENIED, (3) heartbeat with mismatched projectId → PERMISSION_DENIED, (4) heartbeat without cert headers (enrollment port) → processed normally (no regression)
- [x] T011 [US2] Run `sbt test` — verify all existing + new HeartbeatServiceSpec tests pass

**Checkpoint**: Heartbeat identity spoofing is blocked. A node cannot send heartbeats for another node/project.

---

## Phase 5: Polish & Cross-Cutting Concerns

**Purpose**: Full test verification, final validation

- [x] T012 Run `sbt test` — verify all Scala tests pass (existing + all new tests)
- [x] T013 Run `cargo build` — verify Rust node agent still compiles (no changes expected, but sanity check)
- [x] T014 Run `cargo test` — verify Rust tests still pass

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (config must enable ssl-session-attribute)
- **US1 (Phase 3)**: Depends on Phase 2 (PeerCertificateExtractor + GrpcRoutes wrapper must exist)
- **US2 (Phase 4)**: Depends on Phase 2 (same foundational dependency as US1)
- **Polish (Phase 5)**: Depends on Phases 3 + 4

### Parallel Opportunities

- **Phase 3 and Phase 4 are fully independent** — US1 (ChatChannel) and US2 (Heartbeat) modify different files and can run in parallel after Phase 2 completes
- Within Phase 2: T002 and T004 are sequential (test depends on implementation), but T003 can run in parallel with T004 (different files)

---

## Parallel Example: US1 + US2 After Foundational

```bash
# After Phase 2 completes, both user stories can run simultaneously:
# Thread A: US1 — ChatChannel validation
T006: Modify ChatExecutionServiceImpl.scala
T007: Add ChatExecutionServiceSpec tests
T008: sbt test (US1 tests)

# Thread B: US2 — Heartbeat validation
T009: Modify HeartbeatServiceImpl.scala
T010: Add HeartbeatServiceSpec tests
T011: sbt test (US2 tests)
```

---

## Implementation Strategy

### MVP First (Phase 1 + 2 + 3)

1. Complete Phase 1: Enable SSL session attribute config
2. Complete Phase 2: PeerCertificateExtractor + GrpcRoutes injection
3. Complete Phase 3: US1 — Chat channel identity validation
4. **STOP and VALIDATE**: Verify chat channel rejects mismatched identities
5. This alone closes the HIGH-severity credential theft vulnerability

### Full Delivery

1. Setup + Foundational → Shared infrastructure ready
2. US1 → Chat channel secured (MVP — closes the HIGH vuln)
3. US2 → Heartbeat secured (completes the fix)
4. Polish → Full test suite validation

---

## Notes

- US3 (shared extraction utility) is placed in the Foundational phase because it is a prerequisite for both US1 and US2 — not an independent user story in the execution sense
- No database migrations required — all changes are in-memory identity validation
- No Rust node agent changes — the fix is entirely on the Scala control plane side
- No frontend changes — this is a server-side security fix
- The enrollment service (`enrollNode`) is NOT affected — it uses token-based auth (nodes don't have certificates yet during enrollment), so absent cert headers are treated as normal
