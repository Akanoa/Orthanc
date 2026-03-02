# Research: Agent-Role Separation

## Decision 1: Protobuf Impact Scope

**Decision**: No changes to `.proto` files. Only Scala control-plane code changes.

**Rationale**: The chat proto (`uruk_chat.proto`) does not reference `role_id` — `ChatTaskAssignment` carries `provider_type`, `endpoint_url`, `model`, `system_prompt`, `messages`, and `capability_whitelist`. The node agent receives a fully-resolved task payload; it doesn't know about roles or agents. The broader task protos (`uruk_task.proto`, `uruk_execution.proto`, `uruk_observability.proto`) use `role` as a string label (e.g., "architect"), not a UUID reference — these are for future features (007-human-workflow-interaction) and should not be modified prematurely.

FR-021/FR-022 are satisfied by replacing `roleId` with `agentId` throughout the Scala control-plane layer (ChatNodeManager, ChatStreamManager, ChatExecutionServiceImpl, ChatService, ChatEndpoints).

**Alternatives considered**: Adding `agent_id` field to `ChatTaskAssignment` for traceability — deferred since the node doesn't need it and the task_id already provides full traceability back to the agent via `ActiveTask`.

## Decision 2: Migration Strategy for Existing Data

**Decision**: Single Flyway migration (V030) that creates the `project_agents` table, migrates existing role-provider links into agents, updates conversations, removes `persona_name` from roles, and drops the `project_ai_provider_roles` join table.

**Rationale**: All changes are tightly coupled — partial migration would leave the schema in an inconsistent state. A single transactional migration ensures atomicity.

**Migration logic**:
1. Create `project_agents` table
2. For each row in `project_ai_provider_roles`: create an agent using the role's `persona_name` for the first provider, auto-assign sequential names for additional providers
3. Update `project_conversations.role_id` → `project_conversations.agent_id` by matching role
4. Drop orphaned conversations (roles with no providers that somehow have conversations)
5. Remove `persona_name` column from `project_agent_roles`
6. Drop `project_ai_provider_roles` join table

**Alternatives considered**: Two-step migration (create table + migrate data separately) — rejected because the intermediate state would have both role-based and agent-based conversations.

## Decision 3: Agent-Provider Deletion Constraint

**Decision**: `ON DELETE RESTRICT` on `project_agents.provider_id` FK. Provider deletion is blocked if agents reference it (FR-016).

**Rationale**: Currently, provider deletion cascades through the join table silently. With agents owning conversations, cascade-deleting a provider would silently destroy agent instances and chat history. The user must explicitly handle dependencies.

**Alternatives considered**: `ON DELETE CASCADE` — rejected because it would silently destroy agents and conversations without user awareness.

## Decision 4: Role Deletion Cascade

**Decision**: `ON DELETE CASCADE` on `project_agents.role_id` FK. Role deletion cascades to agents (which cascade to conversations). The confirmation dialog is handled in the UI/service layer (FR-015).

**Rationale**: The user chose cascade-with-confirmation. The database cascade ensures referential integrity; the service layer provides the UX confirmation gate.

**Alternatives considered**: `ON DELETE RESTRICT` with manual cleanup — rejected because the user explicitly chose cascade behavior.

## Decision 5: SSE Stream Keying

**Decision**: Change `ChatStreamManager` subscriber key from `(projectId, roleId)` to `(projectId, agentId)`.

**Rationale**: Each agent has its own conversation and should have its own SSE stream. Two agents sharing the same role must have independent event streams.

## Decision 6: Conversation Uniqueness

**Decision**: Unique constraint `(project_id, agent_id)` — one conversation per agent.

**Rationale**: Matches the current 1:1 model (was 1:1 per role, now 1:1 per agent). Conversations are lazy-created on first message, same as current behavior.

## Decision 7: Role Seed Changes

**Decision**: Remove `personaName` from `RoleSeedDefinitions`. Seeded roles are templates only — no agents are auto-created (FR-019).

**Rationale**: The user explicitly decided agents are user-created. The persona name pool remains for agent auto-naming but is no longer used during role seeding.

## Decision 8: API URL Structure

**Decision**: New agent endpoints at `/api/v1/projects/{projectId}/agents/...`. Chat endpoints change from `/chat/{roleId}/messages` to `/chat/{agentId}/messages`.

**Rationale**: Clean URL separation. Agents are a new first-class entity deserving their own resource path. Chat endpoints naturally key on agent instead of role.
