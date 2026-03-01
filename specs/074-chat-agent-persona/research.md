# Research: Chat Agent Personas

## Decision 1: Persona Name Storage Strategy

**Decision**: Add a `persona_name VARCHAR(50)` column to the existing `project_agent_roles` table rather than creating a separate entity/table.

**Rationale**: The spec defines Agent Persona as a 1:1 extension of the agent role. A separate table would add unnecessary join overhead and complexity for what is effectively a single display field. The column approach aligns with the constitution's Incremental Complexity principle.

**Alternatives considered**:
- Separate `agent_personas` table with FK to `project_agent_roles` — rejected: over-engineered for a 1:1 relationship, adds join overhead.
- Store persona name in `default_context` as structured metadata — rejected: mixes display data with system prompt, hard to query for uniqueness.

## Decision 2: Persona Name Uniqueness Enforcement

**Decision**: Enforce uniqueness via a database-level UNIQUE constraint on `(project_id, persona_name)` plus application-level validation.

**Rationale**: Database constraint prevents race conditions on concurrent role creation. Application validation provides user-friendly error messages before hitting the DB.

**Alternatives considered**:
- Application-only validation — rejected: race condition risk on concurrent inserts.
- Global uniqueness (across all projects) — rejected: unnecessarily restrictive, different projects should be independent.

## Decision 3: Predefined Firstname Pool

**Decision**: Use a hardcoded list of 26 gender-neutral or culturally diverse firstnames (A-Z), one per starting letter, stored as a constant in `RoleSeedDefinitions` or a new `PersonaNames` object.

**Rationale**: 26 names covers far more roles than a typical project needs (5 default + user-created). Using A-Z ordering makes auto-assignment deterministic and predictable. Names are chosen to be internationally recognizable.

**Alternatives considered**:
- Random name generation — rejected: non-deterministic, harder to test, may produce inappropriate names.
- Database-stored name pool — rejected: over-engineered for a static list that rarely changes.
- User-provided names only — rejected: spec requires auto-assignment on role creation (FR-001).

## Decision 4: Provider Selector Implementation

**Decision**: Client-side provider selection via a secondary dropdown in the chat view. Provider choice is stored in `localStorage` per `(projectId, roleId)` key. Not persisted server-side on the conversation record.

**Rationale**: The provider selector is a debugging/experimentation tool (P2 priority). Client-side storage is sufficient — it persists across page reloads for convenience but doesn't affect the conversation data model. The `sendMessage` API already routes through a specific role; we add an optional `provider_id` query parameter to override the default provider resolution.

**Alternatives considered**:
- Persist provider_id on `project_conversations` table — rejected: changes conversation model for a debugging feature, adds migration complexity.
- Session-only (no persistence) — rejected: annoying to re-select provider after every page reload during debugging.
- New conversation per provider selection — rejected: would break the current UNIQUE(project_id, role_id) constraint and multiply conversation records.

## Decision 5: API Change Strategy

**Decision**: Extend existing `AgentRoleResponse` with an additive `persona_name: String` field. Add an optional `provider_id` query parameter to the `sendMessage` endpoint. No breaking changes to existing APIs.

**Rationale**: Additive field changes are backward-compatible. The provider_id parameter is optional — omitting it preserves current behavior (first linked provider). This avoids versioning complexity.

**Alternatives considered**:
- New API version (v2) — rejected: single additive field doesn't warrant a version bump.
- Separate persona endpoint — rejected: persona is intrinsic to the role, not a separate resource.

## Decision 6: Provider List API for Frontend

**Decision**: Add a new endpoint `GET /api/v1/projects/{projectId}/agent-roles/{roleId}/providers` that returns the list of providers linked to a specific role. The frontend uses this to populate the provider selector dropdown.

**Rationale**: The existing `listAgentRoles` response includes `provider_count` but not provider details. A dedicated endpoint keeps the role list response lightweight while providing full provider info only when needed (on role selection).

**Alternatives considered**:
- Embed provider list in `AgentRoleResponse` — rejected: bloats the role listing response for all consumers when only the chat view needs provider details.
- Reuse `listAiProviders` and filter client-side — rejected: requires the client to know the role-provider mapping, which is a backend concern.

## Decision 7: Sender Name Format in Messages

**Decision**: Store `sender_name` in `conversation_messages` using the format "Firstname (Role)" for agent messages. This is set at message creation time and never retroactively updated.

**Rationale**: The spec explicitly states historical messages retain their sender name. Storing the formatted name at creation time means no migration of existing messages is needed — they keep the old role-only format, and new messages use the persona format.

**Alternatives considered**:
- Store only persona name and reconstruct format at display time — rejected: if role label changes, historical messages would show wrong role.
- Backfill existing messages — rejected: unnecessary complexity for a cosmetic change; old messages are fine with old format.
