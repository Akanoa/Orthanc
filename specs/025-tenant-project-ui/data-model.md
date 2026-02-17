# Data Model: Post-Login Tenant & Project Dashboard

**Feature**: 025-tenant-project-ui
**Date**: 2026-02-17

## Overview

The dashboard UI consumes existing REST API responses. Two response types need minor extensions to avoid N+1 API calls from the frontend.

## Existing Entities (no changes)

### Session
- `accountId: UUID`
- `expiresAt: Instant`
- Source: `GET /session`

### CreateTenantRequest
- `name: String`
- Source: `POST /api/v1/tenants` body

### CreateProjectRequest
- `name: String`
- Source: `POST /api/v1/tenants/{tenant_id}/projects` body

### ProjectResponse
- `id: UUID`
- `tenantId: UUID`
- `name: String`
- `ownerId: UUID`
- `createdAt: Instant`
- Source: `GET /api/v1/tenants/{tenant_id}/projects`

## Extended Entities (backend changes required)

### TenantResponse (extended)

Current fields:
- `id: UUID`
- `name: String`
- `createdBy: UUID`
- `createdAt: Instant`

**Added field**:
- `role: String` — the current user's role in this tenant (Owner, Admin, Member, Viewer)

**Rationale**: The `GET /api/v1/tenants` endpoint lists tenants for the authenticated user. Without the role, the UI would need to call `GET /api/v1/tenants/{id}/members` for each tenant to determine the user's role (needed to decide whether to show "Create Project"). Adding `role` to the response eliminates this N+1 problem.

**Implementation**: The `listTenantsForAccount` service method already joins `tenant_memberships` — the role is available in the query result. The change is adding the field to `TenantResponse` and populating it in the endpoint mapping.

### InvitationResponse (extended)

Current fields:
- `id: UUID`
- `tenantId: UUID`
- `inviterId: UUID`
- `inviteeId: UUID`
- `state: String`
- `createdAt: Instant`
- `expiresAt: Instant`

**Added field**:
- `tenantName: String` — the name of the tenant the invitation is for

**Rationale**: The `GET /api/v1/invitations` endpoint lists pending invitations for the user. Without the tenant name, the UI would show only a UUID — unusable. Adding `tenantName` lets the UI display "You've been invited to join **Acme Corp**" instead of a raw UUID.

**Implementation**: The invitation query can join the `tenants` table to fetch the name. Alternatively, the endpoint handler can batch-fetch tenant names for all invitation tenant IDs.

## UI State Model (client-side, not persisted)

The dashboard maintains ephemeral UI state via the hash-based router:

```
States:
  #/login          → Show WebAuthn register/signin
  #/tenants        → Show tenant list + pending invitations
  #/tenants/{id}/projects → Show project list for tenant
```

Transitions:
- Login success → `#/tenants`
- Click tenant → `#/tenants/{id}/projects`
- Back/breadcrumb → `#/tenants`
- Logout → `#/login`
- 401 on any API call → `#/login`
