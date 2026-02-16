-- V007: Extend enrollment tokens and node registrations with scope support
-- Part of 023-account-tenancy-rbac (US4)
--
-- This migration extends the ADR-0017 enrollment tables with tenant/project
-- scope discrimination. If the base tables do not exist yet (ADR-0017 not
-- implemented), the migration safely does nothing — the ALTER statements
-- are wrapped in DO blocks with existence checks.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'enrollment_tokens') THEN
        -- Add enrollment scope discriminator
        IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                       WHERE table_name = 'enrollment_tokens' AND column_name = 'enrollment_scope') THEN
            ALTER TABLE enrollment_tokens
                ADD COLUMN enrollment_scope VARCHAR(10) NOT NULL DEFAULT 'PROJECT'
                    CHECK (enrollment_scope IN ('PROJECT', 'TENANT'));
            ALTER TABLE enrollment_tokens
                ADD COLUMN tenant_id UUID REFERENCES tenants(id);
        END IF;
    END IF;
END $$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'node_registrations') THEN
        IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                       WHERE table_name = 'node_registrations' AND column_name = 'enrollment_scope') THEN
            ALTER TABLE node_registrations
                ADD COLUMN enrollment_scope VARCHAR(10) NOT NULL DEFAULT 'PROJECT'
                    CHECK (enrollment_scope IN ('PROJECT', 'TENANT'));
            ALTER TABLE node_registrations
                ADD COLUMN tenant_id UUID REFERENCES tenants(id);
            CREATE INDEX idx_node_reg_scope
                ON node_registrations (status, enrollment_scope, tenant_id, project_id);
        END IF;
    END IF;
END $$;
