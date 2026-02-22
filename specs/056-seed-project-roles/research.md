# Research: Seed Project Roles

**Feature**: 056-seed-project-roles
**Date**: 2026-02-22

## Research Topics

### 1. Seeding Pattern: Transaction Boundary

**Decision**: Seed roles in a separate transaction after project creation.

**Rationale**: FR-005 requires that seeding failure must not prevent project creation. If seeding is inside the same `DB.localTx` block as project insert, a seeding failure would roll back the entire transaction including the project. A separate transaction allows the project to persist even if seeding fails.

**Alternatives considered**:
- **Same transaction with savepoint**: PostgreSQL supports savepoints within a transaction, but ScalikeJDBC's `DB.localTx` doesn't expose savepoints cleanly. Would add complexity for marginal benefit.
- **Async/background seeding**: Seed roles via a background job or event. Adds latency and complexity (job scheduler, retry logic). Overkill for 5 simple inserts that take < 50ms.
- **Separate transaction (chosen)**: Simple, predictable. Project creation succeeds independently. Seeding failure is logged and tolerable.

### 2. Spawn Permission Storage: Join Table vs JSON Column

**Decision**: Use a dedicated join table `project_agent_role_spawn_permissions`.

**Rationale**:
- Referential integrity via FKs ensures spawn permissions reference valid roles.
- CASCADE delete automatically cleans up when roles are deleted.
- Consistent with the existing `project_ai_provider_roles` join table pattern.
- Queryable: can efficiently find "who can spawn role X?" without JSON parsing.

**Alternatives considered**:
- **JSON array column on `project_agent_roles`**: Simpler schema (no join table), but loses referential integrity. Deleted role IDs would become orphaned UUIDs in the array. Would need application-level cleanup.
- **Separate `spawn_permissions` table with extra columns**: Could add metadata per permission (e.g., max spawn count). Premature — no such requirement exists. YAGNI per Constitution Principle I.

### 3. Seed Definition Format: Static Scala Object vs Database Configuration

**Decision**: Static Scala object (`RoleSeedDefinitions`).

**Rationale**: The five seed roles are hardcoded by the feature spec. They don't need to be configurable at runtime. A static object is:
- Compile-time verified (no typos in labels/contexts)
- Version-controlled with the code
- Zero runtime overhead (no DB read before seeding)
- Simple to test (import and assert)

**Alternatives considered**:
- **Database seed table**: Allows runtime modification of seed templates without redeployment. But adds a new table, a management UI, and complexity. No requirement for runtime seed customization exists.
- **Configuration file (HOCON/YAML)**: External configuration. Adds file parsing, validation, and error handling. Unnecessary for 5 fixed role definitions.

### 4. Spawn Permission Resolution During Seeding

**Decision**: Insert all 5 roles first, then resolve spawn targets by label and insert permissions.

**Rationale**: Spawn permissions reference role IDs, but during seeding, IDs are generated at insert time. The seeding function:
1. Inserts all 5 roles, collecting `(label → id)` mapping.
2. For each role's spawn target labels, looks up the target ID from the mapping.
3. Inserts spawn permission rows.

This is a two-pass approach within a single transaction, ensuring all references are valid.

### 5. Idempotent Seeding

**Decision**: Skip roles whose labels already exist (FR-004). Use `findByProjectIdAndLabel` check before each insert.

**Rationale**: If a user creates a role named "Analyst" before the seeding runs (or seeding runs twice), the existing role is preserved. Only missing roles are inserted. Spawn permissions for skipped roles are also skipped to avoid referencing user-customized roles.

**Alternative**: Upsert (INSERT ON CONFLICT DO NOTHING). Cleaner SQL but would silently succeed for partial matches. The label-check approach gives us the `(label → id)` mapping needed for spawn permission resolution anyway.

### 6. Default Context Content Style

**Decision**: Second-person perspective describing the agent's persona, responsibilities, and boundaries. Each context is 200-800 characters.

**Rationale**: The context will be injected into agent system prompts. Second-person ("You are the Analyst...") is the standard convention for system prompts across all major AI providers (Anthropic, OpenAI, Google). Keeping contexts under 1000 characters avoids excessive token usage while providing meaningful guidance.
