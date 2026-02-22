# Data Model: Platform Permission Catalog for Agent Roles

**Feature**: 057-role-permissions
**Date**: 2026-02-22

## Entities

### PlatformPermission (NEW)

A platform-defined, immutable permission entry. Seeded by Flyway migration. Not project-scoped — global across all tenants and projects.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `id` | VARCHAR(50) | PRIMARY KEY | Snake_case identifier (e.g., `git_commit`) |
| `label` | VARCHAR(100) | NOT NULL | Human-readable display label (e.g., "Git Commit") |
| `description` | VARCHAR(500) | NOT NULL | Short description of what the permission grants |
| `category` | VARCHAR(50) | NOT NULL | Grouping category for UI display (e.g., "git", "channel", "authority") |

**Notes**:
- No UUID primary key — the string identifier IS the primary key (self-documenting, referenced by API clients directly)
- No `created_at`/`updated_at` — immutable seed data, never modified at runtime
- No `project_id` — global catalog, same for all projects
- Category values: `channel`, `git`, `file_io`, `operational`, `spawn`, `authority`

### ProjectAgentRolePermission (NEW — join table)

Associates a project role with a platform permission. Many-to-many relationship.

| Field | Type | Constraints | Description |
|-------|------|-------------|-------------|
| `role_id` | UUID | FK → `project_agent_roles(id)` ON DELETE CASCADE | The project role |
| `permission_id` | VARCHAR(50) | FK → `platform_permissions(id)` ON DELETE CASCADE | The platform permission |

**Composite PK**: `(role_id, permission_id)`

**Notes**:
- `ON DELETE CASCADE` on role_id: when a role is deleted, its permission associations are removed (FR-009)
- `ON DELETE CASCADE` on permission_id: if a platform permission is removed in a future migration, orphaned associations are cleaned up (edge case from spec)
- No `project_id` column needed — project scope is inherited through the role's `project_id`

## Existing Entities (Modified)

### AgentRoleResponse (API model — extended)

Added field:

| Field | Type | Description |
|-------|------|-------------|
| `permissions` | `List[String]` | List of assigned permission identifiers (e.g., `["git_commit", "send_order"]`) |

### AddAgentRoleRequest (API model — extended)

Added field:

| Field | Type | Description |
|-------|------|-------------|
| `permission_ids` | `Option[List[String]]` | Optional list of permission identifiers to assign. When provided, sets the role's permissions. |

### UpdateAgentRoleRequest (API model — extended)

Added field:

| Field | Type | Description |
|-------|------|-------------|
| `permission_ids` | `Option[List[String]]` | Optional list of permission identifiers. When provided, replaces all existing permissions. When omitted, permissions unchanged. |

## Relationships

```
platform_permissions (global catalog)
    1 ──── * project_agent_role_permissions (join)
    * ──── 1 project_agent_roles (per project)
                    * ──── 1 projects
```

- One permission can be assigned to many roles (across many projects)
- One role can have many permissions
- Role-permission associations are project-scoped (via the role)

## Migration: V024__role_permissions.sql

```sql
-- Platform permission catalog (global, immutable at runtime)
CREATE TABLE platform_permissions (
    id          VARCHAR(50) PRIMARY KEY,
    label       VARCHAR(100) NOT NULL,
    description VARCHAR(500) NOT NULL,
    category    VARCHAR(50)  NOT NULL
);

-- Role-permission join table (per project, via role)
CREATE TABLE project_agent_role_permissions (
    role_id       UUID        NOT NULL REFERENCES project_agent_roles(id) ON DELETE CASCADE,
    permission_id VARCHAR(50) NOT NULL REFERENCES platform_permissions(id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);

CREATE INDEX idx_role_permissions_role ON project_agent_role_permissions(role_id);
CREATE INDEX idx_role_permissions_perm ON project_agent_role_permissions(permission_id);

-- Seed the 28 platform permissions
INSERT INTO platform_permissions (id, label, description, category) VALUES
-- Channel permissions
('send_order',              'Send Order',              'Send task orders to subordinate or peer agents',              'channel'),
('send_peer_message',       'Send Peer Message',       'Send messages to peer agents in the workflow',                'channel'),
('send_response',           'Send Response',           'Send responses back to the ordering agent or user',          'channel'),
-- Git permissions
('git_commit',              'Git Commit',              'Commit changes to the assigned feature branch',              'git'),
('git_read',                'Git Read',                'Read files from the project git repository',                 'git'),
('create_branch',           'Create Branch',           'Create new feature branches in the repository',             'git'),
('merge_feature',           'Merge Feature',           'Merge feature branches into integration branches',          'git'),
('request_protected_merge', 'Request Protected Merge', 'Request human approval for protected branch merges',        'git'),
-- File I/O permissions
('file_write',              'File Write',              'Write files within the task scoped workspace',               'file_io'),
-- Operational permissions
('ai_complete',             'AI Completion',           'Call AI providers for text completion and reasoning',        'operational'),
('shell_exec',              'Shell Execute',           'Execute shell commands in sandboxed environments',           'operational'),
('spawn_child',             'Spawn Child',             'Create child tasks in the task execution tree',              'operational'),
('internet_search',         'Internet Search',         'Perform web searches for research purposes',                'operational'),
('present_design',          'Present Design',          'Present UI/UX designs to users for feedback',               'operational'),
('escalate',                'Escalate',                'Escalate decisions to the ordering organizer agent',         'operational'),
('request_tools',           'Request Tools',           'Request development tools such as LSP servers',              'operational'),
('task_complete',           'Task Complete',            'Signal task completion via tool invocation',                 'operational'),
-- Spawn permissions
('spawn_architect',         'Spawn Architect',         'Create new Architect agent instances',                      'spawn'),
('spawn_designer',          'Spawn Designer',          'Create new Designer agent instances',                       'spawn'),
('spawn_merge_master',      'Spawn Merge Master',      'Create new Merge Master agent instances',                   'spawn'),
('spawn_developer',         'Spawn Developer',         'Create new Developer agent instances',                      'spawn'),
-- Authority grants
('initiate_analysis',       'Initiate Analysis',       'Authority to begin the analysis workflow',                  'authority'),
('refine_scope',            'Refine Scope',            'Authority to refine project scope with the user',           'authority'),
('approve_design',          'Approve Design',          'Authority to approve architectural design decisions',       'authority'),
('assign_task',             'Assign Task',             'Authority to assign implementation tasks to agents',        'authority'),
('approve_merge',           'Approve Merge',           'Authority to approve branch merge decisions',               'authority'),
('approve_ux_review',       'Approve UX Review',       'Authority to approve UX design feedback',                   'authority'),
('approve_security_review', 'Approve Security Review', 'Authority to approve security review findings',             'authority');
```

## Validation Rules

- **Permission IDs**: Must exist in `platform_permissions` table (FK enforced at DB level, also validated in application for clear error messages per FR-007)
- **Uniqueness**: Composite PK `(role_id, permission_id)` prevents duplicate assignments
- **Cascade**: Deleting a role cascades to permission associations (FR-009)
- **No empty check**: A role with zero permissions is valid (edge case from spec)
