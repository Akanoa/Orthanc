-- V018: Add project lifecycle status and token suspension
-- Part of 041-project-crud
--
-- Adds a status column to projects for soft-delete lifecycle:
--   ACTIVE → PENDING_DELETION → DELETED (or ACTIVE → DELETED if no nodes)
-- Adds deletion metadata columns.
-- Replaces absolute unique constraint with partial unique index
-- (allows reuse of names from DELETED projects).
-- Adds SUSPENDED to enrollment_tokens status for reversible deactivation.

-- Add status and deletion metadata columns
ALTER TABLE projects
  ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
  ADD CONSTRAINT projects_status_check CHECK (status IN ('ACTIVE', 'PENDING_DELETION', 'DELETED')),
  ADD COLUMN deletion_requested_at TIMESTAMPTZ,
  ADD COLUMN deletion_requested_by UUID REFERENCES accounts(id),
  ADD COLUMN deleted_at TIMESTAMPTZ;

-- Replace absolute unique constraint with partial unique index
-- (allows reuse of names from DELETED projects)
ALTER TABLE projects DROP CONSTRAINT projects_tenant_id_name_key;
CREATE UNIQUE INDEX uq_projects_tenant_name_active
  ON projects (tenant_id, name)
  WHERE status != 'DELETED';

-- Add SUSPENDED to enrollment_tokens status CHECK constraint
-- SUSPENDED is reversible (system-initiated when project enters PENDING_DELETION)
ALTER TABLE enrollment_tokens
  DROP CONSTRAINT enrollment_tokens_status_check,
  ADD CONSTRAINT enrollment_tokens_status_check
    CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED', 'EXHAUSTED', 'SUSPENDED'));
