-- Temporary PoC table. Will be replaced by a proper identity model
-- designed in a dedicated ADR (Tenant/User/Role/Credential).
CREATE TABLE identities (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    credential_id    BYTEA        NOT NULL UNIQUE,
    public_key_cose  BYTEA        NOT NULL,
    sign_count       BIGINT       NOT NULL DEFAULT 0,
    user_handle      BYTEA        NOT NULL UNIQUE,
    display_name     VARCHAR(255) NOT NULL,
    is_discoverable  BOOLEAN      NOT NULL DEFAULT true,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
