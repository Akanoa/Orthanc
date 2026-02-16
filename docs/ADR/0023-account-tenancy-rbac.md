# 0023: Account Management, Tenancy, and Role-Based Access Control

**Status**: Proposed
**Date**: 2026-02-16

## Context

ADRs 0001 through 0022 establish the Orthanc architecture: a
Scala/Pekko Cluster control plane
([ADR-0001](0001-hybrid-architecture.md)) with passkey-only
authentication ([ADR-0007](0007-authentication.md)), node
enrollment and project identity
([ADR-0017](0017-node-enrollment.md)), and human-workflow
interaction ([ADR-0020](0020-human-workflow-interaction.md)). What
is missing is the **organizational model**: how users are
represented as accounts, how work is grouped into tenants, and how
access is controlled.

Currently:
- **No account model**: The authentication PoC
  ([ADR-0007](0007-authentication.md)) stores passkey credentials
  in a flat `identities` table with a 1:1 mapping between
  credential and user. There is no concept of a user account that
  can hold multiple passkeys.
- **No tenancy**: [ADR-0017](0017-node-enrollment.md) introduced
  the Project entity with a `tenant_id` foreign key, but Tenant
  itself is undefined. There is no isolation boundary, no
  multi-tenant resource scoping, no membership model.
- **No access control**: The project owner (a single user) is the
  only authorization check. There are no roles, no shared access,
  no permission hierarchy. The "virtual company" metaphor central
  to Orthanc's vision has no mechanism for multiple humans to
  collaborate within organizational boundaries.
- **No node enrollment scoping**: ADR-0017 enrolls nodes per
  project. There is no way to enroll a node at the tenant level
  so it can serve multiple projects without individual enrollment
  per project.

This ADR fills these gaps by defining the Account entity, the
Tenant as a logical isolation boundary, a role-based access
control model for tenant operations, and two-tier node enrollment
scoping (tenant-level vs. project-level).

## Decision

### 1. Account Entity

An **Account** represents a human user in Orthanc. It is the
identity anchor that ties together passkey credentials, tenant
memberships, and audit trail entries.

#### Account-Credential Decoupling

The current `identities` table (ADR-0007 PoC) stores one passkey
credential per row with `user_handle` as a unique column. This
conflates "who the user is" with "how they authenticate." The
WebAuthn specification mandates that `user_handle` (user.id)
identifies the **user**, not the credential — all credentials for
the same user must share the same `user_handle`.

We introduce two entities:

**Account** — the user identity:

| Field          | Type        | Constraints                       |
|----------------|-------------|-----------------------------------|
| `id`           | UUID        | PK                                |
| `display_name` | VARCHAR(255)| NOT NULL                          |
| `user_handle`  | BYTEA       | NOT NULL, UNIQUE                  |
| `is_active`    | BOOLEAN     | NOT NULL, DEFAULT true            |
| `created_at`   | TIMESTAMPTZ | NOT NULL, DEFAULT now()           |
| `updated_at`   | TIMESTAMPTZ | NOT NULL, DEFAULT now()           |

**Credential** — an individual passkey (N per account):

| Field            | Type        | Constraints                     |
|------------------|-------------|---------------------------------|
| `id`             | UUID        | PK                              |
| `account_id`     | UUID        | FK -> Account, NOT NULL         |
| `credential_id`  | BYTEA       | NOT NULL, UNIQUE                |
| `public_key_cose`| BYTEA       | NOT NULL                        |
| `sign_count`     | BIGINT      | NOT NULL, DEFAULT 0             |
| `nickname`       | VARCHAR(100)| nullable (device-friendly name) |
| `is_discoverable`| BOOLEAN     | NOT NULL, DEFAULT true          |
| `created_at`     | TIMESTAMPTZ | NOT NULL, DEFAULT now()         |
| `last_used_at`   | TIMESTAMPTZ | nullable                        |

This 1:N relationship enables users to register multiple passkeys
(e.g., YubiKey, phone biometric, Windows Hello) while maintaining
a single account identity. The existing Yubico
`CredentialRepository` interface natively supports this —
`getCredentialIdsForUsername()` returns a `Set`, and all methods
resolve through JOIN queries between accounts and credentials.

#### Migration from PoC

During Flyway migration, each existing `identities` row becomes
one Account + one Credential. The existing `identities.id` is
reused as `accounts.id` to preserve foreign key references in
sessions and any other tables. The `identities` table is retained
temporarily for rollback safety and dropped in a later migration.

#### Invariant

An account must retain at least one credential. Revocation of the
last credential is rejected to prevent lockout.

#### Account Deactivation

Accounts support soft-delete via `is_active = false`. A deactivated
account cannot authenticate (login is rejected), all tenant
memberships are considered suspended, but data is preserved for
audit and potential reactivation.

### 2. Tenant as Logical Isolation Boundary

A **Tenant** is the top-level organizational unit in Orthanc. It
groups projects, users, and resources within a logical boundary.
All resource access is scoped to a tenant — no operation in Tenant
A can read, modify, or affect resources in Tenant B.

| Field        | Type        | Constraints                         |
|--------------|-------------|-------------------------------------|
| `id`         | UUID        | PK                                  |
| `name`       | VARCHAR(255)| NOT NULL, UNIQUE system-wide        |
| `created_by` | UUID        | FK -> Account                       |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now()             |
| `updated_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now()             |

#### Tenant Isolation

Tenant isolation is **absolute** and enforced at the application
layer. Every query on tenant-scoped resources includes an explicit
`WHERE tenant_id = :current_tenant_id` predicate. Cross-tenant
access attempts receive a 404 response (not 403) to prevent
resource enumeration.

PostgreSQL Row-Level Security (RLS) was considered and rejected.
RLS conflicts with connection pooling (ScalikeJDBC uses HikariCP —
`SET` session variables per request adds overhead and complexity),
breaks the SQL-first philosophy of ADR-0005, and creates invisible
policy layers that are harder to test and debug than explicit WHERE
clauses. Application-level enforcement is clearer, testable, and
consistent with existing patterns.

#### Tenant Lifecycle

- **Creation**: Any authenticated user can create a tenant. The
  creating user automatically becomes the Owner (see Section 3).
- **Multi-tenancy**: A user may belong to multiple tenants with
  independent roles in each.
- **Deletion guard**: A tenant cannot be deleted while it contains
  active projects or enrolled nodes. Resources must be
  decommissioned first.

### 3. Tenant Membership and Role-Based Access Control

Users join tenants through an invitation system and are assigned
roles that govern their permissions within the tenant.

#### Roles

Four hierarchical roles, from most to least privileged:

| Role     | Description |
|----------|-------------|
| **Owner** | Full administrative control. Can manage the tenant itself, transfer ownership, manage all members and roles. |
| **Admin** | Can manage members (invite, change roles, remove), manage all projects and nodes. Cannot manage the tenant entity itself or promote to Owner. |
| **Member** | Can create projects and manage projects they own. Cannot manage other members or create tenant-scoped enrollment tokens. |
| **Viewer** | Read-only access. Can view project metadata and node status but cannot create or modify anything. |

Each higher role includes all permissions of lower roles
(hierarchical inheritance).

#### Permission Matrix

| Permission                        | Owner | Admin | Member | Viewer |
|-----------------------------------|:-----:|:-----:|:------:|:------:|
| Manage tenant (update/delete)     | x     |       |        |        |
| Transfer ownership                | x     |       |        |        |
| Manage members (roles, remove)    | x     | x     |        |        |
| Invite members                    | x     | x     |        |        |
| Create tenant enrollment token    | x     | x     |        |        |
| Manage any project (update/delete)| x     | x     |        |        |
| Manage nodes (reassign scope)     | x     | x     |        |        |
| Create project                    | x     | x     | x      |        |
| Create project enrollment token*  | x     | x     | x*     |        |
| View projects and nodes           | x     | x     | x      | x      |
| View audit trail                  | x     | x     |        |        |

*Members can only create project-scoped tokens for projects they
own.

#### Role Change Constraints

- Admins cannot promote a member to Owner (only Owners can).
- Admins cannot change the role of another Admin.
- The system enforces a minimum of one Owner per tenant at all
  times. The sole Owner cannot leave, be removed, or be demoted
  without first transferring ownership.

#### Implementation: Code-Defined Permissions

Roles and their permission sets are defined in Scala code as a
sealed enum, not in a database permission table. The four-role
hierarchy is architecturally stable and unlikely to change
frequently. Code-based permission checks provide compile-time
safety and sub-microsecond evaluation. A database-backed permission
model would add query overhead without benefit for a static
hierarchy.

Authorization is enforced at the **service layer** — not in
endpoints, not in repositories. Each service method receives an
`AuthContext` (populated from the authenticated session) and checks
permissions before executing business logic. This separation keeps
endpoints thin (authentication only), services responsible for
authorization, and repositories focused on data access with
explicit tenant_id predicates.

#### Tenant Membership Table

| Field             | Type        | Constraints                       |
|-------------------|-------------|-----------------------------------|
| `id`              | UUID        | PK                                |
| `account_id`      | UUID        | FK -> Account                     |
| `tenant_id`       | UUID        | FK -> Tenant                      |
| `role`            | VARCHAR(20) | CHECK (IN ('OWNER','ADMIN','MEMBER','VIEWER')) |
| `joined_at`       | TIMESTAMPTZ | NOT NULL, DEFAULT now()           |
| `role_changed_at` | TIMESTAMPTZ | nullable                          |

Composite unique constraint on `(account_id, tenant_id)` prevents
duplicate memberships.

### 4. Invitation System

Users join tenants through an explicit invitation workflow. Only
Owners and Admins can invite.

#### Design Decisions

- **Separate table**: Invitations are stored in their own table,
  not as a membership subtype. They have a distinct lifecycle
  (PENDING -> terminal state) from the persistent membership
  relationship. This follows the same pattern as enrollment tokens
  in ADR-0017 (ephemeral bootstrap mechanism vs. persistent
  registration).

- **No invitation tokens**: Since both inviter and invitee are
  already authenticated via passkeys, no secret bearer token is
  needed. The invitation is a database record linking two known
  accounts. The invitee sees pending invitations in their
  dashboard and accepts/declines via an authenticated API call.

- **Application-level expiration**: Invitation expiration (default
  7 days, configurable) is checked at query time
  (`WHERE expires_at > now()`), not by a database trigger or
  scheduled job. An optional cleanup job can mark expired
  invitations for housekeeping, but correctness does not depend
  on it.

- **Race condition protection**: A partial unique index on
  `(tenant_id, invitee_id) WHERE state = 'PENDING'` prevents
  duplicate pending invitations at the database level, even under
  concurrent requests from multiple admins.

- **Pull-based notifications**: Invitees discover invitations by
  querying their pending invitation list. Push notifications
  (WebSocket/SSE) are deferred to a future increment — a 7-day
  expiration window makes pull-based discovery sufficient.

#### Invitation Table

| Field          | Type        | Constraints                        |
|----------------|-------------|------------------------------------|
| `id`           | UUID        | PK                                 |
| `tenant_id`    | UUID        | FK -> Tenant                       |
| `inviter_id`   | UUID        | FK -> Account                      |
| `invitee_id`   | UUID        | FK -> Account                      |
| `state`        | VARCHAR(20) | CHECK (IN ('PENDING','ACCEPTED','DECLINED','EXPIRED','REVOKED')) |
| `created_at`   | TIMESTAMPTZ | NOT NULL, DEFAULT now()            |
| `expires_at`   | TIMESTAMPTZ | NOT NULL, DEFAULT now() + 7 days   |
| `responded_at` | TIMESTAMPTZ | nullable                           |
| `revoked_by`   | UUID        | FK -> Account, nullable            |
| `revoked_at`   | TIMESTAMPTZ | nullable                           |

#### Invitation State Machine

```
                   invitee accepts
  PENDING ────────────────────────► ACCEPTED → creates TenantMembership(role=MEMBER)
    │
    │  invitee declines
    ├─────────────────────────────► DECLINED (terminal)
    │
    │  expires_at reached
    ├─────────────────────────────► EXPIRED  (terminal, checked at query time)
    │
    │  owner/admin revokes
    └─────────────────────────────► REVOKED  (terminal)
```

Accepting an invitation creates a TenantMembership with the
default role of MEMBER in the same database transaction. If
membership creation fails (e.g., concurrent duplicate), the
invitation state is not changed.

#### Validation Rules

- Cannot invite a user who is already a tenant member.
- Cannot invite a non-existent account (reject immediately).
- Cannot create a duplicate pending invitation for the same
  (tenant, invitee) pair (enforced by partial unique index).

### 5. Project Linking to Tenants

ADR-0017 defined the Project entity with a `tenant_id` field. This
ADR clarifies the semantics:

- Every project belongs to **exactly one tenant**.
- Project names are unique **within a tenant** (not system-wide).
- The project creator becomes the **project owner** and has full
  control over the project regardless of their tenant role. This
  means a Member who creates a project can manage it, even though
  Members cannot manage projects they did not create.
- Admins and Owners can manage **any** project within the tenant.
- Viewers can see project metadata but cannot modify anything.
- Deleting a project decommissions project-level nodes; tenant-
  level nodes remain enrolled at the tenant (see Section 6).
- Tenant deletion is blocked while active projects exist (deletion
  guard from Section 2).

**Project ownership vs. tenant role**: These are independent
authorization paths. When checking whether a user can perform a
project operation, the system first checks project ownership (fast
UUID comparison), then falls back to tenant role (database lookup).
This dual-path model allows project creators to retain control
while giving Admins/Owners override authority.

### 6. Two-Tier Node Enrollment Scoping

ADR-0017 enrolls nodes at the **project level** only. This ADR
extends enrollment with a **tenant level**, creating a two-tier
model that balances resource sharing with isolation.

#### Enrollment Scopes

| Scope     | Enrolled To | Eligible For Tasks From      | Created By        |
|-----------|-------------|------------------------------|-------------------|
| `PROJECT` | One project | That project only            | Project owner, Admin, Owner |
| `TENANT`  | The tenant  | Any project in the tenant    | Admin, Owner only |

#### Extensions to ADR-0017

**EnrollmentToken** gains two fields:
- `enrollment_scope` — `PROJECT` (default, backward-compatible) or
  `TENANT`.
- `tenant_id` — required when scope is `TENANT`; NULL when
  `PROJECT` (the project already implies a tenant).

**NodeRegistration** gains two fields:
- `enrollment_scope` — matches the token's scope.
- `tenant_id` — required when scope is `TENANT`.

CHECK constraints enforce consistency:
```
(enrollment_scope = 'PROJECT' AND tenant_id IS NULL AND project_id IS NOT NULL)
OR
(enrollment_scope = 'TENANT' AND tenant_id IS NOT NULL)
```

#### Task Assignment with Scoped Nodes

The control plane's task assignment query becomes:

```sql
SELECT node_id FROM node_registrations
WHERE status = 'ACTIVE'
  AND (
    (enrollment_scope = 'PROJECT' AND project_id = :project_id)
    OR
    (enrollment_scope = 'TENANT' AND tenant_id = :tenant_id)
  );
```

A composite index on `(status, enrollment_scope, tenant_id,
project_id)` ensures this query performs well.

#### mTLS Certificate Scoping

A tenant-scoped node receives a **single mTLS certificate** at
enrollment with the `tenant_id` encoded in the certificate subject.
A gRPC interceptor on the control plane validates that each
incoming RPC's `project_id` belongs to the certificate's tenant.
This avoids the complexity of lazy per-project certificate issuance
while maintaining security through application-layer validation.

Project-scoped nodes continue to receive per-project certificates
as defined in ADR-0017.

#### Resource Reservations for Tenant-Scoped Nodes

Tenant-scoped nodes declare a **tenant-wide aggregate resource
reservation** at enrollment. Projects dynamically share this pool
— no fixed per-project allocation is required. The node maintains
per-project accounting within the tenant limit.

This is more flexible than requiring per-project reservations for
shared nodes, which would force administrators to predict per-
project workload distribution at enrollment time.

#### Scope Narrowing and Widening

- **Narrowing** (tenant -> project): An Admin or Owner can reassign
  a tenant-scoped node to a specific project. The registration is
  updated in-place — same certificate, no reconnection. Tasks from
  other projects are drained before the scope change takes effect.

- **Widening** (project -> tenant): **Prohibited.** Widening
  would grant the node access to projects it was never authorized
  for. The node must be decommissioned and re-enrolled with a
  tenant-scoped token. This asymmetry is a deliberate security
  boundary.

#### Heartbeat for Tenant-Scoped Nodes

Tenant-scoped nodes maintain a **single heartbeat stream** at the
tenant level (not per-project). The heartbeat message includes
per-project resource breakdowns via a repeated
`ProjectResourceUsage` field. This reduces connection overhead
compared to N per-project streams while still providing per-project
visibility.

A tenant-level heartbeat timeout triggers decommissioning from all
projects in the tenant simultaneously.

### 7. Audit Trail

All lifecycle events for accounts, tenants, memberships, projects,
and enrollment operations are recorded in an audit trail.

| Field           | Type        | Constraints                     |
|-----------------|-------------|---------------------------------|
| `id`            | UUID        | PK                              |
| `actor_id`      | UUID        | FK -> Account                   |
| `tenant_id`     | UUID        | FK -> Tenant, nullable          |
| `action`        | VARCHAR(50) | NOT NULL                        |
| `resource_type` | VARCHAR(50) | NOT NULL                        |
| `resource_id`   | UUID        | NOT NULL                        |
| `details`       | JSONB       | nullable (old/new values, etc.) |
| `created_at`    | TIMESTAMPTZ | NOT NULL, DEFAULT now()         |

Tenant-scoped audit actions (e.g., `MEMBER_ROLE_CHANGED`,
`PROJECT_CREATED`) include `tenant_id` for scoped queries.
Account-level actions (e.g., `ACCOUNT_CREATED`) have
`tenant_id = NULL`.

Tenant Admins and Owners can query audit entries for their tenant.
The audit trail is append-only — entries are never modified or
deleted.

## Consequences

### What Becomes Easier

- **Multi-user collaboration**: Users can work together within
  tenants with role-based permissions — the "virtual company"
  metaphor becomes operational.
- **Organizational isolation**: Tenant boundaries provide a clear
  security perimeter for resources, projects, and nodes.
- **Flexible node sharing**: Tenant-scoped enrollment allows nodes
  to serve multiple projects without per-project enrollment
  overhead.
- **Multi-passkey accounts**: Users can register multiple
  authenticators for redundancy and convenience.
- **Compliance and debugging**: The audit trail records all
  lifecycle events with actor identity and timestamps.
- **Incremental authorization**: Future features (billing, quotas,
  team management) can build on the tenant + RBAC foundation.

### What Becomes Harder

- **Query complexity**: Every tenant-scoped query must include a
  `WHERE tenant_id = ?` predicate. Missing it creates a data leak.
  Code review discipline and integration tests are essential.
- **Session context**: Every authenticated request must carry
  tenant context (which tenant is the user operating in). Session
  management must handle multi-tenant users switching between
  tenants.
- **Invitation UX without email**: Inviting users by account
  identifier requires the inviter to know the invitee's display
  name or ID. No email-based discovery is available in the
  passkey-only model.
- **Tenant-scoped certificate validation**: For tenant-scoped
  nodes, every RPC must validate that the requested `project_id`
  belongs to the certificate's tenant. This is an additional
  check on the hot path.
- **Owner transfer**: The "at least one Owner" invariant requires
  careful handling of ownership transfer, especially when the sole
  Owner wants to leave or be deactivated.

### Contracts Affected

| Contract | Change |
|----------|--------|
| `identities` table (ADR-0007 PoC) | **Superseded**: Replaced by `accounts` + `credentials` tables. Retained temporarily for rollback. |
| `SessionManager` (ADR-0007) | **Modified**: Sessions reference `account_id` instead of `identity_id` (same UUID). |
| `CredentialRepository` (ADR-0007) | **Modified**: JOIN-based queries across `accounts` + `credentials` tables. |
| `enrollment_tokens` (ADR-0017) | **Extended**: `enrollment_scope` and `tenant_id` fields. |
| `node_registrations` (ADR-0017) | **Extended**: `enrollment_scope` and `tenant_id` fields. |
| `HeartbeatRequest` (ADR-0017) | **Extended**: `tenant_id` field for tenant-scoped heartbeats. |
| `orthanc.uruk.v1` | **Extended**: Tenant-scoped task assignment eligibility. |

### New Database Tables

| Table | Purpose |
|-------|---------|
| `accounts` | User identity (replaces `identities` for account concerns) |
| `credentials` | Passkey credentials (1:N per account) |
| `tenants` | Tenant organizational boundary |
| `tenant_memberships` | Account-Tenant-Role association |
| `invitations` | Tenant invitation workflow |
| `projects` | Clarified semantics (ADR-0017 entity, now fully defined) |
| `audit_entries` | Lifecycle audit trail |

## Alternatives Considered

### PostgreSQL Row-Level Security for Tenant Isolation

**Rejected**. RLS policies enforce tenant isolation transparently
at the database level. However:
- **Connection pooling conflict**: ScalikeJDBC uses HikariCP for
  connection pooling. RLS requires setting `current_setting`
  session variables per request, adding overhead and complexity
  to every connection checkout.
- **Invisible policy layer**: RLS policies are defined in SQL
  migrations but are not visible in application code. This breaks
  the SQL-first philosophy of ADR-0005 and makes debugging harder.
- **Testing complexity**: RLS policies must be tested separately
  from application logic, doubling the test surface.
- Application-level `WHERE tenant_id = ?` predicates are explicit,
  testable, and consistent with existing patterns.

### Database-Stored Permission Matrix

**Rejected**. A `permissions` table mapping (role, resource_type,
action) to allow/deny would enable runtime-configurable
permissions. However:
- **Premature abstraction**: The four-role hierarchy is
  architecturally stable. Constitution Principle I prohibits
  extraction until three or more concrete uses exist. Dynamic
  permissions are not a current requirement.
- **Performance overhead**: Each authorization check would require
  a database query (1-5ms) instead of an in-memory enum check
  (<1μs).
- **Correctness risk**: Runtime-configurable permissions can be
  misconfigured, creating security holes. Code-defined permissions
  are verified at compile time.

### Email-Based Invitations

**Rejected**. Sending invitation links via email is the standard
pattern for SaaS applications. However:
- **No email in the model**: Orthanc uses passkey-only
  authentication. Users have no email address stored in the
  system. Adding email would expand the identity model beyond
  what's needed.
- **Authenticated flow suffices**: Both inviter and invitee are
  known, authenticated users. A database record linking two
  accounts is simpler and more secure than a magic link.

### Generic RBAC Framework (e.g., Casbin, OPA)

**Rejected**. External policy engines provide flexible, dynamic
access control. However:
- **Overengineered for four roles**: The policy language and
  evaluation engine add infrastructure complexity that is not
  justified for a static four-level hierarchy.
- **External dependency**: Adds a runtime dependency that must be
  operated, monitored, and kept in sync with application state.
- **Latency**: Policy evaluation via an external service or IPC
  adds milliseconds to every authorization check.
- A Scala enum with a Map of permission sets is sufficient and
  eliminates all these costs.

### Single Owner Model (No RBAC)

**Rejected**. Extending the ADR-0017 single-owner model (one owner
per project) to tenants would be simpler. However:
- **Blocks collaboration**: The "virtual company" vision requires
  multiple users with different privilege levels working within
  organizational boundaries.
- **No delegation**: A single owner must personally perform all
  administrative operations, creating a bottleneck.
- **No viewer access**: Read-only access for stakeholders is a
  common requirement that a single-owner model cannot satisfy.

### Tenant-Scoped Nodes Get Per-Project Certificates

**Rejected**. Issuing a separate mTLS certificate per project for
tenant-scoped nodes would provide the same per-project isolation
as project-scoped nodes. However:
- **Lazy issuance complexity**: Certificates would need to be
  issued on-demand as new projects are created within the tenant,
  requiring a push mechanism to deliver certificates to already-
  enrolled nodes.
- **Certificate lifecycle multiplication**: N projects means N
  certificates to rotate, revoke, and track per node.
- **Diminished value**: A single tenant-scoped certificate with
  application-layer project validation achieves the same security
  guarantee (the control plane verifies project membership in the
  tenant) with far less operational complexity.

## Constitution Compliance

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Self-contained feature: delivers working account/tenant/RBAC without requiring unimplemented features. Depends only on implemented ADRs (0005, 0007, 0017). No premature abstraction — RBAC uses a simple enum hierarchy, not a generic framework. Invitation system is a straightforward state machine, not a generic workflow engine. Push notifications and billing deferred to future specs. |
| **II. Contract-First Design** | PASS | All entity schemas defined with field types, constraints, and relationships. Enrollment token and node registration extensions specified with CHECK constraints. Invitation state machine fully specified. Permission matrix documented before implementation. |
| **III. Security by Default** | PASS | Tenant isolation is absolute (application-level WHERE clauses on every query). RBAC enforced on all tenant-scoped operations. Cross-tenant access returns 404 (prevents enumeration). Audit trail for all lifecycle events. No secrets in logs (enrollment tokens follow ADR-0017 pattern). Passkey-only authentication maintained. Scope widening (project->tenant) prohibited as a security boundary. |
| **IV. Technology Agnosticism** | PASS | All entities and rules defined in technology-neutral terms. RBAC roles and permissions are domain concepts independent of Scala. Enrollment scope is a simple enum discriminator. No vendor-specific types in the domain model. |
| **V. Distributed Resilience** | PASS | All state persisted in PostgreSQL with ACID guarantees. Account/tenant/RBAC operations are control-plane-only — node availability does not affect them. Node enrollment scoping extends existing heartbeat and decommission mechanisms. Tenant-level heartbeat timeout triggers graceful decommissioning. Edge cases defined: orphaned tenants prevented, member deactivation suspends but preserves, project deletion decommissions project-level nodes only. |
| **VI. Formal Verification** | PASS (de minimis) | No new distributed consensus protocols introduced. Invitation acceptance and role changes are CRUD operations with authorization checks, not coordination protocols. De minimis exception applies per ADR-0022: changes do not alter protocol state transitions or algorithm invariants. |
