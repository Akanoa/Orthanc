# Data Model: Node-Agent AI Chat Execution

## Existing Entities (Unchanged)

### project_conversations
One conversation per (project, role) pair. No schema changes.

### conversation_messages
Messages within a conversation. No schema changes — messages are still persisted by the control plane regardless of execution path.

### node_registrations
Enrolled nodes with heartbeat tracking. No schema changes — the chat channel registration is in-memory only.

## New Entities (Transient / In-Memory)

### ChatTask (transient)
Represents a chat task assigned to a node agent. Lives only in memory during execution.

| Field          | Type         | Description                                          |
| -------------- | ------------ | ---------------------------------------------------- |
| task_id        | UUID         | Unique identifier for this chat execution            |
| conversation_id| UUID         | Conversation this task belongs to                    |
| project_id     | UUID         | Project context                                      |
| role_id        | UUID         | Agent role being chatted with                        |
| node_id        | UUID         | Node agent assigned to execute                       |
| provider_type  | String       | AI provider type (anthropic, openai, etc.)           |
| endpoint_url   | String       | AI provider endpoint URL                             |
| api_key        | String       | Decrypted API key (transient, never persisted)       |
| model          | String       | Model identifier                                     |
| system_prompt  | String       | Role's system prompt                                 |
| messages       | List[Msg]    | Conversation history (up to 100 messages)            |
| assigned_at    | Timestamp    | When the task was assigned                           |

**Lifecycle**: Created → Streaming → Completed/Failed → Discarded

### ConnectedNode (transient)
Tracks a node agent's active chat channel stream. Lives in memory on the control plane.

| Field          | Type         | Description                                          |
| -------------- | ------------ | ---------------------------------------------------- |
| node_id        | UUID         | Node agent identifier                                |
| project_id     | UUID         | Project this channel is for                          |
| connected_at   | Timestamp    | When the channel was established                     |
| outgoing_queue | StreamQueue  | Queue to push task assignments to this node          |

**Lifecycle**: Registered on stream open → Removed on stream close/disconnect

## State Transitions

### ChatTask Lifecycle
```
Created ──→ Streaming ──→ Completed
                │
                └──→ Failed (timeout, node disconnect, AI provider error)
```

### ConnectedNode Lifecycle
```
Connected ──→ Active (receiving tasks) ──→ Disconnected
                                               │
                                               └──→ Reconnecting (node retries)
```

## No Schema Migrations Required
All new entities are transient and in-memory. The existing PostgreSQL schema (V027) is sufficient.
