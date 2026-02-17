# Data Model: Control-Plane gRPC Endpoints for Node Enrollment & Heartbeat

**Date**: 2026-02-17
**Source**: ADR-0017 (Node Enrollment and Project Identity), spec.md FR-001–FR-012

## Entities

### EnrollmentToken

Represents a short-lived bearer secret used to bootstrap node enrollment.

| Field | Type | Constraints | Source |
|-------|------|-------------|--------|
| `id` | UUID | PK | ADR-0017 §2 |
| `project_id` | UUID | FK → projects(id), NOT NULL | ADR-0017 §2 |
| `tenant_id` | UUID | FK → tenants(id), nullable (scope extension from V007) | V007 |
| `enrollment_scope` | VARCHAR(10) | CHECK IN ('PROJECT', 'TENANT'), NOT NULL, DEFAULT 'PROJECT' | V007 |
| `secret_hash` | BYTEA | NOT NULL, SHA-256 of the raw token secret | ADR-0017 §2, FR-005 |
| `usage_mode` | VARCHAR(15) | CHECK IN ('SINGLE_USE', 'MULTI_USE'), NOT NULL | ADR-0017 §2 |
| `max_uses` | INTEGER | NOT NULL, DEFAULT 1 | ADR-0017 §2 |
| `usage_count` | INTEGER | NOT NULL, DEFAULT 0 | ADR-0017 §2 |
| `status` | VARCHAR(15) | CHECK IN ('ACTIVE', 'EXPIRED', 'REVOKED', 'EXHAUSTED'), NOT NULL, DEFAULT 'ACTIVE' | ADR-0017 §2 |
| `requested_cpu_cores` | INTEGER | NOT NULL, DEFAULT 0 | ADR-0017 §2 |
| `requested_ram_mb` | BIGINT | NOT NULL, DEFAULT 0 | ADR-0017 §2 |
| `requested_disk_io_mbps` | INTEGER | NOT NULL, DEFAULT 0 | ADR-0017 §2 |
| `label` | VARCHAR(200) | nullable | Existing REST API |
| `expires_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() + INTERVAL '24 hours' | ADR-0017 §2 |
| `created_by` | UUID | FK → accounts(id), NOT NULL | ADR-0017 §2 |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | ADR-0017 §2 |

**Indices**:
- `idx_enrollment_tokens_secret_hash` on `secret_hash` (unique, for hash lookup)
- `idx_enrollment_tokens_project` on `project_id, status` (for listing active tokens)
- `idx_enrollment_tokens_tenant` on `tenant_id, status` (for tenant-scoped listing)

**State Machine**:
```
ACTIVE → EXPIRED   (when expires_at reached)
ACTIVE → REVOKED   (when owner revokes)
ACTIVE → EXHAUSTED (when usage_count >= max_uses)
```

**Uniqueness**: `secret_hash` is globally unique (256-bit random → collision probability negligible).

### NodeRegistration

Represents a node's enrollment in a project with reserved resources.

| Field | Type | Constraints | Source |
|-------|------|-------------|--------|
| `id` | UUID | PK (this is the `node_id` returned to the agent) | ADR-0017 §3 |
| `project_id` | UUID | FK → projects(id), NOT NULL | ADR-0017 §3 |
| `tenant_id` | UUID | FK → tenants(id), nullable (for scope extension) | V007 |
| `enrollment_scope` | VARCHAR(10) | CHECK IN ('PROJECT', 'TENANT'), NOT NULL, DEFAULT 'PROJECT' | V007 |
| `enrollment_token_id` | UUID | FK → enrollment_tokens(id), NOT NULL | ADR-0017 §3 |
| `status` | VARCHAR(20) | CHECK IN ('ACTIVE', 'DRAINING', 'DECOMMISSIONED'), NOT NULL, DEFAULT 'ACTIVE' | ADR-0017 §7 |
| `reserved_cpu_cores` | INTEGER | NOT NULL | ADR-0017 §3 |
| `reserved_ram_mb` | BIGINT | NOT NULL | ADR-0017 §3 |
| `reserved_disk_io_mbps` | INTEGER | NOT NULL | ADR-0017 §3 |
| `node_hostname` | VARCHAR(255) | NOT NULL | Proto EnrollNodeRequest |
| `node_os` | VARCHAR(100) | nullable | Proto EnrollNodeRequest |
| `node_agent_version` | VARCHAR(50) | nullable | Proto EnrollNodeRequest |
| `last_heartbeat_at` | TIMESTAMPTZ | nullable (null until first heartbeat) | FR-006 |
| `enrolled_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | ADR-0017 §3 |
| `decommissioned_at` | TIMESTAMPTZ | nullable | ADR-0017 §7 |
| `created_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |

**Indices**:
- `idx_node_reg_project_status` on `project_id, status` (for listing active nodes)
- `idx_node_reg_scope` on `status, enrollment_scope, tenant_id, project_id` (for scope queries, carried from V007)

**State Machine**:
```
ACTIVE → DRAINING        (unenrollment initiated or heartbeat timeout)
DRAINING → DECOMMISSIONED (drain complete)
```

**Uniqueness**: A node can enroll in multiple projects (ADR-0017 §5), so `(id, project_id)` is the composite unique key. For this feature (single-project enrollment), `id` alone serves as the unique node identity.

### NodeCredential

Represents an X.509 client certificate issued during enrollment.

| Field | Type | Constraints | Source |
|-------|------|-------------|--------|
| `id` | UUID | PK | ADR-0017 §4 |
| `node_registration_id` | UUID | FK → node_registrations(id), NOT NULL | ADR-0017 §4 |
| `certificate_serial` | VARCHAR(100) | NOT NULL, UNIQUE | ADR-0017 §4 |
| `certificate_fingerprint` | BYTEA | NOT NULL (SHA-256 of DER-encoded cert) | ADR-0017 §4 |
| `status` | VARCHAR(15) | CHECK IN ('ACTIVE', 'GRACE_PERIOD', 'REVOKED'), NOT NULL, DEFAULT 'ACTIVE' | ADR-0017 §4 |
| `issued_at` | TIMESTAMPTZ | NOT NULL, DEFAULT now() | ADR-0017 §4 |
| `grace_deadline` | TIMESTAMPTZ | nullable (set during rotation) | ADR-0017 §4 |
| `revoked_at` | TIMESTAMPTZ | nullable | ADR-0017 §4 |
| `replaced_by` | UUID | FK → node_credentials(id), nullable | ADR-0017 §4 |

**Indices**:
- `idx_node_cred_registration` on `node_registration_id, status` (for active credential lookup)
- `idx_node_cred_serial` on `certificate_serial` (unique, for TLS handshake validation)

**State Machine**:
```
ACTIVE → GRACE_PERIOD  (rotation initiated)
ACTIVE → REVOKED       (forcible revocation)
GRACE_PERIOD → REVOKED (grace deadline reached)
```

## Relationships

```
accounts 1──* enrollment_tokens     (created_by)
projects 1──* enrollment_tokens     (project_id)
tenants  1──* enrollment_tokens     (tenant_id, optional)

enrollment_tokens 1──* node_registrations  (enrollment_token_id)
projects 1──* node_registrations           (project_id)
tenants  1──* node_registrations           (tenant_id, optional)

node_registrations 1──* node_credentials   (node_registration_id)
node_credentials   ?──1 node_credentials   (replaced_by, self-referential)
```

## Data Volume Assumptions

- Enrollment tokens: tens to hundreds per project (short-lived, most expire)
- Node registrations: tens per project (limited by physical infrastructure)
- Node credentials: 1 active per registration (+ history from rotations)
- Heartbeat updates: every 30 seconds per active registration (write-heavy on `last_heartbeat_at`)
