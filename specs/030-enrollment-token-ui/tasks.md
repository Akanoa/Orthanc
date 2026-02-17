# Tasks: Enrollment Token Creation UI

**Input**: Design documents from `/specs/030-enrollment-token-ui/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Tests**: Included (e2e test extension in existing `enrollment.spec.ts`)

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: No setup needed — project structure already exists. Skip to foundational.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Add the API client function that all user stories depend on.

- [ ] T001 Add `createProjectEnrollmentToken(projectId, label)` function in `control-plane/src/main/resources/static/js/api.js`

**Checkpoint**: API client function available for all UI tasks.

---

## Phase 3: User Story 1 - Create a Project Enrollment Token (Priority: P1)

**Goal**: Add a "Create Enrollment Token" button to the project nodes page, visible only to OWNER/ADMIN users. Clicking it creates a token and displays the secret.

**Independent Test**: Navigate to a project's nodes page as an OWNER, click "Create Enrollment Token", verify the token secret is displayed.

### Implementation for User Story 1

- [ ] T002 [US1] Fetch tenant role in `loadNodes()` and pass `canCreateToken` flag — modify `control-plane/src/main/resources/static/js/views/nodes.js`
- [ ] T003 [US1] Add "Create Enrollment Token" button to toolbar (role-gated) — modify `control-plane/src/main/resources/static/js/views/nodes.js`
- [ ] T004 [US1] Implement token creation click handler: call `api.createProjectEnrollmentToken()`, display token result banner with secret, show warning that secret cannot be retrieved after dismissal, handle errors with inline message and retry — modify `control-plane/src/main/resources/static/js/views/nodes.js`
- [ ] T005 [US1] Add CSS styles for token result banner (`.token-result`, `.token-secret`, `.token-warning`) — modify `control-plane/src/main/resources/static/css/app.css`

**Checkpoint**: Users with OWNER/ADMIN role can create a token and see the secret displayed once.

---

## Phase 4: User Story 2 - Display Enrollment Command with Token (Priority: P2)

**Goal**: After creating a token, display a ready-to-use `orthanc-agent enroll` command with the token and control plane URL pre-filled, with a copy button.

**Independent Test**: Create a token, verify the displayed command includes `--token <secret>` and `--control-plane-url`, and the copy button works.

### Implementation for User Story 2

- [ ] T006 [US2] Build enrollment command string from `window.location.hostname`, gRPC port 9090, and token secret — modify `control-plane/src/main/resources/static/js/views/nodes.js`
- [ ] T007 [US2] Add copy-to-clipboard button using `navigator.clipboard.writeText()` — modify `control-plane/src/main/resources/static/js/views/nodes.js`
- [ ] T008 [P] [US2] Add CSS styles for enrollment command display (`.enroll-command`, `.copy-btn`) — modify `control-plane/src/main/resources/static/css/app.css`

**Checkpoint**: Users see a copy-ready enrollment command after token creation.

---

## Phase 5: User Story 3 - Optional Token Label (Priority: P3)

**Goal**: Allow users to optionally enter a label when creating an enrollment token.

**Independent Test**: Create a token with a label, verify it succeeds. Create without a label, verify it also succeeds.

### Implementation for User Story 3

- [ ] T009 [US3] Add optional label text input to the token creation UI — modify `control-plane/src/main/resources/static/js/views/nodes.js`
- [ ] T010 [US3] Pass label value to `api.createProjectEnrollmentToken()` call — modify `control-plane/src/main/resources/static/js/views/nodes.js`

**Checkpoint**: Token creation supports optional labels.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: E2e test, error handling, and final validation.

- [ ] T011 Extend `e2e/enrollment.spec.ts` with a step that creates an enrollment token via the UI and verifies the secret and enrollment command are displayed
- [ ] T012 Run `sbt test` to verify no backend regressions — `control-plane/`
- [ ] T013 Run quickstart.md validation — manually verify the end-to-end flow described in `specs/030-enrollment-token-ui/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Foundational (Phase 2)**: No dependencies — can start immediately
- **US1 (Phase 3)**: Depends on T001 (api client function)
- **US2 (Phase 4)**: Depends on US1 completion (T004, token result banner must exist)
- **US3 (Phase 5)**: Depends on US1 completion (T003-T004, create button and handler must exist)
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Depends only on T001 (foundational API function)
- **User Story 2 (P2)**: Depends on US1 (extends the token result banner)
- **User Story 3 (P3)**: Depends on US1 (extends the create button flow)

### Parallel Opportunities

- T005 (CSS) and T002-T004 (JS) can be developed in parallel
- T008 (CSS) can run in parallel with T006-T007 (JS)
- T009-T010 (US3) can run in parallel with T006-T008 (US2) once US1 is complete

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete T001 (API client function)
2. Complete T002-T005 (US1: button + token display)
3. **STOP and VALIDATE**: Create a token via UI, verify secret is displayed
4. This alone delivers the core value: users can create enrollment tokens from the UI

### Incremental Delivery

1. T001 → Foundation ready
2. T002-T005 → US1: Token creation works (MVP!)
3. T006-T008 → US2: Copy-ready enrollment command
4. T009-T010 → US3: Optional labels
5. T011-T013 → Polish: E2e test, regression check

---

## Notes

- All changes are in 3 files: `api.js`, `nodes.js`, `app.css` (plus 1 e2e test file)
- No backend changes needed — uses existing `POST /api/v1/projects/{projectId}/enrollment-tokens`
- Token secret is one-shot: displayed once, never stored in UI state after dismissal
- Role check uses existing `listTenants()` pattern (same approach as `projects.js`)
