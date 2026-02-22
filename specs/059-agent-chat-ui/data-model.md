# Data Model: Agent Chat UI

This data model describes the client-side entities used by the chat UI. No database tables are added in this feature — all state is in-memory (mock layer) or will be persisted by the backend in a follow-up feature.

## Entities

### Message

A single communication unit within a conversation.

| Field | Type | Description |
|-------|------|-------------|
| id | string (UUID) | Unique message identifier |
| conversationId | string | Parent conversation identifier |
| senderType | enum | `"user"`, `"agent"`, or `"system"` |
| senderName | string | Display name (e.g., "You", "Analyst", "System") |
| content | string | Message text (plain text for user messages, markdown for agent messages) |
| timestamp | ISO 8601 string | When the message was created |
| status | enum | `"sent"`, `"delivered"`, `"error"` (user messages only) |

**Validation rules**:
- `content` must be non-empty (trimmed) for user and agent messages
- `content` max length: 10,000 characters
- `senderType` must be one of the three enum values
- `timestamp` must be a valid ISO 8601 date string

### Conversation

A thread of messages between a user and an agent within a project.

| Field | Type | Description |
|-------|------|-------------|
| id | string | Unique conversation identifier (derived from projectId + agentRole) |
| projectId | string (UUID) | The project this conversation belongs to |
| agentRole | string | The agent role (e.g., "analyst", "architect") |
| messages | Message[] | Ordered list of messages (oldest first) |
| createdAt | ISO 8601 string | When the conversation was started |

**Derivation**: `id = projectId + ":" + agentRole` (one conversation per agent role per project).

### ConnectionState

The state of the real-time SSE stream.

| Value | Description |
|-------|-------------|
| `"connecting"` | Initial connection attempt or reconnection in progress |
| `"connected"` | SSE stream is open and receiving events |
| `"disconnected"` | Connection lost; will auto-reconnect |
| `"closed"` | Explicitly closed (user navigated away) |

**State transitions**:

```
                  ┌──────────────────────────┐
                  │                          │
                  v                          │
    ┌────────────────┐     success    ┌─────────────┐
    │  connecting    │──────────────>│  connected   │
    └────────────────┘               └─────────────┘
           ^                               │
           │                               │ error/timeout
           │ auto-retry                    v
           │                        ┌──────────────┐
           └────────────────────────│ disconnected │
                                    └──────────────┘
                                           │
                                           │ user navigates away
                                           v
                                    ┌──────────────┐
                                    │   closed     │
                                    └──────────────┘
```

## SSE Event Format

The mock layer (and future backend) emits events in this format:

### `message` event

```json
{
  "id": "msg-uuid",
  "conversationId": "project-uuid:analyst",
  "senderType": "agent",
  "senderName": "Analyst",
  "content": "Here is my analysis...",
  "timestamp": "2026-02-22T14:05:00Z"
}
```

### `system` event

```json
{
  "id": "sys-uuid",
  "conversationId": "project-uuid:analyst",
  "senderType": "system",
  "senderName": "System",
  "content": "Connection established",
  "timestamp": "2026-02-22T14:00:00Z"
}
```

### `error` event

Sent when the stream encounters an error. The client transitions to `disconnected` state.

## Mock Data Store Interface

The mock layer (`chat-mock.js`) exposes these functions:

```
getConversation(projectId, agentRole) → Conversation | null
getMessages(projectId, agentRole) → Message[]
sendMessage(projectId, agentRole, content) → Message
connectStream(projectId, agentRole, onMessage, onError, onOpen) → { close() }
```

These mirror the future API contract. When the backend is implemented, `chat-mock.js` will be replaced with real API calls in `api.js` and a real `EventSource` connection.
