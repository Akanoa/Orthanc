# Data Model: Draining-to-Decommissioned Transition

**Feature**: 038-draining-decommission
**Date**: 2026-02-19

## Entities

### NodeRegistration (existing — no schema changes)

The `node_registrations` table already contains all required fields. No new migration is needed.

| Field | Type | Notes |
|-------|------|-------|
| id | UUID | PK |
| project_id | UUID | FK to projects |
| tenant_id | UUID | FK to tenants (nullable for project-scoped) |
| enrollment_scope | VARCHAR | TENANT or PROJECT |
| enrollment_token_id | UUID | FK to enrollment_tokens |
| **status** | VARCHAR | CHECK: ACTIVE, DRAINING, DECOMMISSIONED, STALE |
| reserved_cpu_cores | INT | |
| reserved_ram_mb | BIGINT | |
| reserved_disk_io_mbps | INT | |
| node_hostname | VARCHAR | |
| node_os | VARCHAR | nullable |
| node_agent_version | VARCHAR | nullable |
| last_heartbeat_at | TIMESTAMP | nullable — updated on each heartbeat |
| enrolled_at | TIMESTAMP | |
| **decommissioned_at** | TIMESTAMP | nullable — set when status → DECOMMISSIONED |
| created_at | TIMESTAMP | |

**Status constraint** (already in V013): `CHECK (status IN ('ACTIVE', 'DRAINING', 'DECOMMISSIONED', 'STALE'))`

### AuditEntry (existing — no changes)

`NodeDecommissioned` audit action already exists in `AuditAction` enum. The audit entry will include:
- `action`: `NODE_DECOMMISSIONED`
- `resource_type`: `NODE`
- `resource_id`: node UUID
- `details`: JSON with `project_id`
- `actor_id`: system UUID (since this is triggered by the heartbeat, not a human user)

## State Transitions

```
              ┌────────────────────────────┐
              │          ACTIVE             │
              │  (normal heartbeating)      │
              └──────┬──────────────┬───────┘
                     │              │
        no heartbeat │              │ unenroll RPC
        for 5 min    │              │
                     ▼              ▼
              ┌──────────┐   ┌──────────────┐
              │  STALE   │──→│  DRAINING    │
              │          │   │              │
              └──────────┘   └──────┬───────┘
                   │                │
                   │                │ drain_complete = true
            heartbeat resumes      │ (in heartbeat)
                   │                ▼
                   ▼         ┌──────────────────┐
              ┌──────────┐   │  DECOMMISSIONED   │
              │  ACTIVE  │   │  (terminal state) │
              │ (recover)│   └──────────────────┘
              └──────────┘
```

### Transition: DRAINING → DECOMMISSIONED

- **Trigger**: Node agent sends heartbeat with `drain_complete = true`
- **Guard**: Node must be in DRAINING status
- **Action**:
  1. Set `status = 'DECOMMISSIONED'`
  2. Set `decommissioned_at = NOW()`
  3. Insert audit entry (`NODE_DECOMMISSIONED`)
  4. Return `DIRECTIVE_DECOMMISSION_CONFIRMED` directive
- **Idempotent**: Subsequent heartbeats from DECOMMISSIONED nodes also return `DIRECTIVE_DECOMMISSION_CONFIRMED`

## Protobuf Changes

### HeartbeatRequest (extended)

New field:
- `bool drain_complete = 9` — Agent sets to `true` when all project tasks are finished and it is ready to be decommissioned.

### DirectiveType (extended)

New enum value:
- `DIRECTIVE_DECOMMISSION_CONFIRMED = 5` — Control plane confirms decommission; agent should delete credentials and stop heartbeating.

### HeartbeatDirective (Scala domain model, extended)

New case:
- `DecommissionConfirmed(projectId: String)` — Maps to `DIRECTIVE_DECOMMISSION_CONFIRMED` in gRPC layer.
