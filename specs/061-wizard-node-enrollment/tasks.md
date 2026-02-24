# Tasks: Wizard Node Enrollment Step

**Input**: Design documents from `/specs/061-wizard-node-enrollment/`
**Prerequisites**: plan.md (required), spec.md (required), data-model.md, contracts/, quickstart.md

**Tests**: E2e tests are included as the existing wizard already has Playwright e2e coverage that must be extended.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Extend the readiness data pipeline to include node information

- [X] T001 Import `listEnrolledNodes` in `control-plane/src/main/resources/static/js/views/chat.js` and add it as the 4th promise in the `Promise.all` readiness check. Destructure the result as `nodes` and pass `{ credentials, providers, roles, nodes }` to `renderStartupWizard`. Update the catch block to include `nodes: []`.
- [X] T002 Import `createProjectEnrollmentToken` and `listEnrolledNodes` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. Update `renderStartupWizard` and `renderForm` to accept `nodes` in the `readiness` object and store it in the internal `state`.

**Checkpoint**: Readiness pipeline extended — nodes data flows from chat.js through to the wizard. Existing wizard functionality unchanged.

---

## Phase 2: User Story 1 — Create Enrollment Token from Wizard (Priority: P1)

**Goal**: Users can generate a project-scoped enrollment token from the wizard and see the enrollment CLI command with copy-to-clipboard.

**Independent Test**: Open wizard on a project with zero nodes, click "Generate enrollment token", verify token secret and enrollment command are displayed.

### Implementation for User Story 1

- [X] T003 [US1] Add the enrollment section HTML as the first `startup-section` in `renderForm()` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. The section should contain: a status area (`#enrollmentStatus`), a "Generate enrollment token" button (`#wizGenTokenBtn`), a hidden token result area (`#wizTokenResult`), and an error area (`#enrollmentError`). Keep the Role and Provider sections hidden initially (add `hidden` class) when no ACTIVE nodes exist.
- [X] T004 [US1] Implement `handleGenerateToken(app, state)` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. This function calls `createProjectEnrollmentToken(state.projectId)`, disables the button during the request, and on success renders the token secret and enrollment command into `#wizTokenResult`. The enrollment command format is: `orthanc-agent enroll --control-plane-url http://${window.location.hostname}:9090 --token ${tokenSecret} --credential-dir ~/.orthanc/credentials`. On error, display the error message in `#enrollmentError`.
- [X] T005 [US1] Add a copy-to-clipboard handler for the enrollment command in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. When the user clicks the "Copy" button (`#wizCopyCommandBtn`), copy the enrollment command text to the clipboard via `navigator.clipboard.writeText()` and briefly change the button text to "Copied!" for 2 seconds.
- [X] T006 [US1] Wire the "Generate enrollment token" button click handler in `renderForm()` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. Ensure that generating a new token replaces any previously displayed token result.

**Checkpoint**: Users can generate tokens and copy enrollment commands. Polling and gating not yet implemented.

---

## Phase 3: User Story 2 — Wait for Node Enrollment with Live Status (Priority: P1)

**Goal**: After generating a token, the wizard polls for ACTIVE nodes and unlocks Role/Provider sections when one is detected.

**Independent Test**: Generate a token, enroll a node externally, verify the wizard detects the active node within ~10 seconds and reveals the Role section.

### Implementation for User Story 2

- [X] T007 [US2] Implement `startEnrollmentPolling(app, state)` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. This function starts a `setInterval` (5 seconds) that calls `listEnrolledNodes(state.projectId)` inside a try/catch — on network or API errors, silently continue polling (transient failures should not break the loop). On success, check for any node with `status === "ACTIVE"`. Store the interval ID in `state.pollIntervalId` for cleanup. Show a "Waiting for node enrollment..." indicator in the enrollment section while polling.
- [X] T008 [US2] Implement `onNodeDetected(app, state, activeNodes)` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. When an ACTIVE node is found: clear the polling interval, update the enrollment section to show the node's hostname and status with a success indicator (checkmark), remove `hidden` from the Role and Provider sections, and call `updateSubmitButton(app)`.
- [X] T009 [US2] Call `startEnrollmentPolling(app, state)` after successful token generation in `handleGenerateToken()` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`.
- [X] T010 [US2] Add polling cleanup in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: clear the interval when the user clicks "Cancel" (in the cancel handler) and when navigating away (in the back button handler). Use `if (state.pollIntervalId) clearInterval(state.pollIntervalId)` in both handlers.
- [X] T011 [US2] Extend `updateSubmitButton(app)` in `control-plane/src/main/resources/static/js/views/startup-wizard.js` to include enrollment status in the gate check. Add `const enrollOk = state.nodes?.some(n => n.status === "ACTIVE") || !!app.querySelector(".enroll-complete")` and update `btn.disabled = !(enrollOk && roleOk && providerOk)`.

**Checkpoint**: Full token-generation-to-node-detection flow works. Submit button gated on enrollment. Cleanup prevents stale timers.

---

## Phase 4: User Story 3 — Skip Enrollment When Nodes Already Exist (Priority: P2)

**Goal**: When the wizard loads with pre-existing ACTIVE nodes, the enrollment step is pre-completed and Role/Provider sections are immediately visible.

**Independent Test**: Enroll a node before opening the wizard, verify the enrollment section shows the existing node and the Role section is immediately accessible.

### Implementation for User Story 3

- [X] T012 [US3] Add initial enrollment state check in `renderForm()` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. After rendering the enrollment section HTML, check `readiness.nodes` for any node with `status === "ACTIVE"`. If found, call `onNodeDetected(app, state, activeNodes)` immediately to pre-complete the enrollment step and reveal Role/Provider sections.
- [X] T013 [US3] Handle STALE-only node state in `renderForm()` in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. If `readiness.nodes` contains nodes but none are ACTIVE, display the stale nodes with a warning badge and show both the "Generate new token" button and a "Waiting for node to reconnect..." indicator. Start polling automatically since stale nodes may recover via heartbeat.

**Checkpoint**: All three user stories functional. Wizard handles all enrollment states: no nodes, stale nodes, active nodes.

---

## Phase 5: E2E Tests

**Purpose**: Extend existing Playwright test suite to cover the enrollment step.

- [X] T014 [P] Add `createEnrollmentTokenViaApi(request, cookie, projectId)` helper function in `e2e/startup-wizard.spec.ts` that calls `POST /api/v1/projects/${projectId}/enrollment-tokens` and returns `{ tokenId, tokenSecret }`.
- [X] T015 Add e2e test "shows enrollment section with generate token button when no nodes exist" in `e2e/startup-wizard.spec.ts`. Setup: create tenant + project (no nodes). Verify: enrollment section visible, generate token button visible, role/provider sections hidden, submit button disabled.
- [X] T016 Add e2e test "generates enrollment token and displays command with copy button" in `e2e/startup-wizard.spec.ts`. Setup: create tenant + project (no nodes). Action: click generate token button. Verify: token secret displayed, enrollment command contains `orthanc-agent enroll`, copy button visible, waiting indicator shown.
- [X] T017 Add e2e test "submit button stays disabled without enrolled nodes even with valid role and provider" in `e2e/startup-wizard.spec.ts`. Setup: create tenant + project with seeded role + credential + provider (but no nodes). Verify: enrollment section shown, submit button disabled despite valid role/provider selection.
- [X] T018 Update all existing e2e tests (tests 1-8) in `e2e/startup-wizard.spec.ts` to bypass the enrollment gate. Since the e2e environment cannot perform real gRPC node enrollment from Playwright, use a test-helper approach: add a `window.__orthanc_test.injectEnrolledNodes(projectId)` function in `startup-wizard.js` (guarded behind `typeof window !== "undefined"`) that programmatically sets the enrollment section to the "complete" state. Each existing test should call this helper via `page.evaluate()` after navigating to the wizard and before interacting with Role/Provider steps. This mirrors the existing `window.__orthanc_test.resetStartupState` pattern.

**Checkpoint**: E2e tests cover enrollment token generation, submit button gate, and backward compatibility with existing tests.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final refinements across all stories

- [X] T019 Verify no stale polling timers remain after all navigation paths (cancel, back, submit) in `control-plane/src/main/resources/static/js/views/startup-wizard.js`. Add a `cleanupPolling(state)` helper if cleanup is duplicated across multiple handlers.
- [X] T020 Run the full e2e test suite (`e2e/startup-wizard.spec.ts`) and fix any regressions from the enrollment step changes.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — can start immediately
- **Phase 2 (US1)**: Depends on Phase 1 completion
- **Phase 3 (US2)**: Depends on Phase 2 (US1) — polling triggers after token generation
- **Phase 4 (US3)**: Depends on Phase 3 (US2) — reuses `onNodeDetected()` function
- **Phase 5 (E2E Tests)**: Depends on Phases 2-4 completion
- **Phase 6 (Polish)**: Depends on Phase 5 completion

### User Story Dependencies

- **US1 (Token generation)**: Depends on Phase 1 setup only — independently testable after Phase 2
- **US2 (Polling + detection)**: Depends on US1 (needs token generation to trigger polling) — independently testable after Phase 3
- **US3 (Skip enrollment)**: Depends on US2 (reuses `onNodeDetected` function) — independently testable after Phase 4

### Within Each User Story

- HTML structure before handlers
- Handlers before wiring
- Core logic before cleanup

### Parallel Opportunities

- T014 (test helper) can run in parallel with Phases 2-4
- T003 and T005 touch different DOM areas and could be parallelized within US1
- T012 and T013 handle different states and could be parallelized within US3

---

## Implementation Strategy

### MVP First (User Stories 1 + 2)

1. Complete Phase 1: Setup (T001-T002)
2. Complete Phase 2: US1 — Token generation (T003-T006)
3. Complete Phase 3: US2 — Polling + detection (T007-T011)
4. **STOP and VALIDATE**: Test token generation → polling → node detection flow manually
5. Deploy/demo if ready — users can enroll nodes through the wizard

### Incremental Delivery

1. Phase 1 → Readiness pipeline ready
2. Phase 2 (US1) → Users can generate tokens from wizard
3. Phase 3 (US2) → Wizard auto-detects enrolled nodes and unlocks next steps
4. Phase 4 (US3) → Pre-enrolled projects skip enrollment step
5. Phase 5 → E2E test coverage
6. Phase 6 → Polish and verify

### Suggested MVP Scope

User Stories 1 + 2 together form the minimum viable feature. US1 alone (token generation without polling) provides limited value since the user must manually refresh to proceed. US2 completes the automated detection loop. US3 is a polish/UX improvement for returning users.

---

## Notes

- All changes are in 3 existing files — no new files needed
- All backend APIs already exist — this is a frontend-only feature
- E2e tests may need adaptation depending on whether the CI environment supports node enrollment via API (test T018)
- The enrollment command format (`orthanc-agent enroll ...`) matches the existing nodes.js implementation
- Commit after each phase for clean git history
