# Feature Specification: Platform Permission Catalog for Agent Roles

**Feature Branch**: `057-role-permissions`
**Created**: 2026-02-22
**Status**: Draft
**Input**: User description: "We have defined roles but not associated rights like doing web search, git push, read file, write file and so on. These actions are distilled in already written ADRs. They are defined by the platform and not user defined so no need of 'AI rights management' UI. But we need to materialize them to associate them to roles which are user defined."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Platform provides a fixed permission catalog (Priority: P1)

The platform ships with a fixed catalog of permissions derived from the ADRs (e.g., `git_commit`, `git_read`, `file_write`, `shell_exec`, `internet_search`, `send_order`, `spawn_child`, etc.). These permissions are platform-defined constants -- project owners cannot create, rename, or delete them. When a project is created and roles are seeded, each role is automatically assigned its default set of permissions as defined in ADR-0011.

**Why this priority**: Without the permission catalog materialized in the database, there is nothing to associate with roles. This is the foundation for all downstream permission enforcement.

**Independent Test**: After creating a new project, call the API to list permissions for any seeded role (e.g., Architect). Verify the response includes the expected permissions (`git_commit`, `create_branch`, `send_order`, `spawn_designer`, `spawn_merge_master`, `spawn_developer`, `approve_design`, `assign_task`).

**Acceptance Scenarios**:

1. **Given** a freshly created project with seeded roles, **When** a user retrieves the permissions for the "Analyst" role, **Then** the response lists exactly the permissions defined for Analyst in ADR-0011 (e.g., `send_order`, `send_peer_message`, `send_response`, `internet_search`, `spawn_architect`, `initiate_analysis`, `refine_scope`).
2. **Given** a freshly created project, **When** a user retrieves the full permission catalog via API, **Then** all platform-defined permissions are listed with their display labels and descriptions, and no project-specific or custom permissions exist.
3. **Given** a seeded role with default permissions, **When** a user reads the role detail via the existing role API, **Then** the response includes a `permissions` field listing assigned permission identifiers.

---

### User Story 2 - Assign and remove permissions on user-defined roles (Priority: P2)

Project owners can customize which permissions are assigned to any role in their project (both seeded and user-created roles). Permissions are assigned from the fixed platform catalog. When creating or editing a role, owners can select which permissions to grant. Removing a permission from a role does not delete the permission from the catalog -- it only removes the association.

**Why this priority**: Customization of role permissions is the primary user-facing value. However, it depends on the catalog (US1) existing first.

**Independent Test**: Create a custom role via API, assign a subset of permissions, then update the role to add/remove permissions. Verify each change is reflected in the role's permission list.

**Acceptance Scenarios**:

1. **Given** a project with the permission catalog available, **When** a user creates a new role with `permission_ids: ["git_commit", "git_read", "file_write"]`, **Then** the role is created and its `permissions` list contains exactly those three identifiers.
2. **Given** a role with permissions `["git_commit", "git_read"]`, **When** a user updates the role with `permission_ids: ["git_commit", "file_write"]`, **Then** the role's `permissions` are replaced to `["git_commit", "file_write"]` (git_read removed, file_write added).
3. **Given** a user attempts to assign a non-existent permission identifier (e.g., `"fly_to_moon"`), **When** the request is submitted, **Then** the system rejects it with a validation error listing the invalid permission(s).
4. **Given** a role with permissions assigned, **When** the role is deleted, **Then** all permission associations for that role are also removed.

---

### User Story 3 - Permission list displayed on role cards in the UI (Priority: P3)

When viewing the project detail page, each role card displays the permissions assigned to that role as small badges (similar to how spawn targets are displayed). The permission catalog is loaded once and used to resolve display labels. No separate "permission management" UI is needed -- permissions are managed through the existing role add/edit form as a multi-select list.

**Why this priority**: UI visualization is important for usability but the system is functional without it (API-only). It builds on US1 and US2.

**Independent Test**: Navigate to a project detail page, expand the AI Providers section, and verify that seeded role cards show permission badges. Edit a role, toggle permissions on/off, save, and verify the card updates.

**Acceptance Scenarios**:

1. **Given** a project with seeded roles, **When** a user views the role cards, **Then** each role card displays its assigned permissions as badges with human-readable labels.
2. **Given** a user clicks "Edit" on a role card, **When** the edit form opens, **Then** a multi-select list of all available permissions is shown with the role's current permissions pre-selected.
3. **Given** a user modifies permissions in the edit form and saves, **When** the form closes, **Then** the role card immediately reflects the updated permission badges without requiring a page reload.

---

### Edge Cases

- What happens when a role has zero permissions assigned? The role exists but grants no capabilities. The UI shows a "No permissions" indicator in place of the badge list.
- What happens when a new platform version introduces additional permissions? Existing roles are unaffected -- new permissions are not auto-assigned to existing roles. Only newly seeded roles (from new projects) get the updated defaults.
- What happens when a permission is removed from the platform catalog in a future version? A migration must clean up orphaned associations. This is a future concern and out of scope for this feature.
- How does multi-role agent permission resolution work? Per ADR-0011, the effective permission set is the union of all assigned roles' permissions. This is a runtime concern for the orchestrator, not for this feature's storage layer.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST define a fixed permission catalog containing all permissions from ADR-0011 (role permissions and authority grants) and ADR-0015 (capabilities: `ai_complete`, `git_commit`, `git_read`, `file_write`, `shell_exec`, `spawn_child`).
- **FR-002**: Each permission in the catalog MUST have a unique identifier (snake_case string), a human-readable display label, and a short description.
- **FR-003**: The permission catalog MUST be platform-defined and immutable from the user's perspective -- users cannot create, modify, or delete permissions.
- **FR-004**: The system MUST store permission-to-role associations per project, supporting many-to-many relationships (one role can have multiple permissions, one permission can be assigned to multiple roles).
- **FR-005**: When a new project is created and roles are seeded (per feature 056), each seeded role MUST be automatically assigned its default permissions as defined in ADR-0011.
- **FR-006**: The role add/update API MUST accept an optional `permission_ids` field (list of permission identifiers) to set the role's permissions. When provided, it replaces all existing permission associations for that role.
- **FR-007**: The system MUST validate that all permission identifiers in a request exist in the platform catalog. Invalid identifiers MUST be rejected with a clear error message.
- **FR-008**: The role list and detail API responses MUST include the `permissions` field containing the list of assigned permission identifiers (and optionally their display labels).
- **FR-009**: Deleting a role MUST cascade-delete all its permission associations.
- **FR-010**: The system MUST expose an API endpoint to list all available permissions from the platform catalog (for UI consumption and client discovery).
- **FR-011**: The UI MUST display assigned permissions as badges on each role card.
- **FR-012**: The role add/edit form in the UI MUST include a multi-select control for permissions, populated from the platform catalog, with current assignments pre-selected during editing.

### Key Entities

- **Permission**: A platform-defined capability or action that an agent role can perform. Identified by a unique string key (e.g., `git_commit`). Has a display label (e.g., "Git Commit") and a description (e.g., "Commit changes to feature branches"). Immutable -- defined by the platform, not user-configurable.
- **Role-Permission Association**: A join between a project's agent role and a permission from the catalog. Scoped to a project (via the role's project ownership). Many-to-many relationship.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: After creating a new project, all 5 seeded roles have their correct default permissions assigned (verifiable via API within 1 second of project creation).
- **SC-002**: The permission catalog contains at least 15 distinct permissions covering all ADR-0011 role permissions, authority grants, and ADR-0015 capabilities.
- **SC-003**: Users can assign or remove permissions on any role in under 3 interactions (open edit form, toggle permissions, save).
- **SC-004**: The role permission list API response adds less than 50ms overhead compared to the existing role list endpoint.
- **SC-005**: 100% of permission identifiers used in seed defaults match entries in the platform catalog (no orphaned references).

## Security Considerations

No new attack surface. All new and modified endpoints require session-cookie authentication (existing `securedEndpoint` pattern). Permission identifiers are non-sensitive platform constants — no secrets are introduced. The permission catalog is read-only from the user's perspective; no mutation endpoint exists beyond the Flyway migration.

## Assumptions

- The permission catalog is static for a given platform version. Changes to the catalog happen via code/migration updates, not at runtime.
- Permission enforcement (actually checking permissions at task execution time) is a separate concern for the orchestrator and is NOT in scope for this feature. This feature only materializes the data model and CRUD.
- The existing role seeding mechanism (feature 056) will be extended to include permission seeding, not replaced.
- Permissions are flat (no hierarchy or inheritance). The union semantics for multi-role agents are a runtime concern per ADR-0011.
- The permission identifier namespace is global (not per-project). All projects see the same catalog.

## Out of Scope

- Permission enforcement at runtime (orchestrator responsibility)
- User-defined custom permissions
- Permission hierarchies or grouping
- Separate "Permission Management" UI page -- permissions are managed inline on the role form
- Capability grade inference from permissions (already handled by ADR-0010)
