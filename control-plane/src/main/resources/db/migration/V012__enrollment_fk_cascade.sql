-- V012: Add ON DELETE CASCADE/SET NULL to enrollment FK constraints
--
-- Without these, deleting a project fails when enrollment_tokens or
-- node_registrations reference it. The control plane decommissions nodes
-- before deleting a project, but the FK still blocks the DELETE.

-- enrollment_tokens.project_id → SET NULL (token becomes orphaned, already expired/revoked)
ALTER TABLE enrollment_tokens
    DROP CONSTRAINT enrollment_tokens_project_id_fkey,
    ADD CONSTRAINT enrollment_tokens_project_id_fkey
        FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE SET NULL;

-- enrollment_tokens.tenant_id → SET NULL (same reasoning)
ALTER TABLE enrollment_tokens
    DROP CONSTRAINT enrollment_tokens_tenant_id_fkey,
    ADD CONSTRAINT enrollment_tokens_tenant_id_fkey
        FOREIGN KEY (tenant_id) REFERENCES tenants(id) ON DELETE SET NULL;

-- node_credentials.node_registration_id → CASCADE (credentials are deleted with the node)
ALTER TABLE node_credentials
    DROP CONSTRAINT node_credentials_node_registration_id_fkey,
    ADD CONSTRAINT node_credentials_node_registration_id_fkey
        FOREIGN KEY (node_registration_id) REFERENCES node_registrations(id) ON DELETE CASCADE;

-- node_registrations.project_id → CASCADE (nodes are decommissioned before project deletion)
ALTER TABLE node_registrations
    DROP CONSTRAINT node_registrations_project_id_fkey,
    ADD CONSTRAINT node_registrations_project_id_fkey
        FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE;

-- node_registrations.tenant_id → SET NULL
ALTER TABLE node_registrations
    DROP CONSTRAINT IF EXISTS node_registrations_tenant_id_fkey,
    ADD CONSTRAINT node_registrations_tenant_id_fkey
        FOREIGN KEY (tenant_id) REFERENCES tenants(id) ON DELETE SET NULL;
