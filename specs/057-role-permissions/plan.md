# Implementation Plan: Platform Permission Catalog for Agent Roles

**Branch**: `057-role-permissions` | **Date**: 2026-02-22 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/057-role-permissions/spec.md`

## Summary

Materialize a fixed platform permission catalog (28 permissions from ADR-0011 and ADR-0015) into the database and expose it via API. Extend the existing agent role CRUD to support permission assignment as a many-to-many relationship. Display permission badges on role cards in the UI and add a multi-select control to the role add/edit form. Permission seeding happens alongside role seeding on project creation.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2
**Storage**: PostgreSQL (new `platform_permissions` table, new `project_agent_role_permissions` join table, Flyway V024)
**Testing**: sbt test (ScalaTest), Playwright (E2E)
**Target Platform**: Linux server (Docker / Clever Cloud)
**Project Type**: Web application (Scala backend + vanilla JS frontend)
**Performance Goals**: SC-004 — permission list adds <50ms overhead to role list endpoint
**Constraints**: Permission catalog is static per platform version; no runtime mutation by users
**Scale/Scope**: 28 permissions, 5 seeded roles, many-to-many join

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained: adds permission table + join + seeding + API extension + UI badges. No unimplemented dependency. MVP = US1 (catalog + seeding). |
| II. Contract-First Design | PASS | New endpoint `GET /api/v1/permissions` defined in contracts/. Existing role endpoints extended with `permission_ids` field. OpenAPI annotations included. |
| III. Security by Default | PASS | All endpoints require authentication (existing `securedEndpoint` pattern). No new secrets. Permissions are platform constants, not user secrets. No new attack surface — permission names are not sensitive. |
| IV. Technology Agnosticism | PASS | Permission identifiers are plain strings defined in a Scala object. No provider-specific code. Infrastructure choice (PostgreSQL) is already documented. |
| V. Distributed Resilience | N/A | No distributed protocol changes. Permission seeding is idempotent (same pattern as role seeding). |
| VI. Formal Verification | N/A | No protocol state transitions or safety-critical algorithms. De minimis exemption applies. |

## Project Structure

### Documentation (this feature)

```text
specs/057-role-permissions/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   └── permissions-api.md
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/scala/com/orthanc/controlplane/
├── model/
│   └── AgentRole.scala            # Extend: add permission_ids to requests/responses
├── service/
│   ├── PermissionCatalog.scala    # NEW: static permission definitions (28 entries)
│   ├── AgentRoleService.scala     # Extend: permission seeding + CRUD
│   └── RoleSeedDefinitions.scala  # Extend: add default permission_ids per role
├── repository/
│   └── AgentRoleRepository.scala  # Extend: permission join table queries
└── api/
    ├── AgentRoleEndpoints.scala   # Extend: pass permission_ids through
    └── PermissionEndpoints.scala  # NEW: GET /api/v1/permissions

control-plane/src/main/resources/
├── db/migration/
│   └── V024__role_permissions.sql # NEW: platform_permissions + join table
└── static/js/
    ├── api.js                     # Extend: fetchPermissions()
    └── views/nodes.js             # Extend: permission badges + multi-select

control-plane/src/test/scala/com/orthanc/controlplane/
├── service/
│   ├── AgentRoleServiceSpec.scala # Extend: permission tests
│   └── PermissionCatalogSpec.scala # NEW: catalog consistency tests
└── (no new endpoint spec needed — simple pass-through)

e2e/
└── ai-providers.spec.ts           # Extend: permission API + UI tests
```

**Structure Decision**: Extends existing web application structure. No new modules or directories beyond one new service object, one new endpoints class, and one migration file.

## Complexity Tracking

No constitution violations to justify.
