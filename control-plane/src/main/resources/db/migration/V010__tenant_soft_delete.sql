-- V010: Soft-delete for tenants + audit FK safety
--
-- Tenants are never physically deleted. A deleted_at timestamp marks
-- them as soft-deleted, preserving referential integrity across
-- memberships, invitations, audit entries, and node registrations.
--
-- The audit FK is also changed to ON DELETE SET NULL as a safety net,
-- though cascading deletes should never occur in practice.

ALTER TABLE tenants ADD COLUMN deleted_at TIMESTAMPTZ;

ALTER TABLE audit_entries
    DROP CONSTRAINT audit_entries_tenant_id_fkey,
    ADD CONSTRAINT audit_entries_tenant_id_fkey
        FOREIGN KEY (tenant_id) REFERENCES tenants(id) ON DELETE SET NULL;
