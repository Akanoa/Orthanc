-- Prevent duplicate active node registrations on the same project.
-- A node hostname can only have one non-DECOMMISSIONED registration per project.
-- DECOMMISSIONED rows are excluded so re-enrollment after unenroll is allowed.
CREATE UNIQUE INDEX uq_active_node_per_project
    ON node_registrations (project_id, node_hostname)
    WHERE status NOT IN ('DECOMMISSIONED');
