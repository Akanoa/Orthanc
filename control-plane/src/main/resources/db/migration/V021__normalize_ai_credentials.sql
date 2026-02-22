-- Normalize AI provider credentials into a shared credential entity.
-- Each existing provider gets its own credential (no deduplication — AES-GCM random IV
-- makes encrypted key comparison impossible in SQL).

-- Step 1: Create the credentials table
CREATE TABLE project_ai_credentials (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    label           VARCHAR(100) NOT NULL,
    provider_type   VARCHAR(50) NOT NULL CHECK (provider_type <> ''),
    endpoint_url    VARCHAR(2048) NOT NULL CHECK (endpoint_url <> ''),
    encrypted_api_key BYTEA,
    updated_by      UUID NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_project_ai_credentials_label UNIQUE (project_id, label)
);

CREATE INDEX idx_project_ai_credentials_project_id ON project_ai_credentials (project_id);

-- Step 2: Migrate existing providers — one credential per provider, reusing the provider label
INSERT INTO project_ai_credentials (id, project_id, label, provider_type, endpoint_url, encrypted_api_key, updated_by, created_at, updated_at)
SELECT gen_random_uuid(), project_id, label, provider_type, endpoint_url, encrypted_api_key, updated_by, created_at, updated_at
FROM project_ai_providers;

-- Step 3: Add credential_id column (nullable initially)
ALTER TABLE project_ai_providers ADD COLUMN credential_id UUID;

-- Step 4: Link each provider to its migrated credential (matched by project_id + label)
UPDATE project_ai_providers p
SET credential_id = c.id
FROM project_ai_credentials c
WHERE p.project_id = c.project_id AND p.label = c.label;

-- Step 5: Make credential_id NOT NULL
ALTER TABLE project_ai_providers ALTER COLUMN credential_id SET NOT NULL;

-- Step 6: Add foreign key constraint
ALTER TABLE project_ai_providers
    ADD CONSTRAINT fk_project_ai_providers_credential
    FOREIGN KEY (credential_id) REFERENCES project_ai_credentials(id);

-- Step 7: Add index on credential_id for JOIN and deletion checks
CREATE INDEX idx_project_ai_providers_credential_id ON project_ai_providers (credential_id);

-- Step 8: Drop columns that moved to credentials
ALTER TABLE project_ai_providers DROP COLUMN provider_type;
ALTER TABLE project_ai_providers DROP COLUMN endpoint_url;
ALTER TABLE project_ai_providers DROP COLUMN encrypted_api_key;
