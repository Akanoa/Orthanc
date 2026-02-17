# Research: Enrollment Token Creation UI

## Decision 1: Where to place the token creation UI

**Decision**: On the project nodes page (`nodes.js`), as a button in the toolbar area.

**Rationale**: Enrollment tokens are project-scoped. The nodes page is where users manage enrolled nodes for a project, making it the natural place to create tokens that enable new enrollments. This follows the existing pattern where create actions are co-located with their list views (e.g., "Create Project" on the projects page, "Create Tenant" on the tenants page).

**Alternatives considered**:
- Separate "Tokens" page: Over-engineered for a simple create action. No list/delete endpoints exist on the backend, so there's nothing to display beyond the creation form.
- Projects page: Too far from the enrollment context. Users think "I want to add a node to this project", not "I want to manage tokens at the project level".

## Decision 2: How to display the one-shot token secret

**Decision**: Inline banner below the toolbar, showing the token secret and a pre-filled `orthanc-agent enroll` command with copy buttons. Includes a warning that the secret cannot be retrieved after dismissal.

**Rationale**: A modal dialog risks accidental dismissal. An inline banner stays visible while the user switches to their terminal. The Clipboard API (`navigator.clipboard.writeText()`) provides one-click copy. The banner can be explicitly dismissed with a "Done" button.

**Alternatives considered**:
- Modal dialog: Risk of accidental close losing the secret. Poor UX for copy-paste workflows where the user needs to switch windows.
- Download as file: Over-complicated for a single command. Users just need to copy-paste to a terminal.

## Decision 3: How to determine the control plane URL for the enrollment command

**Decision**: Use `window.location.hostname` with the default gRPC port (9090). Format as `http://<hostname>:9090` for local dev, noting in the UI that users should adjust for production (e.g., `https://` with proper port).

**Rationale**: The web UI runs on the HTTP port (8080), but the node agent connects via gRPC (9090). The hostname is always the same, only the port differs. Using the current page's hostname ensures the command works without manual editing in the common case.

**Alternatives considered**:
- Hardcode `localhost:9090`: Breaks when the UI is accessed remotely.
- Fetch gRPC port from a config endpoint: Over-engineered; the port is a well-known default. Users deploying to production will configure this anyway.

## Decision 4: How to determine the user's role for button visibility

**Decision**: Fetch the tenant membership list (already done by `nodes.js` to get the project name) and check the user's role. Show the button only for OWNER or ADMIN roles.

**Rationale**: The `listTenants()` API already returns each tenant with the current user's role. The nodes view already fetches `listProjects(tenantId)` which requires `tenantId` from the URL params. The tenant role can be fetched from `listTenants()` with minimal overhead (same pattern used in `projects.js`).

**Alternatives considered**:
- Dedicated permissions endpoint: Over-engineered. The tenant role is sufficient and already available.
- Always show the button and let the backend reject: Poor UX. Users would see an error instead of a clean interface.
