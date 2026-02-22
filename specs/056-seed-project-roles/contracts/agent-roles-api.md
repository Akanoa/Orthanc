# API Contract: Agent Roles (Extended with Spawn Permissions)

**Feature**: 056-seed-project-roles
**Base path**: `/api/v1/projects/{project_id}/agent-roles`
**Authentication**: Session cookie (existing)
**Authorization**: Project membership + ManageAnyProject for non-owner access

## Existing Endpoints (modified response/request schemas)

### POST /api/v1/projects/{project_id}/agent-roles

**Summary**: Create a new agent role

**Request body**:
```json
{
  "label": "string (required, 1-100 chars)",
  "default_context": "string (optional, max 5000 chars)",
  "spawn_target_ids": ["uuid", "..."] // NEW — optional, role UUIDs in same project
}
```

**Response** (201 Created):
```json
{
  "id": "uuid",
  "project_id": "uuid",
  "label": "string",
  "default_context": "string | null",
  "provider_count": 0,
  "spawn_targets": [              // NEW
    { "id": "uuid", "label": "string" }
  ],
  "created_at": "ISO-8601",
  "updated_at": "ISO-8601"
}
```

**Error responses**:
- 400: Invalid label/context (validation failure), invalid spawn_target_ids (wrong project or nonexistent)
- 409: Label already exists in project
- 404: Project not found or access denied

---

### GET /api/v1/projects/{project_id}/agent-roles

**Summary**: List agent roles for a project

**Response** (200 OK):
```json
[
  {
    "id": "uuid",
    "project_id": "uuid",
    "label": "Analyst",
    "default_context": "You are the Analyst...",
    "provider_count": 1,
    "spawn_targets": [            // NEW
      { "id": "uuid", "label": "Architect" }
    ],
    "created_at": "ISO-8601",
    "updated_at": "ISO-8601"
  }
]
```

Sorted alphabetically by label. Each role includes its spawn targets.

---

### PUT /api/v1/projects/{project_id}/agent-roles/{role_id}

**Summary**: Update an agent role

**Request body** (all fields optional):
```json
{
  "label": "string",
  "default_context": "string",
  "spawn_target_ids": ["uuid", "..."]  // NEW — when present, replaces all spawn targets
}
```

**Semantics for `spawn_target_ids`**:
- Absent (`null` / key omitted): No change to spawn targets
- Present as empty list `[]`: Remove all spawn targets
- Present with UUIDs: Replace all spawn targets with the specified roles

**Response** (200 OK): Same as POST response schema.

**Error responses**:
- 400: Invalid label/context, invalid spawn_target_ids
- 404: Role not found or project not found
- 409: Label already exists in project

---

### DELETE /api/v1/projects/{project_id}/agent-roles/{role_id}

**Summary**: Delete an agent role

**Response** (204 No Content)

No changes. Spawn permissions referencing this role (as source or target) are cascade-deleted by the database.

**Error responses**:
- 404: Role not found or project not found
- 409: Role still assigned to providers (existing behavior, unchanged)

## Data Types

### AgentRoleSummary (existing, reused)

```json
{ "id": "uuid", "label": "string" }
```

Used in both `AiProviderResponse.roles` (existing) and `AgentRoleResponse.spawn_targets` (new).

## Automatic Seeding Behavior

When a new project is created via `POST /api/v1/projects`, the system automatically:

1. Creates five agent roles: Analyst, Architect, Designer, Merge Master, Developer
2. Sets default contexts for each role
3. Creates spawn permission entries per the defined hierarchy

This is transparent to the API consumer — the seeded roles appear in `GET .../agent-roles` immediately after project creation. No dedicated seeding endpoint is needed.

**Failure handling**: If seeding fails, the project is created without roles. The user can create roles manually via the existing POST endpoint.
