-- Spawn permissions: directional role-to-role relationship within a project.
-- Source role is permitted to instantiate agents of the target role.

CREATE TABLE project_agent_role_spawn_permissions (
    source_role_id UUID NOT NULL REFERENCES project_agent_roles(id) ON DELETE CASCADE,
    target_role_id UUID NOT NULL REFERENCES project_agent_roles(id) ON DELETE CASCADE,
    PRIMARY KEY (source_role_id, target_role_id)
);

CREATE INDEX idx_spawn_permissions_target ON project_agent_role_spawn_permissions (target_role_id);
