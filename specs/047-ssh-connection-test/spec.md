# Feature Specification: SSH Repository Connection Testing

**Feature Branch**: `047-ssh-connection-test`
**Created**: 2026-02-20
**Status**: Draft
**Input**: User description: "The SSH git repository test states SSH connection testing is not yet supported, can we implement it"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Test SSH Repository Connection (Priority: P1)

As a platform user managing project repositories, I want to click "Test Connection" on an SSH repository and have the system actually attempt to connect to the remote git host using my stored SSH credentials, so that I can verify my SSH key and repository URL are correctly configured before assigning work to agents.

**Why this priority**: This is the core feature — replacing the current "not yet supported" stub with a real connection test. Without this, users cannot validate SSH repository configurations, which can lead to agent task failures at runtime.

**Independent Test**: Can be fully tested by adding an SSH repository with valid or invalid credentials and triggering the test-connection action, then verifying the system returns a meaningful success or failure result.

**Acceptance Scenarios**:

1. **Given** an SSH repository with a valid private key and reachable host, **When** the user triggers test-connection, **Then** the system returns success with a confirmation message.
2. **Given** an SSH repository with an invalid or rejected private key, **When** the user triggers test-connection, **Then** the system returns failure with a message indicating authentication failed.
3. **Given** an SSH repository with an unreachable host, **When** the user triggers test-connection, **Then** the system returns failure with a message indicating the host could not be reached.
4. **Given** an SSH repository with a passphrase-protected key, **When** the user triggers test-connection, **Then** the system uses the stored passphrase to unlock the key and attempts the connection.

---

### User Story 2 - Update E2E Tests for SSH Connection Testing (Priority: P2)

As a developer maintaining the Orthanc platform, I want the e2e test suite to verify that the SSH test-connection endpoint and UI button now return real connection results (instead of the previous "not yet supported" stub), so that regressions are caught.

**Why this priority**: The existing e2e tests assert the old stub behavior ("not yet supported"). They must be updated to match the new behavior, otherwise CI will break.

**Independent Test**: Can be tested by running the e2e test suite after the backend change and verifying the SSH test-connection tests pass with updated assertions.

**Acceptance Scenarios**:

1. **Given** the updated backend, **When** the API-level SSH test-connection e2e test runs with a fake SSH key, **Then** the test asserts that the system attempted a real connection (returns failure with a connection error, not the old stub message).
2. **Given** the updated backend, **When** the UI-level SSH test-connection e2e test clicks the button, **Then** the test asserts that a real connection result message appears (not the old "not yet supported" text).

---

### User Story 3 - Unit Tests for SSH Connection Logic (Priority: P3)

As a developer maintaining the Orthanc platform, I want unit tests that verify the SSH connection testing logic handles various scenarios (successful connection, authentication failure, unreachable host, malformed key, missing key), so that the new code is properly tested at the unit level.

**Why this priority**: Unit tests provide fast feedback and cover edge cases that are difficult to reproduce in e2e tests (network errors, specific SSH failure modes).

**Independent Test**: Can be tested by running the unit test suite and verifying all SSH connection test scenarios pass.

**Acceptance Scenarios**:

1. **Given** an SSH repository with credential type "SSH", **When** testConnection is called, **Then** the system decrypts the private key and attempts a real connection (no longer returns the stub response).
2. **Given** an SSH repository with no stored private key, **When** testConnection is called, **Then** the system returns a failure with a descriptive error message.

---

### Edge Cases

- What happens when the stored private key is malformed (not valid PEM/OpenSSH format)? The system should return a failure with a clear error message, not crash.
- What happens when the passphrase is stored but does not match the key? The system should return an authentication failure.
- What happens when the SSH host requires a non-standard port (e.g., `ssh://git@example.com:2222/repo.git`)? The system should parse the URL correctly.
- What happens when the connection test takes too long (e.g., unresponsive host)? The system should time out and return a failure within a reasonable period.
- What happens if temporary credential material is not cleaned up after the test? The system must ensure all temporary material is removed regardless of success or failure.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST attempt a real SSH connection when test-connection is triggered for an SSH repository, replacing the current stub response.
- **FR-002**: The system MUST decrypt the stored SSH private key (and passphrase if present) before attempting the connection test.
- **FR-003**: The system MUST return a success result with a confirmation message when the SSH connection succeeds.
- **FR-004**: The system MUST return a failure result with a descriptive error message when the SSH connection fails (authentication error, unreachable host, invalid key, etc.).
- **FR-005**: The system MUST enforce a timeout on SSH connection attempts to prevent indefinite hangs.
- **FR-006**: The system MUST clean up all temporary credential material (e.g., temporary key files) after the connection test completes, regardless of outcome.
- **FR-007**: The system MUST NOT expose private key content or passphrases in error messages or responses.
- **FR-008**: The existing e2e tests MUST be updated to assert real connection behavior instead of the old "not yet supported" stub.

## Security Considerations

- Private keys must only exist in temporary storage for the minimum time required to perform the connection test.
- Temporary key material must be cleaned up in all code paths (success, failure, exception, timeout).
- Error messages returned to the user must not contain the private key, passphrase, or any credential material.
- The connection test should disable interactive prompts to prevent the process from hanging.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: SSH test-connection returns a real connection result (success or descriptive failure) instead of the "not yet supported" stub.
- **SC-002**: Connection tests complete within 30 seconds, even for unreachable hosts.
- **SC-003**: No credential secrets (private keys, passphrases) appear in any test-connection response.
- **SC-004**: All existing e2e tests pass with updated assertions for SSH test-connection behavior.
- **SC-005**: Unit tests cover at least the following scenarios: successful connection, authentication failure, missing credentials, and timeout.

## Assumptions

- The `git` command-line tool is available in the runtime environment (same assumption as the existing HTTPS test-connection).
- SSH host key verification policy is acceptable to configure as non-interactive for the connection test (the test validates connectivity and authentication, not host identity).
- The existing encryption/decryption infrastructure for SSH credentials is working correctly and does not need changes.
- The API endpoint and UI button already exist and work correctly — only the backend logic needs to change.
