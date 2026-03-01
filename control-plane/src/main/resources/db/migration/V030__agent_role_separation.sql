-- Agent-Role Separation (feature 075)
-- Separates "agent" (instance with persona name + provider) from "role" (template with label + system prompt + permissions).
-- Follows data-model.md 11-step migration plan.

-- Step 1: CREATE project_agents table
CREATE TABLE project_agents (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    role_id         UUID NOT NULL REFERENCES project_agent_roles(id) ON DELETE CASCADE,
    provider_id     UUID NOT NULL REFERENCES project_ai_providers(id) ON DELETE RESTRICT,
    persona_name    VARCHAR(50) NOT NULL CHECK (persona_name <> ''),
    created_by      UUID NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_project_agents_persona_name UNIQUE (project_id, persona_name)
);

-- Step 2: ADD indexes on project_id, role_id, provider_id
CREATE INDEX idx_project_agents_project_id ON project_agents (project_id);
CREATE INDEX idx_project_agents_role_id ON project_agents (role_id);
CREATE INDEX idx_project_agents_provider_id ON project_agents (provider_id);

-- Step 3: INSERT agents from project_ai_provider_roles JOIN project_agent_roles
-- For the first provider per role, use the role's existing persona_name.
-- For additional providers on the same role, auto-assign sequential names.
-- We use ROW_NUMBER to determine ordering within each role.
INSERT INTO project_agents (project_id, role_id, provider_id, persona_name, created_by)
SELECT
    r.project_id,
    pr.role_id,
    pr.provider_id,
    CASE
        WHEN rn = 1 THEN r.persona_name
        ELSE r.persona_name || '_' || rn::text
    END AS persona_name,
    r.updated_by AS created_by
FROM (
    SELECT
        provider_id,
        role_id,
        ROW_NUMBER() OVER (PARTITION BY role_id ORDER BY provider_id) AS rn
    FROM project_ai_provider_roles
) pr
JOIN project_agent_roles r ON r.id = pr.role_id;

-- Step 4: ADD nullable agent_id column to project_conversations
ALTER TABLE project_conversations ADD COLUMN agent_id UUID;

-- Step 5: UPDATE conversations SET agent_id from matching agent (same role_id, same project)
-- When a role has multiple agents, pick the first one (by created_at) since the conversation
-- originally belonged to the role (not a specific provider).
UPDATE project_conversations c
SET agent_id = (
    SELECT a.id
    FROM project_agents a
    WHERE a.role_id = c.role_id
      AND a.project_id = c.project_id
    ORDER BY a.created_at ASC
    LIMIT 1
);

-- Step 6: DELETE orphaned conversations whose role has no agents (no provider was linked)
DELETE FROM project_conversations WHERE agent_id IS NULL;

-- Step 7: ALTER agent_id SET NOT NULL
ALTER TABLE project_conversations ALTER COLUMN agent_id SET NOT NULL;
ALTER TABLE project_conversations
    ADD CONSTRAINT fk_conversations_agent
    FOREIGN KEY (agent_id) REFERENCES project_agents(id) ON DELETE CASCADE;

-- Step 8: DROP old constraint uq_conversation_project_role
ALTER TABLE project_conversations DROP CONSTRAINT uq_conversation_project_role;

-- Step 9: DROP column role_id from project_conversations, ADD new unique constraint
ALTER TABLE project_conversations DROP COLUMN role_id;
ALTER TABLE project_conversations
    ADD CONSTRAINT uq_conversation_project_agent UNIQUE (project_id, agent_id);

-- Step 10: DROP persona_name and its constraints from project_agent_roles
ALTER TABLE project_agent_roles DROP CONSTRAINT IF EXISTS uq_project_agent_roles_persona_name;
ALTER TABLE project_agent_roles DROP CONSTRAINT IF EXISTS chk_persona_name_not_empty;
ALTER TABLE project_agent_roles DROP COLUMN persona_name;

-- Step 11: DROP TABLE project_ai_provider_roles
DROP TABLE project_ai_provider_roles;
