-- Agent roles scoped to a project.
-- Each role defines an agent persona (label + optional context) that can be assigned to AI providers.

CREATE TABLE project_agent_roles (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    label           VARCHAR(100) NOT NULL CHECK (label <> ''),
    default_context TEXT CHECK (char_length(default_context) <= 5000),
    updated_by      UUID NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_project_agent_roles_label UNIQUE (project_id, label)
);

CREATE INDEX idx_project_agent_roles_project_id ON project_agent_roles (project_id);

-- Many-to-many join: AI provider <-> agent role.
-- CASCADE on provider deletion (FR-010), RESTRICT on role deletion (FR-005 checked in service layer).
CREATE TABLE project_ai_provider_roles (
    provider_id UUID NOT NULL REFERENCES project_ai_providers(id) ON DELETE CASCADE,
    role_id     UUID NOT NULL REFERENCES project_agent_roles(id) ON DELETE RESTRICT,
    PRIMARY KEY (provider_id, role_id)
);

CREATE INDEX idx_provider_roles_role_id ON project_ai_provider_roles (role_id);
