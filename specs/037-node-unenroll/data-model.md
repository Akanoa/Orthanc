# Data Model: Node Unenroll from Project (037)

## Entities

### NodeRegistration (existing — no changes)

The unenroll operation transitions an existing `NodeRegistration` entity. No new fields or columns are required.

| Field | Type | Notes |
|-------|------|-------|
| `id` | UUID | Primary key |
| `project_id` | UUID | FK → projects |
| `tenant_id` | UUID | FK → tenants |
| `status` | String | `ACTIVE`, `STALE`, `DRAINING`, `DECOMMISSIONED` |
| `node_hostname` | String | Display name for UI |
| `enrolled_at` | Instant | Enrollment timestamp |
| `last_heartbeat_at` | Instant? | Last heartbeat (nullable) |
| `decommissioned_at` | Instant? | Decommission timestamp (nullable) |
| ... | ... | Other fields (CPU, RAM, version, etc.) unchanged |

**State transitions relevant to this feature**:

```
ACTIVE ──unenroll──→ DRAINING
STALE  ──unenroll──→ DRAINING
```

Nodes in `DRAINING` or `DECOMMISSIONED` status cannot be unenrolled (service returns error).

### AuditEntry (existing — no changes)

The unenroll operation already writes an audit entry via `EnrollmentService.unenrollNode`. No changes needed.

| Field | Value |
|-------|-------|
| `action` | `NodeUnenrolled` |
| `resource_type` | `Node` |
| `resource_id` | node UUID |
| `details` | `{"project_id":"...","reason":"..."}` |

## New Types (Scala)

### UnenrollNodeRequest (API request body)

```scala
final case class UnenrollNodeRequest(reason: Option[String])
```

- `reason`: Optional free-text explanation for the unenroll action. Defaults to empty string if omitted.

## Relationships

```
Tenant 1──* Project 1──* NodeRegistration
                              │
                              └──→ AuditEntry (on unenroll)
```

## Database Migrations

**None required.** The `DRAINING` status already exists in the CHECK constraint. The `node_registrations` table schema is unchanged.
