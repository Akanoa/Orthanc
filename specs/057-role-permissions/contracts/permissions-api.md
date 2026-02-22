# API Contracts: Platform Permission Catalog for Agent Roles

**Feature**: 057-role-permissions
**Date**: 2026-02-22

## New Endpoint

### GET /api/v1/permissions

List all platform-defined permissions.

**Authentication**: Required (session cookie)
**Authorization**: Any authenticated user (no tenant/project scope needed)
**Tag**: Permissions

**Response 200**:
```json
[
  {
    "id": "git_commit",
    "label": "Git Commit",
    "description": "Commit changes to the assigned feature branch",
    "category": "git"
  },
  {
    "id": "send_order",
    "label": "Send Order",
    "description": "Send task orders to subordinate or peer agents",
    "category": "channel"
  }
]
```

**Response model**: `List[PlatformPermissionResponse]`

```scala
final case class PlatformPermissionResponse(
    id: String,
    label: String,
    description: String,
    category: String
)
```

---

## Modified Endpoints

### POST /api/v1/projects/{project_id}/agent-roles

**Request body change** — added optional `permission_ids` field:

```json
{
  "label": "Custom Role",
  "default_context": "You are a custom role...",
  "spawn_target_ids": ["uuid-1", "uuid-2"],
  "permission_ids": ["git_commit", "git_read", "file_write"]
}
```

**Validation**:
- All IDs in `permission_ids` must exist in `platform_permissions` table
- Invalid IDs → 400 Bad Request: `"Invalid permission IDs: fly_to_moon, teleport"`

**Response body change** — added `permissions` field:

```json
{
  "id": "uuid",
  "project_id": "uuid",
  "label": "Custom Role",
  "default_context": "You are a custom role...",
  "provider_count": 0,
  "spawn_targets": [],
  "permissions": ["git_commit", "git_read", "file_write"],
  "created_at": "2026-02-22T...",
  "updated_at": "2026-02-22T..."
}
```

### GET /api/v1/projects/{project_id}/agent-roles

**Response body change** — each role includes `permissions` field:

```json
[
  {
    "id": "uuid",
    "project_id": "uuid",
    "label": "Analyst",
    "default_context": "You are the Analyst...",
    "provider_count": 1,
    "spawn_targets": [{"id": "uuid", "label": "Architect"}],
    "permissions": ["send_order", "send_peer_message", "send_response", "internet_search", "spawn_architect", "initiate_analysis", "refine_scope"],
    "created_at": "2026-02-22T...",
    "updated_at": "2026-02-22T..."
  }
]
```

### PUT /api/v1/projects/{project_id}/agent-roles/{role_id}

**Request body change** — added optional `permission_ids` field:

```json
{
  "permission_ids": ["git_commit", "file_write"]
}
```

**Semantics**: When `permission_ids` is provided, it **replaces** all existing permission associations. When omitted, permissions are unchanged (same as `spawn_target_ids` behavior).

**Validation**: Same as POST — all IDs must exist in `platform_permissions`.

**Response body change**: Same as POST — includes `permissions` field.

### DELETE /api/v1/projects/{project_id}/agent-roles/{role_id}

**No request change**. Cascade deletion of permission associations handled by DB constraint.

---

## Error Responses

### 400 Bad Request — Invalid Permission IDs (FR-007)

```json
{
  "statusCode": 400,
  "error": "Bad Request",
  "message": "Invalid permission IDs: fly_to_moon, teleport"
}
```

Triggered when `permission_ids` contains identifiers not present in `platform_permissions`.
