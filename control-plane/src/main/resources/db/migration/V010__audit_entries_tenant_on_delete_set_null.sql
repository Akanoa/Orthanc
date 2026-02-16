-- V010: Change audit_entries.tenant_id FK to ON DELETE SET NULL
--
-- Audit entries must survive tenant deletion — they are the immutable
-- record of what happened. When a tenant is deleted, its audit entries
-- remain with tenant_id set to NULL (the deleted tenant ID is preserved
-- in the details JSONB column).

ALTER TABLE audit_entries
    DROP CONSTRAINT audit_entries_tenant_id_fkey,
    ADD CONSTRAINT audit_entries_tenant_id_fkey
        FOREIGN KEY (tenant_id) REFERENCES tenants(id) ON DELETE SET NULL;
