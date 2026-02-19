# Tasks: Node Unenroll from Project

**Input**: Design documents from `/specs/037-node-unenroll/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Tests**: Included — the constitution mandates unit tests for all business logic and contract tests for cross-boundary interactions.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: No project initialization needed — this feature extends an existing codebase. Phase 1 is empty.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Backend REST endpoint and API client function that all user stories depend on.

- [X] T001 Add `UnenrollNodeRequest` case class with Circe codecs and Tapir Schema to `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`
- [X] T002 Add `unenrollNodeEndpoint` Tapir endpoint definition (DELETE, path params, JSON body, error outputs, OpenAPI annotations) to `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`
- [X] T003 Add `unenrollNodeRoute` server logic (project auth → RBAC ManageNodes → service call → response mapping) to `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`
- [X] T004 Register new endpoint and route in `endpoints` and `routes` lists at bottom of `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`
- [X] T005 Add `unenrollNode(projectId, nodeId, reason)` function to `control-plane/src/main/resources/static/js/api.js`
- [X] T006 Add unit tests for unenroll endpoint (success, wrong status 409, not found 404, permission denied 404) in `control-plane/src/test/scala/com/orthanc/controlplane/api/EnrollmentEndpointsSpec.scala`
- [X] T007 Compile and run tests: `sbt test` from `control-plane/`

**Checkpoint**: REST endpoint operational. `DELETE /api/v1/projects/{projectId}/nodes/{nodeId}` returns 200 on success, 404/409 on error. API client function available in frontend. All tests pass.

---

## Phase 3: User Story 1 — Unenroll a node from the project node list (Priority: P1) 🎯 MVP

**Goal**: OWNER/ADMIN users see an unenroll button on ACTIVE and STALE node cards. Clicking it triggers the unenroll and updates the card status.

**Independent Test**: Log in as OWNER, navigate to a project with an ACTIVE node, click the unenroll button on the node card, confirm the action, verify the node card updates to DRAINING.

### Implementation for User Story 1

- [X] T008 [US1] Add `badge-stale` CSS class to `control-plane/src/main/resources/static/css/style.css` and update `statusClass()` in `control-plane/src/main/resources/static/js/views/nodes.js` to return `"stale"` for STALE status
- [X] T009 [US1] Pass `canManageNodes` (OWNER/ADMIN check) and `projectId` into the node card rendering in `control-plane/src/main/resources/static/js/views/nodes.js`
- [X] T010 [US1] Add unenroll button to node card HTML template (visible only when `canManageNodes && (status === "ACTIVE" || status === "STALE")`) in `control-plane/src/main/resources/static/js/views/nodes.js`
- [X] T011 [US1] Add click handler for unenroll button that calls `api.unenrollNode()` and reloads the node list on success in `control-plane/src/main/resources/static/js/views/nodes.js`

**Checkpoint**: OWNER/ADMIN can unenroll ACTIVE and STALE nodes from the UI. MEMBER users do not see the button. DRAINING/DECOMMISSIONED nodes do not show the button. Node card updates to DRAINING after unenroll.

---

## Phase 4: User Story 2 — Confirmation dialog prevents accidental unenrollment (Priority: P2)

**Goal**: A confirmation dialog appears before the unenroll request is sent. Dismissing cancels the operation; confirming proceeds.

**Independent Test**: Click the unenroll button, verify `confirm()` dialog shows node hostname and warning text. Cancel → no API call. Confirm → API call proceeds.

### Implementation for User Story 2

- [X] T012 [US2] Wrap the unenroll API call in T011 with a `confirm()` dialog that displays the node hostname (or node ID if hostname is empty), the project name, and a warning ("This will initiate draining") in `control-plane/src/main/resources/static/js/views/nodes.js`

**Checkpoint**: Clicking unenroll shows a confirmation dialog. Cancelling does nothing. Confirming triggers the unenroll.

---

## Phase 5: User Story 3 — Feedback on unenroll success or failure (Priority: P2)

**Goal**: The UI displays a success or error notification after the unenroll request completes.

**Independent Test**: Unenroll a node → see success message. Attempt to unenroll an already-DRAINING node via direct API first, then click unenroll in UI → see error message.

### Implementation for User Story 3

- [X] T013 [US3] On successful unenroll, show a transient success message (e.g., "Node [hostname] is being drained") before reloading the node list in `control-plane/src/main/resources/static/js/views/nodes.js`
- [X] T014 [US3] On failed unenroll, show the error message via `alert()` and leave the node card unchanged in `control-plane/src/main/resources/static/js/views/nodes.js`

**Checkpoint**: Success feedback appears after unenroll. Error feedback appears on failure. Node card remains unchanged on error.

---

## Phase 6: Polish & Cross-Cutting Concerns

- [X] T015 Verify OpenAPI documentation renders correctly in Swagger UI at `/docs` for the new endpoint
- [X] T016 Run full test suite: `sbt test` from `control-plane/`
- [X] T017 Manual end-to-end validation: follow `specs/037-node-unenroll/quickstart.md` steps

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 2 (Foundational)**: No dependencies — can start immediately
- **Phase 3 (US1)**: Depends on T005 (API client function) from Phase 2
- **Phase 4 (US2)**: Depends on T011 (unenroll click handler) from Phase 3
- **Phase 5 (US3)**: Depends on T011 (unenroll click handler) from Phase 3
- **Phase 6 (Polish)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: Depends on Phase 2 (REST endpoint + API client). No dependencies on other stories.
- **US2 (P2)**: Depends on US1 (the unenroll button must exist before wrapping it with confirmation).
- **US3 (P2)**: Depends on US1 (the unenroll handler must exist before adding feedback). Can run in parallel with US2.

### Within Each Phase

- T001 → T002 → T003 → T004 (sequential — same file, each builds on prior)
- T005 is independent (different file — can run in parallel with T001-T004)
- T006 depends on T001-T004 (tests the endpoint)
- T007 depends on T006
- T008, T009 can run in parallel (different concerns in same file, but T009 is a prerequisite for T010)
- T012 modifies the handler from T011
- T013, T014 both modify the handler from T011 but can be done together

### Parallel Opportunities

```
Phase 2: T001-T004 (backend) ‖ T005 (frontend api.js)
Phase 3: T008 (CSS/statusClass) ‖ T009 (pass permissions)
Phase 5: US3 (T013-T014) ‖ US2 (T012) — both modify the same handler but independent logic
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 2: REST endpoint + API client + tests
2. Complete Phase 3: Unenroll button on node cards
3. **STOP and VALIDATE**: Test unenroll from the UI
4. Deploy/demo if ready

### Incremental Delivery

1. Phase 2 → REST endpoint works via curl → Deploy
2. + US1 → Unenroll button in UI → Deploy (MVP!)
3. + US2 → Confirmation dialog → Deploy
4. + US3 → Success/error feedback → Deploy
5. Phase 6 → Polish and validate → Feature complete

---

## Notes

- T001-T004 are logically sequential edits to the same file (`EnrollmentEndpoints.scala`). In practice, they can be done as a single editing session.
- T008-T014 all modify `nodes.js`. The task split reflects logical steps, not file boundaries. An implementer may combine them.
- The `confirm()` dialog (US2) is intentionally simple. A custom modal can replace it in a future UI framework migration (RFC-0008).
- No database migration needed — the `DRAINING` status already exists.
