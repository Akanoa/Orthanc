# Tasks: Post-Login Tenant & Project Dashboard

**Input**: Design documents from `/specs/025-tenant-project-ui/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Organization**: Tasks grouped by user story. Each story is independently testable after completion.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2, US3, US4, US5)
- Exact file paths included in descriptions

## Path Conventions

- **Backend**: `control-plane/src/main/scala/com/orthanc/controlplane/`
- **Frontend**: `control-plane/src/main/resources/static/`
- **Tests (backend)**: `control-plane/src/test/scala/com/orthanc/controlplane/`
- **Tests (E2E)**: `e2e/tests/`

---

## Phase 1: Setup (Frontend Infrastructure)

**Purpose**: Extract the monolithic `index.html` into modular files, establish the routing and API client infrastructure.

- [x] T001 Create directory structure: `static/css/`, `static/js/`, `static/js/views/`
- [x] T002 Create `static/css/app.css` — extract existing inline styles from `index.html` and add base layout styles for views (container, cards, buttons, forms, error/success messages)
- [x] T003 Create `static/js/api.js` — API client module exporting functions: `checkSession()`, `listTenants()`, `createTenant(name)`, `listInvitations()`, `acceptInvitation(id)`, `declineInvitation(id)`, `listProjects(tenantId)`, `createProject(tenantId, name)`, `logout()`. Each function wraps `fetch()` with JSON parsing and error handling (401 → throw specific error)
- [x] T004 Create `static/js/router.js` — hash-based router module: `navigate(path)`, `onRoute(pattern, handler)`, `start()`. Listens to `hashchange`, matches routes `#/login`, `#/tenants`, `#/tenants/:id/projects`, dispatches to registered handlers
- [x] T005 Create `static/js/webauthn.js` — extract existing WebAuthn `register()` and `authenticate()` functions plus base64url helpers from `index.html` into ES module. Export `register()`, `authenticate()`, `checkWebAuthnSupport()`
- [x] T006 Rewrite `static/index.html` — slim shell that loads `css/app.css`, imports JS modules (`api.js`, `router.js`, `webauthn.js`, views), contains a single `<div id="app">` mount point, initializes router on DOMContentLoaded
- [x] T007 Verify: open `http://localhost:8080` and confirm the page loads without JS errors (views will be empty stubs at this point)

**Checkpoint**: Modular file structure established, router functional, API client ready

---

## Phase 2: Foundational (Backend Response Extensions)

**Purpose**: Extend two API responses so the UI has the data it needs without N+1 calls. Compile and test.

**CRITICAL**: Frontend views depend on these fields. Must complete before US1/US2.

- [x] T008 Add `role: String` field to `TenantResponse` in `control-plane/src/main/scala/com/orthanc/controlplane/api/TenantEndpoints.scala`
- [x] T009 Update `listTenantsForAccount` in `control-plane/src/main/scala/com/orthanc/controlplane/service/TenantService.scala` to return the user's role alongside each tenant (query already joins `tenant_memberships`)
- [x] T010 Update `listTenantsRoute` in `TenantEndpoints.scala` to populate `TenantResponse.role` from the service result
- [x] T011 Update `createTenantRoute` in `TenantEndpoints.scala` to populate `TenantResponse.role` as `"Owner"` (creator is always Owner)
- [x] T012 Add `tenantName: String` field to `InvitationResponse` in `control-plane/src/main/scala/com/orthanc/controlplane/api/InvitationEndpoints.scala`
- [x] T013 Update invitation listing logic to join/fetch tenant name — update `toResponse` helper or `listMyInvitationsRoute` in `InvitationEndpoints.scala` to populate `tenantName`
- [x] T014 Update existing tests: fix `TenantEndpoints` and `InvitationEndpoints` test expectations for new fields in test files under `control-plane/src/test/`
- [x] T015 Run `sbt test` — verify all backend tests pass (both unit and integration) with the response extensions

**Checkpoint**: Backend API returns `role` on tenants and `tenantName` on invitations. All tests green.

---

## Phase 3: User Story 1 — Tenant Landing Page (Priority: P1) MVP

**Goal**: After login, user sees their tenant list with names and roles. Clicking a tenant navigates to its project list.

**Independent Test**: Log in, verify tenant list renders with tenant names and roles. Click a tenant, verify navigation to project list route.

### Implementation for User Story 1

- [x] T016 [US1] Create `static/js/views/login.js` — login view module: renders register/signin buttons, calls `webauthn.register()` or `webauthn.authenticate()`, on success calls `router.navigate('#/tenants')`
- [x] T017 [US1] Create `static/js/views/tenants.js` — tenant list view module: calls `api.listTenants()`, renders tenant cards (name, role badge), each card clickable → `router.navigate('#/tenants/{id}/projects')`. Shows empty state ("No tenants yet") when list is empty. Includes logout button calling `api.logout()` then `router.navigate('#/login')`
- [x] T018 [US1] Wire login view and tenants view into router in `static/index.html` — register route handlers: `#/login` → login view, `#/tenants` → tenants view. On page load: check session, if authenticated → `#/tenants`, else → `#/login`
- [x] T019 [US1] Add 401 interception in `static/js/api.js` — if any API call returns 401, navigate to `#/login`
- [x] T020 [US1] Verify: register a new account, confirm redirect to tenant list (empty state). Create a tenant via curl, refresh, confirm it appears with role.

**Checkpoint**: US1 complete — login → tenant list → click tenant navigates. Empty state works.

---

## Phase 4: User Story 2 — Project List Within a Tenant (Priority: P1)

**Goal**: Inside a tenant, user sees project list and can click projects. "Create Project" button visible based on role.

**Independent Test**: Navigate to a tenant with projects, verify list renders. Verify "Create Project" hidden for Viewer role.

### Implementation for User Story 2

- [x] T021 [US2] Create `static/js/views/projects.js` — project list view module: receives `tenantId` from router params, calls `api.listProjects(tenantId)`, renders project cards (name, creation date). Shows empty state ("No projects yet"). Includes "Back to tenants" link → `router.navigate('#/tenants')`. Shows tenant name in header (passed from tenants view or fetched)
- [x] T022 [US2] Add role-based "Create Project" visibility in `static/js/views/projects.js` — store the tenant's role (from the tenants list data or a lookup), show "Create Project" button only if role is Owner, Admin, or Member (not Viewer)
- [x] T023 [US2] Wire projects view into router in `static/index.html` — register route handler: `#/tenants/:id/projects` → projects view with parsed tenant ID
- [x] T024 [US2] Verify: navigate to a tenant with projects, confirm list renders. Test with Viewer role, confirm "Create Project" hidden.

**Checkpoint**: US2 complete — tenant → project list with role-based visibility. Back navigation works.

---

## Phase 5: User Story 3 — Create Tenant (Priority: P2)

**Goal**: User can create a new tenant from the landing page and is redirected to its (empty) project list.

**Independent Test**: Click "Create Tenant", enter name, submit, verify tenant created and redirect to project list.

### Implementation for User Story 3

- [x] T025 [US3] Add "Create Tenant" form to `static/js/views/tenants.js` — inline form (toggle visible on button click) with name input and submit button. On submit: validate name not empty, call `api.createTenant(name)`, on success navigate to `#/tenants/{newId}/projects`
- [x] T026 [US3] Add client-side validation in `static/js/views/tenants.js` — show error message if name is empty, show API error message if creation fails (400 response)
- [x] T027 [US3] Verify: click "Create Tenant", enter name, submit, confirm redirect to empty project list. Go back, confirm new tenant in list with "Owner" role.

**Checkpoint**: US3 complete — create tenant → redirect to project list. Validation works.

---

## Phase 6: User Story 4 — Pending Invitations (Priority: P2)

**Goal**: Tenant landing page shows pending invitations with accept/decline actions.

**Independent Test**: Have a pending invitation, verify it appears with tenant name. Accept it, verify tenant appears in list.

### Implementation for User Story 4

- [x] T028 [US4] Add invitations section to `static/js/views/tenants.js` — on view load, also call `api.listInvitations()`. Render invitations section below tenant list: each invitation shows tenant name (from `tenantName` field), accept button, decline button. Hidden or "No pending invitations" when empty
- [x] T029 [US4] Implement accept/decline handlers in `static/js/views/tenants.js` — accept button calls `api.acceptInvitation(id)`, on success refresh both tenant list and invitations. Decline button calls `api.declineInvitation(id)`, on success remove invitation from list. Show error message on failure (expired invitation, etc.)
- [x] T030 [US4] Verify: create invitation via API for the test user, refresh landing page, confirm invitation appears with tenant name. Accept, confirm tenant appears in list.

**Checkpoint**: US4 complete — invitations visible, accept/decline functional.

---

## Phase 7: User Story 5 — Create Project + Navigation (Priority: P2)

**Goal**: User can create projects within a tenant. Full navigation flow works (forward, back, browser history, logout).

**Independent Test**: Create project in tenant, verify it appears. Navigate back, forward, use browser back button.

### Implementation for User Story 5

- [x] T031 [US5] Add "Create Project" form to `static/js/views/projects.js` — inline form (toggle visible on button click, only if "Create Project" button is shown) with name input and submit. On submit: validate name not empty, call `api.createProject(tenantId, name)`, on success add project to list without full reload
- [x] T032 [US5] Add client-side validation in `static/js/views/projects.js` — show error message if name is empty, show API error message on failure (400/403)
- [x] T033 [US5] Verify browser history navigation — confirm back button from project list returns to tenants, forward returns to project list. Confirm `#/` redirects to `#/login` or `#/tenants` based on session state
- [x] T034 [US5] Verify: create project, confirm it appears in list. Navigate back to tenants, back to projects, confirm state preserved.

**Checkpoint**: US5 complete — project creation works, navigation fully functional.

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: Error handling, edge cases, E2E tests, final validation.

- [x] T035 [P] Add global error handling in `static/js/api.js` — handle network errors (fetch rejection), 500 responses, and unexpected response formats gracefully. Display user-friendly messages per the error contract
- [x] T036 [P] Add loading states to views in `static/js/views/tenants.js` and `static/js/views/projects.js` — show "Loading..." while API calls are in flight, disable buttons during submission
- [x] T037 Update existing E2E test `e2e/tests/webauthn.spec.ts` — the existing WebAuthn E2E test may need adjustments since the post-login UI now redirects to `#/tenants` instead of showing the PoC status div. Verify the test still passes or adapt selectors/assertions to the new dashboard flow
- [x] T038 Create E2E test `e2e/tests/dashboard.spec.ts` — Playwright test covering: register → see empty tenant list → create tenant → see empty project list → create project → see project in list → navigate back to tenants → logout → see login
- [x] T039 Run full backend test suite (`sbt test`) — verify no regressions from response extensions
- [x] T040 Run E2E tests (`cd e2e && npx playwright test`) — verify full dashboard flow and existing WebAuthn flow both pass
- [x] T041 Run quickstart.md manual validation steps (requires running control-plane + PostgreSQL)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately
- **Phase 2 (Backend)**: No dependencies on Phase 1 — can run in parallel
- **Phase 3 (US1)**: Depends on Phase 1 (frontend infra) + Phase 2 (backend `role` field)
- **Phase 4 (US2)**: Depends on Phase 3 (tenant list view exists to navigate from)
- **Phase 5 (US3)**: Depends on Phase 3 (tenant list view exists to add form to)
- **Phase 6 (US4)**: Depends on Phase 3 (tenant list view exists) + Phase 2 (backend `tenantName` field)
- **Phase 7 (US5)**: Depends on Phase 4 (project list view exists to add form to)
- **Phase 8 (Polish)**: Depends on all user stories complete

### User Story Dependencies

- **US1 (Tenant Landing)**: Depends on Phase 1 + Phase 2 — no dependency on other stories
- **US2 (Project List)**: Depends on US1 (navigates from tenant list)
- **US3 (Create Tenant)**: Depends on US1 (adds form to tenant list view)
- **US4 (Invitations)**: Depends on US1 (adds section to tenant list view)
- **US5 (Create Project)**: Depends on US2 (adds form to project list view)

### Parallel Opportunities

- **Phase 1 + Phase 2**: Frontend setup and backend response extensions can run in parallel
- **US3 + US4**: Both add to the tenants view — can run in parallel if working on separate sections
- **T035 + T036**: Polish tasks on different files — parallel
- **T037**: E2E test can be written in parallel with polish tasks

---

## Parallel Example: Phase 1 + Phase 2

```
# These two phases can run simultaneously:
Agent A (frontend): T001 → T002 → T003 → T004 → T005 → T006 → T007
Agent B (backend):  T008 → T009 → T010 → T011 → T012 → T013 → T014 → T015
```

## Parallel Example: US3 + US4

```
# After US1 is complete, these can run in parallel:
Agent A: T025 → T026 → T027  (Create Tenant form)
Agent B: T028 → T029 → T030  (Invitations section)
```

---

## Implementation Strategy

### MVP First (US1 + US2 Only)

1. Complete Phase 1: Frontend infrastructure (T001-T007)
2. Complete Phase 2: Backend response extensions (T008-T015)
3. Complete Phase 3: Tenant landing page — US1 (T016-T020)
4. Complete Phase 4: Project list — US2 (T021-T024)
5. **STOP and VALIDATE**: Login → see tenants → click tenant → see projects

### Incremental Delivery

1. Phase 1 + 2 → Infrastructure ready
2. Add US1 → Login → tenant list (MVP!)
3. Add US2 → Tenant → project list
4. Add US3 → Create tenant flow
5. Add US4 → Invitation accept/decline
6. Add US5 → Create project flow
7. Polish → E2E tests, error handling, loading states

---

## Notes

- No frontend framework — vanilla JS with ES modules
- All auth/authz enforced server-side; UI only reflects API responses
- Hash-based routing (`#/tenants`, `#/tenants/{id}/projects`) — no server changes needed
- Two backend changes are additive (new fields) — non-breaking for existing API consumers
- E2E tests extend existing Playwright infrastructure in `e2e/`
