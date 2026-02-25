# Feature Specification: Agent Chat Spawn

**Feature Branch**: `062-agent-chat-spawn`
**Created**: 2026-02-24
**Status**: Draft
**Input**: User description: "Main meal now! We will spawn an Uruk to start a communication with the agent. We won't handle context for now, we just handle the bidirectional channel to allow user communicate with the spawned agent with all information, including the role description and AI provider chosen with credentials to call to ACP endpoint."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Send a message and receive an AI-generated response (Priority: P1)

A user opens the chat view for a project that has completed the startup wizard (role selected, AI provider configured, node enrolled). They type a message and press send. The control plane looks up the selected role's description and the linked AI provider credentials (type, endpoint, API key, model), calls the AI provider API, and the response appears in the chat.

This is the foundational interaction — without it, nothing else matters. It replaces the current mock chat layer with a real AI-powered conversation.

**Why this priority**: This is the core value proposition of the entire platform. Users need to send a message and get an intelligent response from a real AI agent. Every other feature builds on this channel.

**Independent Test**: Can be fully tested by completing the startup wizard, typing a message in the chat, and verifying the agent responds with an AI-generated answer (not a canned mock response).

**Acceptance Scenarios**:

1. **Given** a project with an enrolled ACTIVE node, a selected role (e.g., Analyst), and a configured AI provider with valid credentials, **When** the user types a message and clicks send, **Then** the system calls the AI provider and the first response token appears in the chat within 3 seconds (per SC-002).
2. **Given** a conversation is already active, **When** the user sends a second message, **Then** the response is returned using the same conversation context (no new conversation is created).
3. **Given** the user has selected a different agent role in the dropdown, **When** they send a message, **Then** a new conversation is started for that role with the appropriate role description and AI provider.

---

### User Story 2 - See the agent's response stream progressively (Priority: P1)

After sending a message, the user sees the agent's response appear token-by-token in real-time, similar to ChatGPT or Claude's streaming behavior. The user does not have to wait for the entire response to be generated before seeing the first words.

**Why this priority**: Without streaming, users stare at a blank screen for potentially 10-30 seconds waiting for long responses. Streaming is essential for perceived responsiveness and a modern chat experience.

**Independent Test**: Can be tested by sending a message that triggers a long response and verifying that tokens appear progressively in the chat UI before the full response is complete.

**Acceptance Scenarios**:

1. **Given** the user has sent a message, **When** the AI provider begins generating a response, **Then** partial response tokens appear progressively in the chat bubble as they are generated.
2. **Given** the response is streaming, **When** the full response is complete, **Then** the message bubble is finalized and the user can send a new message.
3. **Given** the response is streaming, **When** the agent's response contains markdown (code blocks, lists, headings), **Then** the markdown is rendered correctly as the streaming completes.

---

### User Story 3 - Multi-turn conversation with accumulated history (Priority: P2)

Within a single chat session, messages accumulate as conversation history. Each message the user sends is accompanied by the prior messages in the conversation so the AI agent can reference earlier parts of the discussion. No external project context (files, git history, codebase) is injected — only the conversation messages and the role description.

**Why this priority**: A stateless single-turn chat (where each message is independent) would make the agent unable to follow up on previous answers. Multi-turn conversation is expected by users of any chat interface, but the feature delivers value even with single-turn exchanges.

**Independent Test**: Can be tested by asking a question, getting a response, then asking a follow-up that references the first answer. The agent should understand the reference.

**Acceptance Scenarios**:

1. **Given** the user has already exchanged two messages with the agent, **When** the user sends a third message referencing the first answer, **Then** the agent's response demonstrates awareness of the conversation history.
2. **Given** the conversation has accumulated messages, **When** the user switches to a different agent role, **Then** a new conversation starts with empty history (conversations are scoped to role).
3. **Given** the user leaves the chat page and returns, **When** the conversation is reloaded, **Then** the message history is displayed from the database and a new AI call is made on the next message sent.

---

### User Story 4 - Graceful error handling when AI provider fails (Priority: P2)

When something goes wrong — the AI provider returns an error, the provider is unreachable, or the connection drops mid-stream — the user sees a clear error message in the chat rather than a silent failure or a frozen interface. The user can retry sending their message.

**Why this priority**: Errors are inevitable with external AI providers (rate limits, network issues, invalid credentials). Without error handling, users are left confused. However, the happy path (US1+US2) delivers value even without polished error handling.

**Independent Test**: Can be tested by sending a message with an AI provider configured with invalid credentials and verifying an error message appears in the chat.

**Acceptance Scenarios**:

1. **Given** the AI provider credentials are invalid or the provider is unreachable, **When** the user sends a message, **Then** an error message appears in the chat explaining the failure and the user can retry.
2. **Given** the AI provider call fails mid-conversation (timeout, crash, or network error), **When** the user sends the next message, **Then** the system initiates a new AI call and the message is processed normally (conversation history is preserved in the database).
3. **Given** the agent is processing a streaming response, **When** the AI provider connection drops mid-stream, **Then** the partial response is preserved and an error indicator is shown.

---

### Edge Cases

- What happens when no AI provider is linked to the selected role? The system should display a clear message directing the user to configure an AI provider in settings.
- What happens when all enrolled nodes become STALE between messages? The system should show an error indicating no active nodes are available (node validation is a gate check per FR-011).
- What happens when the AI provider has rate limits and the user sends messages rapidly? The system should queue messages or show a "please wait" indicator.
- What happens when the user sends a very long message that exceeds the AI provider's context window? The system should relay the provider's error to the user.
- What happens when multiple browser tabs are open on the same project/role? Each tab should show the same conversation history.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST initiate an AI provider call when the user sends the first message in a conversation. The system MUST validate that at least one enrolled ACTIVE node exists before proceeding (see FR-011). Note: AI calls are made from the control plane in this iteration; migration to node-side Uruk execution is deferred to a follow-up feature.
- **FR-002**: The system MUST use the selected role's description as the system prompt and the linked AI provider credentials (provider type, endpoint URL, API key, model) when calling the AI provider.
- **FR-003**: The control plane MUST forward the user's message to the configured AI provider and deliver the response to the user's chat interface via SSE.
- **FR-004**: The system MUST stream AI provider responses progressively to the user's browser as tokens are generated.
- **FR-005**: The system MUST persist conversation messages so they survive page reloads.
- **FR-006**: The system MUST include prior conversation messages when sending a new message to the AI provider (within the same conversation).
- **FR-007**: Each conversation MUST be scoped to a project and an agent role. Switching roles starts a new conversation.
- **FR-008**: The system MUST replace the current mock chat layer with real backend communication.
- **FR-009**: The system MUST display clear error messages in the chat when the AI provider fails, credentials are invalid, or the provider is unreachable.
- **FR-010**: The system MUST reuse the existing conversation context for subsequent messages in the same conversation rather than creating a new one per message.
- **FR-011**: The system MUST validate that at least one ACTIVE enrolled node exists before processing a message. If no ACTIVE nodes exist, the system MUST return an error. Node selection and Uruk execution are deferred to a follow-up feature; load balancing is out of scope.
- **FR-012**: The chat interface MUST maintain its existing UI (message bubbles, agent selector dropdown, connection status indicator, markdown rendering) while replacing the mock data source.

### Key Entities

- **Conversation**: A scoped exchange between a user and an agent for a specific project and role. Contains an ordered list of messages. Uniquely identified by project + role combination.
- **Message**: A single unit of communication within a conversation. Has a sender (user, agent, or system), content (text, potentially with markdown), and timestamp.
- **Agent Session** *(deferred)*: A running agent process (Uruk) on a node, associated with a conversation. Deferred to a follow-up feature when the Uruk execution pipeline is implemented. In this iteration, the control plane handles AI calls directly and the conversation context serves as the session.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users receive a complete AI-generated response within 30 seconds of sending a message (time to full response for typical queries).
- **SC-002**: Streaming responses show the first token within 3 seconds of the user pressing send, with subsequent tokens appearing progressively.
- **SC-003**: 95% of messages sent with valid AI credentials result in a successful agent response (no silent failures).
- **SC-004**: Conversation history survives page reloads — all prior messages are displayed when the user returns to the chat.
- **SC-005**: Switching agent roles in the dropdown starts a new conversation with the correct role description and AI provider within 5 seconds.
- **SC-006**: Error scenarios (invalid credentials, unreachable provider, node disconnect) produce a user-visible error message within 10 seconds rather than silent failure.

## Security Considerations

No new secrets are introduced by this feature. AI provider credentials (API keys) are already stored encrypted in the database and are decrypted only when the control plane makes AI provider calls server-side. Decrypted keys are held transiently in memory for the duration of the HTTP call and never persisted or logged. User messages and AI responses are persisted in the database with the same access controls as other project data (session cookie authentication, project-scoped queries). No credentials are exposed to the browser — the frontend sends messages to the control plane API, which handles credential injection server-side.

## Assumptions

- The AI provider APIs (Anthropic, OpenAI, Gemini, Ollama, Azure OpenAI) support streaming responses via their standard SDKs/HTTP APIs.
- "No context" means no external project context (files, git history, codebase) is injected into AI calls. Conversation history IS accumulated as context for multi-turn exchanges.
- The existing chat UI (message bubbles, markdown rendering, agent dropdown, connection status) is preserved — only the data source changes from mock to real.
- AI provider calls are made from the control plane in this iteration. The Uruk execution pipeline (node-side agent processes) is deferred to a follow-up feature. The conversation context serves as the session between messages.
- Node validation is a gate check only: at least one ACTIVE node must exist. Actual Uruk execution on nodes and load balancing are out of scope for this iteration.
- The conversation is scoped to (project, role). One conversation per project-role pair at a time.
