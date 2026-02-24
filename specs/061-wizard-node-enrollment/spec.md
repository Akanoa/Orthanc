# Feature Specification: Wizard Node Enrollment Step

**Feature Branch**: `061-wizard-node-enrollment`
**Created**: 2026-02-24
**Status**: Draft
**Input**: User description: "to be able to start a tchat with an agent, the project must at least have one node enrolled. Please add to the project wizard a section on enrolling which allow to create a enroll token and wait for the node to be fully enrolled with a recent heartbeat."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Create enrollment token from wizard (Priority: P1)

A user opens the startup wizard for a new project that has no enrolled nodes. Before the existing Role and Provider steps, the wizard displays a "Node Enrollment" section. The user clicks a button to generate an enrollment token. The wizard displays the token secret (shown only once) so the user can copy it and run the enrollment command on their node machine.

**Why this priority**: Without an enrolled node, the agent has no compute resource — chatting is impossible. This is the foundational prerequisite that must be completed before any other wizard step matters.

**Independent Test**: Can be fully tested by opening the wizard on a project with zero nodes, generating a token, and verifying the token secret is displayed with copy-to-clipboard functionality.

**Acceptance Scenarios**:

1. **Given** a project with no enrolled nodes, **When** the user opens the startup wizard and clicks "Generate enrollment token", **Then** the system creates a project-scoped enrollment token and displays the token secret along with a ready-to-copy enrollment command.
2. **Given** the token secret is displayed, **When** the user clicks the copy button, **Then** the enrollment command is copied to the clipboard and a confirmation is shown.
3. **Given** the token has been generated, **When** the user generates another token, **Then** the previous token display is replaced by the new one.

---

### User Story 2 - Wait for node enrollment with live status (Priority: P1)

After generating a token, the wizard polls for enrolled nodes on the project. Once a node appears with status "ACTIVE" (meaning it has enrolled and sent a recent heartbeat), the wizard marks the enrollment step as complete and enables the subsequent steps (Role, Provider).

**Why this priority**: The wizard must confirm a live, healthy node before proceeding — an enrolled-but-stale node cannot run agents. This is the gate that ensures the user's node is actually operational.

**Independent Test**: Can be tested by generating a token, enrolling a node externally, and verifying the wizard detects the active node and unlocks the next steps.

**Acceptance Scenarios**:

1. **Given** a token has been generated and no nodes are enrolled yet, **When** the wizard is waiting, **Then** a polling indicator is shown (e.g. "Waiting for node enrollment…") and the system periodically checks for enrolled nodes.
2. **Given** the wizard is polling, **When** a node enrolls and sends a heartbeat (status becomes ACTIVE), **Then** the wizard shows the enrolled node's hostname and status, marks the enrollment step complete, and reveals the Role section.
3. **Given** the wizard is polling, **When** the user navigates away or cancels, **Then** polling stops cleanly (no stale timers or requests).

---

### User Story 3 - Skip enrollment when nodes already exist (Priority: P2)

When the user opens the startup wizard for a project that already has at least one ACTIVE node, the enrollment step is pre-filled with the existing node information and marked as complete. The wizard proceeds directly to the Role step.

**Why this priority**: Returning users or projects with pre-enrolled nodes should not be forced to re-enroll. This ensures a smooth experience for projects that already have infrastructure.

**Independent Test**: Can be tested by enrolling a node before opening the wizard, then verifying the enrollment section shows the existing node and the Role section is immediately visible.

**Acceptance Scenarios**:

1. **Given** a project with one or more ACTIVE nodes, **When** the user opens the startup wizard, **Then** the enrollment section shows the enrolled node(s) with hostname and status, and the Role/Provider sections are immediately accessible.
2. **Given** a project with only STALE nodes (no ACTIVE ones), **When** the user opens the wizard, **Then** the enrollment section shows the stale nodes with a warning and allows generating a new token or waiting for the stale nodes to recover.

---

### Edge Cases

- What happens when the enrollment token expires before a node enrolls? The wizard should allow generating a new token.
- What happens when the node enrolls but never sends a heartbeat (stays ACTIVE but with no `lastHeartbeatAt`)? A freshly enrolled node has ACTIVE status — the wizard should accept it.
- What happens if the user closes the browser during polling and reopens the wizard? Polling resumes since the wizard re-fetches node status on load.
- What happens if the generated token is a single-use token and has already been used? The wizard should still work — it monitors nodes, not tokens.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The startup wizard MUST include a "Node Enrollment" section as the first step, before Role and Provider selection.
- **FR-002**: The enrollment section MUST display the current enrollment status: either enrolled node(s) with hostname/status, or a prompt to generate a token.
- **FR-003**: The system MUST allow users to generate a project-scoped enrollment token directly from the wizard with a single click.
- **FR-004**: The wizard MUST display the generated token secret exactly once, along with the enrollment CLI command ready for copy-paste.
- **FR-005**: After token generation, the wizard MUST automatically poll for newly enrolled ACTIVE nodes on the project.
- **FR-006**: Polling MUST stop when an ACTIVE node is detected, when the user navigates away, or when the user cancels the wizard.
- **FR-007**: When at least one ACTIVE node exists, the enrollment step MUST be marked complete and the Role/Provider sections MUST become accessible.
- **FR-008**: The "Start chatting" button MUST remain disabled until the enrollment step is complete (at least one ACTIVE node) in addition to existing role and provider validation.
- **FR-009**: The wizard MUST include a copy-to-clipboard button for the enrollment command.
- **FR-010**: If the project already has ACTIVE nodes when the wizard opens, the enrollment step MUST be pre-completed and the user MUST NOT be forced to generate a new token.

### Key Entities

- **Enrollment Token**: A secret credential generated for a project that allows a node agent to enroll. Has a token ID and a one-time-visible secret. Created via existing project enrollment token API.
- **Node Registration**: A record of an enrolled node, including hostname, status (ACTIVE/STALE/DRAINING), and last heartbeat timestamp. Retrieved via existing project nodes API.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can generate an enrollment token and see the enrollment command within 3 seconds of clicking the button.
- **SC-002**: The wizard detects a newly enrolled node within 10 seconds of the node becoming ACTIVE (polling interval of 5 seconds or less).
- **SC-003**: Projects with pre-existing ACTIVE nodes skip the enrollment waiting step and show the Role section immediately upon wizard load.
- **SC-004**: The "Start chatting" button is never clickable when no ACTIVE nodes exist for the project.

## Security Considerations

No new attack surface is introduced by this feature. The enrollment token API is already authenticated via session cookie and requires the `CreateProjectEnrollmentToken` permission. The token secret is displayed once in the browser (existing API behavior — the server stores only the SHA-256 hash). The enrollment command shown in the wizard contains the token secret in plaintext, but this is intentional and matches the existing behavior in the Nodes management view. The token has a limited lifetime (24h default) and is consumed upon use. No secrets are persisted in localStorage or logged.

## Assumptions

- The enrollment CLI command format follows the existing convention used in the nodes view (e.g., `orthanc-agent enroll --token <secret> --control-plane <url>`).
- Polling interval of 5 seconds is acceptable — frequent enough for responsiveness, infrequent enough to avoid unnecessary load.
- The existing project enrollment token and project nodes APIs are sufficient — no new backend endpoints are needed.
- Token generation uses default resource quotas (no CPU/RAM/disk fields in the wizard to keep the flow simple).
