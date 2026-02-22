# Feature Specification: Agent Role Management

**Feature Branch**: `055-agent-roles`
**Created**: 2026-02-22
**Status**: Draft
**Input**: User description: "Each AI provider may be associated with a role: analyst, architect, designer, merge master, developer, ... We need a role management which defines these roles. A role has a default context which describes to the agent who it is and what its purpose is. An AI provider can be used for more than one role."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Define Agent Roles for a Project (Priority: P1)

As a project owner, I want to define roles (e.g. architect, developer, analyst) within my project so that each AI agent knows what persona it should adopt and what its responsibilities are.

**Why this priority**: Roles are the foundational entity. Without role definitions, no assignment to providers is possible and the feature has no value.

**Independent Test**: Can be fully tested by creating, listing, editing, and deleting roles via the UI and API. Delivers immediate organizational value by letting users define the team structure of their virtual company.

**Acceptance Scenarios**:

1. **Given** a project with no roles, **When** the user creates a role named "Architect" with a context describing its purpose, **Then** the role appears in the project's role list with its label and context.
2. **Given** a project with existing roles, **When** the user edits a role's label or context, **Then** the changes are persisted and visible immediately.
3. **Given** a project with a role that is not assigned to any provider, **When** the user deletes that role, **Then** the role is removed from the list.
4. **Given** a project with a role that is still assigned to one or more providers, **When** the user tries to delete it, **Then** the system prevents deletion and shows which providers reference the role.

---

### User Story 2 - Assign Roles to AI Providers (Priority: P2)

As a project owner, I want to assign one or more roles to each AI provider so that the system knows which agents can fulfill which responsibilities.

**Why this priority**: Assigning roles to providers is the core linking mechanism. It depends on roles existing (P1) but unlocks the main value proposition — mapping providers to team functions.

**Independent Test**: Can be tested by selecting roles on an existing provider and verifying assignments persist. Delivers the ability to build a "virtual team" by associating providers with functions.

**Interaction Pattern**: Role assignment is done via a multi-select control (checkboxes or tag picker) directly within the provider add/edit form, consistent with how credentials are already selected on providers.

**Acceptance Scenarios**:

1. **Given** a project with roles and providers, **When** the user edits a provider and selects the "Developer" role from the multi-select, **Then** the provider's detail shows "Developer" as an assigned role.
2. **Given** a provider already assigned to "Developer", **When** the user edits it and also selects "Analyst", **Then** the provider shows both roles.
3. **Given** two providers, **When** the user assigns "Architect" to both, **Then** both providers show "Architect" in their role list — a role can be shared across providers.
4. **Given** a provider with an assigned role, **When** the user removes that role assignment, **Then** the provider no longer shows that role, but the role itself still exists.

---

### User Story 3 - View Role Context on Provider Cards (Priority: P3)

As a project owner, I want to see the assigned roles and their context when browsing providers so that I understand what purpose each provider is configured to serve without navigating away.

**Why this priority**: This is a usability enhancement that makes the provider list more informative. The feature works without it, but the user experience is significantly improved.

**Independent Test**: Can be tested by verifying that role names are visible on provider cards and that context text is accessible via an expandable detail or tooltip.

**Acceptance Scenarios**:

1. **Given** a provider assigned to "Architect" (which has context "You are a software architect responsible for system design decisions..."), **When** the user views the provider card, **Then** the role name is displayed and the context is accessible (e.g. via expandable detail).
2. **Given** a provider with multiple roles, **When** the user views its details, **Then** all assigned role names are visible.

---

### Edge Cases

- What happens when the user creates a role with a label that already exists in the same project? The system rejects it with a clear error message ("already exists").
- What happens when a role's context is left empty? The system allows it — context is optional. The role acts as a label-only tag until context is provided.
- What happens when a provider is deleted that has role assignments? The role assignments are removed (cascade), but the roles themselves are preserved.
- What happens when a credential is changed on a provider that has role assignments? The role assignments are unaffected — they are tied to the provider, not the credential.
- What is the maximum length for a role label? 100 characters, consistent with other label fields in the system.
- What is the maximum length for role context? 5,000 characters, sufficient for a detailed system prompt / persona description.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST allow users to create named roles scoped to a project, each with an optional default context (free-text description of the agent's persona and purpose).
- **FR-002**: System MUST enforce unique role labels within a project — two roles in the same project cannot have the same label.
- **FR-003**: System MUST allow users to list all roles defined for a project, sorted alphabetically by label.
- **FR-004**: System MUST allow users to update a role's label and/or context.
- **FR-005**: System MUST allow users to delete a role only if it is not currently assigned to any provider. If it is assigned, the system MUST reject the deletion and list the providers referencing it.
- **FR-006**: System MUST allow users to assign one or more roles to an AI provider via a multi-select control on the provider add/edit form (many-to-many relationship between providers and roles).
- **FR-007**: System MUST allow the same role to be assigned to multiple providers.
- **FR-008**: System MUST allow users to remove a role assignment from a provider without deleting the role itself.
- **FR-009**: System MUST display assigned roles on each provider card in the UI.
- **FR-010**: System MUST cascade-delete role assignments when a provider is deleted, preserving the role definitions.
- **FR-011**: System MUST cascade-delete all roles and their assignments when a project is deleted.
- **FR-012**: System MUST create audit entries for role creation, update, deletion, and assignment changes.

### Key Entities

- **Role**: A named agent persona scoped to a project. Has a unique label (within the project) and an optional default context that describes who the agent is and what it does. Examples: "Architect", "Developer", "Analyst", "Designer", "Merge Master".
- **Role Assignment**: A link between a role and an AI provider. Many-to-many: a provider can have multiple roles, and a role can be assigned to multiple providers.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can create, edit, and delete roles within 3 clicks from the project page.
- **SC-002**: Users can assign or remove a role from a provider in a single action (no page reload required).
- **SC-003**: Role assignments are immediately visible on provider cards after modification.
- **SC-004**: System prevents data integrity violations — deleting a role that is in use is blocked with a clear explanation.
- **SC-005**: All role and assignment operations are auditable — every change creates a traceable audit entry.

## Security Considerations

No new attack surface introduced. This feature uses the existing authorization model: session-based authentication + project membership check + ManageAnyProject permission gate (same as AI credentials and providers). Role context is plain text with no secrets. No new endpoints are publicly accessible.

## Assumptions

- Role management follows the same authorization model as existing AI provider management: project owners and users with ManageAnyProject permission can manage roles.
- Roles are project-scoped, not tenant-scoped. Each project defines its own set of roles independently.
- The "default context" field is plain text, not structured data. It will be used as a system prompt or persona description when the agent is invoked.
- The UI for role management will be placed within the AI Providers section of the project page, as a new subsection (similar to the existing Credentials and Provider Configurations subsections).
- Role labels are case-sensitive (e.g. "Developer" and "developer" are treated as different roles).
- No predefined/seeded roles are created when a project is initialized. Users define all roles from scratch. Predefined role templates with curated descriptions are a planned future enhancement.

## Clarifications

### Session 2026-02-22

- Q: How should users assign roles to AI providers? → A: Multi-select on the provider edit form (role checkboxes/tags within the existing provider add/edit form).
- Q: Should new projects start with predefined role templates? → A: No, start empty. Predefined templates with proper descriptions will be a future enhancement.
- Q: Should roles have a user-defined display order? → A: No, alphabetical sort by label.
