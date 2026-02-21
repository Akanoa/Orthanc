-- AI provider configurations with encrypted API keys
CREATE TABLE project_ai_providers (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    label           VARCHAR(100) NOT NULL,
    provider_type   VARCHAR(50) NOT NULL CHECK (provider_type <> ''),
    endpoint_url    VARCHAR(2048) NOT NULL CHECK (endpoint_url <> ''),
    encrypted_api_key BYTEA,
    default_model   VARCHAR(255),
    updated_by      UUID NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_project_ai_providers_label UNIQUE (project_id, label)
);

CREATE INDEX idx_project_ai_providers_project_id ON project_ai_providers (project_id);
