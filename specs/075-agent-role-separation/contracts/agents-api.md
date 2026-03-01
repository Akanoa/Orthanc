# Agent API Contracts

## Base Path: `/api/v1/projects/{projectId}/agents`

All endpoints require session cookie authentication. User must have access to the project.

---

### POST /agents — Create Agent

**Request Body**:
```json
{
  "role_id": "uuid",
  "provider_id": "uuid",
  "persona_name": "string (optional, 1-50 chars)"
}
```

**Response 201**:
```json
{
  "id": "uuid",
  "project_id": "uuid",
  "role_id": "uuid",
  "role_label": "string",
  "provider_id": "uuid",
  "provider_label": "string",
  "persona_name": "string",
  "created_at": "ISO8601",
  "updated_at": "ISO8601"
}
```

**Error Responses**:
- 400: Invalid persona name (empty, >50 chars), missing role_id or provider_id
- 404: Project, role, or provider not found
- 409: Persona name already in use in this project

---

### GET /agents — List Agents

**Response 200**:
```json
[
  {
    "id": "uuid",
    "project_id": "uuid",
    "role_id": "uuid",
    "role_label": "string",
    "provider_id": "uuid",
    "provider_label": "string",
    "persona_name": "string",
    "created_at": "ISO8601",
    "updated_at": "ISO8601"
  }
]
```

---

### PUT /agents/{agentId} — Update Agent

Only persona_name is editable.

**Request Body**:
```json
{
  "persona_name": "string (1-50 chars)"
}
```

**Response 200**: Same as create response with updated fields.

**Error Responses**:
- 400: Invalid persona name
- 404: Agent not found
- 409: Persona name already in use

---

### DELETE /agents/{agentId} — Delete Agent

Deletes the agent and its conversation (cascade).

**Response 204**: No content.

**Error Responses**:
- 404: Agent not found

---

## Modified Endpoints

### POST /chat/{agentId}/messages — Send Message (was /chat/{roleId}/messages)

URL parameter changes from `roleId` to `agentId`. The `provider_id` query parameter is removed (provider is resolved from the agent).

**Request Body**: unchanged
```json
{
  "content": "string"
}
```

**Response 201**: unchanged (ConversationMessageResponse)

---

### GET /chat/{agentId}/messages — Get Messages (was /chat/{roleId}/messages)

URL parameter changes from `roleId` to `agentId`.

**Query Parameters**: unchanged (`limit`, `before_id`)

**Response 200**: unchanged (MessagesResponse)

---

### GET /chat/{agentId}/events — SSE Stream (was /chat/{roleId}/events)

URL parameter changes from `roleId` to `agentId`.

Events: unchanged (token, message, chat_error)

---

## Role Deletion Enhancement

### DELETE /agent-roles/{roleId}

When the role has dependent agents, the current behavior (409 reject) changes to: returns the list of dependent agents so the frontend can show a confirmation dialog. On re-request with confirmation, cascades.

**New behavior with agents**:

**Response 200 (has dependents, needs confirmation)**:
```json
{
  "has_dependents": true,
  "agents": [
    {
      "id": "uuid",
      "persona_name": "string",
      "has_conversation": true
    }
  ],
  "message": "This role has 2 agents. Deleting it will also delete all agents and their conversations."
}
```

**Request with confirmation** (re-send with query param):
`DELETE /agent-roles/{roleId}?confirm=true`

**Response 204**: Role and all dependents deleted.

---

## Provider Deletion Enhancement

### DELETE /ai-providers/{providerId}

**Response 409 (has dependent agents)**:
```json
{
  "error": "Cannot delete provider 'Anthropic': used by agents Alice (Analyst), Bruno (Architect)"
}
```
