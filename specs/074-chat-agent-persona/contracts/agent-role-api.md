# Contract: Agent Role API Changes

## Modified: AgentRoleResponse

**Endpoint**: `GET /api/v1/projects/{project_id}/agent-roles`

Added field:

```json
{
  "id": "uuid",
  "project_id": "uuid",
  "label": "Analyst",
  "persona_name": "Alice",
  "default_context": "...",
  "provider_count": 2,
  "spawn_targets": [...],
  "permissions": [...],
  "created_at": "2026-03-01T00:00:00Z",
  "updated_at": "2026-03-01T00:00:00Z"
}
```

**New field**: `persona_name` (String, always present, 1-50 chars)

## Modified: AddAgentRoleRequest

**Endpoint**: `POST /api/v1/projects/{project_id}/agent-roles`

```json
{
  "label": "Custom Role",
  "persona_name": "Sage",
  "default_context": "optional system prompt",
  "spawn_target_ids": [],
  "permission_ids": []
}
```

**New field**: `persona_name` (Option[String])
- If provided: uses the given name (validated for uniqueness within project)
- If omitted: auto-assigns next available name from the predefined pool

## Modified: UpdateAgentRoleRequest

**Endpoint**: `PUT /api/v1/projects/{project_id}/agent-roles/{role_id}`

```json
{
  "label": "Updated Role",
  "persona_name": "Clara"
}
```

**New field**: `persona_name` (Option[String])
- If provided: updates persona name (validated for uniqueness)
- If omitted: keeps existing persona name

## Error Responses

### 409 Conflict — Persona Name Already Taken

```json
{
  "error": "Persona name 'Alice' is already used by role 'Analyst' in this project"
}
```

Returned when attempting to create or update a role with a persona name that already exists within the same project.

### 400 Bad Request — Invalid Persona Name

```json
{
  "error": "Persona name must be between 1 and 50 characters"
}
```
