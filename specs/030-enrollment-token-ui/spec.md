# Feature Specification: Enrollment Token Creation UI

**Feature Branch**: `030-enrollment-token-ui`  
**Created**: 2026-02-17  
**Status**: Draft  
**Input**: User description: "nearly it misses in the interface a button to create the enrollment token"

## User Scenarios & Testing

### User Story 1 - Create a Project Enrollment Token (Priority: P1)

A project administrator navigates to a project's node list page and clicks a "Create Enrollment Token" button. The system generates a new project-scoped enrollment token and displays the secret on screen exactly once. The administrator copies the token secret to use it with the `orthanc-agent enroll` command.

**Why this priority**: Without this capability, users must rely on non-UI tools (e.g., `curl`) to create enrollment tokens. This is the core missing piece to complete the enrollment workflow in the web interface.

**Independent Test**: Can be fully tested by navigating to a project, clicking the create button, and verifying the token secret is displayed. Delivers the ability to enroll nodes entirely through the web UI.

**Acceptance Scenarios**:

1. **Given** a user with OWNER or ADMIN role on a tenant, **When** they navigate to a project's node list and click "Create Enrollment Token", **Then** a new project-scoped token is created and the token secret is displayed in a copy-friendly format.
2. **Given** the token secret is displayed, **When** the user clicks the copy button, **Then** the full enrollment command (including the token) is copied to the clipboard.
3. **Given** the token secret is displayed, **When** the user dismisses the dialog or navigates away, **Then** the secret is no longer retrievable (one-shot display).
4. **Given** a user with MEMBER or VIEWER role, **When** they navigate to a project's node list, **Then** the "Create Enrollment Token" button is not visible.

---

### User Story 2 - Display Enrollment Command with Token (Priority: P2)

After creating an enrollment token, the system displays a ready-to-use `orthanc-agent enroll` command with the token pre-filled. This reduces friction and copy-paste errors when enrolling a new node.

**Why this priority**: Enhances usability by removing the need for users to manually construct the CLI command. Depends on US1 being implemented first.

**Independent Test**: After creating a token, verify the displayed command includes the correct token, the control plane URL, and can be copied in one click.

**Acceptance Scenarios**:

1. **Given** a token was just created, **When** the creation result is displayed, **Then** a complete `orthanc-agent enroll` command is shown with `--token <secret>` and `--control-plane-url <current-host>` pre-filled.
2. **Given** the enrollment command is displayed, **When** the user clicks the copy button next to it, **Then** the full command is copied to the clipboard.

---

### User Story 3 - Optional Token Label (Priority: P3)

When creating an enrollment token, the user can optionally provide a human-readable label (e.g., "staging-gpu-node") to help identify what the token was intended for.

**Why this priority**: Nice-to-have for organization. The core flow works without labels.

**Independent Test**: Create a token with a label, verify the label is accepted. Create a token without a label, verify it still works.

**Acceptance Scenarios**:

1. **Given** the create token form is shown, **When** the user enters a label and clicks create, **Then** the token is created with the provided label.
2. **Given** the create token form is shown, **When** the user leaves the label empty and clicks create, **Then** the token is created without a label.

---

### Edge Cases

- What happens when token creation fails due to a network error? The system displays an inline error message and allows retry.
- What happens when the user accidentally closes the token secret display? The secret is lost and the user must create a new token.
- What happens when the user does not have permission to create tokens? The create button is not rendered.

## Requirements

### Functional Requirements

- **FR-001**: System MUST provide a "Create Enrollment Token" button on the project nodes page, visible only to users with OWNER or ADMIN role on the tenant.
- **FR-002**: System MUST call the existing project-scoped enrollment token REST endpoint when the button is clicked.
- **FR-003**: System MUST display the token secret exactly once upon creation, in a clearly visible and copy-friendly format.
- **FR-004**: System MUST display a ready-to-use `orthanc-agent enroll` command with the token pre-filled.
- **FR-005**: System MUST provide a one-click copy mechanism for the enrollment command.
- **FR-006**: System MUST allow an optional label input when creating a token.
- **FR-007**: System MUST display an error message if token creation fails, and allow the user to retry.
- **FR-008**: System MUST warn the user that the token secret cannot be retrieved after dismissal.

### Key Entities

- **Enrollment Token**: A one-time-use secret that authorizes a node agent to enroll to a specific project. Has an ID, a secret (shown only at creation), and an optional label.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Users can create an enrollment token and copy the enrollment command in under 30 seconds.
- **SC-002**: The enrollment command produced by the UI successfully enrolls a node agent without manual editing.
- **SC-003**: Users without sufficient permissions never see the token creation controls.
- **SC-004**: 100% of token creation attempts produce a visible, copyable secret or a clear error message.

## Assumptions

- The existing `POST /api/v1/projects/{projectId}/enrollment-tokens` REST endpoint is functional and returns `{ tokenId, tokenSecret }`.
- The project nodes page (`nodes.js`) is the appropriate location for this feature, since enrollment tokens are project-scoped.
- The user's tenant role (OWNER/ADMIN) is available from the tenant membership data already fetched by the UI.
- The control plane URL for the enrollment command can be derived from the current page's gRPC port (defaulting to the same host on port 9090).
