# Research: Platform Permission Catalog for Agent Roles

**Feature**: 057-role-permissions
**Date**: 2026-02-22

## Decision 1: Permission Storage Strategy

**Decision**: Store permissions in a `platform_permissions` database table seeded via Flyway migration, with a `project_agent_role_permissions` join table for role associations.

**Rationale**: The spec requires permissions to be queryable via API (FR-010), associated with roles per project (FR-004), and validated on assignment (FR-007). A database table enables all three natively with foreign key constraints. The alternative (Scala enum + join table with string keys) was considered but rejected because it would require application-level validation instead of database-level FK constraints.

**Alternatives considered**:
- **Scala enum only (no DB table)**: Simpler, but breaks FR-010 (no API to list with labels/descriptions without hardcoding in the endpoint). Also makes validation on assignment app-level rather than DB-level.
- **Config file**: Unnecessary complexity for static data. Flyway migration is the established pattern for seed data in this project.

## Decision 2: Permission Identifier Namespace

**Decision**: Use flat snake_case string identifiers (e.g., `git_commit`, `send_order`, `approve_design`). No hierarchy, no namespacing by category.

**Rationale**: ADR-0011 and ADR-0015 already use this convention. The spec explicitly states permissions are flat (no hierarchy). Categories are informational only (for UI grouping) and stored as a column, not a namespace prefix.

**Alternatives considered**:
- **Dotted namespace** (e.g., `git.commit`, `channel.send_order`): Adds parsing complexity for no benefit since there's no permission inheritance.
- **UUID identifiers**: Would require lookup for every human interaction. String keys are self-documenting.

## Decision 3: Permission Seeding Approach

**Decision**: Extend `AgentRoleService.seedDefaultRoles()` to also seed permission associations using a `defaultPermissionIds` field added to `RoleSeedDefinitions.RoleSeed`. The `platform_permissions` table is populated by the Flyway migration (V024) itself — not by application code.

**Rationale**: Platform permissions are truly static (same across all projects, all tenants). Seeding them in the migration ensures they exist before any application code runs. Role-permission associations are per-project (scoped to the role instance) and must be created when roles are seeded, following the existing pattern.

**Alternatives considered**:
- **Application-startup seeding for permissions**: Would run on every startup, adds complexity. Migration runs once.
- **Separate seeding service**: Over-engineering for a one-time insert of 28 rows.

## Decision 4: API Design for Permission Assignment

**Decision**: Add optional `permission_ids: List[String]` field to `AddAgentRoleRequest` and `UpdateAgentRoleRequest`. When provided, it replaces all permission associations (delete + re-insert pattern, same as spawn targets). Add `permissions: List[String]` to `AgentRoleResponse`.

**Rationale**: Follows the existing spawn_target_ids pattern exactly. Replace-all semantics are simpler than delta operations and match FR-006 ("replaces all existing permission associations").

**Alternatives considered**:
- **Separate endpoints** (POST/DELETE per permission): More RESTful but unnecessary overhead for a small set. The replace-all pattern is already established for spawn targets.
- **Delta operations** (add/remove): More complex API surface for minimal benefit.

## Decision 5: Permission Catalog Endpoint

**Decision**: `GET /api/v1/permissions` — a simple authenticated endpoint that returns the full catalog. No project scoping needed since the catalog is global.

**Rationale**: FR-010 requires an endpoint for UI consumption. The catalog is the same for all projects, so no project-scoping is needed. Authentication is still required per constitution (Security by Default).

**Alternatives considered**:
- **Project-scoped** (`GET /api/v1/projects/{pid}/permissions`): Unnecessary since the catalog is global. Would confuse the mental model.
- **Unauthenticated**: Violates constitution III (Security by Default). Permission names aren't sensitive but the endpoint should still require auth.

## Decision 6: UI Display Pattern

**Decision**: Display permissions as small badges on role cards (same visual pattern as spawn target badges). Use a multi-select checkbox list in the role add/edit form (same pattern as spawn target checkboxes).

**Rationale**: Reuses existing UI patterns. No new CSS classes or components needed. Permissions are displayed as readable labels fetched from the catalog.

**Alternatives considered**:
- **Grouped checkboxes by category**: Better UX for 28 items but adds complexity. Can be a future enhancement.
- **Dropdown multi-select**: Requires a JS component library. Checkbox list is simpler and consistent with spawn targets.

## Permission Catalog (28 entries)

Compiled from ADR-0011 (agent roles) and ADR-0015 (capability model):

### Channel Permissions (3)
| ID | Label | Description |
|----|-------|-------------|
| `send_order` | Send Order | Send task orders to subordinate or peer agents |
| `send_peer_message` | Send Peer Message | Send messages to peer agents in the workflow |
| `send_response` | Send Response | Send responses back to the ordering agent or user |

### Git Permissions (5)
| ID | Label | Description |
|----|-------|-------------|
| `git_commit` | Git Commit | Commit changes to the assigned feature branch |
| `git_read` | Git Read | Read files from the project git repository |
| `create_branch` | Create Branch | Create new feature branches in the repository |
| `merge_feature` | Merge Feature | Merge feature branches into integration branches |
| `request_protected_merge` | Request Protected Merge | Request human approval for protected branch merges |

### File I/O Permissions (1)
| ID | Label | Description |
|----|-------|-------------|
| `file_write` | File Write | Write files within the task scoped workspace |

### Operational Permissions (8)
| ID | Label | Description |
|----|-------|-------------|
| `ai_complete` | AI Completion | Call AI providers for text completion and reasoning |
| `shell_exec` | Shell Execute | Execute shell commands in sandboxed environments |
| `spawn_child` | Spawn Child | Create child tasks in the task execution tree |
| `internet_search` | Internet Search | Perform web searches for research purposes |
| `present_design` | Present Design | Present UI/UX designs to users for feedback |
| `escalate` | Escalate | Escalate decisions to the ordering organizer agent |
| `request_tools` | Request Tools | Request development tools such as LSP servers |
| `task_complete` | Task Complete | Signal task completion via tool invocation |

### Spawn Permissions (4)
| ID | Label | Description |
|----|-------|-------------|
| `spawn_architect` | Spawn Architect | Create new Architect agent instances |
| `spawn_designer` | Spawn Designer | Create new Designer agent instances |
| `spawn_merge_master` | Spawn Merge Master | Create new Merge Master agent instances |
| `spawn_developer` | Spawn Developer | Create new Developer agent instances |

### Authority Grants (7)
| ID | Label | Description |
|----|-------|-------------|
| `initiate_analysis` | Initiate Analysis | Authority to begin the analysis workflow |
| `refine_scope` | Refine Scope | Authority to refine project scope with the user |
| `approve_design` | Approve Design | Authority to approve architectural design decisions |
| `assign_task` | Assign Task | Authority to assign implementation tasks to agents |
| `approve_merge` | Approve Merge | Authority to approve branch merge decisions |
| `approve_ux_review` | Approve UX Review | Authority to approve UX design feedback |
| `approve_security_review` | Approve Security Review | Authority to approve security review findings |

### Default Permissions per Seeded Role (from ADR-0011)

| Role | Default Permissions |
|------|-------------------|
| **Analyst** | `send_order`, `send_peer_message`, `send_response`, `internet_search`, `spawn_architect`, `initiate_analysis`, `refine_scope` |
| **Architect** | `send_order`, `send_peer_message`, `send_response`, `git_commit`, `create_branch`, `spawn_designer`, `spawn_merge_master`, `spawn_developer`, `approve_design`, `assign_task` |
| **Designer** | `send_response`, `send_peer_message`, `present_design`, `approve_ux_review` |
| **Merge Master** | `send_order`, `send_peer_message`, `send_response`, `git_commit`, `create_branch`, `merge_feature`, `request_protected_merge`, `approve_merge` |
| **Developer** | `send_response`, `escalate`, `git_commit`, `create_branch`, `request_tools` |
