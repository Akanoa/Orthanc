# Data Model: Chat Message Loading & Pagination

**Feature**: 069-chat-message-loading
**Date**: 2026-02-28

## Existing Entities (No Changes)

### conversation_messages

No schema changes. The existing table and indexes are sufficient.

| Column          | Type         | Notes                            |
|-----------------|--------------|----------------------------------|
| id              | UUID (PK)    | Auto-generated                   |
| conversation_id | UUID (FK)    | References project_conversations |
| sender_type     | TEXT         | 'user', 'agent', or 'system'    |
| sender_name     | TEXT         | Display name of sender           |
| content         | TEXT         | Message content                  |
| created_at      | TIMESTAMPTZ  | Server-generated timestamp       |

**Indexes** (existing, no changes):
- `idx_conversation_messages_conv_id` on `(conversation_id)`
- `idx_conversation_messages_conv_created` on `(conversation_id, created_at)` — supports both ASC and DESC scans via B-tree reverse traversal

## Query Changes

### Before (current behavior)

```sql
-- Initial load: returns 50 OLDEST messages
SELECT id, conversation_id, sender_type, sender_name, content, created_at
FROM conversation_messages
WHERE conversation_id = ?
ORDER BY created_at ASC
LIMIT 51  -- limit+1 for has_more detection
```

### After (new behavior)

```sql
-- Initial load: returns 50 NEWEST messages (in chronological order after .reverse)
SELECT id, conversation_id, sender_type, sender_name, content, created_at
FROM conversation_messages
WHERE conversation_id = ?
ORDER BY created_at DESC
LIMIT 51  -- limit+1 for has_more detection

-- Load older (with cursor): returns 50 messages BEFORE cursor (in chronological order after .reverse)
SELECT id, conversation_id, sender_type, sender_name, content, created_at
FROM conversation_messages
WHERE conversation_id = ?
  AND created_at < (SELECT created_at FROM conversation_messages WHERE id = ?)
ORDER BY created_at DESC
LIMIT 51
```

Both queries return results in DESC order. The Scala service layer reverses them to ASC for the API response, maintaining chronological display order.

## Frontend State Model

New state tracked in the chat view (in-memory, not persisted):

| State Variable   | Type    | Initial Value | Purpose                                      |
|------------------|---------|---------------|----------------------------------------------|
| hasMore          | Boolean | false         | Whether older messages exist (from API response) |
| isLoadingMore    | Boolean | false         | Guard against duplicate pagination requests  |
| oldestMessageId  | String  | null          | UUID of oldest displayed message (cursor for next page) |
