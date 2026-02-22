# API Contract: Agent Roles

**Feature**: 055-agent-roles
**Base path**: `/api/v1/projects/{project_id}`
**Auth**: Session cookie (existing `AuthEndpointSecurity.securedEndpoint`)
**Authorization**: Project membership + ManageAnyProject permission (same as credentials/providers)

## Role CRUD Endpoints

### POST /agent-roles

Create a new agent role for the project.

**Request**:
```json
{
  "label": "Architect",
  "default_context": "You are a software architect responsible for system design decisions..."
}
```

| Field | Type | Required | Constraints |
|-------|------|----------|-------------|
| label | string | yes | 1-100 chars, unique within project |
| default_context | string | no | max 5000 chars |

**Response** (201 Created):
```json
{
  "id": "uuid",
  "project_id": "uuid",
  "label": "Architect",
  "default_context": "You are a software architect...",
  "provider_count": 0,
  "created_at": "2026-02-22T10:00:00Z",
  "updated_at": "2026-02-22T10:00:00Z"
}
```

**Errors**:
- 400: `label must not be empty`, `label must not exceed 100 characters`, `default_context must not exceed 5000 characters`
- 409: `Role with label 'X' already exists in this project`
- 404: Project not found or no membership

### GET /agent-roles

List all roles for the project, sorted alphabetically by label.

**Response** (200 OK):
```json
[
  {
    "id": "uuid",
    "project_id": "uuid",
    "label": "Analyst",
    "default_context": null,
    "provider_count": 1,
    "created_at": "2026-02-22T10:00:00Z",
    "updated_at": "2026-02-22T10:00:00Z"
  },
  {
    "id": "uuid",
    "project_id": "uuid",
    "label": "Architect",
    "default_context": "You are a software architect...",
    "provider_count": 2,
    "created_at": "2026-02-22T10:00:00Z",
    "updated_at": "2026-02-22T10:00:00Z"
  }
]
```

### PUT /agent-roles/{role_id}

Update a role's label and/or context.

**Request**:
```json
{
  "label": "Senior Architect",
  "default_context": "Updated context..."
}
```

| Field | Type | Required | Notes |
|-------|------|----------|-------|
| label | string | no | If provided: 1-100 chars, unique within project |
| default_context | string | no | If provided: max 5000 chars. Empty string clears context. |

**Response** (200 OK): Same as POST response body (updated role).

**Errors**:
- 400: Validation errors (same as POST)
- 404: Role not found
- 409: Duplicate label

### DELETE /agent-roles/{role_id}

Delete a role. Blocked if assigned to any provider.

**Response** (204 No Content): Empty body on success.

**Errors**:
- 404: Role not found
- 409: `Role 'Architect' is still assigned to providers: Provider A, Provider B`

## Modified Provider Endpoints

### POST /ai-providers (MODIFIED)

**Request** — new field:
```json
{
  "label": "Claude Opus",
  "credential_id": "uuid",
  "default_model": "claude-opus-4-20250514",
  "role_ids": ["uuid-architect", "uuid-developer"]
}
```

| Field | Type | Required | Notes |
|-------|------|----------|-------|
| role_ids | UUID[] | no | Default: empty list. All IDs must reference existing roles in the same project. |

**Response** (201 Created) — new field:
```json
{
  "id": "uuid",
  "...existing fields...",
  "roles": [
    { "id": "uuid-architect", "label": "Architect" },
    { "id": "uuid-developer", "label": "Developer" }
  ]
}
```

### PUT /ai-providers/{provider_id} (MODIFIED)

**Request** — new field:
```json
{
  "role_ids": ["uuid-architect"]
}
```

| Field | Type | Required | Notes |
|-------|------|----------|-------|
| role_ids | UUID[] | no | `null`/absent = don't change. `[]` = remove all. `[ids]` = replace all. |

**Response** (200 OK): Same as POST response with `roles` field.

### GET /ai-providers (MODIFIED)

**Response** — each provider now includes:
```json
{
  "...existing fields...",
  "roles": [
    { "id": "uuid", "label": "Architect" }
  ]
}
```

## Audit Entries

All mutations create audit entries with action `PROJECT_UPDATED` and detail keys:

| Operation | Detail key | Detail value |
|-----------|-----------|--------------|
| Create role | `agent_role_added` | `{"label": "Architect"}` |
| Update role | `agent_role_updated` | `{"label": "New Label", "id": "uuid"}` |
| Delete role | `agent_role_removed` | `{"label": "Architect"}` |
| Change assignments | `agent_role_assignment_changed` | `{"provider_label": "X", "role_labels": ["A", "B"]}` |
