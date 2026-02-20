# Quickstart: E2E SSH Repository Test Coverage

## Prerequisites

- Node.js (for Playwright)
- Running Orthanc control-plane instance (or CI Docker environment)
- Playwright browsers installed (`npx playwright install chromium`)

## What Changed

New SSH test cases added to `e2e/project-repositories.spec.ts`:

**API tests** (in "Project repository CRUD via API" block):
- `full SSH repository lifecycle: add, list, update, remove` — mirrors the HTTPS lifecycle test
- `SSH test-connection returns not-yet-supported` — verifies the known stub response

**UI tests** (in "Project repository management via UI" block):
- `add SSH repository via form and verify list rendering`
- `edit SSH repository via form`
- `remove SSH repository with confirmation dialog`
- `test connection button shows not-yet-supported for SSH`

## Running the Tests

### Locally (requires running control-plane)

```bash
cd e2e
npx playwright test project-repositories.spec.ts
```

### In CI

Tests run automatically in the `e2e:webauthn` pipeline job. No configuration changes needed.

## Test Data

All SSH tests use fake credential data:
- **Private key**: `-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----`
- **Passphrase**: `test-passphrase` (optional)
- **Repository URL**: `git@github.com:example/repo.git` (SSH format)

These are the same patterns used by the existing SSH add+fingerprint test.
