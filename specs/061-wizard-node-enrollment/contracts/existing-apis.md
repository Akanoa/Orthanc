# Existing API Contracts Used

**Date**: 2026-02-24
**Feature**: 061-wizard-node-enrollment

No new API endpoints are introduced. This feature uses two existing endpoints.

## POST /api/v1/projects/{projectId}/enrollment-tokens

Creates a project-scoped enrollment token.

**Authentication**: Session cookie (authenticated user with `CreateProjectEnrollmentToken` permission)

**Request**:
```json
{
  "label": null,
  "requestedCpuCores": null,
  "requestedRamMb": null,
  "requestedDiskStorageMb": null
}
```

All fields are optional. The wizard sends null for all (default quotas).

**Response** (200):
```json
{
  "tokenId": "uuid-string",
  "tokenSecret": "raw-secret-string"
}
```

`tokenSecret` is shown only once — the server stores only the SHA-256 hash.

**Frontend function**: `createProjectEnrollmentToken(projectId)` in `api.js`

---

## GET /api/v1/projects/{projectId}/nodes

Lists enrolled nodes for a project (excludes DECOMMISSIONED by default).

**Authentication**: Session cookie (authenticated user with `ViewNodes` permission)

**Response** (200):
```json
[
  {
    "nodeId": "uuid-string",
    "projectId": "uuid-string",
    "hostname": "my-node",
    "status": "ACTIVE",
    "reservedCpuCores": 4.0,
    "reservedRamMb": 8192,
    "agentVersion": "0.1.0",
    "enrolledAt": "2026-02-24T10:00:00Z",
    "lastHeartbeatAt": "2026-02-24T10:05:00Z",
    "decommissionedAt": null,
    "nodeTotalReservedCpuCores": 4.0,
    "nodeTotalReservedRamMb": 8192,
    "nodeTotalReservedDiskStorageMb": 0
  }
]
```

**Status values**: `ACTIVE`, `STALE`, `DRAINING`

**Frontend function**: `listEnrolledNodes(projectId)` in `api.js`
