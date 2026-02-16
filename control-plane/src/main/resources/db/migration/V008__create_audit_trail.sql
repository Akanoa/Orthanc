CREATE TABLE audit_entries (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id      UUID         NOT NULL REFERENCES accounts(id),
    tenant_id     UUID         REFERENCES tenants(id),
    action        VARCHAR(50)  NOT NULL,
    resource_type VARCHAR(50)  NOT NULL,
    resource_id   UUID         NOT NULL,
    details       JSONB,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_audit_tenant   ON audit_entries (tenant_id, created_at DESC);
CREATE INDEX idx_audit_actor    ON audit_entries (actor_id);
CREATE INDEX idx_audit_resource ON audit_entries (resource_type, resource_id);
