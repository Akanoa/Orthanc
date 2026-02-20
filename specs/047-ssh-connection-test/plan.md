# Implementation Plan: SSH Repository Connection Testing

**Branch**: `047-ssh-connection-test` | **Date**: 2026-02-20 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/047-ssh-connection-test/spec.md`

## Summary

Replace the SSH test-connection stub (`"SSH connection testing is not yet supported"`) with a real connection test using `git ls-remote` over SSH. The implementation mirrors the existing HTTPS test-connection pattern: decrypt stored credentials, configure SSH via environment variables and a temporary key file, run `git ls-remote --exit-code`, clean up temporary files, and return a structured success/failure response.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), TypeScript (e2e tests)
**Primary Dependencies**: Pekko HTTP 1.1.0, ScalikeJDBC 4.3.2, BouncyCastle 1.83 (existing — no new dependencies)
**Storage**: PostgreSQL (existing `project_repositories` table — no schema changes)
**Testing**: ScalaTest (unit), Playwright (e2e)
**Target Platform**: Linux server (CI Docker image), JVM control plane
**Project Type**: Web application (backend service change + e2e test updates)
**Performance Goals**: SSH connection test completes within 30 seconds (SC-002)
**Constraints**: Temp key files must be cleaned up in all code paths; no secrets in responses
**Scale/Scope**: Single method replacement + 2 e2e assertion updates + unit tests

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained: replaces stub in one method, updates tests. No dependency on unimplemented features. |
| II. Contract-First Design | PASS | No new endpoints or boundary changes. Existing `POST test-connection` endpoint returns same `TestConnectionResponse` schema. No OpenAPI changes needed. |
| III. Security by Default | PASS | FR-006 (temp cleanup), FR-007 (no secrets in responses), Security Considerations section in spec. |
| IV. Technology Agnosticism | N/A | Pure implementation change within existing tech stack. |
| V. Distributed Resilience | N/A | Single-node operation, no distributed protocol change. |
| VI. Formal Verification | N/A | No protocol or state machine changes. De minimis exemption applies. |

## Project Structure

### Documentation (this feature)

```text
specs/047-ssh-connection-test/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/scala/com/orthanc/controlplane/service/
└── ProjectRepositoryService.scala    # Replace SSH stub with testSshConnection()

control-plane/src/test/scala/com/orthanc/controlplane/service/
└── ProjectRepositoryServiceSpec.scala  # Add SSH test-connection unit tests

e2e/
└── project-repositories.spec.ts      # Update SSH test-connection assertions
```

**Structure Decision**: No new files or directories needed. The change modifies 3 existing files: one service implementation, one unit test file, and one e2e test file.

## Implementation Approach

### SSH Connection Test Method

Add a `testSshConnection(url, privateKey, passphrase)` private method to `ProjectRepositoryService`, mirroring the existing `testHttpsConnection` pattern:

1. **Write temporary key file**: Write the decrypted private key to a temp file with `0600` permissions (POSIX) in a `try/finally` block
2. **Configure SSH via environment variables** on the `ProcessBuilder`:
   - `GIT_SSH_COMMAND`: `ssh -i <tempKeyPath> -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null`
   - `GIT_TERMINAL_PROMPT`: `0`
   - If passphrase present:
     - Write a temp askpass script (`#!/bin/sh\necho '<passphrase>'`) with `0700` permissions
     - Set `SSH_ASKPASS` to the askpass script path
     - Set `SSH_ASKPASS_REQUIRE` to `force`
     - Set `DISPLAY` to empty string (required for SSH_ASKPASS without X11)
     - Do NOT use `-o BatchMode=yes` (BatchMode disables ASKPASS)
   - If no passphrase:
     - Use `-o BatchMode=yes` in GIT_SSH_COMMAND
3. **Run `git ls-remote --exit-code <url>`** with timeout (30 seconds via `process.waitFor(30, TimeUnit.SECONDS)`)
4. **Parse result**: Exit code 0 = success, non-zero = failure with stderr/stdout captured
5. **Cleanup**: Delete temp key file (and askpass script if created) in `finally` block
6. **Sanitize error output**: Strip any credential material from error messages before returning

### Update SSH Branch in testConnection

Replace the SSH stub case in `testConnection()`:
```
case "SSH" =>
  val key = row.encryptedPrivateKey.map(encryptionService.decryptString)
    .getOrElse(return Right(TestConnectionResponse(false, "No SSH private key stored")))
  val pass = row.encryptedPassphrase.map(encryptionService.decryptString)
  testSshConnection(row.entity.repositoryUrl, key, pass)
```

### E2E Test Updates

Two assertions need updating in `e2e/project-repositories.spec.ts`:
1. **API test** (line ~782): Change `expect(body.message).toContain("not yet supported")` to assert a real connection failure (e.g., `expect(body.success).toBe(false)` — keep this, and update message check to accept any connection error)
2. **UI test** (line ~1481): Change `toContainText("not yet supported")` to assert any non-empty connection result message

### Unit Tests

Add tests to `ProjectRepositoryServiceSpec.scala`:
- Test that SSH repositories no longer return the stub message
- Test that missing private key returns descriptive error
- Note: actual SSH connection tests (network-dependent) are covered by e2e, not unit tests. Unit tests verify the logic flow, not network connectivity.

## Complexity Tracking

No constitution violations to justify.
