# Tasks: Project Startup Wizard

**Input**: Design documents from `/specs/060-project-startup-wizard/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/

**Tests**: E2e tests are explicitly requested (FR-014). Included as part of each user story phase.

**Organization**: Tasks grouped by user story. Each story adds form sections incrementally.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4)
- Exact file paths included in descriptions

## Path Conventions

- Frontend JS: `control-plane/src/main/resources/static/js/`
- Frontend CSS: `control-plane/src/main/resources/static/css/`
- E2e tests: `e2e/`

---

## Phase 1: Setup

**Purpose**: Create new files and establish module skeleton

- [x] T001 [P] Create `control-plane/src/main/resources/static/js/views/startup-wizard.js` with module skeleton: export `renderStartupWizard(app, params, readiness, onComplete)` function (empty body), export `isProjectStarted(projectId)` helper that reads localStorage flag `orthanc-started-${projectId}`, and register `window.__orthanc_test.resetStartupState` / `window.__orthanc_test.setStartupComplete` test helpers
- [x] T002 [P] Add CTA card and wizard form CSS styles to `control-plane/src/main/resources/static/css/app.css`: `.startup-cta` card (centered, border, padding, background), `.startup-cta h2` heading, `.startup-cta p` description, `.startup-form` container using existing `.repo-form` grid pattern, `.startup-form .startup-section` with subtle dividers, `.startup-error` inline error element, `.startup-form .hidden` visibility toggle

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Integrate wizard into the chat page routing — MUST complete before any user story

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T003 Modify `control-plane/src/main/resources/static/js/views/chat.js` to add readiness check: import `renderStartupWizard` and `isProjectStarted` from `startup-wizard.js`. In `renderChat()`, check `isProjectStarted(projectId)` first — if true, render chat as before. If false, call `listAiCredentials(projectId)`, `listAiProviders(projectId)`, `listAgentRoles(projectId)` in parallel, then call `renderStartupWizard(app, params, { credentials, providers, roles }, onComplete)` where `onComplete` sets `localStorage.setItem("orthanc-started-" + projectId, "true")` and re-calls `renderChat(app, params)`. Show a loading indicator while APIs are fetched. Import `listAiCredentials`, `listAiProviders` from `api.js` (already exported)
- [x] T004 Implement CTA card rendering in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: in `renderStartupWizard()`, set `app.innerHTML` with a `.startup-cta` card containing heading "Start your project", description paragraph explaining the onboarding purpose, and a "Start the project" primary button. Add click handler on the button that replaces the CTA card with the `.startup-form` container (initially empty — form content implemented in later phases). Add a "Cancel" link in the form that collapses back to the CTA card (re-renders the CTA). This establishes the CTA ↔ form toggle behavior

**Checkpoint**: Navigating to a new project shows the CTA card. Clicking "Start the project" shows an empty form container. Clicking "Cancel" returns to the CTA. Reloading a project with the localStorage flag set shows the chat directly.

---

## Phase 3: User Story 1 — Happy Path: Existing Setup (Priority: P1) MVP

**Goal**: When all prerequisites exist (credentials, providers, roles), the form shows only a role selector dropdown and "Start chatting" button. Submitting sets the localStorage flag and navigates to chat.

**Independent Test**: Seed credentials + provider + roles via API, navigate to project, verify CTA → role selector → "Start chatting" → chat interface loads → CTA gone on reload.

### Implementation for User Story 1

- [x] T005 [US1] Implement "Ready mode" form in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: when providers exist with all roles linked (see plan.md readiness table rows 1-2 for "all roles covered" vs "some roles unlinked" distinction), render the form with only a role selector `<select>` populated from `readiness.roles` (using `role.label` as value), pre-selecting the role whose `label.toLowerCase() === "analyst"` (case-insensitive), falling back to the first role alphabetically if no Analyst exists. Add a "Start chatting" primary button. On submit: set localStorage flag and call `onComplete()`. Note: if some roles are unlinked from any provider, fall through to Setup mode instead (provider config with unlinked roles pre-checked — see T026 edge case)
- [x] T006 [US1] Write e2e test "US1 — happy path: existing setup" in `e2e/startup-wizard.spec.ts`: create test file with standard helpers (`setupAndRegister`, `cleanup`, `getSessionCookie`, `createTenantViaApi`, `createProjectViaApi`, `createCredentialViaApi`, `createRoleViaApi`). Add new `createProviderViaApi` helper. Test: register user, create tenant+project, seed credential+role+provider via API, navigate to project page, verify `.startup-cta` visible, click "Start the project", verify role selector appears with "Analyst" pre-selected (create a role named "Analyst"), click "Start chatting", verify `.chat-container` visible, reload page, verify `.chat-container` visible immediately (CTA gone)
- [x] T007 [US1] Write e2e test "US1 — Analyst pre-selection with multiple roles" in `e2e/startup-wizard.spec.ts`: seed project with credential + provider + 3 roles ("Developer", "Analyst", "Designer") via API, navigate, verify role selector shows "Analyst" selected by default. Also test: if no "Analyst" role exists (only "Developer" and "Designer"), verify first alphabetical ("Designer") is selected

**Checkpoint**: US1 fully functional and e2e tested. This is the MVP.

---

## Phase 4: User Story 2 — No AI Provider Exists (Priority: P1)

**Goal**: When credentials exist but no provider, the form shows credential dropdown + provider config fields + role association. Submitting creates the provider via API.

**Independent Test**: Seed credentials + roles but no provider, navigate, fill provider form, verify provider created and chat opens.

### Implementation for User Story 2

- [x] T008 [US2] Implement provider section in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: when `readiness.providers.length === 0`, render provider configuration fields inside the form: credential `<select>` dropdown populated from `readiness.credentials` (with value = credential ID, label = credential label + provider type), provider label `<input>`, model `<select>` (initially empty, populated dynamically). Add `onchange` handler on credential select that calls `fetchAiCredentialModels(projectId, selectedCredentialId)` from `api.js` and populates the model dropdown. If roles exist, render role checkboxes from `readiness.roles` (checkbox per role, value = role ID). Include `.startup-error` element for this section
- [x] T009 [US2] Implement inline credential creation in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: add a "Create new" option (`value="__new__"`) to the credential dropdown. When selected, show inline credential fields: provider type `<select>` (Anthropic, OpenAI, Gemini, Ollama, Azure OpenAI), label `<input>`, API key `<input>`, endpoint URL `<input>`. Apply `AI_PROVIDER_CONFIG` logic (duplicate the config object from nodes.js or import it): show/hide URL field based on provider type, toggle API key required/optional. When credential dropdown changes back to an existing credential, hide inline fields. This implements FR-005
- [x] T010 [US2] Implement provider submit flow in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: on "Start chatting" click, if credential is `__new__`, first call `addAiCredential(projectId, { label, providerType, endpointUrl, apiKey })` and capture returned credential ID. Then call `addAiProvider(projectId, { label, credentialId, defaultModel, roleIds })`. On success, set localStorage flag and call `onComplete()`. On error at any step, show inline error in `.startup-error`, re-enable submit button, preserve form data
- [x] T011 [US2] Write e2e test "US2 — no provider, create with existing credential" in `e2e/startup-wizard.spec.ts`: seed project with credential + role (no provider), navigate, verify form shows credential dropdown (populated) + provider fields + role checkboxes. Select credential, wait for model dropdown to populate, fill provider label, check role, click "Start chatting", verify `.chat-container` visible
- [x] T012 [US2] Write e2e test "US2 — no provider, no credentials, inline creation" in `e2e/startup-wizard.spec.ts`: seed project with role only (no credential, no provider), navigate, verify inline credential fields visible (no credential dropdown — none exist). Fill provider type (select "anthropic"), label, API key. Type model name in free-text model input (no dropdown — credential not yet saved, so `fetchAiCredentialModels()` cannot be called). Fill provider label, check role, submit, verify chat opens

**Checkpoint**: US1 + US2 fully functional. Projects with or without providers can reach chat.

---

## Phase 5: User Story 3 — No Agent Roles Exist (Priority: P2)

**Goal**: When providers exist but no roles, the form shows a role name text input pre-filled with "Analyst". Submitting creates the role via API.

**Independent Test**: Seed credential + provider (no roles), navigate, verify role name input shows "Analyst", submit, verify role created and chat opens.

### Implementation for User Story 3

- [x] T013 [US3] Implement role creation section in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: when `readiness.roles.length === 0`, replace role checkboxes/selector with a role name `<input>` pre-filled with "Analyst" and a label "Role name". This applies in both "Ready mode" (providers exist) and "Setup mode" (no providers). Add `.startup-error` element for role section validation
- [x] T014 [US3] Implement role creation submit flow in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: when role name input is visible, call `addAgentRole(projectId, { label: roleName, defaultContext: "", spawnTargetIds: [], permissionIds: [] })` as part of the submit sequence. Submission order: credential (if new) → role (if new) → provider (with roleIds) → localStorage → onComplete. Role is created before provider so the provider can include the role ID at creation time, avoiding an extra `updateAiProvider()` call
- [x] T015 [US3] Write e2e test "US3 — no roles, providers exist" in `e2e/startup-wizard.spec.ts`: seed project with credential + provider (no roles), navigate, verify form shows role name input pre-filled with "Analyst", submit, verify `.chat-container` visible. Optionally verify role was created via API GET

**Checkpoint**: US1 + US2 + US3 functional. All single-missing-prerequisite scenarios covered.

---

## Phase 6: User Story 4 — Complete Cold Start (Priority: P2)

**Goal**: When nothing exists (no credentials, no providers, no roles), the form shows all sections. Submitting creates everything sequentially.

**Independent Test**: Empty project, navigate, fill all fields, submit, verify all entities created and chat opens.

### Implementation for User Story 4

- [x] T016 [US4] Implement full-form orchestration in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: ensure that when `readiness.credentials.length === 0 && readiness.providers.length === 0 && readiness.roles.length === 0`, the form renders all three sections: inline credential fields (no dropdown — goes straight to creation fields), provider config with a free-text model `<input>` (not a dropdown, since no credential exists yet to query models from — user types model name manually, e.g., "claude-sonnet-4-5-20250514"), and role name input pre-filled "Analyst". Wire the credential provider type `onchange` to call `applyCredentialFormConfig()` (or equivalent logic)
- [x] T017 [US4] Implement sequential submit for cold start in `control-plane/src/main/resources/static/js/views/startup-wizard.js`: on submit with all sections visible, execute in order: (1) `addAiCredential()` → capture credentialId, (2) `addAgentRole()` → capture roleId, (3) `addAiProvider()` with credentialId + [roleId] → capture providerId, (4) set localStorage, (5) `onComplete()`. Show progress feedback during multi-step creation (e.g., disable submit button with "Creating..." text). On error at any step, show which step failed, allow retry (skip already-created entities by checking if credential/role ID already captured)
- [x] T018 [US4] Write e2e test "US4 — complete cold start" in `e2e/startup-wizard.spec.ts`: create empty project (no credentials, no providers, no roles), navigate, verify all form sections visible. Fill credential fields (provider type: anthropic, label, API key), fill provider label, type model name in free-text model input (e.g., "claude-sonnet-4-5-20250514" — no dropdown since no credential exists yet), verify role input shows "Analyst", click "Start chatting", verify `.chat-container` visible

**Checkpoint**: All 4 user stories functional. Every project state (full, partial, empty) reaches chat.

---

## Phase 7: E2E Edge Cases & Polish

**Purpose**: Edge case tests and cross-cutting improvements

### E2E Edge Case Tests

- [x] T019 Write e2e test "Edge — cancel form and return to CTA" in `e2e/startup-wizard.spec.ts`: create empty project, navigate, click "Start the project", verify form visible, click "Cancel", verify `.startup-cta` visible again and form hidden
- [x] T020 Write e2e test "Edge — re-enter form after cancel" in `e2e/startup-wizard.spec.ts`: after canceling (from T019 scenario), click "Start the project" again, verify form visible with fields reset (no stale data from previous expansion)
- [x] T021 Write e2e test "Edge — form validation error and retry" in `e2e/startup-wizard.spec.ts`: create empty project, navigate, click CTA, leave required fields empty, click "Start chatting", verify `.startup-error` shows validation message, fill in required fields, submit again, verify chat opens successfully
- [x] T022 Write e2e test "Edge — CTA hidden after project started" in `e2e/startup-wizard.spec.ts`: complete the wizard for a project, navigate away and back to the project, verify `.chat-container` visible immediately and `.startup-cta` not present in the DOM
- [x] T026 Write e2e test "Edge — role exists but no provider linked to it" in `e2e/startup-wizard.spec.ts`: seed project with credential + provider (linked to RoleA) + RoleB (not linked to any provider), reset CTA state, navigate, verify form shows provider configuration fields with RoleB pre-checked for association, fill provider fields, submit, verify chat opens

### Polish

- [x] T023 Review and ensure all error messages in `control-plane/src/main/resources/static/js/views/startup-wizard.js` are user-friendly and consistent with existing form patterns in nodes.js (e.g., "Label is required", "API key is required for this provider")
- [x] T024 Verify `AI_PROVIDER_CONFIG` logic in `control-plane/src/main/resources/static/js/views/startup-wizard.js` matches the settings page behavior exactly: URL field visibility, API key required/optional, default endpoint URLs for cloud providers. Compare with `applyCredentialFormConfig()` in nodes.js
- [x] T025 Run quickstart.md validation: start control plane, create tenant + project, walk through the CTA → form → chat flow manually, verify all 4 scenarios work as described

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — can start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1 — BLOCKS all user stories
- **Phase 3 (US1)**: Depends on Phase 2 — MVP target
- **Phase 4 (US2)**: Depends on Phase 2 — can start after Phase 2 (parallel with US1 in theory, but shares startup-wizard.js so sequential is safer)
- **Phase 5 (US3)**: Depends on Phase 2 — can start after US2 (role section builds on provider section patterns)
- **Phase 6 (US4)**: Depends on Phase 4 + Phase 5 — combines both provider and role creation flows
- **Phase 7 (Polish)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: Independent — uses only role selector, no entity creation
- **US2 (P1)**: Independent of US1 code — adds provider section to the form
- **US3 (P2)**: Independent of US1/US2 code — adds role creation section to the form
- **US4 (P2)**: Depends on US2 + US3 — combines both sections in one form with sequential submit

### Within Each User Story

- Form section implementation before submit flow
- Submit flow before e2e tests
- E2e tests validate the story end-to-end

### Parallel Opportunities

- T001 and T002 (Phase 1) can run in parallel — different files
- T011 and T012 (US2 e2e tests) can run in parallel — test different scenarios in same file
- T019, T020, T021, T022 (Phase 7 edge case tests) can all run in parallel — independent test scenarios
- T023 and T024 (Phase 7 polish) can run in parallel — independent review tasks

---

## Parallel Example: Phase 1

```bash
# These two tasks touch different files, can run in parallel:
Task T001: "Create startup-wizard.js skeleton" (JS file)
Task T002: "Add CTA card CSS styles" (CSS file)
```

## Parallel Example: Phase 7 Edge Cases

```bash
# All edge case tests are independent scenarios in the same test file:
Task T019: "Cancel form test"
Task T020: "Re-enter after cancel test"
Task T021: "Validation error test"
Task T022: "CTA hidden after start test"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T002)
2. Complete Phase 2: Foundational (T003-T004)
3. Complete Phase 3: User Story 1 (T005-T007)
4. **STOP and VALIDATE**: CTA → role selector → chat works end-to-end
5. This delivers value: users with configured projects can start chatting from the project page

### Incremental Delivery

1. Setup + Foundational → CTA card visible, toggles to empty form
2. Add US1 → Happy path works → **Demo-ready MVP**
3. Add US2 → Provider creation works → Most new projects covered
4. Add US3 → Role creation works → All single-gap scenarios covered
5. Add US4 → Cold start works → Complete onboarding coverage
6. Add edge case tests + polish → Production-ready

### File Touch Summary

| File | Tasks |
|------|-------|
| `startup-wizard.js` (NEW) | T001, T004, T005, T008, T009, T010, T013, T014, T016, T017, T023, T024 |
| `chat.js` (MODIFY) | T003 |
| `app.css` (MODIFY) | T002 |
| `startup-wizard.spec.ts` (NEW) | T006, T007, T011, T012, T015, T018, T019, T020, T021, T022, T026 |

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- All entity creation uses real backend API endpoints — no mocking
- Only the localStorage CTA flag is mocked for e2e tests via `window.__orthanc_test`
- `AI_PROVIDER_CONFIG` logic should be extracted or duplicated from nodes.js — evaluate during implementation whether to share the config object via a common module or duplicate (constitution says: extract only when 3+ uses exist; currently 2 uses: nodes.js + startup-wizard.js, so duplication is acceptable)
- Sequential execution recommended since most tasks modify the same file (startup-wizard.js)
