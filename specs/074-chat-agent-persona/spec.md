# Feature Specification: Chat Agent Personas

**Feature Branch**: `074-chat-agent-persona`
**Created**: 2026-03-01
**Status**: Draft
**Input**: User description: "The current UI in chat is misguiding. There is a drop-down on top of the chat which makes selecting a role to chat to. But in fact that's an agent I want to contact. And for debugging I want to be able to spawn a new agent with a role and a specific AI provider. Instead of calling agent by their name, have persona with a firstname could be better. But between parenthesis the role."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Agent Personas with Firstnames (Priority: P1)

As a user, when I open the chat view, I want to see agents displayed as personas with a human firstname followed by their role in parentheses, rather than just a bare role label. For example, instead of seeing "Analyst" in the dropdown and chat messages, I see "Alice (Analyst)". This makes the interaction feel more natural and makes it immediately clear that I'm talking to a distinct agent, not just selecting a function.

The persona firstname is assigned when the agent role is created (either via seed defaults or user-created roles). Each role within a project has a unique persona name.

**Why this priority**: This is the core UX improvement — it reframes the mental model from "picking a role" to "contacting an agent", which is the primary user confusion reported.

**Independent Test**: Can be fully tested by opening the chat view and verifying that the dropdown, message avatars, and sender names all show the persona format "Firstname (Role)" instead of just the role label.

**Acceptance Scenarios**:

1. **Given** a project with seeded default roles, **When** the user opens the chat view, **Then** the dropdown displays each agent as "Firstname (Role)" (e.g., "Alice (Analyst)", "Bruno (Architect)").
2. **Given** an ongoing conversation, **When** the agent sends a message, **Then** the sender name displayed is the persona name with role (e.g., "Alice (Analyst)"), not just "Analyst".
3. **Given** a project with seeded roles, **When** the user creates a new agent role, **Then** the system assigns a unique persona firstname automatically and the new entry appears as "Firstname (NewRole)" in the dropdown.

---

### User Story 2 - Spawn Agent with Specific AI Provider (Priority: P2)

As a user debugging or experimenting, I want to spawn a new chat agent by choosing both a role and a specific AI provider, so I can test different providers against the same role context. Currently the system picks the first linked provider automatically — I want explicit control.

When starting a new conversation, the user can optionally select which AI provider to use for that agent instance. If no provider is explicitly chosen, the system falls back to the default (first linked provider).

**Why this priority**: This is a debugging/power-user feature that adds significant value for provider comparison and troubleshooting, but the core persona UX (P1) must land first.

**Independent Test**: Can be tested by selecting a role, choosing a specific AI provider from a secondary dropdown, sending a message, and verifying the response comes from the selected provider.

**Acceptance Scenarios**:

1. **Given** a role with multiple AI providers linked, **When** the user opens the chat, **Then** a provider selector appears showing all providers available for that role.
2. **Given** a role with only one provider linked, **When** the user opens the chat, **Then** no provider selector is shown (the single provider is used automatically).
3. **Given** the user selects a specific provider, **When** they send a message, **Then** the system routes the request through the chosen provider rather than the default.
4. **Given** the user changes the provider selection mid-conversation, **When** they send a new message, **Then** the new message uses the newly selected provider.

---

### User Story 3 - Editable Persona Names (Priority: P3)

As a user, I want to rename an agent's persona firstname to something meaningful to my team, so the chat feels personalized. For example, renaming the default "Alice (Analyst)" to "Clara (Analyst)" because my team prefers that name.

**Why this priority**: Nice-to-have personalization. The auto-assigned names from P1 provide a good default; manual renaming is a polish feature.

**Independent Test**: Can be tested by editing a role's persona name in the role management UI and verifying the updated name appears in the chat dropdown and messages.

**Acceptance Scenarios**:

1. **Given** an existing agent role with persona name "Alice (Analyst)", **When** the user edits the role and changes the persona name to "Clara", **Then** the dropdown and all future messages display "Clara (Analyst)".
2. **Given** the user tries to set a persona name that is already used by another role in the same project, **When** they save, **Then** the system rejects the change with a clear error message.

---

### Edge Cases

- What happens when two roles are created simultaneously and the system needs to assign unique firstnames? The system should never assign duplicate persona names within a project.
- What happens when a role's label is very long (e.g., "Senior Principal Security Architect")? The dropdown should truncate or wrap gracefully; the persona format remains "Firstname (Full Role Label)".
- What happens when all predefined persona names are exhausted (project has many roles)? The system should generate additional names or allow the user to provide one.
- What happens when a provider selected for a conversation becomes unavailable or is deleted? The system should fall back to the next available provider and notify the user.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST assign a unique persona firstname to each agent role within a project upon creation.
- **FR-002**: System MUST display agents in the chat dropdown using the format "Firstname (Role)" instead of just the role label.
- **FR-003**: System MUST display the persona name with role in message sender labels and avatars throughout the chat view.
- **FR-004**: System MUST persist the persona firstname as part of the agent role data.
- **FR-005**: System MUST ensure persona firstnames are unique within a project scope.
- **FR-006**: System MUST provide a pool of predefined firstnames for automatic assignment (minimum 20 names to support typical project sizes).
- **FR-007**: System MUST allow users to select a specific AI provider when a role has multiple providers linked, via a secondary selector in the chat view.
- **FR-008**: System MUST default to the first linked provider when the user does not explicitly select one.
- **FR-009**: System MUST allow users to edit the persona firstname of an existing agent role.
- **FR-010**: System MUST validate that edited persona names are non-empty, within a reasonable length (1-50 characters), and unique within the project.
- **FR-011**: System MUST seed default roles with predefined persona firstnames (e.g., "Alice" for Analyst, "Bruno" for Architect, "Diana" for Designer, "Marcus" for Merge Master, "Devon" for Developer).
- **FR-012**: System MUST show the selected provider name somewhere visible when a non-default provider is active, so the user knows which provider is handling their messages.

### Key Entities

- **Agent Persona**: An extension of the agent role that adds a firstname. Attributes: persona name (unique per project), associated role, associated project. One-to-one with agent role.
- **Provider Selection**: A user's explicit choice of AI provider for a conversation. Attributes: selected provider reference, associated conversation. Optional — absence means "use default".

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can identify which agent they are chatting with at a glance — the dropdown and message headers show "Firstname (Role)" format in all cases.
- **SC-002**: Users with multi-provider roles can select a specific provider in under 2 interactions (one click to open selector, one click to choose).
- **SC-003**: All five default seeded roles display with unique persona firstnames immediately after project creation.
- **SC-004**: Persona name changes are reflected in the chat UI within the same session without requiring a page reload.
- **SC-005**: No two agent roles within the same project share the same persona firstname at any point.

## Assumptions

- The persona firstname is a simple display name, not tied to any authentication or authorization logic.
- The predefined firstname pool uses culturally neutral, internationally recognizable names.
- The provider selector is a lightweight UI addition (e.g., a secondary dropdown or pill selector), not a full configuration modal.
- Existing conversations are not affected by persona name changes retroactively — only new messages show the updated name. Historical messages retain the sender name they were saved with.
- The `sender_name` field in `conversation_messages` already stores the display name at message creation time, preserving history naturally.
