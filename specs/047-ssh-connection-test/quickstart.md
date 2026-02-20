# Quickstart: SSH Repository Connection Testing

## Prerequisites

- Running Orthanc control-plane instance (or CI Docker environment)
- `git` CLI with SSH support available in PATH
- Node.js + Playwright (for e2e tests)

## What Changed

**Backend** (`ProjectRepositoryService.scala`):
- Replaced SSH test-connection stub with real `git ls-remote` over SSH
- Added `testSshConnection()` private method using temp key file + `GIT_SSH_COMMAND`
- Handles passphrase-protected keys via `SSH_ASKPASS` mechanism
- 30-second timeout on connection attempts
- Temp file cleanup in all code paths

**E2E Tests** (`project-repositories.spec.ts`):
- Updated SSH API test-connection assertion: no longer checks for "not yet supported"
- Updated SSH UI test-connection assertion: checks for real connection result

**Unit Tests** (`ProjectRepositoryServiceSpec.scala`):
- Added SSH test-connection unit tests for no-key and stub-removal scenarios

## Testing

### Unit Tests

```bash
cd control-plane
sbt test
```

### E2E Tests (requires running control-plane)

```bash
cd e2e
npx playwright test project-repositories.spec.ts
```

### Manual Test

1. Start the control-plane
2. Register and log in via passkey
3. Create a tenant and project
4. Add an SSH repository with a real SSH key for a repository you have access to
5. Click "Test Connection" on the repository card
6. Verify the button shows a real success or failure message (not "not yet supported")

## Test Data

E2E tests use fake SSH credentials that will produce a connection failure (expected behavior):
- **Private key**: `-----BEGIN OPENSSH PRIVATE KEY-----\nfake-key-content-for-e2e-testing\n-----END OPENSSH PRIVATE KEY-----`
- **Repository URL**: `git@github.com:example/repo.git`
- **Expected result**: `success: false` with a connection/authentication error message
