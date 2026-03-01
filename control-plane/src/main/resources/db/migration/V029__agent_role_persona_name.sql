-- Add persona_name column to project_agent_roles for displaying agents
-- as personas with human firstnames (e.g., "Alice (Analyst)").

-- Step 1: Add nullable column
ALTER TABLE project_agent_roles ADD COLUMN persona_name VARCHAR(50);

-- Step 2: Backfill known seed roles with predefined persona names
UPDATE project_agent_roles SET persona_name = 'Alice'  WHERE label = 'Analyst'      AND persona_name IS NULL;
UPDATE project_agent_roles SET persona_name = 'Bruno'  WHERE label = 'Architect'    AND persona_name IS NULL;
UPDATE project_agent_roles SET persona_name = 'Diana'  WHERE label = 'Designer'     AND persona_name IS NULL;
UPDATE project_agent_roles SET persona_name = 'Marcus' WHERE label = 'Merge Master' AND persona_name IS NULL;
UPDATE project_agent_roles SET persona_name = 'Devon'  WHERE label = 'Developer'    AND persona_name IS NULL;

-- Step 3: Backfill any remaining rows (custom roles) with a fallback name
-- Uses the first letter of the label as the persona name (temporary)
UPDATE project_agent_roles SET persona_name = SUBSTRING(label FROM 1 FOR 1) || '_' || SUBSTRING(id::text FROM 1 FOR 4)
WHERE persona_name IS NULL;

-- Step 4: Set NOT NULL constraint
ALTER TABLE project_agent_roles ALTER COLUMN persona_name SET NOT NULL;

-- Step 5: Add CHECK and UNIQUE constraints
ALTER TABLE project_agent_roles ADD CONSTRAINT chk_persona_name_not_empty CHECK (persona_name <> '');
ALTER TABLE project_agent_roles ADD CONSTRAINT uq_project_agent_roles_persona_name UNIQUE (project_id, persona_name);
