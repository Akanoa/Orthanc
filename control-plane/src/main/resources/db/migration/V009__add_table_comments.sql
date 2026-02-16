-- V009: Add COMMENT ON TABLE for accounts and credentials
-- Documents their purpose and relationship to the former identities table.

COMMENT ON TABLE accounts IS
  'Passkey-authenticated user accounts. Replaces the PoC identities table. '
  'Each account has one or more WebAuthn credentials. Display names are '
  'per-tenant-membership, not global.';

COMMENT ON TABLE credentials IS
  'WebAuthn credentials (passkeys) linked to accounts (1:N). '
  'Stores COSE public keys and sign counters for the Yubico java-webauthn-server library.';

COMMENT ON TABLE tenants IS
  'Organizational units that own projects and nodes. '
  'Each tenant has at least one Owner member.';

COMMENT ON TABLE tenant_memberships IS
  'Account-to-tenant membership with RBAC role (OWNER, ADMIN, MEMBER, VIEWER). '
  'Display names are tenant-local aliases.';

COMMENT ON TABLE projects IS
  'Workspaces within a tenant. Unique name per tenant. '
  'Nodes can be scoped to a project or to the tenant.';

COMMENT ON TABLE audit_entries IS
  'Immutable audit trail for all lifecycle, membership, and role changes. '
  'Queryable by tenant with resource_type and action filters.';
