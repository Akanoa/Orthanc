# API Contract: OpenAPI Document Endpoints

**Feature**: 024-openapi-endpoint | **Date**: 2026-02-17

## New Endpoints

### GET /openapi.json

Serves the complete OpenAPI 3.x specification document in JSON format.

- **Authentication**: None (public)
- **CORS**: Enabled (Access-Control-Allow-Origin: *)
- **Content-Type**: `application/json`
- **Response**: The full OpenAPI document as a JSON string
- **Status codes**:
  - `200 OK` — document returned successfully

### GET /openapi.yaml

Serves the complete OpenAPI 3.x specification document in YAML format.

- **Authentication**: None (public)
- **CORS**: Enabled (Access-Control-Allow-Origin: *)
- **Content-Type**: `application/x-yaml`
- **Response**: The full OpenAPI document as a YAML string
- **Status codes**:
  - `200 OK` — document returned successfully

### OPTIONS /openapi.json, OPTIONS /openapi.yaml

CORS preflight responses handled automatically by the `cors()` directive.

- **Status codes**:
  - `200 OK` — preflight response with appropriate CORS headers

## Modified Endpoints (all 34 authenticated endpoints)

The following change applies uniformly to all endpoints that currently use `cookie[Option[String]]("session")` as a plain `.in()`:

**Before** (current):
- Cookie appears as a regular input parameter in the OpenAPI spec
- No `security` block on the operation
- Swagger UI shows no padlock icon

**After** (proposed):
- Cookie is declared via `.securityIn(auth.apiKey(cookie[String]("session")))`
- OpenAPI operation includes `security: [{ SessionCookie: [] }]`
- Swagger UI shows padlock icon and "Authorize" button
- `components.securitySchemes` includes the `SessionCookie` definition

### Affected endpoint groups

| Tag | Endpoints affected | Count |
|-----|-------------------|-------|
| Session | getSession, logout | 2 |
| Account | getAccount, deactivateAccount, getCredentials, beginAddCredential, finishAddCredential, updateCredential, deleteCredential | 7 |
| Tenants | createTenant, listTenants, getTenant, updateTenant, deleteTenant | 5 |
| Invitations | createInvitation, listTenantInvitations, revokeInvitation, listMyInvitations, acceptInvitation, declineInvitation | 6 |
| Members | listMembers, changeRole, updateDisplayName, removeMember, leaveTenant | 5 |
| Projects | createProject, listProjects, getProject, updateProject, deleteProject | 5 |
| Enrollment | createTenantToken, createProjectToken, narrowScope | 3 |
| Audit | listAudit | 1 |

**Total**: 34 endpoints migrated to `securityIn`

### Unaffected endpoints (remain public)

| Tag | Endpoints | Count |
|-----|-----------|-------|
| Operations | health, version | 2 |
| WebAuthn | beginRegistration, finishRegistration, beginAuthentication, finishAuthentication | 4 |
| OpenAPI (new) | openapi.json, openapi.yaml | 2 |

## Security Scheme Declaration

Added to `components.securitySchemes` in the generated OpenAPI document:

```yaml
components:
  securitySchemes:
    SessionCookie:
      type: apiKey
      in: cookie
      name: session
      description: >-
        Session cookie obtained via WebAuthn authentication.
        Call POST /webauthn/authenticate/begin followed by
        POST /webauthn/authenticate/finish to obtain a session.
```

## Endpoint Descriptions Contract

Every endpoint MUST have both `.summary()` (short label) and `.description()` (longer explanation). The description MUST include:

1. What the endpoint does
2. Who can call it (required role/permission, if applicable)
3. Notable behavior (e.g., "soft-deletes the tenant" or "returns 404 for cross-tenant access")
