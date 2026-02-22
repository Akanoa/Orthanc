# Feature Specification: Seed Project Roles

**Feature Branch**: `056-seed-project-roles`
**Created**: 2026-02-22
**Status**: Draft
**Input**: User description: "Seed new projects with pre-defined agent roles (Analyst, Architect, Designer, Merge Master, Developer) with default contexts and spawn permissions. Update ADR-0011."

## Clarifications

### Session 2026-02-22

- Q: Who can spawn Developers? No role was listed as their spawner. → A: Architect can also spawn Developers (in addition to Designer and Merge Master).
- Q: Should existing projects (created before this feature) receive seeded roles retroactively? → A: No. Only seed new projects going forward; existing projects must add roles manually.

## User Scenarios & Testing

### User Story 1 - Automatic Role Seeding on Project Creation (Priority: P1)

When a user creates a new project, the system automatically populates it with five pre-defined agent roles: Analyst, Architect, Designer, Merge Master, and Developer. Each role comes with a meaningful default context that describes the agent's persona, responsibilities, and purpose. This eliminates the manual setup burden and ensures every project starts with a consistent role structure aligned with the Orthanc "virtual company" metaphor.

**Why this priority**: Without automatic seeding, every new project starts empty and requires manual role creation. This is the core value — getting projects operational immediately.

**Independent Test**: Create a new project and verify that five roles appear in the role list, each with a non-empty default context describing the agent persona.

**Acceptance Scenarios**:

1. **Given** a user creates a new project, **When** the project is successfully created, **Then** five agent roles (Analyst, Architect, Designer, Merge Master, Developer) are automatically created in the project with their default contexts.
2. **Given** a newly created project with seeded roles, **When** the user views the project's agent roles, **Then** each role displays its label and a default context describing the agent's persona and purpose.
3. **Given** seeded roles exist in a project, **When** the user edits a seeded role's label or context, **Then** the changes are saved normally (seeded roles are fully editable like user-created roles).
4. **Given** seeded roles exist in a project, **When** the user deletes a seeded role, **Then** the role is removed (seeded roles are deletable if unassigned, same rules as user-created roles).
5. **Given** role seeding fails for any reason during project creation, **When** the error occurs, **Then** the project is still created successfully (seeding failure must not block project creation) and the user can manually add roles later.

---

### User Story 2 - Spawn Permission Model (Priority: P2)

Each role defines which other roles it is permitted to spawn (instantiate as new agent sessions). This spawn hierarchy establishes the organizational structure of the virtual company:

- **Analyst**: Can spawn Architects. The Analyst is a unique role — no other role may spawn another Analyst.
- **Architect**: Can spawn Designers, Merge Masters, and Developers. Cannot spawn Analysts (Analyst remains unique).
- **Designer**: Cannot spawn other roles.
- **Merge Master**: Cannot spawn other roles.
- **Developer**: Cannot spawn other roles.

Spawn permissions are stored as part of the role definition and can be viewed and edited by the user.

**Why this priority**: Spawn permissions define the organizational hierarchy of the virtual company. They are necessary metadata for future orchestration but the seeding (P1) delivers standalone value without them.

**Independent Test**: After project creation, inspect each seeded role's spawn permissions and verify the correct target roles are listed. Edit a role's spawn permissions and verify persistence.

**Acceptance Scenarios**:

1. **Given** a newly created project with seeded roles, **When** the user views the Analyst role details, **Then** the spawn permissions show "Architect" as the only spawnable role.
2. **Given** a newly created project with seeded roles, **When** the user views the Architect role details, **Then** the spawn permissions show "Designer", "Merge Master", and "Developer" as spawnable roles.
3. **Given** a newly created project, **When** the user views Designer, Merge Master, or Developer role details, **Then** spawn permissions are empty (these roles cannot spawn other roles).
4. **Given** a role with spawn permissions, **When** the user edits the spawn permissions to add or remove target roles, **Then** the changes persist across page reloads.
5. **Given** a role referenced as a spawn target by another role, **When** the user attempts to delete the target role, **Then** deletion proceeds normally (spawn permissions are referential metadata, not a blocking constraint).

---

### User Story 3 - ADR-0011 Update with Full Role Taxonomy (Priority: P3)

The existing ADR-0011 (Agent Role Taxonomy) documents only three roles: Architect, Merge Master, and Developer. It must be updated to include Analyst and Designer with their responsibilities, authority, default grade, peer communication settings, and spawn permissions.

**Why this priority**: The ADR is a documentation artifact. It captures the architectural decision but does not block implementation of P1 or P2.

**Independent Test**: Review the updated ADR-0011 and confirm all five roles are documented with consistent structure, including the new spawn permission section.

**Acceptance Scenarios**:

1. **Given** the existing ADR-0011, **When** the update is applied, **Then** the role taxonomy table includes all five roles: Analyst, Architect, Designer, Merge Master, Developer.
2. **Given** the updated ADR-0011, **When** reviewed, **Then** each role has documented: responsibilities, authority, default grade, peer communication setting, and spawn permissions.
3. **Given** the updated ADR-0011, **When** reviewed, **Then** the Analyst role is documented as having direct user interaction, internet search capability, and unique-per-project constraint.
4. **Given** the updated ADR-0011, **When** reviewed, **Then** the Designer role is documented as responsible for UI/UX with direct user interaction capability.

---

### Edge Cases

- What happens if role seeding is run on a project that already has roles with conflicting labels? Seeding skips roles whose labels already exist (idempotent — does not overwrite user customizations).
- What happens if the default context text exceeds the 5000-character database limit? Pre-defined contexts must be validated to stay within the limit before release.
- What happens if a user creates a role with the same label as a pre-defined role before seeding runs? The seeding operation skips that label to avoid duplicates.
- What happens if spawn permissions reference a role that has been deleted? The spawn permission entry is removed when the target role is deleted.
- What about projects created before this feature? They are not retroactively seeded. Users must add roles manually to existing projects.

## Requirements

### Functional Requirements

- **FR-001**: System MUST automatically create five agent roles (Analyst, Architect, Designer, Merge Master, Developer) when a new project is created.
- **FR-002**: Each seeded role MUST include a default context (text up to 5000 characters) describing the agent's persona, responsibilities, and purpose.
- **FR-003**: Seeded roles MUST be fully editable and deletable by the user, following the same rules as user-created roles.
- **FR-004**: Role seeding MUST be idempotent — if a role with the same label already exists in the project, it is skipped without error.
- **FR-005**: Role seeding failure MUST NOT prevent project creation. The project is created even if seeding fails.
- **FR-006**: Each role MUST have an optional list of spawn permissions identifying which other roles it can instantiate.
- **FR-007**: Spawn permissions MUST reference roles by identity (not by label) to survive label renames.
- **FR-008**: Users MUST be able to view and edit spawn permissions for any role in their project.
- **FR-009**: Users MUST be able to view spawn permissions displayed on the role detail/edit form.
- **FR-010**: The system MUST store the following pre-defined spawn hierarchy: Analyst can spawn Architect; Architect can spawn Designer, Merge Master, and Developer; Designer, Merge Master, and Developer cannot spawn any roles.
- **FR-011**: ADR-0011 MUST be updated to document all five roles with their spawn permissions, responsibilities, authority, grade, and peer communication settings.
- **FR-012**: The Analyst role MUST be documented as having: direct user interaction, internet search capability, and unique-per-project constraint.
- **FR-013**: The Designer role MUST be documented as having: UI/UX responsibility and direct user interaction capability.
- **FR-014**: The Developer role MUST be documented as: implementation-focused, does not take initiative, and can request tools (e.g., LSP server).

### Key Entities

- **Agent Role (existing)**: A project-scoped role with label, default context, and timestamps. Extended with spawn permissions.
- **Spawn Permission**: A directional relationship between two roles within the same project — the source role is permitted to instantiate agents of the target role.
- **Role Seed Template**: The definition of a pre-defined role (label, default context, spawn targets) used during project creation. This is static configuration, not a user-facing entity.

## Success Criteria

### Measurable Outcomes

- **SC-001**: 100% of newly created projects contain all five pre-defined roles within 2 seconds of project creation.
- **SC-002**: Each seeded role has a non-empty default context that describes the agent persona in at least 100 characters.
- **SC-003**: Users can view and modify spawn permissions for any role without errors.
- **SC-004**: Role seeding does not increase project creation time by more than 500 milliseconds.
- **SC-005**: Seeding is idempotent — running it twice on the same project produces no duplicates and no errors.

## Assumptions

- The five pre-defined roles (Analyst, Architect, Designer, Merge Master, Developer) represent the standard virtual company structure. Users can add custom roles beyond these five.
- Spawn permissions are metadata that will be consumed by future orchestration features. This feature stores and displays them but does not implement the actual agent spawning logic.
- The "unique per project" constraint for the Analyst role is a guideline documented in the ADR and role context, not a hard system enforcement at this stage. Enforcing singleton constraints is deferred to the orchestration layer.
- Default contexts are written in English and describe the agent persona from a second-person perspective ("You are the Analyst...").
- The existing `project_agent_roles` table and CRUD operations from feature 055 are fully functional and can be extended.
- Role seeding applies only to newly created projects. Existing projects are not retroactively seeded — users can manually create roles for them.

## Scope Boundaries

### In Scope

- Automatic role seeding on project creation
- Spawn permission data model and storage
- Spawn permission UI (view/edit on role form)
- ADR-0011 update with all five roles
- Default context definitions for all five roles

### Out of Scope

- Runtime agent spawning/orchestration logic (future feature)
- Enforcement of singleton Analyst constraint (deferred to orchestration)
- Permission set / authority model changes (already in ADR-0011, no implementation needed here)
- Context profile implementation (ADR-0011 concept, separate from this feature)
- Capability grade assignment to providers (existing feature, not modified)

## Security Considerations

No new attack surface. Seeded data (role labels and default contexts) is non-sensitive configuration text. Spawn permissions are project-scoped metadata with no security implications. All operations use existing authentication (session cookie) and project membership authorization. No secrets, credentials, or PII are introduced.
