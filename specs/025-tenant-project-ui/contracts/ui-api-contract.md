# UI-to-API Contract: Dashboard Endpoints

**Feature**: 025-tenant-project-ui
**Date**: 2026-02-17

## Overview

The dashboard UI consumes these existing REST API endpoints. No new endpoints are created. Two existing response types are extended with additional fields.

All authenticated endpoints use the `session` httpOnly cookie (set by WebAuthn login). A 401 response on any call means the session expired and the UI redirects to login.

## Endpoints Consumed by Dashboard

### 1. Session Check

```
GET /session
Auth: session cookie
Response 200: { "accountId": "uuid", "expiresAt": "iso-instant" }
Response 401: redirect to login
```

Used on page load to determine if user is authenticated.

### 2. List Tenants (EXTENDED)

```
GET /api/v1/tenants
Auth: session cookie
Response 200: [
  {
    "id": "uuid",
    "name": "string",
    "createdBy": "uuid",
    "createdAt": "iso-instant",
    "role": "string"              ← NEW FIELD (Owner|Admin|Member|Viewer)
  }
]
```

Renders the tenant list. The `role` field determines UI visibility of actions (e.g., "Create Project" shown for Member+).

### 3. Create Tenant

```
POST /api/v1/tenants
Auth: session cookie
Content-Type: application/json
Body: { "name": "string" }
Response 200: { "id": "uuid", "name": "string", "createdBy": "uuid", "createdAt": "iso-instant", "role": "Owner" }
Response 400: { "status": 400, "error": "string", "message": "string" }
```

Called from the "Create Tenant" form. On success, the UI navigates to the new tenant's project list.

### 4. List Pending Invitations (EXTENDED)

```
GET /api/v1/invitations
Auth: session cookie
Response 200: [
  {
    "id": "uuid",
    "tenantId": "uuid",
    "inviterId": "uuid",
    "inviteeId": "uuid",
    "state": "Pending",
    "createdAt": "iso-instant",
    "expiresAt": "iso-instant",
    "tenantName": "string"        ← NEW FIELD
  }
]
```

Renders the pending invitations section. The `tenantName` field is displayed to the user instead of a raw UUID.

### 5. Accept Invitation

```
POST /api/v1/invitations/{invitation_id}/accept
Auth: session cookie
Response 200: (invitation response)
Response 400/404: { "status": int, "error": "string", "message": "string" }
```

Called when user clicks "Accept". On success, refresh tenant list and invitations.

### 6. Decline Invitation

```
POST /api/v1/invitations/{invitation_id}/decline
Auth: session cookie
Response 200: (invitation response)
Response 400/404: { "status": int, "error": "string", "message": "string" }
```

Called when user clicks "Decline". On success, remove invitation from list.

### 7. List Projects

```
GET /api/v1/tenants/{tenant_id}/projects
Auth: session cookie
Response 200: [
  {
    "id": "uuid",
    "tenantId": "uuid",
    "name": "string",
    "ownerId": "uuid",
    "createdAt": "iso-instant"
  }
]
Response 404: user not a member of tenant
```

Renders the project list within a tenant.

### 8. Create Project

```
POST /api/v1/tenants/{tenant_id}/projects
Auth: session cookie
Content-Type: application/json
Body: { "name": "string" }
Response 200: { "id": "uuid", "tenantId": "uuid", "name": "string", "ownerId": "uuid", "createdAt": "iso-instant" }
Response 400: { "status": 400, "error": "string", "message": "string" }
Response 403: insufficient permissions
```

Called from the "Create Project" form. On success, add project to the list.

### 9. Logout

```
POST /session/logout
Auth: session cookie
Response 200: (cookie cleared)
```

Called from the "Logout" button. On success, navigate to login view.

## Error Handling Contract

All API errors follow the `ErrorResponse` schema:

```json
{
  "status": 401,
  "error": "Unauthorized",
  "message": "Not authenticated"
}
```

UI behavior by status code:
- **401**: Redirect to `#/login` (session expired)
- **400**: Display `message` field as validation error near the form
- **403**: Display "You don't have permission for this action"
- **404**: Display "Resource not found" and navigate back
- **500**: Display "Something went wrong. Please try again."

## Backend Changes Summary

| Change | File | Description |
|--------|------|-------------|
| Add `role` to `TenantResponse` | `TenantEndpoints.scala` | Add `role: String` field, populate from membership join |
| Add `tenantName` to `InvitationResponse` | `InvitationEndpoints.scala` | Add `tenantName: String` field, populate from tenant join |
| Update `listTenantsForAccount` query | `TenantService.scala` | Return role alongside tenant data |
| Update invitation query | `MembershipService.scala` or `InvitationEndpoints.scala` | Join tenants table to get name |
