# Data Model: Agent Chat Spawn

**Feature**: 062-agent-chat-spawn
**Date**: 2026-02-24

## New Tables

### project_conversations

Tracks one active conversation per (project, role) pair.

| Column | Type | Constraints | Description |
|--------|------|-------------|-------------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Conversation identifier |
| project_id | UUID | FK → projects(id) ON DELETE CASCADE, NOT NULL | Parent project |
| role_id | UUID | FK → project_agent_roles(id) ON DELETE CASCADE, NOT NULL | Agent role for this conversation |
| created_by | UUID | FK → accounts(id), NOT NULL | User who started the conversation |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | When conversation was created |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Last message timestamp |

**Constraints**:
- UNIQUE (project_id, role_id) — one active conversation per project-role pair

**Indexes**:
- idx_conversations_project_id ON (project_id)

### conversation_messages

Stores all messages within a conversation (user, agent, and system messages).

| Column | Type | Constraints | Description |
|--------|------|-------------|-------------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Message identifier |
| conversation_id | UUID | FK → project_conversations(id) ON DELETE CASCADE, NOT NULL | Parent conversation |
| sender_type | VARCHAR(10) | NOT NULL, CHECK IN ('user', 'agent', 'system') | Who sent the message |
| sender_name | VARCHAR(100) | NOT NULL | Display name (username or role label) |
| content | TEXT | NOT NULL | Message content (may contain markdown) |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | When message was sent/received |

**Indexes**:
- idx_messages_conversation_id ON (conversation_id)
- idx_messages_conversation_created ON (conversation_id, created_at) — for ordered retrieval

## Flyway Migration: V027__conversations.sql

```sql
-- Conversations: one per (project, role) pair
CREATE TABLE project_conversations (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    role_id         UUID NOT NULL REFERENCES project_agent_roles(id) ON DELETE CASCADE,
    created_by      UUID NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_conversation_project_role UNIQUE (project_id, role_id)
);

CREATE INDEX idx_conversations_project_id ON project_conversations(project_id);

-- Messages within a conversation
CREATE TABLE conversation_messages (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    conversation_id UUID NOT NULL REFERENCES project_conversations(id) ON DELETE CASCADE,
    sender_type     VARCHAR(10) NOT NULL CHECK (sender_type IN ('user', 'agent', 'system')),
    sender_name     VARCHAR(100) NOT NULL,
    content         TEXT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_messages_conversation_id ON conversation_messages(conversation_id);
CREATE INDEX idx_messages_conversation_created ON conversation_messages(conversation_id, created_at);
```

## Entity Relationships

```
projects (existing)
  │
  ├──1:N──→ project_conversations
  │           │
  │           ├──1:N──→ conversation_messages
  │           │
  │           └──N:1──→ project_agent_roles (existing)
  │
  ├──1:N──→ project_agent_roles (existing)
  │           │
  │           └──N:M──→ project_ai_providers (existing, via provider_roles)
  │                       │
  │                       └──N:1──→ project_ai_credentials (existing)
  │
  └──1:N──→ node_registrations (existing)
```

## Scala Domain Models

### ConversationEntity

```scala
final case class ConversationEntity(
    id: UUID,
    projectId: UUID,
    roleId: UUID,
    createdBy: UUID,
    createdAt: Instant,
    updatedAt: Instant
)
```

### MessageEntity

```scala
final case class MessageEntity(
    id: UUID,
    conversationId: UUID,
    senderType: String,   // "user", "agent", "system"
    senderName: String,
    content: String,
    createdAt: Instant
)
```

### API Response Models

```scala
final case class ConversationMessageResponse(
    id: UUID,
    conversation_id: UUID,
    sender_type: String,
    sender_name: String,
    content: String,
    timestamp: Instant
)

final case class MessagesResponse(
    messages: List[ConversationMessageResponse],
    has_more: Boolean
)

final case class SendMessageRequest(
    content: String  // non-empty, max 10,000 chars
)
```

## State Transitions

Conversations are simple — no state machine. They are created on first message and persist indefinitely.

```
No conversation exists
    │
    ▼ (first message sent)
Conversation created + first message persisted
    │
    ▼ (subsequent messages)
Messages appended to conversation
    │
    ▼ (role switch by user)
New conversation created for new role
(old conversation remains accessible)
```

## Query Patterns

| Operation | Query | Used By |
|-----------|-------|---------|
| Get or create conversation | `SELECT ... WHERE project_id = ? AND role_id = ?` then `INSERT ... ON CONFLICT DO NOTHING` | ChatService.sendMessage |
| List messages (paginated) | `SELECT ... WHERE conversation_id = ? AND (? IS NULL OR created_at < (SELECT created_at FROM conversation_messages WHERE id = ?)) ORDER BY created_at ASC LIMIT ?` | ChatEndpoints.getMessages |
| Insert message | `INSERT INTO conversation_messages (...)` | ChatService.persistMessage |
| Update conversation timestamp | `UPDATE project_conversations SET updated_at = now() WHERE id = ?` | ChatService.sendMessage |
| Count messages for history | `SELECT COUNT(*) FROM conversation_messages WHERE conversation_id = ?` | ChatService (for context window management) |
