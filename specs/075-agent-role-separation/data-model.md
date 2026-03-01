# Data Model: Agent-Role Separation

## Entity Relationship

```
project_agent_roles (template)
    ├── 1:N → project_agents (instance)
    ├── 1:N → project_agent_role_spawn_permissions (via source/target)
    └── 1:N → project_agent_role_permissions (capabilities)

project_ai_providers
    └── 1:N → project_agents (each agent has exactly one provider)

project_agents
    └── 1:1 → project_conversations (lazy-created on first message)
              └── 1:N → conversation_messages

project_ai_credentials
    └── 1:N → project_ai_providers
```

## Entities

### project_agents (NEW)

| Column | Type | Constraints | Description |
|--------|------|-------------|-------------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Agent instance identifier |
| project_id | UUID | NOT NULL, FK → projects(id) ON DELETE CASCADE | Owning project |
| role_id | UUID | NOT NULL, FK → project_agent_roles(id) ON DELETE CASCADE | Role template |
| provider_id | UUID | NOT NULL, FK → project_ai_providers(id) ON DELETE RESTRICT | AI provider |
| persona_name | VARCHAR(50) | NOT NULL, CHECK (<> '') | Display firstname |
| created_by | UUID | NOT NULL, FK → accounts(id) | Creator account |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Creation timestamp |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Last update timestamp |

**Indexes**:
- `UNIQUE (project_id, persona_name)` — persona names unique per project
- `INDEX (project_id)` — list agents by project
- `INDEX (role_id)` — find agents by role (for cascade checks)
- `INDEX (provider_id)` — find agents by provider (for deletion checks)

### project_agent_roles (MODIFIED)

**Removed columns**:
- `persona_name` — moved to `project_agents`

**Removed constraints**:
- `uq_project_agent_roles_persona_name`
- `chk_persona_name_not_empty`

**Unchanged**: id, project_id, label, default_context, updated_by, created_at, updated_at, uq_project_agent_roles_label

### project_conversations (MODIFIED)

**Changed columns**:
- `role_id` → `agent_id` (UUID, NOT NULL, FK → project_agents(id) ON DELETE CASCADE)

**Changed constraints**:
- `uq_conversation_project_role` → `uq_conversation_project_agent` (project_id, agent_id)

**Unchanged**: id, project_id, created_by, created_at, updated_at

### project_ai_provider_roles (DROPPED)

This join table is replaced by the `project_agents` entity which directly links role + provider.

## Validation Rules

- **Agent persona_name**: 1-50 characters, non-empty, unique per project
- **Agent role_id**: must reference a valid role in the same project
- **Agent provider_id**: must reference a valid provider in the same project
- **Agent deletion**: cascades to conversation and messages
- **Role deletion**: cascades to agents (with UI confirmation), which cascade to conversations
- **Provider deletion**: blocked if any agents reference it (RESTRICT)

## Migration Plan (V030)

1. **Create** `project_agents` table with all columns and constraints
2. **Populate agents** from `project_ai_provider_roles`:
   - For each (role_id, provider_id) pair, create an agent
   - First agent per role gets the role's `persona_name`
   - Additional agents get sequential names from the persona pool
3. **Add** `agent_id` column (nullable) to `project_conversations`
4. **Update** conversations: set `agent_id` from matching agent (same role_id, same project)
5. **Handle orphans**: delete conversations whose role has no agents (no provider was linked)
6. **Make** `agent_id` NOT NULL
7. **Drop** old constraint `uq_conversation_project_role`
8. **Drop** column `role_id` from `project_conversations`
9. **Add** constraint `uq_conversation_project_agent`
10. **Drop** `persona_name`, `uq_project_agent_roles_persona_name`, `chk_persona_name_not_empty` from `project_agent_roles`
11. **Drop** `project_ai_provider_roles` table
