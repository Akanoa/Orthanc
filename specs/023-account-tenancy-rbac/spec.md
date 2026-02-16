# Feature Specification: Account Management, Tenancy & Role-Based Access Control

**Feature Branch**: `023-account-tenancy-rbac`
**Created**: 2026-02-16
**Status**: Draft
**Input**: User description: "We need to write an ADR about account management, project linking and role base linking. The tenancy works as a logical delimitation. Nodes are enrolled either at tenancy level or at project level."

## Clarifications

### Session 2026-02-16

- Q: How should tenant context be managed in multi-tenant API requests? → A: Tenant ID in URL path for every tenant-scoped request (e.g., `/api/v1/tenants/{tenant_id}/projects`); no server-side active tenant state. Stateless and easier to debug.
- Q: How should an inviter identify the invitee? → A: Invite by account UUID only. Display names are tenant-local aliases (not globally unique, not usable as cross-tenant identifiers). A separate user search endpoint can help discover account UUIDs.
- Q: Where does display_name live — Account or TenantMembership? → A: Per-membership only. Account has no display name (just UUID + user_handle). Display names are tenant-local aliases stored on TenantMembership. Display name is optional and purely informative for human usage — no operation depends on it.
- Q: How to quantify SC-004 "no perceptible delay" for RBAC checks? → A: RBAC overhead (membership lookup + permission check) must add < 10ms p95 on top of the operation's own latency. Measured as a delta, not total request time.
- Q: How should failed authorization attempts be observed? → A: Structured WARN log for each denial (actor, tenant, action, reason). No audit table entry for denials (too noisy). Structured logs feed into existing observability pipelines for anomaly detection.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Account Creation and Tenant Establishment (Priority: P1)

A new user registers using a passkey (WebAuthn, already implemented via ADR-0007). Upon first registration, the system creates a personal account linked to the passkey credential. The user then creates a tenant — a logical boundary that groups projects, users, and resources. The tenant is the top-level organizational unit. The creating user automatically becomes the tenant owner with full administrative privileges.

**Why this priority**: Without accounts and tenants, no other feature (project linking, RBAC, node enrollment scoping) can function. This is the foundational data model.

**Independent Test**: Can be fully tested by registering a passkey, verifying the account is created, creating a tenant, and confirming the user is listed as tenant owner.

**Acceptance Scenarios**:

1. **Given** a user with no existing account, **When** they complete passkey registration, **Then** an account is created and linked to the passkey credential.
2. **Given** an authenticated user with no tenant, **When** they create a new tenant with a display name, **Then** a tenant is created and they are assigned the Owner role within it.
3. **Given** an authenticated user, **When** they attempt to create a second tenant, **Then** the system allows it (users may own multiple tenants).
4. **Given** an authenticated user who owns a tenant, **When** they view their tenant list, **Then** all tenants they belong to (as owner or member) are displayed.
5. **Given** an authenticated user, **When** they deactivate their account, **Then** login is prevented and their memberships are suspended but not deleted.
6. **Given** a deactivated account, **When** an administrator reactivates it, **Then** the account can log in again and suspended memberships are restored.

---

### User Story 2 - Inviting Users and Assigning Tenant Roles (Priority: P2)

A tenant owner invites other registered users to join the tenant by specifying their account UUID. The invited user receives an invitation they can accept or decline. Upon acceptance, the owner assigns them a role within the tenant (e.g., Admin, Member, Viewer). Roles govern what the user can do within the tenant's scope: create projects, manage nodes, view resources, or administer the tenant itself.

**Why this priority**: Multi-user collaboration within a tenant is the core value proposition of the "virtual company" model. Without it, tenants are single-user silos.

**Independent Test**: Can be tested by having an owner invite a second user, the second user accepts, the owner assigns a role, and verifying the second user can perform actions permitted by that role but not others.

**Acceptance Scenarios**:

1. **Given** a tenant owner, **When** they invite a registered user to the tenant, **Then** an invitation is created in a pending state.
2. **Given** a pending invitation, **When** the invited user accepts it, **Then** they become a member of the tenant with a default role (Member).
3. **Given** a pending invitation, **When** the invited user declines it, **Then** the invitation is marked as declined and no membership is created.
4. **Given** a tenant owner or admin, **When** they change a member's role from Member to Admin, **Then** the member gains the permissions associated with the Admin role.
5. **Given** a tenant member with the Viewer role, **When** they attempt to create a project, **Then** the action is denied with a clear permission error.

---

### User Story 3 - Project Creation and Tenant Scoping (Priority: P2)

A tenant member with sufficient privileges (Owner, Admin, or Member role) creates a project within a tenant. The project is scoped to that tenant — it inherits the tenant's logical boundary. All resources within the project (nodes, tasks, agent configurations) are isolated to the tenant. Projects are visible to all tenant members according to their role permissions.

**Why this priority**: Projects are the operational unit where AI agents work. Linking projects to tenants provides the organizational structure and isolation boundary.

**Independent Test**: Can be tested by creating a project within a tenant, verifying it appears in the tenant's project list, and confirming a user from a different tenant cannot see or access it.

**Acceptance Scenarios**:

1. **Given** a tenant member with the Member role, **When** they create a project with a name, **Then** the project is created within the tenant and the creating user is its owner.
2. **Given** a project within Tenant A, **When** a member of Tenant B searches for projects, **Then** the project is not visible to them.
3. **Given** a tenant admin, **When** they list projects in the tenant, **Then** all projects within that tenant are shown regardless of who created them.
4. **Given** a tenant viewer, **When** they view a project's details, **Then** they can see project metadata but cannot modify it.

---

### User Story 4 - Node Enrollment at Tenancy vs. Project Level (Priority: P3)

An administrator enrolls a node (a machine running a Rust node agent) at either the tenant level or the project level. A tenant-level node is a shared resource available to any project within the tenant — the system can assign it work from any project under that tenant. A project-level node is dedicated to a single project and only receives tasks from that project. This two-tier enrollment model allows organizations to balance resource sharing with isolation needs.

**Why this priority**: Node enrollment scoping is a key architectural distinction that affects resource allocation, security boundaries, and operational flexibility. It builds on top of the existing enrollment model (ADR-0017).

**Independent Test**: Can be tested by enrolling one node at tenant level and another at project level, then verifying task assignment respects the enrollment scope.

**Acceptance Scenarios**:

1. **Given** a tenant admin, **When** they generate an enrollment token scoped to the tenant, **Then** a node enrolling with that token is registered at the tenant level.
2. **Given** a project owner, **When** they generate an enrollment token scoped to their project, **Then** a node enrolling with that token is registered at the project level only.
3. **Given** a tenant-level node, **When** a project within the tenant creates a task, **Then** the node is eligible to receive that task.
4. **Given** a project-level node enrolled in Project A, **When** Project B creates a task, **Then** the node is not eligible for that task, even if both projects are in the same tenant.
5. **Given** a tenant-level node, **When** an admin reassigns it to a specific project, **Then** the node becomes project-scoped and is no longer available to other projects.

---

### User Story 5 - Role-Based Permissions for Project Operations (Priority: P3)

Different tenant roles grant different levels of access to project operations. The Owner and Admin can manage all projects, enrollment tokens, and node assignments within the tenant. Members can create and manage their own projects. Viewers can only observe project status and configurations without making changes. These permissions apply consistently across all operations within the tenant boundary.

**Why this priority**: Fine-grained access control ensures that the multi-user tenant model is secure and follows the principle of least privilege.

**Independent Test**: Can be tested by attempting various operations (create project, enroll node, view status, delete project) as users with different roles and verifying each operation succeeds or fails according to the role's permission set.

**Acceptance Scenarios**:

1. **Given** a user with the Member role, **When** they attempt to delete a project they did not create, **Then** the action is denied.
2. **Given** a user with the Admin role, **When** they attempt to delete any project within the tenant, **Then** the action succeeds.
3. **Given** a user with the Viewer role, **When** they attempt to generate an enrollment token, **Then** the action is denied.
4. **Given** a user with the Owner role, **When** they attempt to remove another admin from the tenant, **Then** the action succeeds.
5. **Given** a user who is a Member in Tenant A and an Admin in Tenant B, **When** they call an endpoint scoped to Tenant B (via `tenant_id` in the URL path), **Then** their effective permissions reflect the Admin role.

---

### Edge Cases

- What happens when the sole owner of a tenant attempts to leave? The system must prevent orphaned tenants — the owner must transfer ownership first.
- What happens when a user's account is deactivated while they are a member of multiple tenants? Their memberships are suspended but not deleted, allowing reactivation.
- What happens when a tenant-level node is enrolled but the tenant has no projects yet? The node remains enrolled but idle — no tasks can be assigned until a project exists.
- What happens when a project is deleted while it has enrolled nodes? Project-level nodes are decommissioned; tenant-level nodes remain enrolled at the tenant level.
- What happens when an invitation is sent to a non-existent account? The invitation is rejected immediately with a clear error — no silent queuing.
- What happens when a node's enrollment token was tenant-scoped but the tenant is deleted? The node is gracefully decommissioned with an appropriate notification.

## Requirements *(mandatory)*

### Functional Requirements

**Account Management**

- **FR-001**: System MUST create an account when a user completes passkey registration for the first time, linking the passkey credential to the new account.
- **FR-002**: System MUST support linking multiple passkey credentials to a single account.
- **FR-003**: System MUST allow a user to optionally set and update a display name on each of their tenant memberships. Display names are tenant-local aliases (nullable, purely informative), not stored on the Account entity. No operation depends on display name being set.
- **FR-004**: System MUST allow account deactivation (soft-delete), preserving data but preventing login.
- **FR-005**: System MUST record an audit entry for every account lifecycle event (creation, passkey addition, deactivation, reactivation).

**Tenancy**

- **FR-006**: System MUST allow an authenticated user to create a tenant with a unique display name.
- **FR-007**: System MUST assign the creating user as the Owner of a new tenant.
- **FR-008**: System MUST enforce tenant-level isolation — resources (projects, nodes, enrollment tokens) belonging to one tenant are never visible or accessible from another tenant.
- **FR-009**: System MUST allow a user to belong to multiple tenants simultaneously, each with independent roles.
- **FR-010**: System MUST prevent deletion of a tenant while it contains active projects or enrolled nodes; the owner must decommission resources first.

**Tenant Membership & Invitations**

- **FR-011**: System MUST allow tenant Owners and Admins to invite registered users to the tenant.
- **FR-012**: System MUST present invitations to the invited user for explicit accept/decline.
- **FR-013**: System MUST expire unanswered invitations after a configurable period (default: 7 days).
- **FR-014**: System MUST allow tenant Owners and Admins to revoke pending invitations.
- **FR-015**: System MUST prevent a user from being invited to a tenant they already belong to.

**Role-Based Access Control**

- **FR-016**: System MUST support four tenant roles: Owner, Admin, Member, and Viewer, with a strict permission hierarchy (Owner > Admin > Member > Viewer).
- **FR-017**: System MUST assign the Member role by default when a user accepts a tenant invitation.
- **FR-018**: System MUST allow Owners and Admins to change a member's role, subject to: Admins cannot promote to Owner, and Admins cannot change the role of other Admins.
- **FR-019**: System MUST enforce that each tenant has at least one Owner at all times.
- **FR-020**: System MUST enforce role-based permissions for all operations within a tenant scope (project CRUD, node enrollment, token management, member management).
- **FR-020a**: System MUST emit a structured WARN log entry for every failed authorization attempt, including actor account UUID, tenant UUID, attempted action, and denial reason. Failed authorizations are NOT recorded in the audit trail table.

**Project Linking**

- **FR-021**: System MUST require every project to belong to exactly one tenant.
- **FR-022**: System MUST allow Members, Admins, and Owners to create projects within a tenant.
- **FR-023**: System MUST designate the project creator as the project owner, granting them full control over the project regardless of their tenant role.
- **FR-024**: System MUST allow Admins and Owners to manage (update, delete) any project within the tenant.
- **FR-025**: System MUST allow Viewers to see project metadata but not modify anything.

**Node Enrollment Scoping**

- **FR-026**: System MUST support two enrollment scopes: tenant-level and project-level.
- **FR-027**: System MUST encode the enrollment scope (tenant or project) in the enrollment token.
- **FR-028**: Tenant-level nodes MUST be eligible to receive tasks from any project within the tenant.
- **FR-029**: Project-level nodes MUST only receive tasks from the project they are enrolled in.
- **FR-030**: System MUST allow Admins and Owners to generate tenant-scoped enrollment tokens.
- **FR-031**: System MUST allow project owners, Admins, and Owners to generate project-scoped enrollment tokens.
- **FR-032**: System MUST allow reassignment of a tenant-level node to a specific project (narrowing scope), requiring Admin or Owner permission.
- **FR-033**: System MUST NOT allow widening a project-level node to tenant level — the node must be decommissioned and re-enrolled.

### Key Entities

- **Account**: Represents a human user. Linked to one or more passkey credentials. Has a lifecycle state (active, deactivated) but no display name (display names are per-membership). Independent of any tenant.
- **Tenant**: A logical organizational boundary. Groups projects, users, and resources. Has a unique display name and an owner. Enforces isolation — no cross-tenant resource access.
- **TenantMembership**: Associates an Account with a Tenant and a Role. Holds the user's tenant-local display name. A user may have different roles and display names in different tenants. Tracks join date and role change history.
- **TenantRole**: One of Owner, Admin, Member, or Viewer. Defines the set of permissions a user has within a tenant. Hierarchical: each higher role includes all permissions of lower roles.
- **Invitation**: A pending request for a user to join a tenant. Has a state (pending, accepted, declined, expired, revoked), an expiration time, and references the inviter and invitee.
- **Project**: An operational unit within a tenant where AI agents perform work. Belongs to exactly one tenant. Has an owner (the creating user) and inherits tenant-level isolation.
- **EnrollmentToken**: A short-lived token for node enrollment (existing entity from ADR-0017), extended with a scope field indicating tenant-level or project-level enrollment.
- **NodeRegistration**: An association between a node and either a tenant or a project (existing entity from ADR-0017), extended with an enrollment scope indicator.

## Security Considerations

- **Tenant isolation**: Cross-tenant requests return 404 (not 403) to prevent tenant enumeration. All queries include `WHERE tenant_id = :current` at the application level (RLS rejected due to connection pooling conflicts per ADR-0023).
- **Authorization denial logging**: Failed authorization attempts emit structured WARN logs (actor UUID, tenant UUID, action, reason) per FR-020a. Denials are NOT recorded in the audit table to avoid noise.
- **Passkey-only authentication**: No password-based flows. Account identity is tied to WebAuthn credentials exclusively (Constitution III, ADR-0007).
- **Invitation model**: Invitations use account UUIDs only — no display name enumeration. Non-existent invitee accounts are rejected immediately (no silent queuing). Invitations expire after 7 days by default.
- **Enrollment token security**: Enrollment tokens are SHA-256 hashed at rest (ADR-0017 pattern). Scope (tenant/project) is encoded in the token to prevent scope escalation.
- **Last-credential guard**: The system prevents deletion of a user's last passkey credential to avoid account lockout.
- **Sole-owner guard**: The system prevents the last Owner from leaving or being removed from a tenant, avoiding orphaned tenants with no administrative access.
- **No new attack surface**: All new endpoints require authenticated sessions. No public/unauthenticated endpoints are introduced by this feature.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user can register a passkey, create a tenant, and create a project within the tenant in under 3 minutes.
- **SC-002**: Tenant isolation is absolute — no operation by any user in Tenant A can read, modify, or affect resources in Tenant B, verified across all operations.
- **SC-003**: A tenant owner can invite a user, assign a role, and have the new member performing role-appropriate operations within 2 minutes of accepting the invitation.
- **SC-004**: Role-based permission checks (membership lookup + permission evaluation) add less than 10ms p95 overhead on top of the operation's own latency, measured as a delta between the same request with and without RBAC enforcement.
- **SC-005**: A node enrolled at tenant level can receive tasks from any project in that tenant, verified by assigning tasks from at least two different projects.
- **SC-006**: A node enrolled at project level never receives tasks from other projects in the same tenant, verified by attempting cross-project task assignment.
- **SC-007**: Every account lifecycle event, membership change, and role change produces an audit entry that can be queried by tenant admins.
- **SC-008**: The system correctly prevents all identified edge cases (orphaned tenants, cross-tenant access, unauthorized role changes) with clear error messages.

## Assumptions

- Authentication via passkeys (WebAuthn/FIDO2) is already implemented per ADR-0007 and provides a working identity primitive.
- The existing node enrollment model (ADR-0017) will be extended, not replaced — enrollment tokens and node registrations gain a scope field.
- Agent roles (ADR-0011) remain separate from human/user roles — agents have their own role taxonomy within project execution contexts.
- User discovery for invitations uses account UUIDs only; display names are tenant-local aliases and cannot be used as cross-tenant invitation addresses. No email-based invitation flow (passkey-only model has no email requirement).
- A user search/discovery endpoint (to help inviters find account UUIDs) is out of scope for this feature. It may be added in a follow-up spec.
- Session management is already functional (from WebAuthn PoC) and will be used for authenticated API access.
- Tenant display names must be unique system-wide to avoid confusion, but this can be relaxed later if needed.
