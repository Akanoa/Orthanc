# Feature Specification: Post-Login Tenant & Project Dashboard

**Feature Branch**: `025-tenant-project-ui`
**Created**: 2026-02-17
**Status**: Draft
**Input**: User description: "We need a interface after login which allow us to create a tenant or join one with inviting token, and inside the tenant create a project or see ones where you are already enrolled. No need of fancy interface, we are enforcing workflow and UX"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Tenant Landing Page (Priority: P1)

After logging in, the user sees a landing page listing all tenants they belong to, with clear actions to create a new tenant or review pending invitations. This is the entry point for all post-login activity.

**Why this priority**: Without a tenant landing page, the user has no way to navigate the system after authentication. This is the root of all workflows.

**Independent Test**: Can be tested by logging in and verifying the tenant list renders with create/join actions. Delivers immediate post-login navigation value.

**Acceptance Scenarios**:

1. **Given** a user has just logged in and belongs to 2 tenants, **When** the dashboard loads, **Then** both tenants are displayed with their names and the user's role in each.
2. **Given** a user has just logged in and belongs to no tenants, **When** the dashboard loads, **Then** an empty state is shown with prominent actions to create a tenant or view pending invitations.
3. **Given** a user clicks on a tenant in the list, **When** the tenant view loads, **Then** they are navigated to the tenant's project list.

---

### User Story 2 - Project List Within a Tenant (Priority: P1)

Inside a tenant, the user sees all projects they are enrolled in (or all projects if their role permits), with the ability to create a new project.

**Why this priority**: Projects are the core workspace unit. Users need to see and create projects immediately after selecting a tenant.

**Independent Test**: Can be tested by selecting a tenant and verifying the project list renders with a create action. Delivers project navigation and creation value.

**Acceptance Scenarios**:

1. **Given** a user has selected a tenant with 3 projects, **When** the project list loads, **Then** all projects visible to their role are displayed with name and creation date.
2. **Given** a user has the CreateProject permission in a tenant, **When** they are on the project list, **Then** a "Create Project" action is visible and functional.
3. **Given** a user has Viewer role in a tenant, **When** they are on the project list, **Then** no "Create Project" action is shown.
4. **Given** a user clicks "Create Project", **When** they enter a project name and submit, **Then** the project is created and appears in the list.

---

### User Story 3 - Create Tenant (Priority: P2)

A user can create a new tenant from the landing page. They become the Owner of the new tenant and are redirected to its project list.

**Why this priority**: Tenant creation is essential for new users but secondary to viewing existing tenants. Most returning users already have tenants.

**Independent Test**: Can be tested by clicking "Create Tenant", filling the name, submitting, and verifying the tenant appears in the list with Owner role.

**Acceptance Scenarios**:

1. **Given** a user is on the tenant landing page, **When** they click "Create Tenant", **Then** a form appears to enter the tenant name and submit it.
2. **Given** a user clicks "Create Tenant", **When** they enter a valid name and submit, **Then** the tenant is created and the user is redirected to its (empty) project list.
3. **Given** a user clicks "Create Tenant", **When** they submit an empty name, **Then** a validation message is shown and the tenant is not created.
4. **Given** a user creates a tenant, **When** they return to the tenant list, **Then** the new tenant appears with their role shown as "Owner".

---

### User Story 4 - Pending Invitations List (Priority: P2)

The tenant landing page shows pending invitations for the user. Each invitation displays the tenant name and offers accept/decline actions. Invitations are time-boxed (have an expiration). Accepting an invitation adds the tenant to the user's list.

**Why this priority**: Joining tenants is a key onboarding flow but depends on another user having sent an invitation first.

**Independent Test**: Can be tested by having a pending invitation and verifying it appears on the landing page with accept/decline actions.

**Acceptance Scenarios**:

1. **Given** a user has pending invitations, **When** they view the invitations section on the landing page, **Then** each invitation shows the tenant name with accept/decline actions.
2. **Given** a user has 2 pending invitations, **When** the landing page loads, **Then** both invitations are displayed with tenant name and accept/decline actions.
3. **Given** a user clicks "Accept" on an invitation, **When** the API call succeeds, **Then** the invitation disappears and the tenant appears in the tenant list.
4. **Given** a user clicks "Decline" on an invitation, **When** the API call succeeds, **Then** the invitation disappears from the list.
5. **Given** a user has no pending invitations, **When** the landing page loads, **Then** the invitations section is either hidden or shows "No pending invitations".

---

### User Story 5 - Navigation Between Tenant List and Project List (Priority: P2)

The user can navigate back from a tenant's project list to the tenant landing page, and between different tenants. The interface enforces a clear workflow: login -> tenant selection -> project list.

**Why this priority**: Navigation is essential for usability but only meaningful once tenant and project views exist.

**Independent Test**: Can be tested by navigating from tenant list to a tenant, then back, and to another tenant.

**Acceptance Scenarios**:

1. **Given** a user is viewing a tenant's project list, **When** they click a "Back to tenants" action, **Then** they return to the tenant landing page.
2. **Given** a user navigates to a tenant, **When** they use the browser back button, **Then** they return to the tenant landing page.
3. **Given** a user is on the tenant landing page, **When** they click "Logout", **Then** their session is invalidated and they return to the login screen.

---

### Edge Cases

- What happens when the user's session expires while browsing? The UI should detect 401 responses and redirect to the login screen.
- What happens when a tenant is deleted while the user is viewing it? The UI should show an error and redirect to the tenant list.
- What happens when a user tries to create a project but their role was downgraded in the meantime? The UI should show a permission error from the API response.
- What happens when an invitation expires while the user is viewing the list? The accept/decline call returns an error and the UI displays it, removing the stale invitation.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST display a tenant list after login showing all tenants the user belongs to, including tenant name and user's role.
- **FR-002**: System MUST provide a "Create Tenant" action on the tenant landing page that collects a tenant name and creates the tenant via the existing API.
- **FR-003**: System MUST display pending invitations on the tenant landing page (via `GET /api/v1/invitations`) with accept and decline actions for each.
- **FR-004**: System MUST display a project list when a tenant is selected, showing all projects visible to the user's role.
- **FR-005**: System MUST provide a "Create Project" action within a tenant (visible only to users with CreateProject permission) that collects a project name and creates the project via the existing API.
- **FR-006**: System MUST enforce a linear navigation workflow: login -> tenant list -> project list, with back-navigation support.
- **FR-007**: System MUST handle API errors (401, 403, 404, 500) by displaying user-friendly messages and redirecting when appropriate (e.g., 401 -> login screen).
- **FR-008**: System MUST show empty states with guidance when the user has no tenants or a tenant has no projects.
- **FR-009**: System MUST integrate with the existing WebAuthn login flow — the dashboard appears after successful passkey authentication.
- **FR-010**: System MUST work as a single-page experience served from the existing static asset infrastructure (no additional server required).

### Key Entities

- **Tenant**: An organization workspace. Has a name, members with roles. Users can create, join, and navigate into tenants.
- **Project**: A work unit within a tenant. Has a name and belongs to a tenant. Users can create and view projects based on role permissions.
- **Invitation**: A time-boxed pending membership offer. Created by a tenant admin, appears in the invitee's pending invitations list. Can be accepted or declined.
- **Session**: The authenticated user context (accountId, expiresAt). Established via WebAuthn, carried as an httpOnly cookie.

## Clarifications

### Session 2026-02-17

- Q: How does a user join a tenant — by entering an invitation token/UUID, or by seeing a list of pending invitations? → A: Users see pending invitations in a list (via `GET /api/v1/invitations`) and accept/decline from there. Invitations are time-boxed. No token entry needed.

## Security Considerations

No new attack surface introduced. Authentication uses the existing httpOnly session cookie set by the WebAuthn login flow. All authorization (role checks, tenant membership) is enforced server-side by the existing API — the UI only reflects API responses and never implements its own permission logic. No secrets, tokens, or credentials are stored or exposed in client-side code.

## Assumptions

- The UI will be built as plain HTML/CSS/JavaScript within the existing `index.html` or as a replacement for it, using the existing static asset serving infrastructure. No frontend framework is introduced (RFC-0008 remains unratified).
- All data operations use the existing REST API endpoints — no new endpoints are created. Two existing responses are extended with additive fields: `TenantResponse.role` (user's role per tenant) and `InvitationResponse.tenantName` (tenant name for display). These are non-breaking changes.
- The invitation workflow uses `GET /api/v1/invitations` to list pending invitations for the user, and `POST /api/v1/invitations/{inv_id}/accept` or `POST /api/v1/invitations/{inv_id}/decline` to act on them. No token entry is needed.
- Role-based visibility (e.g., hiding "Create Project" for Viewers) is enforced by the API; the UI reflects API responses rather than implementing its own permission logic.
- No real-time updates are needed — the user refreshes or navigates to see changes.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can navigate from login to viewing a project list within 3 clicks (login -> select tenant -> see projects).
- **SC-002**: Users can create a new tenant and see it in their list within 10 seconds of submitting the form.
- **SC-003**: Users can accept a pending invitation and see the tenant in their list within 10 seconds.
- **SC-004**: Users can create a new project within a tenant within 10 seconds of submitting the form.
- **SC-005**: 100% of API error responses result in a user-readable message (no raw JSON or stack traces shown to users).
- **SC-006**: The interface works without any additional server infrastructure beyond the existing control-plane.
