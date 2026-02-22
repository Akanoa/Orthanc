# Data Model: Seed Project Roles

**Feature**: 056-seed-project-roles
**Date**: 2026-02-22

## Entities

### Agent Role (existing — extended)

**Table**: `project_agent_roles` (created in V022)

| Field | Type | Constraints | Notes |
|-------|------|-------------|-------|
| id | UUID | PK, DEFAULT gen_random_uuid() | |
| project_id | UUID | FK → projects(id) CASCADE, NOT NULL | |
| label | VARCHAR(100) | NOT NULL, CHECK (label <> '') | Unique per project |
| default_context | TEXT | CHECK (char_length <= 5000), NULLABLE | Agent persona description |
| updated_by | UUID | FK → accounts(id), NOT NULL | |
| created_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |
| updated_at | TIMESTAMPTZ | NOT NULL, DEFAULT now() | |

**Unique constraint**: `(project_id, label)`

No schema changes needed for this table.

### Spawn Permission (new)

**Table**: `project_agent_role_spawn_permissions` (created in V023)

| Field | Type | Constraints | Notes |
|-------|------|-------------|-------|
| source_role_id | UUID | FK → project_agent_roles(id) CASCADE, NOT NULL | The role that can spawn |
| target_role_id | UUID | FK → project_agent_roles(id) CASCADE, NOT NULL | The role that can be spawned |

**Primary key**: `(source_role_id, target_role_id)`

**Indexes**:
- `idx_spawn_permissions_target` on `target_role_id` (for reverse lookups: "who can spawn me?")

**Cascade behavior**: Deleting either the source or target role automatically removes the spawn permission row.

**Constraint**: Both roles must belong to the same project. This is enforced at the application layer (not a DB constraint) since both FKs reference `project_agent_roles` which already has `project_id`.

## Relationships

```text
project_agent_roles 1──N project_agent_role_spawn_permissions (as source)
project_agent_roles 1──N project_agent_role_spawn_permissions (as target)
project_agent_roles N──N project_ai_provider_roles (existing, unchanged)
projects 1──N project_agent_roles (existing, unchanged)
```

## Seed Data

The following roles are inserted when a new project is created. Spawn targets reference labels (resolved to IDs at insert time).

| Label | Spawn Targets | Default Grade (ADR) |
|-------|--------------|---------------------|
| Analyst | Architect | Organizer |
| Architect | Designer, Merge Master, Developer | Organizer |
| Designer | (none) | Executor |
| Merge Master | (none) | Organizer |
| Developer | (none) | Executor |

### Default Contexts (summary)

Each seeded role receives a `default_context` describing its persona:

- **Analyst**: Takes initial requests, researches, brainstorms with user, compiles findings. Unique per project.
- **Architect**: Designs architecture, splits into tasks, can request Analyst clarification.
- **Designer**: Responsible for UI/UX, discusses designs with user.
- **Merge Master**: Coordinates merging in parallel workflows, resolves conflicts, creates MRs.
- **Developer**: Implements assigned tasks, follows instructions, requests tools (LSP). Does not take initiative.

Full context texts are defined in `RoleSeedDefinitions.scala` (200-800 characters each).

## API Model Changes

### AgentRoleResponse (extended)

```json
{
  "id": "uuid",
  "project_id": "uuid",
  "label": "Architect",
  "default_context": "You are the Architect...",
  "provider_count": 2,
  "spawn_targets": [
    { "id": "uuid", "label": "Designer" },
    { "id": "uuid", "label": "Merge Master" },
    { "id": "uuid", "label": "Developer" }
  ],
  "created_at": "2026-02-22T10:00:00Z",
  "updated_at": "2026-02-22T10:00:00Z"
}
```

New field: `spawn_targets` — list of `AgentRoleSummary` (id + label). Default: empty list.

### AddAgentRoleRequest (extended)

```json
{
  "label": "Security Auditor",
  "default_context": "You are the Security Auditor...",
  "spawn_target_ids": ["uuid-of-developer-role"]
}
```

New field: `spawn_target_ids` — optional list of role UUIDs within the same project. Default: omitted (no spawn targets).

### UpdateAgentRoleRequest (extended)

```json
{
  "label": "Lead Architect",
  "spawn_target_ids": ["uuid1", "uuid2"]
}
```

New field: `spawn_target_ids` — optional list. When present (`Some`), replaces all existing spawn permissions. When absent (`None`), spawn permissions are unchanged. Empty list removes all spawn permissions.
