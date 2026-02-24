# Data Model: Wizard Node Enrollment Step

**Date**: 2026-02-24
**Feature**: 061-wizard-node-enrollment

## No New Entities

This feature introduces no new data entities or database schema changes. It uses two existing entities via their REST APIs.

## Existing Entities Referenced

### Enrollment Token (read via API response)

Created by `POST /api/v1/projects/{projectId}/enrollment-tokens`.

| Field | Type | Description |
|-------|------|-------------|
| tokenId | UUID | Unique identifier for the token |
| tokenSecret | String | One-time-visible secret used by the node agent to enroll (never stored in plaintext) |

The wizard only uses `tokenId` (for display reference) and `tokenSecret` (for the enrollment command). All other token fields (label, quotas, expiry, usage) use API defaults.

### Enrolled Node (read via API response)

Retrieved by `GET /api/v1/projects/{projectId}/nodes`.

| Field | Type | Used in Wizard |
|-------|------|---------------|
| nodeId | UUID | Internal reference |
| hostname | String | Displayed to user when enrollment detected |
| status | String (ACTIVE/STALE/DRAINING) | Gate check — must be "ACTIVE" to unlock next steps |
| reservedCpuCores | Double | Displayed alongside hostname |
| reservedRamMb | Long | Displayed alongside hostname |
| agentVersion | String? | Displayed if available |
| enrolledAt | Instant | Display "Enrolled X ago" |
| lastHeartbeatAt | Instant? | Used internally — ACTIVE status implies recent heartbeat |

### Readiness Object (frontend in-memory)

Extended from `{ credentials, providers, roles }` to include nodes:

| Field | Type | Source |
|-------|------|--------|
| credentials | Array | `GET /api/v1/projects/{projectId}/ai-credentials` |
| providers | Array | `GET /api/v1/projects/{projectId}/ai-providers` |
| roles | Array | `GET /api/v1/projects/{projectId}/agent-roles` |
| nodes | Array | `GET /api/v1/projects/{projectId}/nodes` (NEW) |

## State Transitions

No new state transitions. The wizard reacts to existing node statuses:

```
[No nodes] → (user generates token) → [Waiting for enrollment]
  → (node enrolls + heartbeats) → [ACTIVE node detected] → [Enrollment step complete]

[STALE nodes only] → (heartbeat resumes OR new enrollment) → [ACTIVE node detected]

[ACTIVE nodes already exist] → [Enrollment step pre-completed on load]
```
