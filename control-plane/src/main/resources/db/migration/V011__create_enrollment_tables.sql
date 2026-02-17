-- V011: Create full enrollment tables for ADR-0017 (Node Enrollment & Project Identity)
-- Part of 026-node-agent-enroll-heartbeat
--
-- Replaces the minimal enrollment_tokens and node_registrations tables
-- (previously created outside Flyway in test setup) with the full schema
-- supporting hashed secrets, resource envelopes, usage tracking, and
-- per-node X.509 credentials.

-- Drop old tables (created outside Flyway in PostgresSpec or by earlier manual setup)
DROP TABLE IF EXISTS node_registrations CASCADE;
DROP TABLE IF EXISTS enrollment_tokens CASCADE;

-- Enrollment tokens: short-lived bearer secrets for bootstrapping node enrollment
CREATE TABLE enrollment_tokens (
    id                      UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id              UUID         REFERENCES projects(id),
    tenant_id               UUID         REFERENCES tenants(id),
    enrollment_scope        VARCHAR(10)  NOT NULL DEFAULT 'PROJECT'
                                         CHECK (enrollment_scope IN ('PROJECT', 'TENANT')),
    secret_hash             BYTEA        NOT NULL,
    usage_mode              VARCHAR(15)  NOT NULL DEFAULT 'SINGLE_USE'
                                         CHECK (usage_mode IN ('SINGLE_USE', 'MULTI_USE')),
    max_uses                INTEGER      NOT NULL DEFAULT 1,
    usage_count             INTEGER      NOT NULL DEFAULT 0,
    status                  VARCHAR(15)  NOT NULL DEFAULT 'ACTIVE'
                                         CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED', 'EXHAUSTED')),
    requested_cpu_cores     INTEGER      NOT NULL DEFAULT 0,
    requested_ram_mb        BIGINT       NOT NULL DEFAULT 0,
    requested_disk_io_mbps  INTEGER      NOT NULL DEFAULT 0,
    label                   VARCHAR(200),
    expires_at              TIMESTAMPTZ  NOT NULL DEFAULT now() + INTERVAL '24 hours',
    created_by              UUID         NOT NULL REFERENCES accounts(id),
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX idx_enrollment_tokens_secret_hash ON enrollment_tokens (secret_hash);
CREATE INDEX idx_enrollment_tokens_project ON enrollment_tokens (project_id, status);
CREATE INDEX idx_enrollment_tokens_tenant ON enrollment_tokens (tenant_id, status);

-- Node registrations: a node's enrollment in a project with reserved resources
CREATE TABLE node_registrations (
    id                      UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id              UUID         NOT NULL REFERENCES projects(id),
    tenant_id               UUID         REFERENCES tenants(id),
    enrollment_scope        VARCHAR(10)  NOT NULL DEFAULT 'PROJECT'
                                         CHECK (enrollment_scope IN ('PROJECT', 'TENANT')),
    enrollment_token_id     UUID         NOT NULL REFERENCES enrollment_tokens(id),
    status                  VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
                                         CHECK (status IN ('ACTIVE', 'DRAINING', 'DECOMMISSIONED')),
    reserved_cpu_cores      INTEGER      NOT NULL DEFAULT 0,
    reserved_ram_mb         BIGINT       NOT NULL DEFAULT 0,
    reserved_disk_io_mbps   INTEGER      NOT NULL DEFAULT 0,
    node_hostname           VARCHAR(255) NOT NULL,
    node_os                 VARCHAR(100),
    node_agent_version      VARCHAR(50),
    last_heartbeat_at       TIMESTAMPTZ,
    enrolled_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    decommissioned_at       TIMESTAMPTZ,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_node_reg_project_status ON node_registrations (project_id, status);
CREATE INDEX idx_node_reg_scope ON node_registrations (status, enrollment_scope, tenant_id, project_id);

-- Node credentials: X.509 client certificates issued during enrollment
CREATE TABLE node_credentials (
    id                      UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    node_registration_id    UUID         NOT NULL REFERENCES node_registrations(id),
    certificate_serial      VARCHAR(100) NOT NULL UNIQUE,
    certificate_fingerprint BYTEA        NOT NULL,
    status                  VARCHAR(15)  NOT NULL DEFAULT 'ACTIVE'
                                         CHECK (status IN ('ACTIVE', 'GRACE_PERIOD', 'REVOKED')),
    issued_at               TIMESTAMPTZ  NOT NULL DEFAULT now(),
    grace_deadline          TIMESTAMPTZ,
    revoked_at              TIMESTAMPTZ,
    replaced_by             UUID         REFERENCES node_credentials(id)
);

CREATE INDEX idx_node_cred_registration ON node_credentials (node_registration_id, status);
CREATE INDEX idx_node_cred_serial ON node_credentials (certificate_serial);

COMMENT ON TABLE enrollment_tokens IS 'Short-lived bearer secrets for bootstrapping node enrollment (ADR-0017)';
COMMENT ON TABLE node_registrations IS 'Node enrollments in projects with reserved resources (ADR-0017)';
COMMENT ON TABLE node_credentials IS 'X.509 client certificates issued during node enrollment (ADR-0017)';
