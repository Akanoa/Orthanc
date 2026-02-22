# Chat API Contract (Mock)

This document defines the API contract that the chat UI consumes. In this feature, the contract is implemented by a client-side mock layer (`chat-mock.js`). The follow-up backend feature will implement these as real HTTP endpoints and SSE streams.

## Endpoints (Future — mocked in this feature)

### GET /api/v1/projects/{projectId}/chat/{agentRole}/messages

Retrieve conversation history for a project-agent pair.

**Request**:
- Path params: `projectId` (UUID), `agentRole` (string)
- Query params: `limit` (integer, default 50), `before` (message ID for pagination)
- Auth: Session cookie (existing)

**Response 200**:
```json
{
  "messages": [
    {
      "id": "uuid",
      "conversationId": "projectId:agentRole",
      "senderType": "user",
      "senderName": "Noa",
      "content": "Analyze the auth flow",
      "timestamp": "2026-02-22T14:02:00Z",
      "status": "delivered"
    },
    {
      "id": "uuid",
      "conversationId": "projectId:agentRole",
      "senderType": "agent",
      "senderName": "Analyst",
      "content": "Here is my analysis...",
      "timestamp": "2026-02-22T14:05:00Z",
      "status": "delivered"
    }
  ],
  "hasMore": false
}
```

**Error responses**:
- 401: Not authenticated
- 403: Not a member of this project
- 404: Project or agent role not found

---

### POST /api/v1/projects/{projectId}/chat/{agentRole}/messages

Send a message to an agent.

**Request**:
```json
{
  "content": "Can you analyze the authentication flow?"
}
```

- Path params: `projectId` (UUID), `agentRole` (string)
- Auth: Session cookie (existing)

**Response 201**:
```json
{
  "id": "uuid",
  "conversationId": "projectId:agentRole",
  "senderType": "user",
  "senderName": "Noa",
  "content": "Can you analyze the authentication flow?",
  "timestamp": "2026-02-22T14:02:00Z",
  "status": "sent"
}
```

**Validation**:
- `content` must be non-empty (trimmed), max 10,000 characters

**Error responses**:
- 400: Empty or too-long content
- 401: Not authenticated
- 403: Not a member of this project
- 404: Project or agent role not found

---

### GET /api/v1/projects/{projectId}/chat/{agentRole}/stream (SSE)

Server-Sent Events stream for real-time agent responses.

**Request**:
- Path params: `projectId` (UUID), `agentRole` (string)
- Auth: Session cookie (existing)
- Accept: `text/event-stream`

**Event format**:
```
event: message
data: {"id":"uuid","conversationId":"pid:role","senderType":"agent","senderName":"Analyst","content":"...","timestamp":"2026-02-22T14:05:00Z"}

event: system
data: {"id":"uuid","conversationId":"pid:role","senderType":"system","senderName":"System","content":"Agent started processing","timestamp":"2026-02-22T14:02:01Z"}
```

**Connection behavior**:
- Stream stays open indefinitely (long-lived connection)
- Server sends heartbeat comments (`:heartbeat\n\n`) every 30 seconds to keep the connection alive
- Client should reconnect on disconnect (EventSource handles this automatically)
- `Last-Event-ID` header supported for resuming after reconnection

**Error responses**:
- 401: Not authenticated (connection refused)
- 403: Not a member of this project (connection refused)
- 404: Project or agent role not found (connection refused)

---

## Mock Layer Interface

The mock layer (`chat-mock.js`) implements the contract above as in-memory operations:

| Contract endpoint | Mock function | Behavior |
|-------------------|---------------|----------|
| GET .../messages | `getMessages(projectId, agentRole)` | Returns mock conversation history |
| POST .../messages | `sendMessage(projectId, agentRole, content)` | Creates user message, schedules mock agent response after 1-3s delay |
| GET .../stream | `connectStream(projectId, agentRole, callbacks)` | Returns mock EventSource-like object that emits agent messages |

The mock layer includes a set of pre-written agent responses that demonstrate markdown features (code blocks, lists, bold, links) to validate the rendering pipeline.
