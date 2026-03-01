# Data Model: Chat Agent Personas

## Entity Changes

### Modified Entity: AgentRole

**Table**: `project_agent_roles`

| Column | Type | Constraints | Change |
|--------|------|-------------|--------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Existing |
| project_id | UUID | FK → projects(id), NOT NULL | Existing |
| label | VARCHAR(100) | NOT NULL, CHECK (label <> ''), UNIQUE(project_id, label) | Existing |
| **persona_name** | **VARCHAR(50)** | **NOT NULL, CHECK (persona_name <> ''), UNIQUE(project_id, persona_name)** | **NEW** |
| default_context | TEXT | CHECK (char_length ≤ 5000) | Existing |
| updated_by | UUID | FK → accounts(id), NOT NULL | Existing |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Existing |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Existing |

**New constraint**: `UNIQUE (project_id, persona_name)` — ensures no two roles in the same project share a persona firstname.

### Existing Entity: ConversationMessage (no schema change)

**Table**: `conversation_messages`

| Column | Type | Notes |
|--------|------|-------|
| sender_name | VARCHAR(100) | Now stores "Firstname (Role)" format for agent messages. No schema change — column already supports this. |

### Migration: V029

**Purpose**: Add `persona_name` column to `project_agent_roles` and backfill existing rows with default persona names.

**Steps**:
1. Add `persona_name VARCHAR(50)` column (nullable initially for backfill)
2. Backfill existing rows with predefined persona names based on role label:
   - 'Analyst' → 'Alice'
   - 'Architect' → 'Bruno'
   - 'Designer' → 'Diana'
   - 'Merge Master' → 'Marcus'
   - 'Developer' → 'Devon'
   - Any other label → first unused name from pool
3. Set column to NOT NULL
4. Add CHECK constraint (persona_name <> '')
5. Add UNIQUE constraint (project_id, persona_name)

## Predefined Persona Name Pool

```
Alice, Bruno, Clara, Devon, Elena,
Finn, Grace, Hugo, Iris, Jules,
Kai, Luna, Max, Nora, Oscar,
Priya, Quinn, Rio, Sage, Tara,
Uri, Vera, Wren, Xena, Yuki, Zara
```

26 names (A-Z), one per starting letter. Gender-diverse, internationally recognizable.

## Relationships

```
project_agent_roles (persona_name added)
  ├── 1:N → project_ai_provider_roles → project_ai_providers
  ├── 1:N → project_agent_role_spawn_permissions
  ├── 1:N → project_agent_role_permissions
  └── 1:N → project_conversations → conversation_messages
```

No new relationships — persona_name is a scalar column on the existing entity.

## State Transitions

No state machine changes. Persona name lifecycle is simple:
1. **Assigned** on role creation (auto from pool or user-provided)
2. **Updated** when user edits the role (validated for uniqueness)
3. **Deleted** when role is deleted (CASCADE from project deletion)
