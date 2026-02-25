# Feature Specification: Node-Agent AI Chat Execution

**Feature Branch**: `064-node-agent-ai-chat`
**Created**: 2026-02-25
**Status**: Draft
**Input**: User description: "At the moment the call to AI provider isn't performed by node-agent Uruk but by the control-plane itself. We need to implement the rust side and wireup the SSE system with events coming from the node-agent running the chatting agent with user"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Chat Messages Routed Through Node Agent (Priority: P1)

A user opens a project chat and sends a message to an agent role. Instead of the control plane calling the AI provider directly, the system delegates the AI call to an enrolled node agent. The node agent contacts the AI provider, streams tokens back to the control plane, and the control plane relays them to the user's browser in real time. From the user's perspective, the chat experience is identical — messages appear token-by-token, finalize with markdown rendering, and are persisted in conversation history.

**Why this priority**: This is the core architectural change. Without it, AI execution stays centralized on the control plane, which defeats the purpose of a distributed agent platform with enrolled nodes.

**Independent Test**: Can be tested by sending a chat message and verifying that the node agent (not the control plane) makes the outbound HTTP call to the AI provider, while the user still sees streaming tokens in their browser.

**Acceptance Scenarios**:

1. **Given** a project with an active enrolled node and an AI provider configured for a role, **When** the user sends a chat message, **Then** the node agent receives the chat task, calls the AI provider, and streams tokens back to the control plane, which relays them to the browser via SSE.
2. **Given** a node agent streaming tokens for a chat message, **When** tokens arrive at the control plane, **Then** the browser displays them incrementally (token-by-token) with no perceptible difference from the current behavior.
3. **Given** a completed AI response streamed through a node agent, **When** the final response is assembled, **Then** it is persisted as an agent message in the conversation history and the browser finalizes the streaming bubble into a rendered markdown message.

---

### User Story 2 - Node Agent Receives AI Provider Credentials Securely (Priority: P1)

When the control plane delegates a chat task to a node agent, it must transmit the AI provider credentials (endpoint URL, API key, provider type, model) securely. The node agent uses these credentials to make the AI provider call. Credentials are never persisted on the node — they are held in memory only for the duration of the request.

**Why this priority**: Without secure credential delivery, the node agent cannot call AI providers. This is a prerequisite for User Story 1.

**Independent Test**: Can be tested by verifying that the node agent receives valid credentials, makes a successful AI provider call, and that credentials are not written to disk or logs on the node.

**Acceptance Scenarios**:

1. **Given** a chat task delegated to a node agent, **When** the task payload is transmitted, **Then** it includes the decrypted AI provider endpoint URL, API key, provider type, and model name.
2. **Given** a node agent processing a chat task, **When** it uses the provided credentials to call the AI provider, **Then** the call succeeds with the same result as if the control plane had made the call directly.
3. **Given** a chat task with credentials delivered to a node agent, **When** the task completes (success or failure), **Then** no credentials remain in memory or on disk beyond the task lifetime.

---

### User Story 3 - Graceful Error Handling for Node Failures (Priority: P2)

If the node agent fails during a chat task (crashes, disconnects, times out, or the AI provider returns an error), the user sees a meaningful error message in the chat interface. The conversation remains in a consistent state — no orphaned streaming bubbles, no stuck "processing" indicators.

**Why this priority**: Distributed systems introduce new failure modes. Users must never be left in a broken UI state when a node fails.

**Independent Test**: Can be tested by simulating node disconnection mid-stream and verifying the browser shows an error message and allows the user to send a new message.

**Acceptance Scenarios**:

1. **Given** a node agent streaming tokens, **When** the node agent disconnects unexpectedly, **Then** the control plane detects the disconnection within 10 seconds, sends a `chat_error` SSE event to the browser, and updates the connection status badge to disconnected (red). No automatic retry occurs.
2. **Given** a node agent that receives an error from the AI provider, **When** the error is propagated back to the control plane, **Then** the control plane persists a system error message and notifies the browser via `chat_error` SSE event.
3. **Given** a chat error displayed to the user, **When** the error is shown, **Then** the input field is re-enabled and the user can send a new message without refreshing the page.
4. **Given** a node agent that times out (no tokens within 60 seconds), **When** the timeout is detected, **Then** the system treats it as a failure and notifies the user.
5. **Given** a node agent that failed on the previous message, **When** the user re-sends a message, **Then** the system selects a different active node if available, or returns an error indicating no nodes are available.

---

### User Story 4 - Node Selection for Chat Tasks (Priority: P2)

When multiple active nodes are enrolled for a project, the system selects an appropriate node to handle each chat task. The selection does not need to be sophisticated — any active node is acceptable.

**Why this priority**: Multi-node projects are a core use case. Without node selection, the system cannot decide which node handles a chat request.

**Independent Test**: Can be tested by enrolling two nodes and verifying chat tasks are assigned to an active node.

**Acceptance Scenarios**:

1. **Given** a project with multiple active enrolled nodes, **When** a chat message is sent, **Then** the system selects one active node to handle the task.
2. **Given** a project where the selected node becomes unavailable, **When** the next chat message is sent, **Then** the system selects a different active node.

---

### Edge Cases

- What happens when the only enrolled node goes offline between task assignment and AI provider call? The system should detect the failure and return an error to the user within a reasonable timeout.
- What happens when the AI provider returns a very large response (100K+ tokens)? The streaming should handle it without memory issues on either the node agent or control plane.
- What happens when the user sends a new message while the previous one is still streaming from the node? The existing concurrency guard (one AI call per conversation) should still apply.
- What happens when the node agent is enrolled but the gRPC connection is temporarily broken? The system should retry or fail gracefully rather than silently dropping the task.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The node agent MUST be able to make streaming HTTP calls to all supported AI providers (Anthropic, OpenAI, Gemini, Ollama, Azure OpenAI, OpenAI Compatible) using the same request/response formats as the current control-plane adapters.
- **FR-002**: The control plane MUST delegate chat AI calls to an active enrolled node agent instead of making them directly.
- **FR-003**: The node agent MUST stream AI response tokens back to the control plane in real time as they arrive from the AI provider.
- **FR-004**: The control plane MUST relay tokens received from the node agent to the browser via the existing SSE infrastructure (token events, message events, chat_error events).
- **FR-005**: The control plane MUST transmit AI provider credentials (endpoint URL, API key, provider type, model) to the node agent as part of the chat task assignment.
- **FR-006**: Credentials transmitted to the node agent MUST NOT be persisted to disk or logged. They MUST be held in memory only for the duration of the AI call.
- **FR-007**: The system MUST detect node agent failures (disconnect, timeout, crash) during chat execution, surface errors to the user within 10 seconds, and update the connection status indicator to reflect the disconnected state. The system MUST NOT automatically retry on a different node — the user re-sends manually, at which point the system selects another active node or warns that no nodes are available.
- **FR-008**: The system MUST persist the final AI response as an agent message in the conversation, regardless of whether it was generated by the node agent or the control plane.
- **FR-009**: The system MUST select an active enrolled node for each chat task when multiple nodes are available.
- **FR-010**: The node agent MUST include the conversation history (previous messages) when calling the AI provider, maintaining multi-turn context.
- **FR-011**: The existing per-conversation concurrency guard MUST continue to prevent multiple simultaneous AI calls for the same conversation.
- **FR-012**: The system MUST support the existing system prompt from the agent role configuration when delegating to the node agent.
- **FR-013**: The system MUST log, at debug level, which node handled each chat task and basic timing: task assignment, first token received, and task completion.

### Key Entities

- **Chat Task**: A unit of work assigned from the control plane to a node agent, containing conversation context (messages, system prompt), AI provider credentials, and model configuration.
- **Token Stream**: A real-time flow of text tokens from the node agent back to the control plane, representing incremental AI provider output.
- **Task Result**: The final assembled response from the AI provider, delivered by the node agent to the control plane for persistence and browser notification.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users experience no perceptible difference in chat responsiveness — first token appears within the same time window as the current control-plane implementation (under 5 seconds for typical providers).
- **SC-002**: 100% of AI provider types currently supported continue to work when routed through node agents.
- **SC-003**: Node agent failures are surfaced to the user within 10 seconds, with the chat interface returning to a usable state.
- **SC-004**: All existing chat e2e tests continue to pass with the node-agent execution path.
- **SC-005**: Conversation history is fully preserved — messages sent through node agents are persisted identically to current control-plane-generated messages.
- **SC-006**: No AI provider credentials are written to disk or appear in logs on the node agent.

## Clarifications

### Session 2026-02-25

- Q: Should the system automatically retry on a different node after a mid-task failure? → A: No automatic retry. On node disconnection, the connection badge turns red and a system message informs the user. When the user re-sends, the system picks another active node if available, or warns that no infrastructure is available to run the agent.
- Q: What observability is needed for the distributed chat path? → A: Log which node handled each chat task plus basic timing (task assigned, first token, completion) at debug log level.

## Security Considerations

- **Credential transport**: AI provider API keys are decrypted on the control plane and transmitted to node agents over the existing mTLS-secured gRPC channel. No new attack surface is introduced — the mTLS channel already carries enrollment secrets and heartbeat data.
- **Credential lifetime**: Credentials exist in node agent memory only for the duration of the AI provider HTTP call. They are not written to disk, logged, or cached beyond the single request.
- **No new authentication surface**: The `ChatExecutionService` gRPC endpoint uses the same mTLS client certificate authentication as the existing `ObservabilityService` and `NodeEnrollmentService`. Only enrolled nodes with valid certificates can connect.
- **Trust model**: Node agents are trusted entities authenticated via the enrollment/mTLS flow. Transmitting decrypted credentials to them is consistent with the existing trust boundary (nodes already receive project-scoped directives).

## Assumptions

- The existing gRPC connection between control plane and node agents (used for heartbeat) can be extended to carry chat task assignments and token streams.
- The node agent has network access to reach the AI provider endpoints (same network requirements as the control plane currently has).
- The encryption service for API keys remains on the control plane — keys are decrypted before transmission to the node agent, and the gRPC channel is secured via mTLS.
- Node agents are trusted entities (authenticated via mTLS enrollment) — transmitting decrypted credentials over the mTLS channel is acceptable.
- The current 100-message conversation history limit is maintained when forwarding context to node agents.

## Out of Scope

- Load balancing or intelligent node selection strategies (simple "pick any active node" is sufficient).
- Uruk process model or sandboxed execution — this feature focuses solely on routing AI chat calls through the node agent.
- Context injection from files, git history, or codebase — conversation context is limited to message history and system prompt.
- Fallback to control-plane-direct execution if no nodes are available — the current behavior (error message) is acceptable.
- Node-side message persistence or caching — all persistence remains on the control plane.
