# Tasks: SSH Repository Connection Testing

**Input**: Design documents from `/specs/047-ssh-connection-test/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md

**Tests**: Unit tests (US3) and e2e test updates (US2) are explicitly requested in the spec.

**Organization**: Tasks are grouped by user story. All tasks modify different files, so parallelism across stories is possible.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: User Story 1 - Test SSH Repository Connection (Priority: P1) 🎯 MVP

**Goal**: Replace the SSH test-connection stub with a real `git ls-remote` over SSH, using temp key files and `GIT_SSH_COMMAND`.

**Independent Test**: `sbt compile` passes, and manually calling the test-connection API on an SSH repo returns a real connection result (not "not yet supported").

### Implementation

- [X] T001 [US1] Implement `testSshConnection()` private method and replace SSH stub in `testConnection()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectRepositoryService.scala`. Details: (1) Add imports: `java.nio.file.{Files, Path}`, `java.nio.file.attribute.PosixFilePermissions`, `java.util.concurrent.TimeUnit`; (2) Add private method `testSshConnection(url: String, privateKey: String, passphrase: Option[String]): Either[String, TestConnectionResponse]` that: (a) creates a temp key file via `Files.createTempFile("orthanc-ssh-", ".key")` with permissions `"rw-------"` (0600), writes the private key content; (b) if passphrase is present, creates a temp askpass script via `Files.createTempFile("orthanc-askpass-", ".sh")` with permissions `"rwx------"` (0700), content `#!/bin/sh\necho '<passphrase>'`; (c) builds a `ProcessBuilder` for `git ls-remote --exit-code <url>` with environment: `GIT_SSH_COMMAND` = `ssh -i <tempKeyPath> -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null` (add `-o BatchMode=yes` only when NO passphrase), `GIT_TERMINAL_PROMPT` = `0`, and if passphrase: `SSH_ASKPASS` = askpass path, `SSH_ASKPASS_REQUIRE` = `force`, `DISPLAY` = ``; (d) runs with `process.waitFor(30, TimeUnit.SECONDS)` — if timeout, destroy process and return `TestConnectionResponse(false, "Connection timed out after 30 seconds")`; (e) on exit code 0 return success, else capture stderr/stdout and return failure; (f) sanitize error output — ensure the private key content, passphrase, and temp file paths are NOT included in the returned error message (strip or replace if present); (g) delete temp files in `finally` block. (3) Replace the SSH case in `testConnection()` (lines 199-202) — decrypt the key via `row.encryptedPrivateKey.map(encryptionService.decryptString)`, handle missing key by returning `TestConnectionResponse(false, "No SSH private key configured")`, decrypt optional passphrase, call `testSshConnection()`. Note: SSH URLs with non-standard ports (e.g., `ssh://git@host:2222/repo.git`) are passed directly to `git ls-remote` which handles port parsing natively — no special URL parsing needed.

- [X] T002 [US1] Verify compilation of the backend changes by running `sbt compile` in `control-plane/`.

**Checkpoint**: SSH test-connection stub replaced. Backend compiles. Run `sbt compile` to verify.

---

## Phase 2: User Story 2 - Update E2E Tests for SSH Connection Testing (Priority: P2)

**Goal**: Update existing e2e tests that assert the old "not yet supported" stub to assert real connection behavior.

**Independent Test**: `npx playwright test project-repositories.spec.ts -g "SSH"` — all SSH tests pass.

### Implementation

- [X] T003 [US2] Update SSH API test-connection assertion in `e2e/project-repositories.spec.ts`. At line ~782, change `expect(body.message).toContain("not yet supported")` to assert a real connection failure: the fake SSH key will cause a connection error, so assert `expect(body.success).toBe(false)` (already present — keep it) and change the message assertion to `expect(body.message).not.toContain("not yet supported")` to verify the stub is gone, plus optionally `expect(body.message.length).toBeGreaterThan(0)` to ensure a real error message is returned.

- [X] T004 [US2] Update SSH UI test-connection assertion in `e2e/project-repositories.spec.ts`. At line ~1481, change `await expect(msgLocator).toContainText("not yet supported", { timeout: 15_000 })` to use Playwright's auto-retrying assertions to avoid the race condition with "Testing..." loading state: use `await expect(msgLocator).not.toContainText("not yet supported", { timeout: 15_000 })` followed by `await expect(msgLocator).not.toContainText("Testing...", { timeout: 15_000 })` to ensure the final result is visible, then `const text = await msgLocator.textContent()` and `expect(text!.length).toBeGreaterThan(0)` to verify a real error message is present.

**Checkpoint**: E2E SSH tests updated. Run `npx playwright test project-repositories.spec.ts -g "SSH"` to verify (requires running control-plane).

---

## Phase 3: User Story 3 - Unit Tests for SSH Connection Logic (Priority: P3)

**Goal**: Add unit tests verifying the SSH connection test logic at the service level.

**Independent Test**: `sbt test` — all ProjectRepositoryServiceSpec tests pass.

### Implementation

- [X] T005 [US3] Add SSH test-connection unit tests to `control-plane/src/test/scala/com/orthanc/controlplane/service/ProjectRepositoryServiceSpec.scala`. Add a new `"ProjectRepositoryService.testConnection"` describe block with: (1) "return connection error for SSH repo with fake key" test — add an SSH repo, call `testConnection()`, assert `result.isRight`, assert `result.toOption.get.success` is `false`, assert `result.toOption.get.message` does NOT contain "not yet supported" (verifies stub is gone), assert message is non-empty; (2) "return failure when SSH private key is missing" test — add an SSH repo with a key, then manually nullify the `encrypted_private_key` in the DB via raw SQL, then call `testConnection` and assert it returns a `TestConnectionResponse` with `success = false` and message containing "No SSH private key"; (3) "not expose private key content in error message" test — add an SSH repo with a known key string, call `testConnection`, assert the error message does NOT contain the key content; (4) "handle SSH URL with non-standard port" test — add an SSH repo with URL `ssh://git@example.com:2222/repo.git`, call `testConnection()`, assert `result.isRight` and `success` is `false` (connection will fail but should not error out), assert message does not contain "not yet supported" (verifies the URL is passed through to git correctly).

**Checkpoint**: Unit tests pass. Run `sbt test` to verify.

---

## Phase 4: Polish & Cross-Cutting Concerns

**Purpose**: Final validation across all changes.

- [X] T006 Run the full backend test suite (`sbt test` in `control-plane/`) to verify all existing tests still pass alongside the new SSH test-connection tests. Confirm no regressions.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (US1 — Backend)**: No dependencies — can start immediately
- **Phase 2 (US2 — E2E tests)**: Depends on Phase 1 (e2e tests need the updated backend behavior to pass)
- **Phase 3 (US3 — Unit tests)**: Depends on Phase 1 (tests exercise the new code)
- **Phase 4 (Polish)**: Depends on Phases 1 + 3 complete

### User Story Dependencies

- **US1 (P1)**: Independent — core backend change
- **US2 (P2)**: Depends on US1 — e2e tests verify the new backend behavior
- **US3 (P3)**: Depends on US1 — unit tests exercise the new method

### Within Each User Story

- Tasks within a story are sequential (same file or logical dependency)
- T001 → T002 (implement then compile-check)
- T003 → T004 (both in same file, sequential to avoid conflicts)
- T005 is a single task

### Parallel Opportunities

- T003/T004 (e2e) and T005 (unit tests) could run in parallel after T001 completes, since they modify different files
- However, T003/T004 require a running control-plane with the new code, so in practice US3 (unit tests) is easier to run first

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete T001 + T002 → SSH test-connection implemented
2. **STOP and VALIDATE**: `sbt compile` passes
3. This alone delivers the core feature (FR-001)

### Incremental Delivery

1. T001–T002 → Backend implemented (MVP)
2. T005 → Unit tests verify correctness
3. T003–T004 → E2E tests updated
4. T006 → Full regression check

---

## Notes

- All backend changes are in a single file (`ProjectRepositoryService.scala`)
- E2E test changes are in a single file (`project-repositories.spec.ts`)
- Unit test additions are in a single file (`ProjectRepositoryServiceSpec.scala`)
- No new files, no schema changes, no new dependencies
- The e2e tests use fake SSH keys — they will get a real connection error (authentication failure), which is the expected behavior
- Commit after each phase for clean history
