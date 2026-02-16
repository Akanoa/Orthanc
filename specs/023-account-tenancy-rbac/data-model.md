# Data Model: Account Management, Tenancy & RBAC

**Feature**: 023-account-tenancy-rbac
**Date**: 2026-02-16
**Source**: [spec.md](spec.md) + [research.md](research.md) + [ADR-0023](../../docs/ADR/0023-account-tenancy-rbac.md)

---

## Entity Relationship Diagram

```
                       ┌────────────────┐
                       │   accounts     │
                       ├────────────────┤
                       │ id (PK)        │
                       │ user_handle UQ │
                       │ is_active      │
                       │ created_at     │
                       │ updated_at     │
                       └───────┬────────┘
                               │
            ┌──────────────────┼────────────────────┐
            │ 1:N             │ 1:N                  │ 1:N
            ▼                 ▼                      ▼
  ┌──────────────────┐ ┌──────────────────┐  ┌──────────────────┐
  │  credentials     │ │tenant_memberships│  │  invitations     │
  ├──────────────────┤ ├──────────────────┤  ├──────────────────┤
  │ id (PK)          │ │ id (PK)          │  │ id (PK)          │
  │ account_id (FK)  │ │ account_id (FK)  │  │ inviter_id (FK)  │
  │ credential_id UQ │ │ tenant_id (FK)   │  │ invitee_id (FK)  │
  │ public_key_cose  │ │ role             │  │ tenant_id (FK)   │
  │ sign_count       │ │ display_name     │  │ state            │
  │ nickname         │ │ joined_at        │  │ expires_at       │
  │ is_discoverable  │ │ role_changed_at  │  │ responded_at     │
  │ created_at       │ └────────┬─────────┘  └──────────────────┘
  │ last_used_at     │          │
  └──────────────────┘          │ N:1
                                ▼
                       ┌────────────────┐
                       │   tenants      │
                       ├────────────────┤
                       │ id (PK)        │
                       │ name (UQ)      │
                       │ created_by FK  │
                       │ created_at     │
                       │ updated_at     │
                       └───────┬────────┘
                               │
                ┌──────────────┼──────────────┐
                │ 1:N         │ 1:N           │ 1:N
                ▼             ▼               ▼
       ┌──────────────┐ ┌──────────────┐ ┌──────────────────────┐
       │  projects    │ │audit_entries │ │ enrollment_tokens    │
       ├──────────────┤ ├──────────────┤ │ (tenant-scoped ext)  │
       │ id (PK)      │ │ id (PK)      │ ├──────────────────────┤
       │ tenant_id FK │ │ actor_id FK  │ │ enrollment_scope     │
       │ name         │ │ tenant_id FK │ │ tenant_id FK (null)  │
       │ owner_id FK  │ │ action       │ │ project_id FK (null) │
       │ created_at   │ │ resource_type│ │ ... ADR-0017 fields  │
       │ updated_at   │ │ resource_id  │ └──────────────────────┘
       └──────┬───────┘ │ details JSONB│
              │         │ created_at   │
              │ 1:N     └──────────────┘
              ▼
    ┌──────────────────────┐
    │  node_registrations  │
    │  (scope ext)         │
    ├──────────────────────┤
    │ enrollment_scope     │
    │ tenant_id FK (null)  │
    │ project_id FK (null) │
    │ ... ADR-0017 fields  │
    └──────────────────────┘
```

---

## Entities

### 1. Account

Represents a human user. No display name (display names are per-membership).

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | UUID | PK, DEFAULT gen_random_uuid() | Reuses existing `identities.id` during migration. |
| `user_handle` | BYTEA | NOT NULL, UNIQUE | WebAuthn user.id — opaque, per-user. Shared across all credentials. |
| `is_active` | BOOLEAN | NOT NULL, DEFAULT true | false = deactivated. Login prevented, memberships suspended. |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |
| `updated_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |

**Indexes**: `idx_accounts_user_handle (user_handle)`

**Notes**:
- No `display_name` — moved to TenantMembership per clarification
- Yubico CredentialRepository uses `accounts.id::text` as "username" for lookup
- Deactivation sets `is_active = false`; does not delete the row

**Refs**: FR-001, FR-004

---

### 2. Credential

An individual passkey linked to an account. Multiple per account (1:N).

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | UUID | PK, DEFAULT gen_random_uuid() | |
| `account_id` | UUID | NOT NULL, FK → accounts(id) ON DELETE CASCADE | |
| `credential_id` | BYTEA | NOT NULL, UNIQUE | WebAuthn credential ID. |
| `public_key_cose` | BYTEA | NOT NULL | COSE-encoded public key. |
| `sign_count` | BIGINT | NOT NULL, DEFAULT 0 | Clone detection counter. |
| `nickname` | VARCHAR(100) | NULL | Device name (e.g., "YubiKey 5 NFC"). |
| `is_discoverable` | BOOLEAN | NOT NULL, DEFAULT true | Resident key support. |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |
| `last_used_at` | TIMESTAMPTZ | NULL | Updated on each successful auth. |

**Indexes**: `idx_credentials_account_id (account_id)`, `idx_credentials_credential_id (credential_id)`

**Invariant**: Account must retain at least one credential (reject last-credential deletion).

**Refs**: FR-001, FR-002

---

### 3. Tenant

Top-level organizational boundary. Isolation is absolute.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | UUID | PK, DEFAULT gen_random_uuid() | |
| `name` | VARCHAR(255) | NOT NULL, UNIQUE | System-wide unique tenant name. |
| `created_by` | UUID | NOT NULL, FK → accounts(id) | Creator account. |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |
| `updated_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |

**Indexes**: `idx_tenants_name (name)`

**Deletion guard**: Cannot delete while active projects or enrolled nodes exist (FR-010).

**Refs**: FR-006, FR-007, FR-008, FR-010

---

### 4. TenantMembership

Associates Account + Tenant + Role. Holds the tenant-local display name.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | UUID | PK, DEFAULT gen_random_uuid() | |
| `account_id` | UUID | NOT NULL, FK → accounts(id) | |
| `tenant_id` | UUID | NOT NULL, FK → tenants(id) ON DELETE CASCADE | |
| `role` | VARCHAR(20) | NOT NULL, CHECK (IN ('OWNER','ADMIN','MEMBER','VIEWER')) | |
| `display_name` | VARCHAR(255) | NULL | Tenant-local alias. Optional, purely informative. |
| `joined_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |
| `role_changed_at` | TIMESTAMPTZ | NULL | |

**Indexes**: `UNIQUE (account_id, tenant_id)`, `idx_memberships_tenant_id (tenant_id)`

**Invariants**:
- Each tenant has at least one OWNER (FR-019)
- Admins cannot promote to Owner or change other Admins (FR-018)

**State Transitions**:
```
(none) --[accept invitation]--> MEMBER (default, display_name=NULL)
Any role --[Owner/Admin changes]--> Any role (subject to FR-018 constraints)
OWNER --[transfer]--> lower role (only if another OWNER exists)
```

**Refs**: FR-003, FR-009, FR-016, FR-017, FR-018, FR-019

---

### 5. TenantRole (Code-Defined Enum)

Not a database table. Defined in Scala as an enum with permission sets.

| Permission | Owner | Admin | Member | Viewer |
|------------|:-----:|:-----:|:------:|:------:|
| ManageTenant | x | | | |
| TransferOwnership | x | | | |
| ManageMembers | x | x | | |
| InviteMembers | x | x | | |
| CreateTenantEnrollmentToken | x | x | | |
| ManageAnyProject | x | x | | |
| ManageNodes | x | x | | |
| CreateProject | x | x | x | |
| CreateProjectEnrollmentToken* | x | x | x* | |
| ViewProjects | x | x | x | x |
| ViewNodes | x | x | x | x |
| ViewAudit | x | x | | |

*Member can only create project-scoped tokens for projects they own.

**Refs**: FR-016, FR-020

---

### 6. Invitation

Pending request to join a tenant. Separate table from memberships.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | UUID | PK, DEFAULT gen_random_uuid() | |
| `tenant_id` | UUID | NOT NULL, FK → tenants(id) ON DELETE CASCADE | |
| `inviter_id` | UUID | NOT NULL, FK → accounts(id) | |
| `invitee_id` | UUID | NOT NULL, FK → accounts(id) | Invited by account UUID only. |
| `state` | VARCHAR(20) | NOT NULL, DEFAULT 'PENDING', CHECK (...) | PENDING, ACCEPTED, DECLINED, EXPIRED, REVOKED |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |
| `expires_at` | TIMESTAMPTZ | NOT NULL, DEFAULT (now() + interval '7 days') | |
| `responded_at` | TIMESTAMPTZ | NULL | |
| `revoked_by` | UUID | NULL, FK → accounts(id) | |
| `revoked_at` | TIMESTAMPTZ | NULL | |

**Indexes**:
- `UNIQUE (tenant_id, invitee_id) WHERE state = 'PENDING'` — race condition protection
- `idx_invitations_invitee_pending (invitee_id) WHERE state = 'PENDING'`

**State Machine**:
```
PENDING --[accept]---> ACCEPTED → creates TenantMembership(role=MEMBER, display_name=NULL)
PENDING --[decline]--> DECLINED
PENDING --[expire]---> EXPIRED  (checked at query time: WHERE expires_at > now())
PENDING --[revoke]---> REVOKED
```

**Refs**: FR-011 through FR-015

---

### 7. Project

Operational unit within a tenant. One tenant, one owner.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | UUID | PK, DEFAULT gen_random_uuid() | |
| `tenant_id` | UUID | NOT NULL, FK → tenants(id) ON DELETE RESTRICT | Prevents tenant deletion while projects exist. |
| `name` | VARCHAR(255) | NOT NULL | |
| `owner_id` | UUID | NOT NULL, FK → accounts(id) | Project creator. Full control regardless of tenant role. |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |
| `updated_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |

**Indexes**: `UNIQUE (tenant_id, name)`, `idx_projects_tenant_id (tenant_id)`, `idx_projects_owner_id (owner_id)`

**Refs**: FR-021 through FR-025

---

### 8. EnrollmentToken (Extended from ADR-0017)

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| _(existing ADR-0017 fields)_ | | | |
| `enrollment_scope` | VARCHAR(10) | NOT NULL, DEFAULT 'PROJECT', CHECK (IN ('PROJECT','TENANT')) | |
| `tenant_id` | UUID | NULL, FK → tenants(id) | Required when TENANT; NULL when PROJECT. |

**CHECK**: `(scope='PROJECT' AND tenant_id IS NULL AND project_id IS NOT NULL) OR (scope='TENANT' AND tenant_id IS NOT NULL)`

**Refs**: FR-026, FR-027, FR-030, FR-031

---

### 9. NodeRegistration (Extended from ADR-0017)

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| _(existing ADR-0017 fields)_ | | | |
| `enrollment_scope` | VARCHAR(10) | NOT NULL, DEFAULT 'PROJECT', CHECK (IN ('PROJECT','TENANT')) | |
| `tenant_id` | UUID | NULL, FK → tenants(id) | Required when TENANT; NULL when PROJECT. |

**New Index**: `idx_node_reg_scope (status, enrollment_scope, tenant_id, project_id)`

**Refs**: FR-028, FR-029, FR-032, FR-033

---

### 10. AuditEntry

Append-only lifecycle event log. Successful operations only (denials go to structured WARN logs per FR-020a).

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | UUID | PK, DEFAULT gen_random_uuid() | |
| `actor_id` | UUID | NOT NULL, FK → accounts(id) | |
| `tenant_id` | UUID | NULL, FK → tenants(id) | NULL for account-level events. |
| `action` | VARCHAR(50) | NOT NULL | e.g., ACCOUNT_CREATED, MEMBER_ROLE_CHANGED |
| `resource_type` | VARCHAR(50) | NOT NULL | e.g., ACCOUNT, TENANT, PROJECT |
| `resource_id` | UUID | NOT NULL | |
| `details` | JSONB | NULL | e.g., {old_role, new_role} |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |

**Indexes**: `idx_audit_tenant (tenant_id, created_at DESC)`, `idx_audit_actor (actor_id)`, `idx_audit_resource (resource_type, resource_id)`

**Not recorded**: Authorization denials (FR-020a — WARN log only).

**Refs**: FR-005, SC-007

---

## Flyway Migration Sequence

| Migration | Creates | Dependencies |
|-----------|---------|--------------|
| V001 (existing) | `identities` | None |
| V002 | `accounts`, `credentials` | None |
| V003 | Data migration: `identities` → `accounts` + `credentials` | V002 |
| V004 | `tenants` | V002 |
| V005 | `tenant_memberships`, `invitations` | V002, V004 |
| V006 | `projects` | V002, V004 |
| V007 | Extensions to `enrollment_tokens`, `node_registrations` | V004, V006 |
| V008 | `audit_entries` | V002, V004 |

---

## Cross-Entity Invariants

1. **Tenant isolation**: Every query includes `WHERE tenant_id = :current_tenant_id`. Cross-tenant → 404.
2. **At least one Owner**: Check before any Owner demotion/removal: `COUNT(*) WHERE role='OWNER' > 1`.
3. **Last credential guard**: Check before credential deletion: `COUNT(*) WHERE account_id = :id > 1`.
4. **Tenant deletion guard**: Reject if active projects or enrolled nodes exist.
5. **Invitation atomicity**: Accepting creates membership in same transaction.
6. **Enrollment scope consistency**: CHECK constraints enforce scope/tenant_id/project_id coherence.
