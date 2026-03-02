# Feature Specification: Agent-Role Separation

**Feature Branch**: `075-agent-role-separation`
**Created**: 2026-03-01
**Status**: Draft
**Input**: Separate roles (templates) from agents (instances). Chat dropdown lists agents with a "Create Agent" option. Agents have a persona name, a role, and a specific AI provider.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Chat with Agents Instead of Roles (Priority: P1)

As a user, I want the chat dropdown to list **agents** (named instances) instead of roles (templates), so I understand I'm talking to a specific agent persona backed by a specific AI provider, not an abstract role definition.

Currently, the chat dropdown shows roles directly (e.g., "Alice (Analyst)"). After this change, the dropdown lists agents — each agent is an instance of a role with its own persona name and a single AI provider. The display format remains "Firstname (Role)" but now reflects the agent entity, not the role directly.

**Why this priority**: This is the foundational model change. Without separating agents from roles, no other user story works. It redefines what the user interacts with in chat.

**Independent Test**: Open chat view with a project that has seeded roles and providers. The dropdown shows auto-created agents (one per existing role-provider link). Selecting an agent loads its conversation. Messages display the agent's persona name.

**Acceptance Scenarios**:

1. **Given** a project with existing roles and provider links, **When** the migration runs, **Then** agents are auto-created for each role-provider combination, conversations are re-linked to agents, and no data is lost.
2. **Given** a project with agents, **When** I open the chat view, **Then** the dropdown lists agents as "Firstname (Role)" and selecting one loads its conversation history.
3. **Given** a role with two providers linked, **When** the migration runs, **Then** two separate agents are created (one per provider), each with a unique persona name.

---

### User Story 2 - Create Agent from Chat (Priority: P2)

As a user, I want a "+ Create Agent" option in the chat dropdown that opens a dialog where I pick a role, an AI provider, and optionally set a persona name, so I can quickly spawn new agents for debugging or experimentation without leaving the chat view.

The dialog is a simple form (similar to the project startup wizard style) with three fields: a role selector (dropdown of existing roles), a provider selector (dropdown of existing AI providers), and an optional persona name text input. If the persona name is left blank, one is auto-assigned from the name pool.

**Why this priority**: This is the primary UX improvement the user requested — the ability to spawn agents on-the-fly for debugging different provider/role combinations.

**Independent Test**: Open chat → click "+ Create Agent" → select a role and provider → optionally name the persona → submit. The new agent appears in the dropdown and is immediately selectable for chatting.

**Acceptance Scenarios**:

1. **Given** I am in the chat view, **When** I select "+ Create Agent" from the dropdown, **Then** a creation dialog opens showing role and provider selectors.
2. **Given** the creation dialog is open, **When** I select a role and provider and submit without a persona name, **Then** an agent is created with an auto-assigned persona name from the pool and appears in the dropdown.
3. **Given** the creation dialog is open, **When** I enter a persona name already used by another agent in the project, **Then** the system shows a validation error and does not create the agent.
4. **Given** the creation dialog is open, **When** I submit with a role and provider, **Then** the new agent is selected in the dropdown and I can immediately start chatting.

---

### User Story 3 - Manage Agents in Project Settings (Priority: P3)

As a user, I want to view, edit, and delete agents from the project settings (nodes view), so I can manage my agent instances alongside roles. Roles remain as templates in their own section; agents are shown in a separate section listing their persona name, role, and provider.

**Why this priority**: Management capabilities are secondary to the core model change and creation flow. Users need to clean up, rename, or reassign agents eventually, but the chat-centric creation flow covers the immediate need.

**Independent Test**: Navigate to project settings → agents section shows all agents with their persona, role label, and provider label. Edit an agent's persona name → change reflected in chat dropdown. Delete an agent → removed from chat dropdown and its conversation is deleted.

**Acceptance Scenarios**:

1. **Given** a project with agents, **When** I open project settings, **Then** I see an "Agents" section listing each agent with its persona name, role, and provider.
2. **Given** I edit an agent's persona name, **When** I save, **Then** the chat dropdown reflects the updated name immediately on next load.
3. **Given** I delete an agent, **When** I confirm deletion, **Then** the agent and its conversation history are permanently removed.
4. **Given** I delete the last agent for a role, **When** I check the role, **Then** the role template still exists and can be used to create new agents.

---

### Edge Cases

- What happens when a user deletes a role that has agents? The system shows a confirmation dialog listing all dependent agents and their conversations; upon confirmation, the role and all its agents are cascade-deleted.
- What happens when a user deletes an AI provider that is used by agents? The system should prevent deletion and show which agents depend on it.
- What happens when there are no roles or no providers in a project? The "+ Create Agent" dialog should show an appropriate message directing the user to create roles/providers first.
- What happens if the persona name pool is exhausted (all 26 names used)? The system falls back to generating a name from the role label + short random suffix.
- What happens to SSE subscriptions when agents replace roles? SSE streams should key on agent ID instead of role ID.
- What happens when a project is seeded with default roles but no providers exist yet? No agents are auto-created. The chat view shows an empty state with a prompt to create an agent.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST introduce an "Agent" entity that represents an instance of a role with a specific AI provider and persona name.
- **FR-002**: System MUST migrate existing role-provider links into agents, preserving existing conversations by re-linking them from roles to agents.
- **FR-003**: The chat dropdown MUST list agents (not roles), displaying each as "PersonaName (RoleLabel)".
- **FR-004**: The chat dropdown MUST include a "+ Create Agent" option as the last item.
- **FR-005**: The agent creation dialog MUST allow selecting a role from the project's existing roles.
- **FR-006**: The agent creation dialog MUST allow selecting an AI provider from the project's existing providers.
- **FR-007**: The agent creation dialog MUST allow optionally entering a persona name; if omitted, the system auto-assigns one from the persona name pool. If all 26 pool names are taken in the project, the system falls back to generating a name from the role label + short random suffix.
- **FR-008**: Persona names MUST be unique within a project (across all agents).
- **FR-009**: Persona names MUST be between 1 and 50 characters.
- **FR-010**: Each agent MUST be linked to exactly one role and exactly one AI provider.
- **FR-011**: Conversations MUST be linked to agents (not roles), with a one-to-one relationship between agent and conversation.
- **FR-012**: The project settings MUST display agents in a dedicated section showing persona name, role label, and provider label.
- **FR-013**: Users MUST be able to edit an agent's persona name from project settings.
- **FR-014**: Users MUST be able to delete an agent, which also deletes its conversation and messages.
- **FR-015**: Deleting a role that has agents MUST show a confirmation dialog listing the dependent agents and their conversations; upon explicit confirmation, the role and all its agents (with their conversations and messages) MUST be cascade-deleted.
- **FR-016**: Deleting an AI provider MUST be prevented if agents reference it; the error message MUST list the dependent agents.
- **FR-017**: The provider selector dropdown from feature 074 MUST be removed since each agent now has a fixed provider.
- **FR-018**: SSE chat event streams MUST key on agent ID instead of role ID.
- **FR-019**: Role seeding (new project initialization) MUST NOT auto-create agents; agents are user-created. Note: the V030 migration (FR-002) does create agents from existing role-provider data to preserve backward compatibility.
- **FR-020**: The `sendMessage` endpoint MUST accept an agent ID instead of a role ID, and resolve the provider from the agent's configuration.
- **FR-021**: Scala-side task tracking (ActiveTask, ChatNodeManager) and SSE publishing MUST use agent ID instead of role ID — agents are the operational unit for task assignment and sponsorship. Proto-level role→agent migration is deferred to a future spec when task orchestration features mature.

### Key Entities

- **Role** (template): A reusable definition with a label, system prompt (default context), and permissions. Lives in project settings. One role can be used by many agents. No persona name — that belongs to the agent.
- **Agent** (instance): An instance of a role bound to a specific AI provider. Has a unique persona name within the project. Owns its conversation. Display format: "PersonaName (RoleLabel)".
- **Conversation**: A chat thread owned by an agent. One conversation per agent. Contains messages with sender type (user/agent/system), sender name, and content.

## Assumptions

- Any AI provider in the project can be paired with any role — there is no role-provider compatibility restriction.
- The existing `project_ai_provider_roles` join table will be replaced by the agent entity (which directly links role + provider).
- The persona name pool (26 names from feature 074) continues to be used for auto-assignment but is now scoped to agents instead of roles.
- Roles no longer carry a `persona_name` field — that column moves to the agent entity.
- The migration will handle projects that have roles with no provider links (no agents created for those).
- The migration will handle roles with multiple provider links by creating one agent per link, assigning unique persona names.

## Clarifications

### Session 2026-03-01

- Q: Should the agent dropdown show the provider name alongside persona and role? → A: No, keep it clean as "PersonaName (RoleLabel)" only. Provider is visible in project settings.
- Q: When deleting a role that has agents, should the system prevent deletion or cascade-delete? → A: Cascade with confirmation — show dependent agents and their conversations, require explicit user confirmation before deleting.
- Q: Should gRPC task assignments switch from roleId to agentId? → A: Yes. Tasks are assigned to agents and task sponsors are also agents. Roles are no longer the operational unit — agents are.

## Security Considerations

No new attack surface introduced. Agent CRUD endpoints reuse the same session-based authentication and project ownership authorization checks as existing role endpoints. No new secrets are stored — agent entities reference existing providers (whose credentials are already encrypted at rest via AES-256-GCM). The agent persona name field is user-input validated (1-50 chars, non-empty) and rendered via text content (not innerHTML) in the frontend, mitigating XSS risk.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users can create a new agent from the chat view in under 15 seconds (3 selections + submit).
- **SC-002**: 100% of existing conversations are preserved during migration with no message loss.
- **SC-003**: Users can distinguish between multiple agents sharing the same role by their persona names in the chat dropdown.
- **SC-004**: The chat dropdown loads agents and is interactive within 1 second of page load.
- **SC-005**: Users can manage (view, edit, delete) all agents for a project from a single settings page.
- **SC-006**: Zero orphaned conversations exist after any agent deletion — cleanup is immediate and complete.
