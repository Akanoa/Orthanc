# Implementation Plan: E2E SSH Repository Test Coverage

**Branch**: `046-e2e-ssh-repo-tests` | **Date**: 2026-02-20 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/046-e2e-ssh-repo-tests/spec.md`

## Summary

Add SSH repository variant coverage to the existing e2e test suite (`e2e/project-repositories.spec.ts`). The current tests exercise the full CRUD lifecycle for HTTPS repositories but only test add+list for SSH. This plan adds a full SSH API lifecycle test, SSH UI tests (add, edit, remove, test-connection), mirroring the existing HTTPS test structure. No backend changes are needed — all SSH backend functionality already exists. The SSH test-connection test asserts the current "not yet supported" response.

## Technical Context

**Language/Version**: TypeScript (Playwright e2e tests)
**Primary Dependencies**: `@playwright/test`, Chromium (via Playwright)
**Storage**: N/A — tests interact with the running application's PostgreSQL database via API
**Testing**: Playwright (`npx playwright test`)
**Target Platform**: CI Docker image (`e2e` stage), Linux Chromium headless
**Project Type**: Single file addition to existing e2e test suite
**Performance Goals**: N/A — e2e test execution time is not a concern for this feature
**Constraints**: Tests must run in CI Docker environment with WebAuthn emulation (CDP)
**Scale/Scope**: ~5 new test cases added to `e2e/project-repositories.spec.ts`

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | **PASS** | Self-contained e2e test additions. No new features, no new dependencies. Compiles and runs independently. |
| II. Contract-First Design | **N/A** | No new boundaries or contracts. Tests exercise existing REST API endpoints. No OpenAPI changes needed. |
| III. Security by Default | **PASS** | Tests verify that SSH private keys and passphrases never appear in API responses or UI rendering. No new attack surface. |
| IV. Technology Agnosticism | **N/A** | E2e tests are inherently platform-specific. No domain logic changes. |
| V. Distributed Resilience | **N/A** | No distributed protocol changes. |
| VI. Formal Verification | **N/A** | De minimis exception — no protocol state transitions or algorithm invariants affected. |

All gates pass. No violations to justify.

## Project Structure

### Documentation (this feature)

```text
specs/046-e2e-ssh-repo-tests/
├── plan.md              # This file
├── research.md          # Phase 0 output (minimal — no unknowns)
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (/speckit.tasks command)
```

### Source Code (repository root)

```text
e2e/
└── project-repositories.spec.ts   # MODIFIED — add SSH test cases
```

**Structure Decision**: All changes are additions to the existing `e2e/project-repositories.spec.ts` file. No new files are needed. The existing test file already has two `test.describe` blocks ("Project repository CRUD via API" and "Project repository management via UI") — SSH tests are added within these same blocks following the established patterns.

## Test Design

### API Tests (added to "Project repository CRUD via API" describe block)

**Test: "full SSH repository lifecycle: add, list, update, remove"**
- Mirrors the existing HTTPS lifecycle test structure
- Steps:
  1. Add SSH repo with private key + passphrase → assert 201, fingerprint present, no private_key in response
  2. List → assert SSH repo present with fingerprint
  3. Update label/URL without re-entering key → assert 200, fingerprint preserved
  4. Update with new private key → assert 200, fingerprint changes
  5. Verify update persisted via list
  6. Remove → assert 204
  7. Verify removal via list → empty

**Test: "SSH test-connection returns not-yet-supported"**
- Add SSH repo via API
- POST test-connection → assert `{ success: false, message: "SSH connection testing is not yet supported" }`

### UI Tests (added to "Project repository management via UI" describe block)

**Test: "add SSH repository via form and verify list rendering"**
- Navigate to project detail
- Click "Add Repository"
- Switch credential type dropdown to "SSH"
- Fill private key textarea + passphrase
- Submit → verify card shows "SSH" badge and fingerprint

**Test: "edit SSH repository via form"**
- Add SSH repo via API, navigate to project detail
- Click edit → verify SSH fields visible, private key cleared, placeholders "Leave blank to keep current"
- Change label only, save without re-entering key
- Verify card shows new label, fingerprint preserved

**Test: "remove SSH repository with confirmation dialog"**
- Add SSH repo via API, navigate to project detail
- Click remove, accept confirm dialog
- Verify empty state

**Test: "test connection button shows not-yet-supported for SSH"**
- Add SSH repo via API, navigate to project detail
- Click test-connection button
- Verify message appears (containing "not yet supported" or similar)

## Complexity Tracking

No constitution violations. Table not needed.
