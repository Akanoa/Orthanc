# Data Model: Prevent Duplicate Node Enrollment

## Modified Entity: Node Registration

No new fields. The change adds a **constraint** on existing fields.

### New Constraint

A partial unique index ensures that at most one non-DECOMMISSIONED registration exists per (project_id, node_hostname) pair.

- **Columns**: `project_id`, `node_hostname`
- **Condition**: `status NOT IN ('DECOMMISSIONED')`
- **Effect**: INSERT fails with a unique violation if a row already exists with the same project + hostname in ACTIVE, STALE, or DRAINING status

### State Lifecycle (unchanged)

```
ACTIVE → STALE (missed heartbeats)
STALE → ACTIVE (heartbeat received)
ACTIVE/STALE → DRAINING (unenroll initiated)
DRAINING → DECOMMISSIONED (unenroll completed)
```

Only DECOMMISSIONED releases the hostname slot for re-enrollment on the same project.

### New Repository Method

`findActiveByProjectAndHostname(projectId: UUID, hostname: String): Option[NodeRegistration]`

Queries `node_registrations` where `project_id = ? AND node_hostname = ? AND status IN ('ACTIVE', 'STALE', 'DRAINING')`. Returns the first match if any.
