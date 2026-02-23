-- V026: Fix project name unique index to exclude PENDING_DELETION
--
-- The partial unique index from V018 only excluded DELETED projects,
-- meaning projects in PENDING_DELETION still blocked name reuse.
-- Fix: only enforce uniqueness for ACTIVE projects.

DROP INDEX uq_projects_tenant_name_active;
CREATE UNIQUE INDEX uq_projects_tenant_name_active
  ON projects (tenant_id, name)
  WHERE status = 'ACTIVE';
