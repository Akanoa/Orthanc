# Research: Agent Role Management

**Feature**: 055-agent-roles
**Date**: 2026-02-22

## Decision 1: Role Assignment Storage Pattern

**Decision**: Dedicated join table `project_ai_provider_roles` with composite primary key (provider_id, role_id).

**Rationale**: The many-to-many relationship between providers and roles requires a join table. A composite PK prevents duplicate assignments without an extra unique constraint. CASCADE on provider_id handles FR-010 (provider deletion cleans assignments). RESTRICT on role_id acts as a safety net for FR-005 (prevent role deletion when assigned), though the service layer checks first to provide user-friendly error messages listing referencing providers.

**Alternatives considered**:
- JSON array column on provider: Rejected — no referential integrity, harder to query "which providers have role X", no cascade.
- Separate assignment endpoints (POST/DELETE per assignment): Rejected — multi-select UI naturally produces a full replacement list; atomic sync is simpler and avoids partial failure states.

## Decision 2: Role Assignment Sync via Provider Add/Update

**Decision**: Add `role_ids` field to provider add/update requests. On save, delete all existing assignments and re-insert the provided list (atomic replace within transaction).

**Rationale**: This matches the UI pattern (multi-select produces a complete selection, not diffs). A single transaction ensures consistency. The delete-and-reinsert is efficient given the small expected cardinality (< 20 roles per provider).

**Alternatives considered**:
- Diff-based approach (add/remove individual assignments): More complex for no benefit at this scale. Better for high-cardinality relationships.
- Separate role assignment endpoint: Extra API surface + extra UI flow for the same result.

## Decision 3: Provider Response Enrichment

**Decision**: Include `roles: List[AgentRoleSummary]` (id + label only) in `AiProviderResponse`. Full role details (including context) available from the role list endpoint.

**Rationale**: Provider list responses should stay lightweight. Role labels are short (< 100 chars) and sufficient for card display. Context (up to 5000 chars) would bloat list responses. The frontend loads role context on-demand from the role list endpoint (already loaded for the roles subsection).

**Alternatives considered**:
- Include full context in provider response: Bloats list response when many providers have long contexts.
- Separate endpoint to get roles per provider: Extra request per card; unnecessary since roles are already loaded for the subsection.

## Decision 4: Audit Entry Pattern

**Decision**: Use existing `PROJECT_UPDATED` action with descriptive detail keys: `agent_role_added`, `agent_role_updated`, `agent_role_removed`, `agent_role_assignment_changed`.

**Rationale**: Consistent with existing credential and provider audit patterns (`ai_credential_added`, `ai_provider_added`, etc.). Uses the same audit infrastructure without new action types.

**Alternatives considered**:
- New audit action types: Unnecessary — the detail JSON already captures what changed. Adding new action types would require enum changes across the codebase.
