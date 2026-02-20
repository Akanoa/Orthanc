# Tasks: E2E SSH Repository Test Coverage

**Input**: Design documents from `/specs/046-e2e-ssh-repo-tests/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md

**Tests**: This feature IS tests — all tasks are test implementation tasks.

**Organization**: Tasks are grouped by user story. All tasks modify the same file (`e2e/project-repositories.spec.ts`), so parallelism within phases is limited.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: User Story 1 - Full SSH Repository CRUD Lifecycle via API (Priority: P1) 🎯 MVP

**Goal**: Verify the complete SSH repository lifecycle (add, list, update-without-key, update-with-new-key, remove) through the REST API.

**Independent Test**: Run `npx playwright test project-repositories.spec.ts -g "full SSH repository lifecycle"` — should pass with all 7 steps green.

### Implementation

- [X] T001 [US1] Add "full SSH repository lifecycle: add, list, update, remove" test to the "Project repository CRUD via API" describe block in `e2e/project-repositories.spec.ts`. Mirror the existing HTTPS lifecycle test structure. Steps: (1) Add SSH repo with private key + passphrase → assert 201, `ssh_key_fingerprint` present (SHA256: prefix), `private_key` undefined in response; (2) List → assert 1 repo with fingerprint; (3) Update label/URL without re-entering key → assert 200, fingerprint preserved; (4) Update with new private key → assert 200, fingerprint changes; (5) Verify update via list; (6) Remove → assert 204; (7) List → empty. Use shared helpers `setupAndRegister`, `cleanup`, `getSessionCookie`, `createTenantViaApi`, `createProjectViaApi`.

- [X] T002 [US1] Add "SSH test-connection returns not-yet-supported" test to the "Project repository CRUD via API" describe block in `e2e/project-repositories.spec.ts`. Steps: (1) Add SSH repo via API; (2) POST test-connection endpoint → assert response `{ success: false }` and message contains "not yet supported". Use same helpers and setup pattern as the existing HTTPS test-connection test.

- [X] T008 [US1] Add edge case validation steps to the SSH API lifecycle test (or as a separate test) in `e2e/project-repositories.spec.ts`. Steps: (1) POST an SSH repository with an empty `private_key` (blank string) → assert 400; (2) POST an SSH repository with a `passphrase` but no `private_key` → assert 400. Covers spec edge cases (spec.md lines 60-61).

**Checkpoint**: SSH API lifecycle fully tested. Run `npx playwright test project-repositories.spec.ts -g "SSH"` to verify.

---

## Phase 2: User Story 2 - Add and Edit SSH Repository via UI (Priority: P2)

**Goal**: Verify the UI form correctly handles SSH repositories — add via form with SSH field toggle, edit with credential preservation.

**Independent Test**: Run `npx playwright test project-repositories.spec.ts -g "add SSH repository via form|edit SSH repository"` — should pass.

### Implementation

- [X] T003 [US2] Add "add SSH repository via form and verify list rendering" test to the "Project repository management via UI" describe block in `e2e/project-repositories.spec.ts`. Steps: (1) Navigate to project detail; (2) Click `#showAddRepoBtn`; (3) Switch `#repoCredTypeSelect` to "SSH" and verify `#repo-ssh-fields` visible / `#repo-https-fields` hidden; (4) Fill `#repoPrivateKeyInput` with fake SSH key and `#repoPassphraseInput` with passphrase; (5) Fill label + URL; (6) Submit via `#saveRepoBtn`; (7) Verify `.repo-card` shows "SSH" badge and fingerprint text (`Key: SHA256:...`); (8) Verify `private_key` never appears in card text.

- [X] T004 [US2] Add "edit SSH repository via form" test to the "Project repository management via UI" describe block in `e2e/project-repositories.spec.ts`. Steps: (1) Add SSH repo via API; (2) Navigate to project detail; (3) Click `.edit-repo-btn` → verify form opens with `#repoCredTypeSelect` set to "SSH", `#repo-ssh-fields` visible; (4) Verify `#repoPrivateKeyInput` is empty with placeholder "Leave blank to keep current"; (5) Verify `#repoPassphraseInput` is empty with placeholder "Leave blank to keep current"; (6) Change label only, save without re-entering key; (7) Verify card shows new label and SSH fingerprint preserved.

**Checkpoint**: SSH add + edit UI fully tested.

---

## Phase 3: User Story 3 - Remove SSH Repository and Test Connection via UI (Priority: P3)

**Goal**: Verify removal confirmation dialog and test-connection button work for SSH repositories.

**Independent Test**: Run `npx playwright test project-repositories.spec.ts -g "remove SSH|test connection.*SSH"` — should pass.

### Implementation

- [X] T005 [US3] Add "remove SSH repository with confirmation dialog" test to the "Project repository management via UI" describe block in `e2e/project-repositories.spec.ts`. Steps: (1) Add SSH repo via API; (2) Navigate to project detail; (3) Verify `.remove-repo-btn` visible; (4) Set up dialog handler to accept confirm (verify dialog message contains the repo label); (5) Click `.remove-repo-btn`; (6) Verify `#repo-list .empty-state` shows "No git repositories configured".

- [X] T006 [US3] Add "test connection button shows not-yet-supported for SSH" test to the "Project repository management via UI" describe block in `e2e/project-repositories.spec.ts`. Steps: (1) Add SSH repo via API; (2) Navigate to project detail; (3) Click `.test-conn-btn`; (4) Wait for message element `[data-msg-for="<repoId>"]` to appear; (5) Verify message text contains "not yet supported".

**Checkpoint**: All SSH UI tests complete.

---

## Phase 4: Polish & Cross-Cutting Concerns

**Purpose**: Final validation across all tests.

- [X] T007 Run the full e2e test suite (`npx playwright test project-repositories.spec.ts`) to verify all existing HTTPS tests still pass alongside the new SSH tests. Confirm no regressions.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (US1 — API tests)**: No dependencies — can start immediately
- **Phase 2 (US2 — UI add/edit)**: No dependency on Phase 1 (independent tests)
- **Phase 3 (US3 — UI remove/test-conn)**: No dependency on Phase 1 or 2
- **Phase 4 (Polish)**: Depends on all phases complete

### User Story Dependencies

- **US1 (P1)**: Independent — API-level tests, no UI involved
- **US2 (P2)**: Independent — UI tests with API setup, no dependency on US1 tests
- **US3 (P3)**: Independent — UI tests with API setup, no dependency on US1/US2 tests

### Within Each User Story

- Tasks within a story are sequential (same file, logically ordered)
- Each task adds a complete `test()` block

### Parallel Opportunities

- US1, US2, and US3 are all independent and could be implemented in parallel by different developers
- However, all tasks modify the same file, so in practice sequential execution avoids merge conflicts

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete T001 + T002 → SSH API lifecycle fully tested
2. **STOP and VALIDATE**: Run SSH API tests
3. This alone covers the most critical gap (FR-001)

### Incremental Delivery

1. T001–T002 → SSH API lifecycle tested (MVP)
2. T003–T004 → SSH UI add/edit tested
3. T005–T006 → SSH UI remove/test-connection tested
4. T007 → Full regression check

---

## Notes

- All tasks modify `e2e/project-repositories.spec.ts` — the only file in scope
- Use the same fake SSH key as the existing "add SSH repository and verify fingerprint" test
- No backend or frontend code changes needed
- Commit after each user story phase for clean history
