# Data Model: Project Enrolled Nodes Display

## Entities

### EnrolledNodeResponse (new REST response model)

| Field | Type | Description |
|-------|------|-------------|
| nodeId | UUID | Unique node registration identifier |
| projectId | UUID | Project the node is enrolled to |
| hostname | String | Node hostname reported at enrollment |
| status | String | ACTIVE, DRAINING, or DECOMMISSIONED |
| reservedCpuCores | Int | CPU cores reserved by the enrollment token |
| reservedRamMb | Long | RAM in MB reserved by the enrollment token |
| agentVersion | String (nullable) | Agent software version, if reported |
| enrolledAt | Instant | When the node was enrolled |
| lastHeartbeatAt | Instant (nullable) | Last heartbeat timestamp, null if never received |
| decommissionedAt | Instant (nullable) | When the node was decommissioned, null if active |

### Existing entities (unchanged)

- **NodeRegistration** (database model): Already contains all fields above plus `tenantId`, `enrollmentScope`, `enrollmentTokenId`, `nodeOs`, `reservedDiskIoMbps`, `createdAt`. The REST response maps a subset of these fields.
- **Project**: Used to resolve `tenantId` for authorization. No changes.
- **TenantMembership**: Used for authorization check (`ViewNodes` permission). No changes.

## State Transitions

No new state transitions. The node status lifecycle (Active → Draining → Decommissioned) is managed by existing enrollment/unenrollment flows and is display-only in this feature.

## Relationships

```
Tenant (1) ──── (*) Project (1) ──── (*) NodeRegistration
                                          │
                                          └── displayed as EnrolledNodeResponse in UI
```

## Database

No schema changes. The existing `node_registrations` table and its indexes (`(project_id, status)`) are sufficient for the `listByProjectId` query used by this feature.
