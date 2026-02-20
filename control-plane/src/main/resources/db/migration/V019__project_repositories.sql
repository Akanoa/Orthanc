-- Project git repository registrations with encrypted credentials
CREATE TABLE project_repositories (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    label           VARCHAR(100) NOT NULL,
    repository_url  VARCHAR(2048) NOT NULL,
    credential_type VARCHAR(10) NOT NULL CHECK (credential_type IN ('HTTPS', 'SSH')),
    encrypted_username    BYTEA,
    encrypted_token       BYTEA,
    encrypted_private_key BYTEA,
    encrypted_passphrase  BYTEA,
    updated_by      UUID NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_project_repositories_label UNIQUE (project_id, label),
    CONSTRAINT chk_https_credentials CHECK (
        credential_type != 'HTTPS' OR (encrypted_username IS NOT NULL AND encrypted_token IS NOT NULL)
    ),
    CONSTRAINT chk_ssh_credentials CHECK (
        credential_type != 'SSH' OR encrypted_private_key IS NOT NULL
    )
);

CREATE INDEX idx_project_repositories_project_id ON project_repositories (project_id);

-- Application-level key-value settings (encryption key fingerprint, etc.)
CREATE TABLE system_settings (
    key        VARCHAR(100) PRIMARY KEY,
    value      VARCHAR(1000) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
