# Implementation Plan: Agent Role Management

**Branch**: `055-agent-roles` | **Date**: 2026-02-22 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/055-agent-roles/spec.md`

## Summary

Add project-scoped agent role management: CRUD for named roles with optional default context (agent persona description), many-to-many assignment of roles to AI providers via a multi-select on the provider form, and display of assigned roles on provider cards. Follows existing credential/provider patterns (ScalikeJDBC repository, Either-based service, Tapir endpoints, vanilla JS frontend).

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2
**Storage**: PostgreSQL (new migration V022), Flyway
**Testing**: ScalaTest + ScalikeJDBC (service tests), Playwright (e2e)
**Target Platform**: Linux server (control plane), modern browsers (frontend)
**Project Type**: Web application (Scala backend + vanilla JS frontend)
**Performance Goals**: Standard web app — role operations complete within existing response time expectations
**Constraints**: Follows existing patterns from features 050-054 (credentials, providers). No new dependencies.
**Scale/Scope**: Roles per project: expected < 20. Providers per project: expected < 50. Lightweight feature.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained CRUD + assignment feature. MVP = P1 (role CRUD). No unimplemented dependency. |
| II. Contract-First Design | PASS | API contracts defined in contracts/ before implementation. REST endpoints will have OpenAPI annotations via Tapir. |
| III. Security by Default | PASS | Uses existing auth model (session + membership + ManageAnyProject). No new attack surface. Role context is plain text, no secrets. |
| IV. Technology Agnosticism | PASS | Roles are domain concepts defined in spec/contracts first. Implementation follows existing stack. |
| V. Distributed Resilience | N/A | Control-plane-only CRUD feature. No distributed protocol changes. |
| VI. Formal Verification | N/A | No safety-critical protocols. Simple CRUD + referential integrity. De minimis exemption applies. |

## Project Structure

### Documentation (this feature)

```text
specs/055-agent-roles/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   └── agent-roles-api.md
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/
├── resources/
│   ├── db/migration/
│   │   └── V022__agent_roles.sql              # NEW: roles + join table
│   └── static/
│       ├── css/app.css                         # MODIFY: role badge styles
│       └── js/
│           ├── api.js                          # MODIFY: role CRUD API functions
│           └── views/nodes.js                  # MODIFY: roles subsection + multi-select
└── scala/com/orthanc/controlplane/
    ├── model/
    │   ├── AgentRole.scala                     # NEW: entity, response, request types
    │   └── AiProvider.scala                    # MODIFY: add role_ids to requests, roles to response
    ├── repository/
    │   ├── AgentRoleRepository.scala           # NEW: role CRUD + assignment queries
    │   └── AiProviderRepository.scala          # MODIFY: JOIN roles in provider queries
    ├── service/
    │   ├── AgentRoleService.scala              # NEW: role business logic
    │   └── AiProviderService.scala             # MODIFY: sync role assignments on add/update
    ├── api/
    │   └── AgentRoleEndpoints.scala            # NEW: Tapir endpoints for role CRUD
    └── Main.scala                              # MODIFY: wire new service + endpoints

control-plane/src/test/scala/com/orthanc/controlplane/service/
├── AgentRoleServiceSpec.scala                  # NEW: role service tests
└── AiProviderServiceSpec.scala                 # MODIFY: update for role assignment tests

e2e/ai-providers.spec.ts                        # MODIFY: role CRUD + assignment e2e tests
```

**Structure Decision**: Follows existing pattern — one model file, one repository, one service, one endpoint class per domain entity. Role assignment is managed through the provider service (sync on add/update) with a join table queried by both repositories.
