# Research: Account Management, Tenancy & RBAC (Implementation)

**Feature**: 023-account-tenancy-rbac
**Date**: 2026-02-16
**Status**: Complete — all unknowns resolved
**ADR**: [ADR-0023](../../docs/ADR/0023-account-tenancy-rbac.md) — architectural decisions

This research builds on ADR-0023's architectural decisions and resolves implementation-level unknowns surfaced during the clarification session.

---

## 1. Yubico CredentialRepository Without Global Display Name

### Problem

ADR-0023 originally assumed `display_name` on the Account entity. The clarification session moved display_name to TenantMembership (nullable, per-tenant). But Yubico's `CredentialRepository` interface uses "username" as a lookup key:

```java
Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username)
Optional<ByteArray> getUserHandleForUsername(String username)
Optional<String> getUsernameForUserHandle(ByteArray userHandle)
```

### Decision: Use account UUID string as the Yubico "username"

The Yubico library's "username" is an opaque string used for credential lookup — it does not need to be a human-readable name. Using the account UUID (as a string) satisfies the interface contract:

- `getCredentialIdsForUsername(accountId)` → query credentials by `account_id`
- `getUserHandleForUsername(accountId)` → query `user_handle` from accounts by `id`
- `getUsernameForUserHandle(userHandle)` → query `id` from accounts by `user_handle`, return as string

### Rationale
- Account UUID is immutable and globally unique — ideal as a lookup key
- No dependency on display_name for authentication flows
- WebAuthn ceremonies use `user_handle` for credential resolution, not username
- The Yubico library only uses "username" internally for registration coordination

### Alternatives Considered
- **Synthetic username (e.g., `user_{uuid}`)**: Rejected — adds unnecessary mapping
- **Require a global display_name after all**: Rejected — contradicts clarification decision; display names are tenant-local

---

## 2. Account-Credential Migration Strategy

### Decision: Create new tables + data migration (from ADR-0023 §1)

Three Flyway migrations:
1. **V002**: Create `accounts` (no display_name column) and `credentials` tables
2. **V003**: Migrate data from `identities` (1 identity → 1 account + 1 credential)
3. Future: Drop `identities` after production validation

### Key Change from ADR-0023
Account table has **no `display_name` column** (per clarification). The schema is:

```sql
CREATE TABLE accounts (
    id          UUID         PRIMARY KEY,
    user_handle BYTEA        NOT NULL UNIQUE,
    is_active   BOOLEAN      NOT NULL DEFAULT true,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
```

The existing `identities.display_name` is migrated to the user's first tenant membership (if any) or discarded (since display_name is now nullable and per-membership).

---

## 3. Tenant Context via URL Path

### Decision: `tenant_id` in URL path for all tenant-scoped endpoints (from clarification)

```
GET  /api/v1/tenants/{tenant_id}/projects
POST /api/v1/tenants/{tenant_id}/invitations
GET  /api/v1/tenants/{tenant_id}/members
POST /api/v1/tenants/{tenant_id}/enrollment-tokens
```

### Rationale
- Stateless: no server-side "active tenant" session state
- Debuggable: tenant context visible in URL, access logs, error traces
- Cacheable: responses can be cached per-tenant
- RESTful: resources are hierarchically scoped

### Implementation Pattern (Tapir)

```scala
val tenantScoped = endpoint
  .in("api" / "v1" / "tenants" / path[UUID]("tenant_id"))
  .securityIn(auth.bearer[String]())

// Each endpoint extracts tenant_id from path, validates membership in security logic
```

---

## 4. RBAC Enforcement Pattern

### Decision: Code-defined enum + service-layer authorization (from ADR-0023 §3)

```scala
enum TenantRole:
  case Owner, Admin, Member, Viewer

enum Permission:
  case ManageTenant, TransferOwnership, ManageMembers, InviteMembers
  case CreateTenantEnrollmentToken, ManageAnyProject, ManageNodes
  case CreateProject, CreateProjectEnrollmentToken, ViewProjects, ViewNodes, ViewAudit

def hasPermission(role: TenantRole, perm: Permission): Boolean =
  permissions(role).contains(perm)
```

### Authorization Denial Logging (from clarification FR-020a)

```scala
// In AuthorizationService
def authorize(auth: AuthContext, perm: Permission): Either[Forbidden, Unit] =
  if hasPermission(auth.role, perm) then Right(())
  else
    logger.warn(s"Authorization denied: actor=${auth.accountId} tenant=${auth.tenantId} action=${perm} role=${auth.role}")
    Left(Forbidden)
```

---

## 5. Invitation System

### Decision: Separate table, no tokens, application-level expiration (from ADR-0023 §4)

Key implementation details:
- Invite by account UUID only (not display name — clarification)
- Partial unique index: `(tenant_id, invitee_id) WHERE state = 'PENDING'`
- Expiration checked at query time: `WHERE expires_at > now()`
- Pull-based discovery: `GET /api/v1/invitations?state=PENDING`
- Accepting creates TenantMembership (role=MEMBER, display_name=NULL) atomically

---

## 6. Tenant-Scoped Node Enrollment

### Decision: Discriminator column extending ADR-0017 (from ADR-0023 §6)

- `enrollment_scope` enum (PROJECT/TENANT) on enrollment_tokens and node_registrations
- Single tenant-scoped mTLS certificate with app-layer project validation
- Task assignment query: `WHERE (scope='PROJECT' AND project_id=X) OR (scope='TENANT' AND tenant_id=Y)`
- Scope narrowing (tenant→project): in-place UPDATE, zero downtime
- Scope widening (project→tenant): prohibited

---

## Summary

| Topic | Decision | Source |
|-------|----------|--------|
| Yubico "username" | Account UUID string | New (this research) |
| Account schema | No display_name column | Clarification session |
| Display name | Nullable, on TenantMembership | Clarification session |
| Tenant context | URL path parameter | Clarification session |
| Invitation target | Account UUID only | Clarification session |
| RBAC overhead target | < 10ms p95 delta | Clarification session |
| Auth denial observability | Structured WARN log | Clarification session |
| Account-credential split | New tables + migration | ADR-0023 §1 |
| Tenant isolation | App-level WHERE clauses | ADR-0023 §2 |
| RBAC model | Code-defined enum | ADR-0023 §3 |
| Invitation system | Separate table, no tokens | ADR-0023 §4 |
| Node enrollment scope | Discriminator column | ADR-0023 §6 |
