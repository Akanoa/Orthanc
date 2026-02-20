# Feature Specification: Project Git Repository Credentials

**Feature Branch**: `044-project-git-credentials`
**Created**: 2026-02-20
**Status**: Draft
**Input**: User description: "A project is bound to a git repository lock by credentials. We need to provide a way to edit a project and define this repository url and associated credentials which will spread to agent when writing on branches"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Configure Git Repository on a Project (Priority: P1)

A project owner navigates to their project settings and registers one or more git repositories that agents will work on. For each repository, they provide a label (e.g., "main", "config"), the repository URL, and authentication credentials (either an HTTPS personal access token or an SSH private key). The system validates the inputs, stores the credentials securely, and confirms the configuration.

**Why this priority**: Without a repository URL and credentials on the project, agents cannot clone or push to any git repository. This is the foundational building block for all git-based agent work.

**Independent Test**: Can be fully tested by creating a project, setting a repository URL and HTTPS credentials via the API, then verifying the credentials are stored (masked in responses) and retrievable by the system.

**Acceptance Scenarios**:

1. **Given** an active project with no repositories registered, **When** the project owner adds a repository with label "main", a URL, and HTTPS credentials (username + token), **Then** the system stores the registration and returns a confirmation with the label, URL visible, and the token masked.
2. **Given** an active project with no repositories registered, **When** the project owner adds a repository with SSH credentials (private key + optional passphrase), **Then** the system stores the registration and returns a confirmation with the URL visible and the key fingerprint displayed (not the raw key).
3. **Given** a project with one registered repository, **When** the project owner adds a second repository with a different label, **Then** both repositories are stored and listed.
4. **Given** a project with a registered repository, **When** the project owner updates its URL or credentials, **Then** the previous values are replaced and the updated configuration is confirmed.
5. **Given** a project with a registered repository, **When** the project owner removes the repository registration, **Then** the system clears the stored credentials and confirms the removal.
6. **Given** a project with a registered repository labeled "main", **When** the project owner tries to add another repository with the same label "main", **Then** the system rejects the request with a duplicate label error.
7. **Given** a user who is not the project owner and does not have Admin or Owner role, **When** they attempt to manage repository registrations, **Then** the system rejects the request with a permission error.

---

### User Story 2 - Credential Distribution to Agents (Priority: P2)

When a task is assigned to an agent on a node, the control plane automatically populates the workspace configuration with the project's repository URL and credentials. The agent uses these credentials to clone the repository and push changes to branches. Credentials are delivered over the existing mTLS-authenticated gRPC channel.

**Why this priority**: This is the consumption side of US1. Once credentials are stored on the project, they need to flow to agents during task assignment. Without this, storing credentials has no effect.

**Independent Test**: Can be tested by configuring git credentials on a project (US1), then assigning a task to an enrolled agent and verifying that the agent receives the repository URL and credentials in the workspace configuration.

**Acceptance Scenarios**:

1. **Given** a project with HTTPS git credentials configured and an enrolled agent, **When** a task is assigned to the agent, **Then** the workspace configuration includes the repository URL, and the credentials are provisioned via the CredentialService.
2. **Given** a project with SSH git credentials configured and an enrolled agent, **When** a task is assigned to the agent, **Then** the workspace configuration includes the repository URL, and the SSH key is provisioned via the CredentialService.
3. **Given** a project with no git credentials configured, **When** a task is assigned to the agent, **Then** the workspace configuration has no repository URL and no credentials are provisioned.

---

### User Story 3 - Manage Git Credentials via UI (Priority: P3)

A project owner uses the web UI to configure their project's git repository. The project detail page shows the current repository URL (if set) and the credential type (HTTPS or SSH) with masked values. The owner can edit or remove the configuration through a form.

**Why this priority**: While the API (US1) is sufficient for programmatic use, the UI provides a user-friendly experience for setting up projects. This builds on the existing project UI (rename, delete, restore).

**Independent Test**: Can be tested by navigating to a project in the browser, filling in the git repository form, submitting it, and verifying the UI displays the saved configuration with masked credentials.

**Acceptance Scenarios**:

1. **Given** a project with no repositories registered, **When** the owner views the project detail page, **Then** a "Git Repositories" section shows an empty state with an "Add repository" button.
2. **Given** the owner clicks "Add repository", **When** they fill in a label, repository URL, and select HTTPS credentials (entering username and token), **Then** the form submits and the section updates to list the repository with its label, URL, and "HTTPS (token)" with the token masked.
3. **Given** a project with repositories registered, **When** the owner clicks "Edit" on a repository entry, **Then** the form pre-fills the label, repository URL, and username but shows the token as a placeholder (not the actual value).
4. **Given** a project with a repository registered, **When** the owner clicks "Remove" on a repository entry, **Then** a confirmation dialog appears, and upon confirmation the registration and credentials are cleared.
5. **Given** a project with a repository registered, **When** the owner clicks "Test connection" on a repository entry, **Then** the system attempts to reach the remote repository using the stored credentials and displays a success or failure message.

---

### Edge Cases

- What happens when a project in PENDING_DELETION or DELETED status has its credentials accessed? Credentials should not be distributable for non-ACTIVE projects. The system ignores stored credentials for tasks on non-active projects.
- What happens when credentials are updated while agents are actively using the old ones? Active agents retain their provisioned credentials until task completion. New task assignments receive the updated credentials.
- What happens when the repository URL format is invalid? The system validates the URL format (must be a valid git remote URL: HTTPS or SSH format) and rejects malformed URLs with a descriptive error.
- What happens when credential fields are partially provided (e.g., HTTPS token without username)? The system requires all fields for the chosen credential type and rejects incomplete submissions.
- What happens when the encryption key environment variable changes between restarts? The system compares the key's fingerprint against the stored fingerprint in the database and refuses to start if they differ, preventing silent corruption of existing encrypted credentials.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST allow project owners (and users with Admin/Owner tenant role) to register one or more labeled git repositories on a project
- **FR-002**: System MUST accept HTTPS credentials (username + personal access token) for each project repository
- **FR-003**: System MUST accept SSH credentials (private key PEM + optional passphrase) for each project repository
- **FR-016**: Each repository registration MUST have a label that is unique within the project (e.g., "main", "config", "docs")
- **FR-017**: System MUST store project repositories in a dedicated table with a foreign key to the project
- **FR-004**: System MUST store git credentials encrypted at rest in the database using strong symmetric encryption (e.g., AES-256) with the encryption key provided via an environment variable at application startup; no plaintext credentials are permitted in the database under any circumstances
- **FR-005**: System MUST never return raw credential secrets (tokens, private keys, passphrases) in API responses; only masked representations or fingerprints
- **FR-006**: System MUST allow updating or removing git credentials on an active project
- **FR-007**: System MUST populate the workspace configuration with the project's repository URL when assigning tasks to agents
- **FR-008**: System MUST provision git credentials to agents via the existing CredentialService gRPC channel during task assignment
- **FR-009**: System MUST validate that the repository URL is a well-formed git remote URL before storing it (accepted formats: `https://` URLs and `git@host:path` SSH shorthand; rejected: `http://`, `file://`, bare paths)
- **FR-010**: System MUST require all mandatory fields for the selected credential type (HTTPS: username + token; SSH: private key)
- **FR-011**: System MUST reject credential management requests from users without project ownership or Admin/Owner role
- **FR-012**: System MUST NOT distribute credentials for projects that are not in ACTIVE status
- **FR-013**: System MUST audit credential changes (set, update, remove) in the audit log
- **FR-014**: System MUST provide a UI form in the project detail page for managing git repository and credentials
- **FR-015**: System MUST provide an optional "Test connection" action that attempts to verify the credentials against the remote repository; saving credentials does NOT require a successful test
- **FR-018**: System MUST refuse to start if the encryption key environment variable is not set
- **FR-019**: System MUST store a fingerprint (hash) of the encryption key in the database on first use and verify it on every subsequent startup; if the fingerprint does not match, the system MUST refuse to start with a clear error indicating a key mismatch

### Key Entities

- **Project Repository**: A labeled git repository registration belonging to a project. A project can have multiple repositories, each identified by a unique label within that project. Stored in a dedicated table. Attributes: label (unique per project), repository URL, credential type (HTTPS or SSH), encrypted credential data, last updated timestamp, updated by.
- **HTTPS Credential**: Username and personal access token pair for HTTPS-based git authentication.
- **SSH Credential**: Private key (PEM-encoded) and optional passphrase for SSH-based git authentication.
- **Encryption Key Fingerprint**: A hash of the symmetric encryption key, stored in the database on first use. Used at startup to verify the correct key is provided and prevent silent credential corruption from key mismatches.

## Security Considerations

- **Encryption at rest**: All credential secrets (tokens, private keys, passphrases) are stored encrypted using AES-256-GCM with a key provided via environment variable. No plaintext credentials exist in the database.
- **Key integrity**: The encryption key fingerprint is stored on first use and verified at every startup to prevent silent data corruption from key mismatches.
- **Secret masking**: API responses never include raw secrets. HTTPS tokens are omitted entirely; SSH keys return only their SHA-256 fingerprint. Secrets must also be excluded from application logs.
- **Authorization**: Only project owners and users with Admin/Owner tenant role can manage repository credentials. All endpoints require an authenticated session.
- **Transport security**: Credentials delivered to agents use the existing mTLS-authenticated gRPC channel. REST API is served over HTTPS in production.
- **Audit trail**: All credential changes (set, update, remove) are recorded in the audit log with actor identity and timestamp.
- **No new public surface**: All new endpoints require authentication. No unauthenticated access is introduced.

## Clarifications

### Session 2026-02-20

- Q: Encryption approach for credentials at rest? → A: Strong symmetric key encryption (e.g., AES-256); no plaintext credentials in the database under any circumstances.
- Q: Should the system validate credentials against the remote repository before saving? → A: Optional — provide a "Test connection" button in the UI but do not require a successful test for saving credentials.
- Q: Where should the symmetric encryption key come from? → A: Environment variable provided at application startup.
- Q: Can a project have more than one git repository? → A: Yes, multiple repositories per project, each with a unique label, stored in a dedicated SQL table.
- Q: How should the application behave if the encryption key is missing at startup? → A: Fail-fast (refuse to start). Additionally, store a fingerprint (hash) of the key in the database on first use and verify on every startup to prevent key mismatches that would make existing credentials unreadable.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Project owners can configure a git repository with credentials in under 1 minute via the UI
- **SC-002**: Agents receive correct git credentials during task assignment without any manual credential distribution step
- **SC-003**: Credential secrets are never exposed in API responses, UI displays, or application logs
- **SC-004**: 100% of credential changes (set, update, remove) are recorded in the audit log
