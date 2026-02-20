# Feature Specification: E2E SSH Repository Test Coverage

**Feature Branch**: `046-e2e-ssh-repo-tests`
**Created**: 2026-02-20
**Status**: Draft
**Input**: User description: "the git repository test only works with HTTPS variant, can we add the SSH variant too?"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Full SSH Repository CRUD Lifecycle via API (Priority: P1)

As a developer maintaining the Orthanc platform, I want the e2e test suite to verify the complete SSH repository lifecycle (add, list, update, update-without-re-entering-key, remove) through the REST API, so that regressions in SSH credential handling are caught before deployment.

**Why this priority**: The existing API tests cover the full CRUD lifecycle for HTTPS repositories but only test add+list for SSH. This is the highest priority gap because the API is the foundation — if the backend breaks for SSH, everything else fails too.

**Independent Test**: Can be fully tested by running the API-level SSH lifecycle test in the e2e suite and verifying each step returns the expected status codes and response bodies.

**Acceptance Scenarios**:

1. **Given** an authenticated user with a project, **When** they POST an SSH repository with a private key and passphrase, **Then** the system returns 201 with the SSH key fingerprint and no private key in the response.
2. **Given** an existing SSH repository, **When** the user PUTs updated label and URL but omits the private key and passphrase, **Then** the system returns 200 and the existing encrypted credentials are preserved.
3. **Given** an existing SSH repository, **When** the user PUTs with a new private key, **Then** the system returns 200 and the SSH fingerprint changes to reflect the new key.
4. **Given** an existing SSH repository, **When** the user DELETEs it, **Then** the system returns 204 and subsequent list returns empty.

---

### User Story 2 - Add and Edit SSH Repository via UI (Priority: P2)

As a developer maintaining the Orthanc platform, I want the e2e test suite to verify that the UI form correctly handles SSH repositories (adding via the form with private key + passphrase fields, editing with "Leave blank to keep current" placeholder), so that frontend regressions in the SSH flow are caught.

**Why this priority**: The UI tests only exercise the HTTPS form path. The SSH path uses different form fields (textarea for private key, passphrase input) and different toggle logic that can break independently.

**Independent Test**: Can be tested by navigating to the project detail page, switching the credential type dropdown to SSH, filling in the SSH form fields, submitting, and verifying the card renders with SSH fingerprint.

**Acceptance Scenarios**:

1. **Given** a project detail page with no repositories, **When** the user selects SSH credential type, fills the private key textarea and optional passphrase, and submits, **Then** a repo card appears showing credential type "SSH" and the key fingerprint.
2. **Given** an existing SSH repository card, **When** the user clicks edit, **Then** the form opens with SSH fields visible, private key cleared, and placeholder "Leave blank to keep current" on both private key and passphrase fields.
3. **Given** the edit form for an SSH repository, **When** the user changes only the label and saves without re-entering the key, **Then** the card updates with the new label and the SSH fingerprint is preserved.

---

### User Story 3 - Remove SSH Repository and Test Connection via UI (Priority: P3)

As a developer maintaining the Orthanc platform, I want the e2e test suite to verify that removing an SSH repository via the UI confirmation dialog works, and that the test-connection button functions for SSH repositories, so that the complete SSH user journey is covered in the UI tests.

**Why this priority**: Remove and test-connection are secondary actions. The existing HTTPS tests already verify the general mechanism; the SSH variant ensures the credential type does not interfere.

**Independent Test**: Can be tested by adding an SSH repo via API, navigating to the project detail page, and exercising the remove and test-connection buttons.

**Acceptance Scenarios**:

1. **Given** an SSH repository card, **When** the user clicks the remove button and accepts the confirmation dialog, **Then** the repository disappears and the empty state message is shown.
2. **Given** an SSH repository card, **When** the user clicks the test-connection button, **Then** a message appears on the card indicating that SSH connection testing is not yet supported (the backend returns `success: false` with a descriptive message).

---

### Edge Cases

- What happens when the SSH private key textarea is left empty during add? (Should be rejected with 400)
- What happens when a user submits an SSH repo with only a passphrase but no private key? (Should be rejected with 400)

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The e2e test suite MUST include a full SSH repository lifecycle test via the REST API (add, list, update without re-entering key, update with new key, remove, verify removal).
- **FR-002**: The e2e test suite MUST include a UI test for adding an SSH repository via the form, verifying the credential type dropdown, SSH-specific fields (private key textarea, passphrase input), and resulting card display.
- **FR-003**: The e2e test suite MUST include a UI test for editing an SSH repository, verifying pre-populated form state (SSH fields visible, private key cleared, "Leave blank to keep current" placeholders) and saving without re-entering the key.
- **FR-004**: The e2e test suite MUST include a UI test for removing an SSH repository via the confirmation dialog.
- **FR-005**: The e2e test suite MUST include a UI test for the test-connection button on an SSH repository, asserting the current "not yet supported" response (backend SSH test-connection is deferred to a future feature).
- **FR-006**: All new SSH tests MUST follow the same patterns as the existing HTTPS tests (shared helpers, WebAuthn setup/teardown, step-based structure).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: All new SSH e2e tests pass in the CI pipeline alongside existing tests with no regressions.
- **SC-002**: The SSH API lifecycle test covers at least 4 steps: add, update-without-key, update-with-new-key, and remove.
- **SC-003**: The SSH UI tests cover add, edit, remove, and test-connection — matching the HTTPS UI test coverage.
- **SC-004**: No SSH credential secrets (private key, passphrase) appear in API responses or UI rendering in any test assertion.

## Security Considerations

No new attack surface. This feature adds only e2e tests — no new endpoints, no new backend logic, no new data flows. Tests explicitly verify that SSH private keys and passphrases never appear in API responses or UI rendering (SC-004).

## Clarifications

### Session 2026-02-20

- Q: Should the feature scope include implementing SSH test-connection backend support, or remain test-only? → A: Tests only. The SSH test-connection backend implementation is deferred to a future feature. E2e tests assert the current "not yet supported" response.

## Assumptions

- The existing SSH backend functionality (add, update, remove, encrypt/decrypt) is working correctly — these tests verify end-to-end behavior, not unit-level correctness.
- The e2e test infrastructure (Playwright, WebAuthn emulation, Docker-based CI) is unchanged.
- SSH key fingerprint generation (SHA256 prefix) is already tested in the existing "add SSH repository and verify fingerprint" API test — new tests can rely on this.
- SSH test-connection currently returns `success: false` with message "SSH connection testing is not yet supported" — tests verify this known behavior.
