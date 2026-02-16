-- Split the PoC 'identities' table into proper Account + Credential (1:N).
-- Accounts have no display_name (display names are per-membership).

CREATE TABLE accounts (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_handle BYTEA        NOT NULL UNIQUE,
    is_active   BOOLEAN      NOT NULL DEFAULT true,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_accounts_user_handle ON accounts (user_handle);

CREATE TABLE credentials (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id      UUID         NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    credential_id   BYTEA        NOT NULL UNIQUE,
    public_key_cose BYTEA        NOT NULL,
    sign_count      BIGINT       NOT NULL DEFAULT 0,
    nickname        VARCHAR(100),
    is_discoverable BOOLEAN      NOT NULL DEFAULT true,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_used_at    TIMESTAMPTZ
);

CREATE INDEX idx_credentials_account_id   ON credentials (account_id);
CREATE INDEX idx_credentials_credential_id ON credentials (credential_id);
