# Chat API Contract

**Feature**: 062-agent-chat-spawn
**Date**: 2026-02-24
**Base path**: `/api/v1/projects/{projectId}/chat/{roleId}`

All endpoints require session cookie authentication. All endpoints verify project membership.

---

## GET /api/v1/projects/{projectId}/chat/{roleId}/messages

Retrieve conversation history for a project-role pair.

**Path Parameters**:
| Name | Type | Description |
|------|------|-------------|
| projectId | UUID | Project identifier |
| roleId | UUID | Agent role identifier |

**Query Parameters**:
| Name | Type | Default | Description |
|------|------|---------|-------------|
| limit | integer | 50 | Max messages to return (1-200) |
| before | UUID | (none) | Message ID for cursor-based pagination (return messages before this) |

**Response 200**:
```json
{
  "messages": [
    {
      "id": "550e8400-e29b-41d4-a716-446655440000",
      "conversation_id": "660e8400-e29b-41d4-a716-446655440000",
      "sender_type": "user",
      "sender_name": "Noa",
      "content": "Analyze the authentication flow",
      "timestamp": "2026-02-24T14:02:00Z"
    },
    {
      "id": "550e8400-e29b-41d4-a716-446655440001",
      "conversation_id": "660e8400-e29b-41d4-a716-446655440000",
      "sender_type": "agent",
      "sender_name": "Analyst",
      "content": "Here is my analysis of the authentication flow...",
      "timestamp": "2026-02-24T14:02:15Z"
    }
  ],
  "has_more": false
}
```

**Error Responses**:
| Status | Body | Condition |
|--------|------|-----------|
| 401 | `{"status":401,"error":"Unauthorized","message":"..."}` | No valid session |
| 404 | `{"status":404,"error":"Not Found","message":"..."}` | Project or role not found, or not a member |

**Notes**:
- Messages are returned in chronological order (oldest first)
- If no conversation exists for the (project, role) pair, returns `{"messages": [], "has_more": false}`
- Uses existing `ErrorResponse` model for error bodies

---

## POST /api/v1/projects/{projectId}/chat/{roleId}/messages

Send a message to an agent. The message is persisted, and the AI provider is called asynchronously. The response is delivered via the SSE stream.

**Path Parameters**:
| Name | Type | Description |
|------|------|-------------|
| projectId | UUID | Project identifier |
| roleId | UUID | Agent role identifier |

**Request Body**:
```json
{
  "content": "Can you analyze the authentication flow?"
}
```

**Validation**:
| Field | Rule |
|-------|------|
| content | Required, non-empty after trim, max 10,000 characters |

**Response 201**:
```json
{
  "id": "550e8400-e29b-41d4-a716-446655440002",
  "conversation_id": "660e8400-e29b-41d4-a716-446655440000",
  "sender_type": "user",
  "sender_name": "Noa",
  "content": "Can you analyze the authentication flow?",
  "timestamp": "2026-02-24T14:10:00Z"
}
```

**Error Responses**:
| Status | Body | Condition |
|--------|------|-----------|
| 400 | `{"status":400,"error":"Bad Request","message":"..."}` | Empty content, content too long |
| 401 | `{"status":401,"error":"Unauthorized","message":"..."}` | No valid session |
| 404 | `{"status":404,"error":"Not Found","message":"..."}` | Project, role, or provider not found |
| 409 | `{"status":409,"error":"Conflict","message":"..."}` | Agent is already processing a message |
| 503 | `{"status":503,"error":"Service Unavailable","message":"..."}` | No ACTIVE nodes enrolled |

**Side Effects**:
1. Creates conversation if none exists for (project, role)
2. Persists user message
3. Triggers async AI provider call with streaming
4. Updates conversation `updated_at` timestamp

**AI Provider Resolution**:
1. Look up providers linked to the role via `project_ai_provider_roles`
2. Select the first provider (ordered by creation date)
3. Fetch the provider's credential (decrypt API key)
4. If no provider linked to role: return 404 with "No AI provider configured for this role"

---

## GET /api/v1/projects/{projectId}/chat/{roleId}/stream

Server-Sent Events stream for real-time agent responses.

**Path Parameters**:
| Name | Type | Description |
|------|------|-------------|
| projectId | UUID | Project identifier |
| roleId | UUID | Agent role identifier |

**Request Headers**:
| Header | Value | Description |
|--------|-------|-------------|
| Accept | text/event-stream | Required for SSE |
| Cookie | orthanc_session=... | Session authentication |

**Response**: `text/event-stream` (long-lived connection)

### Event Types

**token** — Streaming token from AI provider:
```
event: token
data: {"text":"partial response text"}

```

**message** — Complete agent message (sent after streaming finishes):
```
event: message
data: {"id":"uuid","conversation_id":"uuid","sender_type":"agent","sender_name":"Analyst","content":"full response...","timestamp":"2026-02-24T14:02:15Z"}

```

**chat_error** — Error from AI provider or system (named `chat_error` to avoid collision with native EventSource `error` event):
```
event: chat_error
data: {"error":"AI provider returned 401: Invalid API key","retryable":true}

```

**Heartbeat** (comment, not an event):
```
:heartbeat

```

### Connection Behavior
- Stream stays open indefinitely
- Heartbeat comments sent every 30 seconds
- Client should use `EventSource` (automatic reconnection on disconnect)
- On initial connect: no message replay (use GET /messages for history)
- Multiple browser tabs can connect to the same stream (all receive events)

**Error Responses** (connection refused):
| Status | Condition |
|--------|-----------|
| 401 | No valid session |
| 404 | Project or role not found, or not a member |

---

## OpenAPI Tags

All endpoints are tagged as `"Chat"` in the OpenAPI specification.

## Tapir vs Raw Route Split

| Endpoint | Implementation | Reason |
|----------|---------------|--------|
| GET /messages | Tapir | Standard REST, JSON response |
| POST /messages | Tapir | Standard REST, JSON request/response |
| GET /stream | Raw Pekko HTTP | Tapir doesn't support SSE streaming responses |

The raw SSE route is composed into the main route tree via `concat()`, same as the gRPC handler composition pattern in `Main.scala`.

---

## Wire Format Compatibility

The response format is designed to be compatible with the existing frontend `appendMessage()` function:

| Frontend field | API field | Notes |
|----------------|-----------|-------|
| msg.id | id | UUID string |
| msg.conversationId | conversation_id | UUID string |
| msg.senderType | sender_type | "user", "agent", "system" |
| msg.senderName | sender_name | Username or role label |
| msg.content | content | Plain text or markdown |
| msg.timestamp | timestamp | ISO 8601 |
| msg.status | (removed) | Mock-only field, not needed with real persistence |
