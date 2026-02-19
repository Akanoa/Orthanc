# Data Model: Node Heartbeat Expiry (036)

## Entity Changes

### NodeRegistration (modified)

**Table**: `node_registrations` (existing)

| Field | Type | Change | Notes |
|-------|------|--------|-------|
| `id` | `UUID` | — | Primary key |
| `project_id` | `UUID` | — | FK → projects |
| `status` | `VARCHAR(20)` | **MODIFIED** | CHECK constraint expanded: `('ACTIVE', 'DRAINING', 'DECOMMISSIONED', 'STALE')` |
| `last_heartbeat_at` | `TIMESTAMPTZ NULL` | — | Drives staleness: NULL = never heartbeated |
| `enrolled_at` | `TIMESTAMPTZ` | — | Fallback for staleness when `last_heartbeat_at` is NULL |
| *(other fields unchanged)* | | | |

**No new columns required.** The existing `last_heartbeat_at` and `enrolled_at` columns provide all data needed for staleness evaluation.

### RegistrationStatus (enum — modified)

**Proto** (`orthanc.enrollment.v1.RegistrationStatus`):

| Value | Number | Change |
|-------|--------|--------|
| `REGISTRATION_STATUS_UNSPECIFIED` | 0 | — |
| `REGISTRATION_STATUS_ACTIVE` | 1 | — |
| `REGISTRATION_STATUS_DRAINING` | 2 | — |
| `REGISTRATION_STATUS_DECOMMISSIONED` | 3 | — |
| `REGISTRATION_STATUS_STALE` | 4 | **NEW** |

**Scala** (`com.orthanc.controlplane.model.RegistrationStatus`):

| Case | Value | Change |
|------|-------|--------|
| `Active` | `"ACTIVE"` | — |
| `Draining` | `"DRAINING"` | — |
| `Decommissioned` | `"DECOMMISSIONED"` | — |
| `Stale` | `"STALE"` | **NEW** |

### StalenessConfig (new — config only, not persisted)

| Field | Type | Default | Env Override |
|-------|------|---------|--------------|
| `threshold` | `FiniteDuration` | 5 minutes | `ORTHANC_STALENESS_THRESHOLD` |
| `sweepInterval` | `FiniteDuration` | 1 minute | `ORTHANC_STALENESS_SWEEP_INTERVAL` |

## State Transitions

```
                    ┌──────────────┐
     enroll         │              │   heartbeat received
    ───────────────►│    ACTIVE    │◄──────────────────────┐
                    │              │                        │
                    └──────┬───────┘                        │
                           │                               │
              sweep: HB expired                            │
                           │                               │
                           ▼                               │
                    ┌──────────────┐                        │
                    │              │   heartbeat received   │
                    │    STALE     ├────────────────────────┘
                    │              │
                    └──────┬───────┘
                           │
              operator: decommission
                           │
                           ▼
                    ┌──────────────┐
                    │DECOMMISSIONED│
                    └──────────────┘

  ACTIVE ──operator: unenroll──► DRAINING ──► (node self-unenrolls)
  STALE  ──operator: unenroll──► DRAINING ──► (node self-unenrolls)
  STALE  ──operator: decommission──► DECOMMISSIONED
```

**Transition rules**:
- `ACTIVE → STALE`: Sweep only. When `last_heartbeat_at < now() - threshold` (or `enrolled_at < now() - threshold` if never heartbeated).
- `STALE → ACTIVE`: Heartbeat processing only. Immediate on valid heartbeat receipt.
- `STALE → DRAINING`: Operator action (unenroll). Allowed.
- `STALE → DECOMMISSIONED`: Operator action (decommission). Allowed.
- `DRAINING → STALE`: **FORBIDDEN.** Sweep does not evaluate DRAINING nodes.
- `DECOMMISSIONED → STALE`: **FORBIDDEN.** Sweep does not evaluate DECOMMISSIONED nodes.

## Database Migration

**File**: `V013__add_stale_status.sql`

```sql
-- Add STALE to the allowed status values for node_registrations
ALTER TABLE node_registrations
  DROP CONSTRAINT node_registrations_status_check,
  ADD CONSTRAINT node_registrations_status_check
    CHECK (status IN ('ACTIVE', 'DRAINING', 'DECOMMISSIONED', 'STALE'));
```

## Index Analysis

**Existing indexes** (from V011):
- `idx_node_reg_project_status` on `(project_id, status)` — used by list queries
- `idx_node_reg_scope` on `(status, enrollment_scope, tenant_id, project_id)` — used by scope-filtered queries

**Sweep query** (`WHERE status = 'ACTIVE' AND (last_heartbeat_at < ? OR ...)`) benefits from the `idx_node_reg_scope` index for the `status = 'ACTIVE'` predicate. A dedicated index on `(status, last_heartbeat_at)` would optimize further but is unnecessary at the 10k node scale. Can be added later if sweep performance degrades.

## Validation Rules

- `status` must be one of the 4 allowed values (enforced by DB CHECK constraint).
- `threshold` must be a positive duration (validated at config load time).
- `sweepInterval` must be a positive duration (validated at config load time).
- Staleness sweep must not modify nodes in DRAINING or DECOMMISSIONED status.
- Heartbeat recovery must not modify nodes in DRAINING or DECOMMISSIONED status (already enforced by existing `processHeartbeat` logic).
