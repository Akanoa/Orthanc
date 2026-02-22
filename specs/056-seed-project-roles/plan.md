# Implementation Plan: Seed Project Roles

**Branch**: `056-seed-project-roles` | **Date**: 2026-02-22 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/056-seed-project-roles/spec.md`

## Summary

Automatically seed five pre-defined agent roles (Analyst, Architect, Designer, Merge Master, Developer) with default contexts when a new project is created. Add a spawn permission model (directional role-to-role relationships) stored in a new join table. Update ADR-0011 with the full five-role taxonomy including spawn hierarchy.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2
**Storage**: PostgreSQL (new Flyway migration V023 for spawn permissions table)
**Testing**: sbt test (ScalaTest unit tests), Playwright E2E tests
**Target Platform**: Linux server (control plane), browser (frontend)
**Project Type**: Web application (Scala backend + vanilla JS frontend)
**Performance Goals**: Role seeding adds < 500ms to project creation
**Constraints**: Seeding failure must not block project creation (FR-005)
**Scale/Scope**: 5 seed roles per project, ~4 spawn permission entries per project

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Extends existing role system (055). No premature abstraction — seed definitions are a static list, not a framework. Spawn permissions use the same join-table pattern as provider-role assignments. |
| II. Contract-First Design | PASS | API contracts defined for spawn permission fields on existing role endpoints. OpenAPI annotations on all endpoints. No new cross-boundary contracts needed. |
| III. Security by Default | PASS | Uses existing authentication and project membership authorization. Seeded data (role labels + contexts) is non-sensitive. No new attack surface. |
| IV. Technology Agnosticism | PASS | Role definitions and spawn permissions are domain concepts. No provider-specific coupling. |
| V. Distributed Resilience | PASS | No distributed protocol changes. Seeding is a local DB operation. Failure is tolerated per FR-005. |
| VI. Formal Verification | PASS | De minimis exception — no protocol state transitions or algorithm invariants affected. |

## Project Structure

### Documentation (this feature)

```text
specs/056-seed-project-roles/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/
│   └── agent-roles-api.md  # Extended role API with spawn permissions
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/
├── resources/
│   ├── db/migration/
│   │   └── V023__agent_role_spawn_permissions.sql    # NEW: spawn permissions join table
│   └── static/js/
│       ├── api.js                                     # MODIFIED: spawn permission API functions
│       └── views/nodes.js                             # MODIFIED: spawn UI on role form + cards
├── scala/com/orthanc/controlplane/
│   ├── model/
│   │   └── AgentRole.scala                            # MODIFIED: spawn_targets on response, spawn_target_ids on requests
│   ├── repository/
│   │   └── AgentRoleRepository.scala                  # MODIFIED: spawn permission CRUD methods
│   ├── service/
│   │   ├── AgentRoleService.scala                     # MODIFIED: handle spawn_target_ids in add/update, new seedDefaultRoles()
│   │   ├── ProjectService.scala                       # MODIFIED: call seedDefaultRoles after project creation
│   │   └── RoleSeedDefinitions.scala                  # NEW: static seed templates (labels + contexts + spawn targets)
│   └── Main.scala                                     # MODIFIED: wire AgentRoleService into ProjectService

control-plane/src/test/scala/com/orthanc/controlplane/service/
├── AgentRoleServiceSpec.scala                          # MODIFIED: spawn permission tests + seeding tests
└── ProjectServiceSpec.scala                            # MODIFIED: verify seeding on project creation

docs/ADR/
└── 0011-agent-roles.md                                 # MODIFIED: add Analyst + Designer, spawn hierarchy section

e2e/
└── ai-providers.spec.ts                                # MODIFIED: role seeding + spawn permission tests
```

**Structure Decision**: Follows existing project structure from features 054/055. No new directories needed. `RoleSeedDefinitions.scala` is a new file containing static role templates — kept separate from the service to maintain single-responsibility.

## Architecture Decisions

### Seeding Strategy: Post-Transaction with Separate Error Handling

`ProjectService.createProject()` currently runs in a single `DB.localTx` block. To satisfy FR-005 (seeding failure must not block project creation):

1. Project creation completes in its own transaction (existing behavior).
2. After success, `seedDefaultRoles()` runs in a **separate transaction** wrapped in try/catch.
3. If seeding fails, the error is logged but the project is returned successfully.

This ensures atomicity of project creation while making seeding best-effort.

### Spawn Permissions: Join Table with CASCADE Delete

Pattern matches the existing `project_ai_provider_roles` join table:
- `project_agent_role_spawn_permissions(source_role_id, target_role_id)` composite PK
- Both FKs reference `project_agent_roles(id)` with `ON DELETE CASCADE`
- When either role is deleted, the spawn permission row is removed automatically

### Seed Definitions: Static Object

Role templates (label, default context, spawn target labels) are defined as a static Scala object in `RoleSeedDefinitions.scala`. Spawn target references use **labels** (not IDs) during seeding since IDs are generated at insert time. After all 5 roles are inserted, spawn permissions are resolved by label lookup and inserted.

### API Extension: Additive Only

No new endpoints needed. Existing role CRUD endpoints are extended:
- `AgentRoleResponse` gains `spawn_targets: List[AgentRoleSummary]` (default empty list)
- `AddAgentRoleRequest` gains `spawn_target_ids: Option[List[UUID]]` (optional)
- `UpdateAgentRoleRequest` gains `spawn_target_ids: Option[List[UUID]]` (optional)

This is the same pattern used for `role_ids` on `AddAiProviderRequest`/`AiProviderResponse` in feature 054.

## Complexity Tracking

No constitution violations to justify.
