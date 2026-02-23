# Feature Specification: Project Startup Wizard

**Feature Branch**: `060-project-startup-wizard`
**Created**: 2026-02-23
**Status**: Draft
**Input**: User description: "Guided flow on new project to create AI provider, credentials, select role, and start chatting with an agent."

## Clarifications

### Session 2026-02-23

- Q: Which user stories should e2e tests cover? → A: All 4 user stories + edge cases (cancel mid-wizard, re-enter wizard, form validation errors).
- Q: Where is the "Start the project" button placed? → A: Prominent CTA card in the project page body. The CTA disappears permanently once the project has an active agent — it is a one-time onboarding element.
- Q: What is the wizard step indicator style? → A: Single inline form with progressive disclosure (not a multi-step wizard). All fields are presented in one form; sections expand/collapse based on what's missing. Reuses the existing "__new__" inline pattern for credential creation within the provider form, and adds an inline role name field when no roles exist.
- Q: How do e2e tests seed initial mock state? → A: JS injection — e2e tests call exposed mock store functions to seed/reset state before each test.
- Q: Does entity creation (credentials, providers, roles) use real API calls or mock data? → A: Real API calls. Credential, provider, and role creation go through existing backend endpoints. Only the CTA visibility state ("has the project been started?") is a frontend-only concern tracked client-side until a backend endpoint is added.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Happy Path: Start a Project with Existing Setup (Priority: P1)

A user has just created a new project. The project already has at least one AI provider (with credentials) and at least one agent role defined. The user clicks the "Start the project" CTA card, sees a single inline form with a role selector (the Analyst role is pre-selected if it exists, otherwise the first available role), and clicks "Start chatting" to be taken to the chat interface with a newly created agent.

**Why this priority**: This is the core value — getting users from a new project to an active agent conversation in the fewest steps possible. It covers the most common scenario for projects that already have organizational defaults configured.

**Independent Test**: Can be fully tested by seeding mock data with AI providers, credentials, and roles, then verifying the CTA card expands into a form with role selection and navigates to chat on submit.

**Acceptance Scenarios**:

1. **Given** a project with at least one AI provider (linked to credentials) and at least one agent role, **When** the user clicks the "Start the project" CTA, **Then** an inline form appears with a role selector, the Analyst role pre-selected if present (otherwise the first role alphabetically).
2. **Given** the inline form is displayed with a role selected, **When** the user clicks "Start chatting", **Then** the CTA card disappears permanently, and the user is navigated to the chat interface for the selected role.
3. **Given** a project with multiple agent roles including "Analyst", **When** the form appears, **Then** "Analyst" is pre-selected as the default.
4. **Given** a project with multiple agent roles but none named "Analyst", **When** the form appears, **Then** the first role alphabetically is pre-selected.

---

### User Story 2 - Guided Setup: No AI Provider Exists (Priority: P1)

A user clicks the "Start the project" CTA on a project that has no AI providers configured. The inline form expands with all required fields visible: credential selection (or inline credential creation if none exist), AI provider configuration (model selector), and role association. The user fills everything in one form and submits to create the provider, then proceeds to start chatting.

**Why this priority**: Equal to P1 because most new projects will have nothing configured yet. Without this flow, the user would need to manually navigate to settings, which defeats the purpose of the guided onboarding.

**Independent Test**: Can be tested by starting from a project with no AI providers, completing the inline form, and verifying the provider appears in the project's configuration and the chat opens.

**Acceptance Scenarios**:

1. **Given** a project with no AI providers, **When** the user clicks "Start the project", **Then** the inline form expands showing credential dropdown, provider configuration fields, and role association — all in a single form.
2. **Given** the form is displayed, **When** the user selects a credential from the dropdown and assigns at least one role, **Then** the form is ready for submission.
3. **Given** the form is displayed and no AI credentials exist, **When** the credential dropdown shows no options, **Then** inline credential creation fields appear automatically (same "__new__" pattern as settings), and the user can fill in provider type, API key, and other required fields within the same form.

---

### User Story 3 - Guided Setup: No Agent Roles Exist (Priority: P2)

A user clicks the "Start the project" CTA and AI providers exist, but no agent roles are defined. The inline form expands with a role name text input (pre-filled with "Analyst") in addition to the provider/credential fields. The user submits the form to create the role and start chatting.

**Why this priority**: Roles are needed before chat can begin, but this scenario is less common than missing providers since some roles may be seeded by default in the future.

**Independent Test**: Can be tested by starting from a project with AI providers but no roles, verifying the inline role name field appears pre-filled with "Analyst", and submitting to create the role and open chat.

**Acceptance Scenarios**:

1. **Given** a project with AI providers but no agent roles, **When** the user clicks "Start the project", **Then** the inline form shows a role name text input pre-filled with "Analyst" instead of role checkboxes.
2. **Given** the inline form with a role name field, **When** the user submits the form, **Then** the role is created and the user is navigated to chat with the newly created role's agent.

---

### User Story 4 - Guided Setup: Complete Cold Start (Priority: P2)

A user clicks the "Start the project" CTA on a completely empty project (no credentials, no providers, no roles). The inline form expands with all sections visible: inline credential creation fields, provider configuration, and a role name field pre-filled with "Analyst". The user fills everything in one form and submits to create all entities and start chatting.

**Why this priority**: This is the most comprehensive flow and covers the worst-case onboarding scenario. It depends on P1 and P2 stories working correctly as individual form sections.

**Independent Test**: Can be tested by starting from a completely empty project and verifying the form shows all creation fields, then submitting to create credentials, provider, role, and open chat.

**Acceptance Scenarios**:

1. **Given** a completely empty project (no credentials, no providers, no roles), **When** the user clicks "Start the project", **Then** the inline form expands with: inline credential creation fields, provider configuration, and a role name field pre-filled with "Analyst".
2. **Given** all fields are filled, **When** the user submits the form, **Then** credentials, AI provider, and role are created, the CTA disappears permanently, and the user is navigated to the chat interface for the newly created role.

---

### Edge Cases

- What happens when the user cancels the form? The form collapses back into the CTA card. No entities are created. Any filled-in data is lost (standard form behavior).
- What happens if the form submission fails (e.g., invalid API key format)? An inline error message is shown within the form, and the user can correct and retry without losing other entered data.
- What happens if the user navigates away and comes back? The CTA card reappears (form state is not persisted). The form re-evaluates the project's current state on each expansion.
- What happens if a role exists but no AI provider is linked to it? The form shows provider configuration fields with the existing role pre-checked for association.
- What happens once a project has an active agent? The CTA card is permanently hidden for that project. The user accesses chat from the existing chat interface.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The project detail page MUST display a "Start the project" CTA card prominently in the page body when the project has no active agent.
- **FR-002**: The CTA card MUST permanently disappear once the project has an active agent (one-time onboarding element).
- **FR-003**: Clicking the CTA MUST expand a single inline form that evaluates the project's readiness and shows only the fields needed for missing prerequisites: credential creation (if none exist), provider configuration (if none exist), and role selection or creation (if none exist).
- **FR-004**: The inline credential creation fields MUST support the same provider types and field logic as the existing credentials form in project settings (Anthropic, OpenAI, Gemini, Ollama, Azure OpenAI).
- **FR-005**: The credential section MUST use the existing "__new__" dropdown pattern: show a credential dropdown if credentials exist, expand inline creation fields if none exist or if the user selects "Create new".
- **FR-006**: The form MUST allow the user to associate one or more roles with the provider being configured, shown as checkboxes if roles exist.
- **FR-007**: If no roles exist, the form MUST replace role checkboxes with a role name text input, pre-filled with "Analyst" as the suggested default.
- **FR-008**: When the project already has providers and roles, the form MUST show only a role selector, pre-selecting the "Analyst" role if one exists (case-insensitive match), otherwise the first role alphabetically.
- **FR-009**: Upon form submission, the system MUST create all necessary entities (credentials, provider, role as applicable) via the existing backend API endpoints, and navigate the user to the chat interface for the selected/created role (the chat mock layer handles agent/conversation creation implicitly on navigation).
- **FR-010**: The form MUST be dismissible — the user can collapse it back to the CTA card without side effects.
- **FR-011**: All form fields MUST display inline error messages on validation failure and allow retry without losing other entered data.
- **FR-012**: Entity creation (credentials, providers, roles) MUST use the existing backend API endpoints — these are real, persisted operations. Only the CTA visibility state ("has the project been started?") is a frontend-only concern, tracked client-side (e.g., localStorage) until a dedicated backend endpoint is added in a future feature.
- **FR-013**: For e2e tests, the mock data layer MUST expose functions to seed and reset the CTA visibility state, and tests MUST use the real API (or its mock equivalent) for entity creation.
- **FR-014**: E2e tests MUST cover all 4 user stories (happy path, missing provider, missing roles, cold start) plus edge cases (cancel form, re-open form after cancel, form validation errors).

### Key Entities

- **AI Credential**: Authentication details for an AI service (provider type, API key, endpoint URL). Belongs to a project.
- **AI Provider**: A configured AI service instance linked to credentials and associated with one or more agent roles. Belongs to a project.
- **Agent Role**: A named role (e.g., "Analyst", "Developer") that defines an agent's purpose within a project. Can be associated with AI providers.
- **Agent**: A running instance of an agent role, created when a user starts a chat session. Linked to a specific role and AI provider.

## Security Considerations

No new attack surface is introduced by this feature. All entity creation (credentials, providers, roles) goes through existing authenticated API endpoints — no new endpoints are added. The only new client-side state is a localStorage boolean flag (`orthanc-started-${projectId}`) that tracks whether the CTA has been dismissed; this is non-sensitive data (a UI preference, not an authorization control). API keys entered in the credential form are transmitted to the existing backend endpoint over the existing authenticated session — they are never stored client-side or logged.

## Assumptions

- The CTA card is placed on the main project page (chat route `#/tenants/:tenantId/projects/:projectId`), replacing the chat interface until the project is started.
- The inline form follows existing UI patterns (form grids, dropdowns, error elements) — no new UI paradigm is introduced.
- Credential, provider, and role creation use existing backend API endpoints (`addAiCredential`, `addAiProvider`, `addAgentRole`) — data is persisted to the database.
- The Analyst role name match is case-insensitive (e.g., "analyst", "Analyst", "ANALYST" all qualify).
- When multiple AI providers exist, the form uses whichever provider is linked to the selected role (if multiple providers serve the same role, the first one is used).
- The "project started" state that hides the CTA is tracked client-side (e.g., localStorage per project) until a backend endpoint is added.
- E2e tests use Playwright (already set up in the project via feature 043).
- E2e tests seed/reset the CTA visibility state via exposed JS functions (`page.evaluate()`). Entity state is managed via real API calls or their mock equivalents.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user with all prerequisites already configured can go from clicking the CTA to an active chat in under 10 seconds (2 interactions: click CTA, click "Start chatting").
- **SC-002**: A user starting from a completely empty project can complete the form and reach an active chat in under 2 minutes.
- **SC-003**: 100% of form submissions show clear success or error feedback within 1 second.
- **SC-004**: The form correctly detects and hides sections for prerequisites that already exist, never asking the user to re-create something already configured.
- **SC-005**: Users can collapse and re-expand the form at any point without duplicate entity creation.
- **SC-006**: All e2e test scenarios (4 user stories + edge cases) pass consistently, with CTA state seeded via JS injection and entities created via real API calls.
