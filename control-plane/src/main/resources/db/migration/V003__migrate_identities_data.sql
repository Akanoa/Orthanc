-- Migrate data from PoC 'identities' table into 'accounts' + 'credentials'.
-- Each identity becomes one account with one credential.
-- Reuses identity.id as account.id to preserve foreign key references.

INSERT INTO accounts (id, user_handle, is_active, created_at)
SELECT id, user_handle, true, created_at
FROM identities;

INSERT INTO credentials (id, account_id, credential_id, public_key_cose, sign_count,
                         nickname, is_discoverable, created_at)
SELECT gen_random_uuid(), id, credential_id, public_key_cose, sign_count,
       NULL, is_discoverable, created_at
FROM identities;
