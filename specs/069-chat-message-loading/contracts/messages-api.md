# API Contract: Chat Messages Endpoint

**Feature**: 069-chat-message-loading
**Date**: 2026-02-28
**Status**: Existing endpoint — behavior change only (no breaking changes)

## GET /api/v1/projects/{projectId}/chat/{roleId}/messages

### Description

Returns paginated messages for a conversation. **Behavior change**: now returns the most recent messages by default (previously returned the oldest).

### Parameters

| Parameter   | Location | Type          | Required | Default | Description                                    |
|-------------|----------|---------------|----------|---------|------------------------------------------------|
| projectId   | path     | UUID          | yes      | —       | Project identifier                             |
| roleId      | path     | UUID          | yes      | —       | Agent role identifier                          |
| limit       | query    | integer       | no       | 50      | Max messages to return (capped at 200)         |
| before      | query    | UUID          | no       | —       | Cursor: return messages older than this message |

### Response (200 OK)

```json
{
  "messages": [
    {
      "id": "uuid",
      "sender_type": "user | agent | system",
      "sender_name": "string",
      "content": "string",
      "timestamp": "ISO8601"
    }
  ],
  "has_more": true
}
```

**Ordering**: Messages are always returned in chronological order (`created_at ASC`), regardless of internal query direction.

### Behavior

| Scenario                  | Before (bug)                        | After (fix)                          |
|---------------------------|-------------------------------------|--------------------------------------|
| No `before` param         | Returns 50 **oldest** messages      | Returns 50 **newest** messages       |
| With `before` param       | Returns messages before cursor (ASC order, oldest first within page) | Returns messages before cursor (ASC order, newest-within-page first) |
| `has_more` = true         | More messages exist **after** the returned set | More **older** messages exist before the returned set |
| `has_more` = false        | All messages returned               | All older messages have been loaded  |

### Pagination Flow

1. **Initial load**: `GET /messages` → receives 50 newest messages + `has_more`
2. **Load older**: `GET /messages?before={oldest-message-id}` → receives next 50 older messages + `has_more`
3. **Repeat** step 2 until `has_more` is `false`

### Error Responses

No changes to error responses. Existing behavior preserved:
- 401: Unauthenticated
- 404: Project or role not found
- 200 with empty messages array: Conversation has no messages

### Security

No changes. Endpoint requires session authentication (existing behavior).

### Backward Compatibility

This is a **behavioral** change, not a schema change:
- The response structure is unchanged
- Query parameters are unchanged
- The only difference is which messages are returned when no `before` cursor is provided
- Existing clients that don't use pagination will now see the most recent messages instead of the oldest — this is the desired fix
