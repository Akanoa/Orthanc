# Quickstart: Account Management, Tenancy & RBAC

**Feature**: 023-account-tenancy-rbac

## Prerequisites

- JDK 21+ (Eclipse Temurin recommended)
- sbt 1.10+
- PostgreSQL 16+ running locally
- A WebAuthn-capable browser (Chrome, Firefox, Safari, Edge)

## Database Setup

```bash
# Create the database (if not already done from PoC)
createdb orthanc

# Or via psql
psql -c "CREATE DATABASE orthanc;"
```

Flyway runs migrations V001–V009 automatically on startup. Existing `identities` data is migrated to `accounts` + `credentials` tables by V003.

## Configuration

Same as the WebAuthn PoC — no new configuration required for this feature:

```bash
# Database (defaults to localhost:5432/orthanc)
export ORTHANC_DB_URL="jdbc:postgresql://localhost:5432/orthanc"
export ORTHANC_DB_USER="postgres"
export ORTHANC_DB_PASSWORD="postgres"

# WebAuthn (defaults to localhost:8080)
export ORTHANC_WEBAUTHN_RP_ID="localhost"
export ORTHANC_WEBAUTHN_ORIGIN="http://localhost:8080"

# HTTP server (defaults to 0.0.0.0:8080)
export ORTHANC_HTTP_HOST="0.0.0.0"
export ORTHANC_HTTP_PORT="8080"
```

## Run

```bash
cd control-plane
sbt run
```

The server starts on `http://localhost:8080`. Flyway applies pending migrations (V002–V009) automatically.

## Verify the Feature

### 1. Register Two Users

Open two browser profiles (or one regular + one incognito window).

**User A** (will be tenant owner):
```bash
# Registration via browser at http://localhost:8080/ — creates an account + passkey
# Note the account UUID shown after registration
```

**User B** (will be invited):
```bash
# Same flow in second browser profile
# Note this account UUID too
```

### 2. Create a Tenant (User A)

```bash
curl -b cookies_a.txt -c cookies_a.txt \
  -X POST http://localhost:8080/api/v1/tenants \
  -H "Content-Type: application/json" \
  -d '{"name": "Acme Corp"}'
# Response: 201 with tenant object — note the tenant_id
# User A is automatically Owner
```

### 3. Invite User B (User A)

```bash
curl -b cookies_a.txt \
  -X POST http://localhost:8080/api/v1/tenants/{tenant_id}/invitations \
  -H "Content-Type: application/json" \
  -d '{"invitee_account_id": "<user_b_account_uuid>"}'
# Response: 201 with invitation object
```

### 4. Accept Invitation (User B)

```bash
# List pending invitations
curl -b cookies_b.txt http://localhost:8080/api/v1/invitations?state=PENDING
# Note the invitation_id

# Accept
curl -b cookies_b.txt \
  -X POST http://localhost:8080/api/v1/invitations/{invitation_id}/accept
# Response: 200 with TenantMembership (role=MEMBER, display_name=null)
```

### 5. Set Display Name (User B, optional)

```bash
curl -b cookies_b.txt \
  -X PUT http://localhost:8080/api/v1/tenants/{tenant_id}/members/me/display-name \
  -H "Content-Type: application/json" \
  -d '{"display_name": "Bob"}'
```

### 6. Create a Project (User B)

```bash
curl -b cookies_b.txt \
  -X POST http://localhost:8080/api/v1/tenants/{tenant_id}/projects \
  -H "Content-Type: application/json" \
  -d '{"name": "My Agent Project"}'
# Response: 201 — User B is project owner
```

### 7. Verify RBAC (User A promotes User B)

```bash
# User A changes User B's role to Admin
curl -b cookies_a.txt \
  -X PUT http://localhost:8080/api/v1/tenants/{tenant_id}/members/{user_b_id}/role \
  -H "Content-Type: application/json" \
  -d '{"role": "ADMIN"}'
# Response: 200
```

### 8. Verify Tenant Isolation

```bash
# User B creates a second tenant
curl -b cookies_b.txt \
  -X POST http://localhost:8080/api/v1/tenants \
  -H "Content-Type: application/json" \
  -d '{"name": "Other Org"}'
# Note this second tenant_id

# User A tries to access the second tenant
curl -b cookies_a.txt \
  http://localhost:8080/api/v1/tenants/{other_tenant_id}/projects
# Response: 404 (not 403 — cross-tenant returns 404)
```

## API Endpoints

### Account Management

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/v1/account` | Session | Get current account |
| POST | `/api/v1/account/deactivate` | Session | Soft-delete account |
| GET | `/api/v1/account/credentials` | Session | List passkeys |
| PUT | `/api/v1/account/credentials/{id}` | Session | Update credential nickname |
| DELETE | `/api/v1/account/credentials/{id}` | Session | Remove credential (not last) |

### Tenants

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/v1/tenants` | Session | Create tenant |
| GET | `/api/v1/tenants` | Session | List my tenants |
| GET | `/api/v1/tenants/{id}` | Member | Get tenant |
| PUT | `/api/v1/tenants/{id}` | Owner | Update tenant |
| DELETE | `/api/v1/tenants/{id}` | Owner | Delete tenant |

### Invitations

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/v1/tenants/{id}/invitations` | Owner/Admin | Invite user |
| GET | `/api/v1/tenants/{id}/invitations` | Owner/Admin | List tenant invitations |
| DELETE | `/api/v1/tenants/{id}/invitations/{iid}` | Owner/Admin | Revoke invitation |
| GET | `/api/v1/invitations` | Session | List my invitations |
| POST | `/api/v1/invitations/{id}/accept` | Invitee | Accept invitation |
| POST | `/api/v1/invitations/{id}/decline` | Invitee | Decline invitation |

### Members

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/v1/tenants/{id}/members` | Member | List members |
| PUT | `/api/v1/tenants/{id}/members/{aid}/role` | Owner/Admin | Change role |
| PUT | `/api/v1/tenants/{id}/members/me/display-name` | Member | Set display name |
| DELETE | `/api/v1/tenants/{id}/members/{aid}` | Owner/Admin | Remove member |
| POST | `/api/v1/tenants/{id}/leave` | Member | Leave tenant |

### Projects

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/v1/tenants/{id}/projects` | Member+ | Create project |
| GET | `/api/v1/tenants/{id}/projects` | Member | List projects |
| GET | `/api/v1/projects/{id}` | Member | Get project |
| PUT | `/api/v1/projects/{id}` | Owner/Admin/ProjectOwner | Update project |
| DELETE | `/api/v1/projects/{id}` | Owner/Admin/ProjectOwner | Delete project |

### Enrollment & Nodes

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/v1/tenants/{id}/enrollment-tokens` | Admin/Owner | Tenant-scoped token |
| POST | `/api/v1/projects/{id}/enrollment-tokens` | Owner/Admin/ProjectOwner | Project-scoped token |
| POST | `/api/v1/nodes/{id}/narrow-scope` | Admin/Owner | Narrow node to project |

### Audit

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/v1/tenants/{id}/audit` | Admin/Owner | Query audit trail |

### Existing Endpoints (unchanged)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/webauthn/register/begin` | None | Start registration |
| POST | `/webauthn/register/finish` | None | Complete registration |
| POST | `/webauthn/authenticate/begin` | None | Start authentication |
| POST | `/webauthn/authenticate/finish` | None | Complete authentication |
| GET | `/session` | Session | Current session info |
| POST | `/session/logout` | Session | Invalidate session |
| GET | `/health` | None | Health check |
| GET | `/version` | None | Build info |
| GET | `/docs` | None | Swagger UI |

## Run Tests

```bash
cd control-plane
sbt test
```
