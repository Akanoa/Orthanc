# Contract: Provider Selector

## New: List Providers for Role

**Endpoint**: `GET /api/v1/projects/{project_id}/agent-roles/{role_id}/providers`

Returns all AI providers linked to a specific role.

### Response: 200 OK

```json
[
  {
    "id": "uuid",
    "label": "Anthropic Prod",
    "provider_type": "anthropic",
    "default_model": "claude-sonnet-4-20250514"
  },
  {
    "id": "uuid",
    "label": "OpenAI Fallback",
    "provider_type": "openai",
    "default_model": "gpt-4o"
  }
]
```

**Fields**:
- `id` (UUID): Provider ID, used as the value in the provider selector
- `label` (String): Human-readable provider name
- `provider_type` (String): Provider type identifier (anthropic, openai, gemini, ollama)
- `default_model` (String): Model name for display context

### Response: 404 Not Found

Role does not exist or does not belong to this project.

### Response: 200 OK (empty array)

Role exists but has no providers linked.

## Modified: Send Message

**Endpoint**: `POST /api/v1/projects/{project_id}/chat/{role_id}/messages`

### New Optional Query Parameter

```
POST /api/v1/projects/{project_id}/chat/{role_id}/messages?provider_id={uuid}
```

**Parameter**: `provider_id` (Option[UUID])
- If provided: routes the request through the specified provider (must be linked to the role)
- If omitted: uses the default provider (first linked, ordered by creation date)

### Error: 400 Bad Request — Provider Not Linked

```json
{
  "error": "Provider is not linked to this role"
}
```

Returned when `provider_id` is provided but does not exist in `project_ai_provider_roles` for the given role.

## Frontend Behavior

### Provider Selector UI

- Appears as a secondary dropdown below the agent selector
- Only visible when the selected role has 2+ providers (`provider_count >= 2`)
- First option is "Default" (no provider_id sent)
- Subsequent options show `label (provider_type)` format, e.g., "Anthropic Prod (anthropic)"
- Selection stored in `localStorage` key: `orthanc_provider_{projectId}_{roleId}`

### Provider Indicator

- When a non-default provider is active, a small label appears below the agent selector showing the provider name
- Helps the user know which provider is handling their messages (FR-012)
