-- Create a system account for audit entries triggered by automated processes
-- (e.g., staleness sweep, heartbeat-driven decommission).
-- The actor_id FK on audit_entries requires a valid accounts row.
INSERT INTO accounts (id, user_handle, is_active)
VALUES (
    '00000000-0000-0000-0000-000000000000'::uuid,
    '\x00000000000000000000000000000000'::bytea,
    true
)
ON CONFLICT (id) DO NOTHING;
