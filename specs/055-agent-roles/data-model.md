# Data Model: Agent Role Management

**Feature**: 055-agent-roles
**Date**: 2026-02-22

## Entities

### AgentRole (NEW table: `project_agent_roles`)

| Column | Type | Constraints | Description |
|--------|------|-------------|-------------|
| id | UUID | PK, DEFAULT gen_random_uuid() | Unique identifier |
| project_id | UUID | NOT NULL, FK → projects(id) ON DELETE CASCADE | Owning project |
| label | VARCHAR(100) | NOT NULL, CHECK (label <> '') | Role name (e.g., "Architect") |
| default_context | TEXT | NULLABLE, CHECK (length <= 5000) | Agent persona description |
| updated_by | UUID | NOT NULL, FK → accounts(id) | Last modifier |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Creation timestamp |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | Last update timestamp |

**Constraints**:
- `UNIQUE (project_id, label)` — enforces FR-002 (unique labels within project)
- `CHECK (label <> '')` — prevents empty labels
- `CHECK (char_length(default_context) <= 5000)` — enforces 5000-char limit from spec

**Indexes**:
- `idx_project_agent_roles_project_id ON (project_id)` — fast lookup by project

**Cascade rules**:
- Project deletion → CASCADE deletes all roles (FR-011)

### ProviderRoleAssignment (NEW table: `project_ai_provider_roles`)

| Column | Type | Constraints | Description |
|--------|------|-------------|-------------|
| provider_id | UUID | NOT NULL, FK → project_ai_providers(id) ON DELETE CASCADE | Provider side |
| role_id | UUID | NOT NULL, FK → project_agent_roles(id) ON DELETE RESTRICT | Role side |

**Primary Key**: `(provider_id, role_id)` — composite, prevents duplicate assignments

**Cascade rules**:
- Provider deletion → CASCADE deletes assignments (FR-010)
- Role deletion → RESTRICT (service layer checks first for friendly error per FR-005)

**Indexes**:
- PK covers lookups by (provider_id, role_id) and by provider_id
- `idx_provider_roles_role_id ON (role_id)` — fast lookup by role (for deletion check)

## Entity Relationships

```text
projects (1) ──── (*) project_agent_roles
    │                        │
    │                        │ role_id
    │                        ▼
    │               project_ai_provider_roles
    │                        ▲
    │                        │ provider_id
    │                        │
    └──── (*) project_ai_providers ──── (*) project_ai_credentials
```

- A project has zero or more roles
- A project has zero or more providers
- A provider has zero or more role assignments
- A role has zero or more provider assignments
- Many-to-many between providers and roles via join table

## Migration: V022__agent_roles.sql

```sql
-- Agent roles scoped to a project
CREATE TABLE project_agent_roles (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    label           VARCHAR(100) NOT NULL CHECK (label <> ''),
    default_context TEXT CHECK (char_length(default_context) <= 5000),
    updated_by      UUID NOT NULL REFERENCES accounts(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_project_agent_roles_label UNIQUE (project_id, label)
);

CREATE INDEX idx_project_agent_roles_project_id ON project_agent_roles (project_id);

-- Many-to-many join: provider ↔ role
CREATE TABLE project_ai_provider_roles (
    provider_id UUID NOT NULL REFERENCES project_ai_providers(id) ON DELETE CASCADE,
    role_id     UUID NOT NULL REFERENCES project_agent_roles(id) ON DELETE RESTRICT,
    PRIMARY KEY (provider_id, role_id)
);

CREATE INDEX idx_provider_roles_role_id ON project_ai_provider_roles (role_id);
```

## Scala Model Types

### New types (model/AgentRole.scala)

```scala
// Domain entity (from DB row)
final case class AgentRoleEntity(
    id: UUID, projectId: UUID, label: String,
    defaultContext: Option[String], updatedBy: UUID,
    createdAt: Instant, updatedAt: Instant
)

// API response (full detail)
final case class AgentRoleResponse(
    id: UUID, project_id: UUID, label: String,
    default_context: Option[String], provider_count: Int,
    created_at: Instant, updated_at: Instant
)

// Lightweight summary embedded in provider responses
final case class AgentRoleSummary(id: UUID, label: String)

// Request types
final case class AddAgentRoleRequest(label: String, default_context: Option[String] = None)
final case class UpdateAgentRoleRequest(label: Option[String] = None, default_context: Option[String] = None)
```

### Modified types (model/AiProvider.scala)

```scala
// AddAiProviderRequest — add field:
role_ids: List[UUID] = List.empty

// UpdateAiProviderRequest — add field:
role_ids: Option[List[UUID]] = None   // None = don't change, Some = replace

// AiProviderResponse — add field:
roles: List[AgentRoleSummary] = List.empty
```
