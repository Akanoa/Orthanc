-- Add STALE to the allowed status values for node_registrations (feature 036)
ALTER TABLE node_registrations
  DROP CONSTRAINT node_registrations_status_check,
  ADD CONSTRAINT node_registrations_status_check
    CHECK (status IN ('ACTIVE', 'DRAINING', 'DECOMMISSIONED', 'STALE'));
