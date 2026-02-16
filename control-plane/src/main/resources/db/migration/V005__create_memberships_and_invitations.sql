-- V005: Create tenant_memberships and invitations tables
-- Part of 023-account-tenancy-rbac (US1/US2)

CREATE TABLE tenant_memberships (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id      UUID         NOT NULL REFERENCES accounts(id),
    tenant_id       UUID         NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    role            VARCHAR(20)  NOT NULL CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER', 'VIEWER')),
    display_name    VARCHAR(255),
    joined_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    role_changed_at TIMESTAMPTZ,
    UNIQUE (account_id, tenant_id)
);

CREATE INDEX idx_memberships_tenant_id ON tenant_memberships (tenant_id);

CREATE TABLE invitations (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id   UUID         NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    inviter_id  UUID         NOT NULL REFERENCES accounts(id),
    invitee_id  UUID         NOT NULL REFERENCES accounts(id),
    state       VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
                             CHECK (state IN ('PENDING', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'REVOKED')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ  NOT NULL DEFAULT (now() + interval '7 days'),
    responded_at TIMESTAMPTZ,
    revoked_by  UUID         REFERENCES accounts(id),
    revoked_at  TIMESTAMPTZ
);

-- Partial unique index: only one pending invitation per (tenant, invitee)
CREATE UNIQUE INDEX idx_invitations_pending_unique
    ON invitations (tenant_id, invitee_id) WHERE state = 'PENDING';

-- Fast lookup for invitee's pending invitations
CREATE INDEX idx_invitations_invitee_pending
    ON invitations (invitee_id) WHERE state = 'PENDING';
