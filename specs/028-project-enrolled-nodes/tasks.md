# Tasks: Project Enrolled Nodes Display

**Input**: Design documents from `/specs/028-project-enrolled-nodes/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Tests**: Constitution mandates unit tests for all business logic and integration tests for cross-component features. E2e test already exists and will be extended.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: No new project initialization needed. The control plane and frontend already exist.

_(No tasks — existing project structure is sufficient)_

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Backend endpoint and API client that all user stories depend on

- [ ] T001 Add `EnrolledNodeResponse` case class and circe/tapir codecs in `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala`
- [ ] T002 Add `GET /api/v1/projects/{project_id}/nodes` endpoint definition and route in `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala` (uses `EnrollmentService.listEnrolledNodes`, authorization via `ViewNodes` permission, sorted by enrollment date descending)
- [ ] T003 Register the new endpoint and route in `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` (add to `enrollmentEndpoints.endpoints` and `enrollmentEndpoints.routes` lists — verify if auto-included)
- [ ] T004 Add `listEnrolledNodes(projectId)` function in `control-plane/src/main/resources/static/js/api.js`
- [ ] T005 Compile and run unit tests to verify endpoint is included in OpenAPI spec via `control-plane/src/test/scala/.../api/OpenApiSpec.scala`

**Checkpoint**: REST endpoint functional, API client ready — frontend views can now be built

---

## Phase 3: User Story 1 — View enrolled nodes for a project (Priority: P1)

**Goal**: Display all enrolled nodes as cards on a project detail page accessible from the project list.

**Independent Test**: Navigate to a project with enrolled nodes and verify the list displays correctly. Navigate to a project with no nodes and verify the empty state.

### Implementation for User Story 1

- [ ] T006 [US1] Create `renderNodes(app, params)` view in `control-plane/src/main/resources/static/js/views/nodes.js` — renders project name heading, back button, and enrolled nodes list (calls `api.listEnrolledNodes(projectId)`). Show loading state, empty state ("No nodes enrolled yet"), and error state with retry.
- [ ] T007 [US1] Add route `#/tenants/:tenantId/projects/:projectId` in `control-plane/src/main/resources/static/index.html` — import `renderNodes` from `nodes.js` and register with `onRoute`
- [ ] T008 [US1] Make project cards clickable in `control-plane/src/main/resources/static/js/views/projects.js` — change `card-static` to `card`, add click handler navigating to `#/tenants/${tenantId}/projects/${projectId}`

**Checkpoint**: Users can navigate from project list to project detail page and see enrolled nodes

---

## Phase 4: User Story 2 — Node status indicators (Priority: P2)

**Goal**: Color-coded status badges (Active=green, Draining=amber, Decommissioned=gray) and last heartbeat display on each node card.

**Independent Test**: View nodes in different statuses and verify correct badge colors and heartbeat timestamps.

### Implementation for User Story 2

- [ ] T009 [US2] Add CSS classes for node status badges in `control-plane/src/main/resources/static/css/app.css` — `.badge-active` (green), `.badge-draining` (amber), `.badge-decommissioned` (gray), plus `.node-card` layout styles for hostname, resources, and timestamps
- [ ] T010 [US2] Update node card rendering in `control-plane/src/main/resources/static/js/views/nodes.js` — add status badge with appropriate CSS class, format `lastHeartbeatAt` as relative time or "Never" if null, format `decommissionedAt` if present, truncate long hostnames with ellipsis

**Checkpoint**: Node cards show color-coded status badges and formatted timestamps

---

## Phase 5: User Story 3 — Navigate back from project detail (Priority: P2)

**Goal**: Back button on project detail page returns to tenant's project list.

**Independent Test**: Click back from project detail and verify return to the correct tenant's project list.

### Implementation for User Story 3

- [ ] T011 [US3] Wire back button in `control-plane/src/main/resources/static/js/views/nodes.js` — navigate to `#/tenants/${tenantId}/projects` on click, display tenant name in toolbar (fetch from tenant list API or pass via URL params)

**Checkpoint**: Full navigation loop works: tenants → projects → project detail (nodes) → back to projects

---

## Phase 6: Polish & Cross-Cutting Concerns

- [ ] T012 Extend `e2e/enrollment.spec.ts` — after enrolling a node, navigate to the project in the UI and verify the enrolled node appears in the node list with correct hostname and status
- [ ] T013 Run full test suite: `sbt test` (unit + integration) and `npx playwright test` (e2e) to verify no regressions
- [ ] T014 Commit, push, and verify CI pipeline passes

---

## Dependencies & Execution Order

### Phase Dependencies

- **Foundational (Phase 2)**: No dependencies — can start immediately
- **User Story 1 (Phase 3)**: Depends on Phase 2 (endpoint + API client)
- **User Story 2 (Phase 4)**: Can be done in parallel with US1 (CSS is independent), but node card rendering in T010 depends on T006
- **User Story 3 (Phase 5)**: Depends on T006 (back button is part of the nodes view)
- **Polish (Phase 6)**: Depends on all user stories complete

### User Story Dependencies

- **User Story 1 (P1)**: Depends on Phase 2 only — core feature
- **User Story 2 (P2)**: Depends on US1 (T006) for the node card template, but CSS (T009) is independent
- **User Story 3 (P2)**: Depends on US1 (T006) for the view structure — back button wiring

### Parallel Opportunities

- T001 and T004 can be done in parallel (Scala model vs JS API client)
- T009 (CSS badges) can be done in parallel with T006-T008 (different files)
- T012 (e2e test extension) is independent of T009-T011

---

## Parallel Example: Foundational Phase

```
# These can run in parallel (different files):
Task T001: Add EnrolledNodeResponse model in EnrollmentEndpoints.scala
Task T004: Add listEnrolledNodes function in api.js
```

## Parallel Example: User Stories 1 + 2

```
# CSS badges (US2) can be done while building the view (US1):
Task T009: Add badge CSS classes in app.css
Task T006: Create renderNodes view in nodes.js
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 2: Foundational (T001-T005)
2. Complete Phase 3: User Story 1 (T006-T008)
3. **STOP and VALIDATE**: Navigate to a project and see enrolled nodes
4. Deploy/demo if ready

### Incremental Delivery

1. Foundational → Endpoint + API client ready
2. User Story 1 → Node list visible → Deploy/Demo (MVP!)
3. User Story 2 → Color-coded badges + timestamps → Deploy/Demo
4. User Story 3 → Back navigation → Deploy/Demo
5. Polish → E2e test + CI validation

---

## Notes

- No new database migrations needed — reuses existing `node_registrations` table
- The `enrollmentEndpoints` routes are already wired in `Main.scala` — verify if adding to the `endpoints` and `routes` lists in `EnrollmentEndpoints` is sufficient (likely yes)
- The existing `OpenApiSpec` will auto-validate the new endpoint's presence in the OpenAPI document
- Total: 14 tasks across 6 phases
