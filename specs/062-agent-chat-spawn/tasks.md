# Tasks: Agent Chat Spawn

**Input**: Design documents from `/specs/062-agent-chat-spawn/`
**Prerequisites**: plan.md (required), spec.md (required), data-model.md, contracts/, quickstart.md, research.md

**Tests**: Unit tests MANDATORY for service/business logic. Integration tests MANDATORY for database repositories. E2E tests for end-to-end chat flow.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Database & Models)

**Purpose**: Create the database schema and Scala domain models for conversations and messages.

- [X] T001 Create Flyway migration `control-plane/src/main/resources/db/migration/V027__conversations.sql` with `project_conversations` table (id UUID PK, project_id FK→projects, role_id FK→project_agent_roles, created_by FK→accounts, created_at, updated_at; UNIQUE on project_id+role_id) and `conversation_messages` table (id UUID PK, conversation_id FK→project_conversations, sender_type VARCHAR(10) CHECK IN user/agent/system, sender_name VARCHAR(100), content TEXT, created_at; indexes on conversation_id and conversation_id+created_at).
- [X] T002 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/Conversation.scala` with `ConversationEntity` case class (id: UUID, projectId: UUID, roleId: UUID, createdBy: UUID, createdAt: Instant, updatedAt: Instant) and `ConversationResponse` for API serialization with Circe codecs.
- [X] T003 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/ConversationMessage.scala` with `MessageEntity` case class (id: UUID, conversationId: UUID, senderType: String, senderName: String, content: String, createdAt: Instant), `ConversationMessageResponse` (id, conversation_id, sender_type, sender_name, content, timestamp), `MessagesResponse` (messages: List, has_more: Boolean), and `SendMessageRequest` (content: String) with Circe codecs.

**Checkpoint**: Database schema and domain models ready. No behavior yet.

---

## Phase 2: Foundational (Repositories & AI Adapter)

**Purpose**: Core infrastructure that MUST complete before any user story can be implemented.

- [X] T004 Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/ConversationRepository.scala` with methods: `findByProjectAndRole(projectId, roleId)` → Option[ConversationEntity], `insert(projectId, roleId, createdBy)` → ConversationEntity, `findOrCreate(projectId, roleId, createdBy)` → ConversationEntity (upsert using INSERT ON CONFLICT DO NOTHING then SELECT), `updateTimestamp(id)`. Follow existing repository pattern (ScalikeJDBC, `implicit session: DBSession`, UUID cast as `::uuid`).
- [X] T005 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/ConversationMessageRepository.scala` with methods: `insert(conversationId, senderType, senderName, content)` → MessageEntity, `findByConversation(conversationId, limit, beforeId)` → List[MessageEntity] (ordered by created_at ASC, cursor-based pagination), `countByConversation(conversationId)` → Long. Follow existing repository pattern.
- [X] T006 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/AiChatService.scala` with: (a) `AiChatAdapter` trait defining `buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String`, `buildUrl(endpointUrl: String, model: String): String`, `buildAuthHeaders(apiKey: Option[String]): List[(String, String)]`, `parseTokenFromLine(line: String): Option[String]`, `isDone(line: String): Boolean`; (b) implementations for 5 provider types — `AnthropicAdapter` (POST /v1/messages, x-api-key, content_block_delta), `OpenAiAdapter` (POST /v1/chat/completions, Bearer token, choices[0].delta.content), `GeminiAdapter` (POST /v1beta/models/{model}:streamGenerateContent, x-goog-api-key, NDJSON), `OllamaAdapter` (POST /api/chat, no auth, NDJSON), `AzureOpenAiAdapter` (POST /openai/deployments/{model}/chat/completions?api-version=2024-06-01, api-key header); (c) `AiChatService` class with dependency on `EncryptionService`, a `Map[String, AiChatAdapter]` dispatch map, and a `streamResponse(endpointUrl, encryptedApiKey, providerType, model, messages, systemPrompt, onToken, onDone, onError)` method that uses `java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()` (shared instance, created once in the AiChatService constructor) with `HttpRequest.newBuilder().timeout(Duration.ofSeconds(30)).build()` and `BodyHandlers.ofInputStream()`, reads lines, parses via adapter, and calls the callbacks. The 10s connect timeout catches unreachable providers; the 30s request timeout satisfies SC-001.
- [X] T007 Create `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatStreamManager.scala` — manages SSE connections for real-time streaming. Use `ConcurrentHashMap[(UUID, UUID), Set[SourceQueueWithComplete[ServerSentEvent]]]` keyed by (projectId, roleId). Methods: `subscribe(projectId, roleId): (Source[ServerSentEvent, _], String)` creates a `Source.queue[ServerSentEvent](bufferSize=256, OverflowStrategy.dropHead)` and registers it, returning the source and a unique queue ID; `publish(projectId, roleId, event: ServerSentEvent)` pushes to all registered queues; `unsubscribe(projectId, roleId, queueId)` removes a queue on disconnect. Import from `org.apache.pekko.http.scaladsl.model.sse.ServerSentEvent`.

**Checkpoint**: Data access layer, AI provider adapters, and streaming infrastructure ready. User story implementation can begin.

---

## Phase 3: User Story 1 — Send Message and Receive AI Response (Priority: P1)

**Goal**: User types a message in the chat, the system calls a real AI provider, and the response appears in the chat. Replaces mock with real backend.

**Independent Test**: Complete startup wizard, type a message, verify an AI-generated response appears (not a canned mock).

### Implementation for User Story 1

- [X] T008 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatService.scala` with dependency injection of `ConversationRepository`, `ConversationMessageRepository`, `AiChatService`, `ChatStreamManager`, `AiProviderRepository`, `AiCredentialRepository`, `AgentRoleRepository`, `NodeRegistrationRepository`, `EncryptionService`. Implement `sendMessage(accountId, accountDisplayName, projectId, roleId, content): Either[String, ConversationMessageResponse]` that: (1) validates content (non-empty, ≤10,000 chars), (2) validates at least one ACTIVE enrolled node exists via `nodeRegistrationRepository` — if none, return `Left("No active nodes are enrolled for this project. Please check your node enrollment.")` (FR-011), (3) finds a provider linked to the role via `aiProviderRepository.findByRoleId(projectId, roleId)` — if None, return `Left("No AI provider is configured for this role. Please link a provider in Settings.")` — if credential has no API key and provider type requires one (not Ollama), return `Left("The AI credential has no API key configured.")`, (4) calls `conversationRepository.findOrCreate(projectId, roleId, accountId)`, (5) persists the user message, (6) looks up the role entity (for defaultContext), (7) triggers async streaming AI call via `AiChatService.streamResponse()` on a separate `Future` — passing ONLY the current user message (no history yet; multi-turn history is added in T021/US3), the role's `defaultContext` as system prompt, and the provider details. The streaming publishes tokens via `ChatStreamManager.publish()` and on completion persists the full agent message. (8) returns the user message response. Use `DB.readOnly` for reads, `DB.autoCommit` for writes. Wrap async AI call in `Future { ... }(blockingDispatcher)`. Add a `ConcurrentHashMap[UUID, Boolean]` keyed by conversationId to track in-flight AI calls — if conversation already has an active call, return `Left("Agent is already processing a message")` (maps to 409 Conflict per contract).
- [X] T009 [US1] Implement `getMessages(projectId, roleId, limit, beforeId): Either[String, MessagesResponse]` in `ChatService` — finds conversation by (projectId, roleId), if none exists returns empty list, otherwise loads messages via `messageRepository.findByConversation(conversationId, limit+1, beforeId)` and sets `has_more = results.size > limit`.
- [X] T010 [US1] Add `findByRoleId(projectId, roleId): Option[AiProviderWithCredential]` method to `control-plane/src/main/scala/com/orthanc/controlplane/repository/AiProviderRepository.scala` — JOIN `project_ai_providers` with `project_ai_provider_roles` and `project_ai_credentials` WHERE `role_id = ? AND p.project_id = ?`, return first match ordered by `p.created_at`. This resolves which provider+credential to use for a given role. Define `case class AiProviderWithCredential(provider: AiProviderEntity, credential: AiCredentialEntity)` in `AiProviderRepository.scala` (companion object) — this is a query-specific projection, not a domain model, so it lives in the repository file following the same pattern as other composite query results.
- [X] T011 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/ChatEndpoints.scala` with dependency injection of `ChatService`, `ProjectService`, `SessionManager`, `AuthorizationService`. Implement two Tapir endpoints: (a) `getMessagesEndpoint` — GET `/api/v1/projects/{projectId}/chat/{roleId}/messages` with optional query params `limit` (Int) and `before` (UUID), returns `MessagesResponse`, tagged "Chat", with OpenAPI summary+description; (b) `sendMessageEndpoint` — POST `/api/v1/projects/{projectId}/chat/{roleId}/messages` with `SendMessageRequest` body, returns `ConversationMessageResponse` with StatusCode.Created, tagged "Chat", with OpenAPI summary+description. Both endpoints use `AuthEndpointSecurity.securedEndpoint(sessionManager)` base, verify project exists and user has membership (same pattern as `AiProviderEndpoints`). Expose `endpoints: List[AnyEndpoint]` and `routes: List[Route]`.
- [X] T011b [US1] Create `control-plane/src/test/scala/com/orthanc/controlplane/api/ChatEndpointsSpec.scala`: contract tests for Tapir endpoints. Test GET /messages returns 200 with messages array, test POST /messages returns 201 with user message, test 400 on empty content, test 401 on missing session, test 404 on nonexistent project/role. Follow existing pattern from `EnrollmentEndpointsSpec.scala`. Constitution Principle II requires contract tests before integration.
- [X] T012 [US1] Add SSE route to `ChatEndpoints` — implement `sseRoute: Route` as a raw Pekko HTTP route for `GET /api/v1/projects/{projectId}/chat/{roleId}/stream`. Use `pathPrefix("api" / "v1" / "projects" / JavaUUID / "chat" / JavaUUID / "stream")` directive. Authenticate via session cookie using `AuthDirectives.authenticateSession(sessionManager)`. Call `chatStreamManager.subscribe(projectId, roleId)` to get a `Source[ServerSentEvent, _]`. Merge with `Source.tick(30.seconds, 30.seconds, ServerSentEvent.heartbeat)` for keep-alive. Return using `import org.apache.pekko.http.scaladsl.marshalling.sse.EventStreamMarshalling._` and `complete()`. On source cancellation, call `chatStreamManager.unsubscribe()`.
- [X] T012b [US1] Add OpenAPI documentation for the SSE endpoint in `ChatEndpoints.scala`: define a docs-only Tapir endpoint `sseStreamDocsEndpoint` — `securedEndpoint.get.in("api" / "v1" / "projects" / path[UUID]("projectId") / "chat" / path[UUID]("roleId") / "stream").out(stringBody.description("text/event-stream")).summary("Stream agent responses (SSE)").description("Server-Sent Events stream for real-time agent responses. Event types: token (partial text), message (finalized agent message), chat_error (error with retryable flag), heartbeat (keep-alive every 30s). Use EventSource on the client side.").tag("Chat")`. Add `sseStreamDocsEndpoint.endpoint` to `endpoints: List[AnyEndpoint]` (for OpenAPI generation) but do NOT add server logic — the actual SSE handling remains in the raw `sseRoute` from T012.
- [X] T013 [US1] Wire ChatEndpoints into `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala`: (a) instantiate repositories: `val conversationRepository = ConversationRepository()`, `val conversationMessageRepository = ConversationMessageRepository()`; (b) instantiate services: `val chatStreamManager = ChatStreamManager()`, `val aiChatService = AiChatService(encryptionService)`, `val chatService = ChatService(conversationRepository, conversationMessageRepository, aiChatService, chatStreamManager, aiProviderRepository, aiCredentialRepository, agentRoleRepository, nodeRegistrationRepository, encryptionService)`; (c) instantiate endpoints: `val chatEndpoints = ChatEndpoints(chatService, projectService, sessionManager, authorizationService, chatStreamManager)`; (d) add `chatEndpoints.endpoints` (including SSE docs-only endpoint) to `coreEndpoints`; (e) add `chatEndpoints.routes` to `allRoutes`; (f) compose SSE route: add `chatEndpoints.sseRoute` to `restRoute` before `ApiRoutes.create(...)`.
- [X] T014 [US1] Update `control-plane/src/main/resources/static/js/api.js`: replace the mock-delegating `getMessages(projectId, agentRole)` with `return request("GET", \`/api/v1/projects/\${projectId}/chat/\${agentRole}/messages\`)` and `sendMessage(projectId, agentRole, content)` with `return request("POST", \`/api/v1/projects/\${projectId}/chat/\${agentRole}/messages\`, { content })`. Remove the dynamic `import("/js/chat-mock.js")` calls. Change the parameter name from `agentRole` to `roleId` in both functions.
- [X] T015 [US1] Update `control-plane/src/main/resources/static/js/views/chat.js`: (a) Change `loadAgentRoles()` to set option values to `r.id` (UUID) instead of `r.label`, keep display text as `r.label`; (b) change `DEFAULT_AGENT_ROLE` from string `"analyst"` to `null`, and set `currentRole` to the first role's ID after loading roles; (c) update `handleSend()` to pass `currentRole` (now a UUID) to `sendMessage(projectId, currentRole, content)`; (d) update `loadMessages()` to pass `currentRole` (UUID) to `getMessages(projectId, currentRole)`; (e) update `agentSelect.change` handler to set `currentRole = agentSelect.value` (now a UUID) and update avatar from the option text; (f) remove `import { connectStream } from "/js/chat-mock.js"` — the stream connection is handled in US2.
- [X] T016 [US1] Replace `connectToStream()` in `chat.js` with native `EventSource`: create `function connectToStream(projectId, roleId, messagesEl, statusDot, statusLabel)` that instantiates `new EventSource(\`/api/v1/projects/\${projectId}/chat/\${roleId}/stream\`)`. Add event listeners: `stream.addEventListener("message", e => { appendMessage(messagesEl, JSON.parse(e.data)); })` for finalized agent messages; `stream.onopen` → update status to "connected"; `stream.onerror` → update status to "disconnected". Store the EventSource in `activeStream` and update `cleanup()` to call `activeStream.close()`.

**Checkpoint**: End-to-end message flow works — user sends message, real AI responds. Messages persist in DB. SSE delivers complete agent messages.

---

## Phase 4: User Story 2 — Progressive Streaming Response (Priority: P1)

**Goal**: Agent responses appear token-by-token in real-time, not all at once after generation completes.

**Independent Test**: Send a message that triggers a long response, verify tokens appear progressively before the full response is complete.

### Implementation for User Story 2

- [X] T017 [US2] Add `token` event handling to `connectToStream()` in `control-plane/src/main/resources/static/js/views/chat.js`: add `stream.addEventListener("token", e => { ... })` that: (a) on first token for a new response, creates a streaming message bubble with class `message-streaming` containing a `.message-content` div, appends it to `messagesEl`; (b) on subsequent tokens, appends the token text to the existing streaming bubble's `.message-content` inner text; (c) auto-scrolls if user was at bottom. Track the active streaming bubble element in a module-level variable `streamingBubble`.
- [X] T018 [US2] Finalize streaming bubble on `message` event: update the `message` event listener in `connectToStream()` to: (a) if a `streamingBubble` exists, remove it; (b) call `appendMessage(messagesEl, JSON.parse(e.data))` to add the final rendered message (with full markdown); (c) reset `streamingBubble = null`. This replaces the raw-text streaming bubble with a properly markdown-rendered final message.
- [X] T019 [US2] Add streaming UX indicators in `chat.js`: (a) disable the send button and textarea while streaming (set a `isStreaming` flag on first token, clear on message/chat_error event); (b) add a CSS class `message-streaming` to the streaming bubble that shows a blinking cursor animation; (c) re-enable input after streaming completes or errors; (d) also set a `isProcessing` flag immediately on send (before first token arrives) to prevent duplicate rapid sends — the flag is cleared on first token, message, or chat_error event. If user clicks send while `isProcessing || isStreaming`, ignore the click.
- [X] T020 [US2] Add CSS for streaming message bubble in `control-plane/src/main/resources/static/css/app.css`: add `.message-streaming .message-content::after { content: "▋"; animation: blink 1s step-end infinite; }` and `@keyframes blink { 50% { opacity: 0; } }`. Style the streaming bubble to match agent message bubbles.

**Checkpoint**: Responses stream token-by-token with visual indicators. Full markdown rendered on completion.

---

## Phase 5: User Story 3 — Multi-turn Conversation with History (Priority: P2)

**Goal**: Each message includes prior conversation history so the AI can reference earlier discussion. Switching roles starts a new conversation.

**Independent Test**: Ask a question, get response, ask follow-up referencing the first answer. The agent should understand the reference.

### Implementation for User Story 3

- [X] T021 [US3] Update `ChatService.sendMessage()` in `control-plane/src/main/scala/com/orthanc/controlplane/service/ChatService.scala` to build conversation history: after persisting the user message, call `messageRepository.findByConversation(conversationId, limit=100, beforeId=None)` to load the most recent 100 messages (AI context window cap — full history is still persisted and paginated via GET /messages, but only the last 100 are sent to the AI provider to avoid token limit overflows). Map each `MessageEntity` to a `ChatMessage(role: String, content: String)` — where `senderType="user"` maps to role `"user"` and `senderType="agent"` maps to role `"assistant"`. Pass the full message list plus the role's `defaultContext` as system prompt to `AiChatService.streamResponse()`. Define `ChatMessage` case class in `AiChatService.scala`.
- [X] T022 [US3] Update role switching in `chat.js`: ensure the `agentSelect.change` handler calls `cleanup()` (which closes the active EventSource), clears `messagesEl`, calls `loadMessages(messagesEl, projectId, currentRole)` with the new role ID, and calls `connectToStream(projectId, currentRole, ...)` with the new role ID. Also reset `streamingBubble = null`. This ensures each role gets its own independent conversation and SSE stream.

**Checkpoint**: Multi-turn conversations work. Role switch creates independent conversations. History is maintained within each conversation.

---

## Phase 6: User Story 4 — Error Handling (Priority: P2)

**Goal**: Clear error messages appear in chat when AI provider fails, node disconnects, or agent crashes. User can retry.

**Independent Test**: Send a message with invalid AI credentials, verify an error message appears in the chat.

### Implementation for User Story 4

- [X] T023 [US4] Refine error messages from validation in `ChatService.sendMessage()` (node and provider validation already implemented in T008): ensure error responses for node validation and provider validation are surfaced to the user as system messages in the chat (not just HTTP error responses). When `sendMessage` returns Left, the endpoint should return the appropriate HTTP status (503 for no nodes, 404 for no provider) with the error message. Verify the error paths integrate with the SSE error publishing from T026.
- [X] T024 [US4] Add API key validation for Ollama-exempt providers in `ChatService.sendMessage()` (supplements T008): if the provider type is not Ollama and the credential has an empty/null `endpoint_url`, return `Left("The AI provider endpoint URL is not configured.")`. Also handle the edge case where `findByRoleId` returns a provider whose credential was deleted between lookup and use (stale reference).
- [X] T025 [US4] Handle AI provider errors in `AiChatService.streamResponse()`: wrap the HTTP call and stream parsing in try/catch. Catch `java.net.ConnectException` → call `onError("Cannot reach AI provider at {url}")`. Catch `java.net.http.HttpTimeoutException` → call `onError("AI provider timed out")`. If HTTP response status is 401/403 → call `onError("AI provider authentication failed — check your API key")`. If HTTP status is 429 → call `onError("AI provider rate limit exceeded — please wait and try again")`. If HTTP status >= 500 → call `onError("AI provider returned an error (HTTP {status})")`. If stream parsing fails mid-stream → call `onError("AI provider stream interrupted")` and preserve any partial content by persisting what was received so far.
- [X] T026 [US4] Publish error events via SSE: in `ChatService`, when AiChatService calls `onError(message)`, publish a `ServerSentEvent(data = s"""{"error":"$escapedMessage","retryable":true}""", eventType = Some("chat_error"))` via `chatStreamManager.publish(projectId, roleId, event)`. Use event type `chat_error` (not `error`) to avoid collision with native EventSource `error` event. Also persist a system message in the conversation with `senderType="system"` and the error content so it appears on page reload.
- [X] T027 [US4] Add `chat_error` event handling in `chat.js`: add `stream.addEventListener("chat_error", e => { ... })` in `connectToStream()` that: (a) parses `JSON.parse(e.data)` to get the error message; (b) creates a system message bubble with class `message-error` displaying the error text; (c) re-enables the send button and textarea (clears `isStreaming` flag); (d) resets `streamingBubble` if one was active (preserving any partial content as-is). Uses `chat_error` (not `error`) to avoid collision with native EventSource `error` event for connection failures.
- [X] T028 [US4] Add CSS for error messages in `control-plane/src/main/resources/static/css/app.css`: style `.message-error .message-bubble` with a muted red/warning appearance (e.g., `border-left: 3px solid #e74c3c; background: #2c1a1a; color: #e8c0c0`) matching the existing dark theme. Include an error icon or prefix.

**Checkpoint**: Error scenarios produce visible messages. User can retry. Partial responses preserved on stream interruption.

---

## Phase 7: Tests

**Purpose**: Unit tests for business logic, integration tests for database, e2e for full flow.

- [X] T029 [P] Create `control-plane/src/test/scala/com/orthanc/controlplane/service/ChatServiceSpec.scala`: test `sendMessage` validation (empty content, too-long content), test `getMessages` (empty conversation returns empty list, existing conversation returns messages), test error paths (no provider linked, no active nodes). Mock repositories and AiChatService. Follow existing test patterns (e.g., `AiProviderServiceSpec`).
- [X] T030 [P] Create `control-plane/src/test/scala/com/orthanc/controlplane/service/AiChatServiceSpec.scala`: test each `AiChatAdapter` implementation — verify `buildRequestBody` produces correct JSON for each provider type, verify `parseTokenFromLine` extracts token text from sample SSE lines, verify `isDone` recognizes completion signals. Test `buildUrl` and `buildAuthHeaders` for each provider.
- [X] T031 [P] Create `control-plane/src/test/scala/com/orthanc/controlplane/repository/ConversationRepositorySpec.scala`: integration tests extending `PostgresSpec`. Test `insert` creates conversation, `findByProjectAndRole` returns it, `findOrCreate` is idempotent, `updateTimestamp` changes updated_at. Test UNIQUE constraint violation on duplicate (project_id, role_id).
- [X] T032 [P] Create `control-plane/src/test/scala/com/orthanc/controlplane/repository/ConversationMessageRepositorySpec.scala`: integration tests extending `PostgresSpec`. Test `insert` creates message, `findByConversation` returns ordered messages, cursor pagination with `beforeId` works, `countByConversation` returns correct count.
- [X] T033 Add test-mode mock to `AiChatService` in `control-plane/src/main/scala/com/orthanc/controlplane/service/AiChatService.scala`: add a constructor parameter `testMode: Boolean = false`. When `testMode` is true, `streamResponse()` skips the real HTTP call and instead emits a canned sequence of tokens ("This", " is", " a", " test", " response.") with 50ms delays, then calls `onDone()`. Enable via system property `-Dorthanc.test.mockAi=true` (checked at startup in Main.scala). This allows e2e tests to run without real AI credentials.
- [X] T034 Create `e2e/chat.spec.ts`: Playwright e2e tests for the chat flow (requires T033 mock mechanism). Tests: (a) send message and receive mock AI response; (b) messages persist after page reload; (c) role switching clears chat and loads new conversation; (d) error message displayed when provider misconfigured; (e) multiple browser tabs on the same project/role both receive SSE events (open two pages, send from one, verify message appears in both). Follow existing e2e patterns from `startup-wizard.spec.ts`.

**Checkpoint**: Unit tests verify business logic. Integration tests verify database. E2E tests verify user-facing flow.

---

## Phase 8: Polish & Cleanup

**Purpose**: Final cleanup and regression check.

- [X] T035 Delete `control-plane/src/main/resources/static/js/chat-mock.js` — fully replaced by real backend. Remove any remaining imports of this file.
- [X] T036 Run the full sbt test suite (`sbt test`) and fix any compilation errors or test regressions from new code.
- [X] T037 Run the full e2e test suite (all spec files) and fix any regressions from chat.js and api.js changes.

**Checkpoint**: All tests pass. Mock layer removed. Feature complete.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — can start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1 (models needed for repositories)
- **Phase 3 (US1)**: Depends on Phase 2 — core message exchange
- **Phase 4 (US2)**: Depends on Phase 3 — streaming builds on basic message flow
- **Phase 5 (US3)**: Depends on Phase 3 — history requires working message persistence
- **Phase 6 (US4)**: Depends on Phase 3 — error handling wraps existing flow
- **Phase 7 (Tests)**: Depends on Phases 3-6 completion
- **Phase 8 (Polish)**: Depends on Phase 7

### User Story Dependencies

- **US1 (Send/Receive)**: Foundation for everything — MUST complete first
- **US2 (Streaming)**: Depends on US1 (adds progressive rendering to existing flow)
- **US3 (Multi-turn)**: Depends on US1 (adds history to existing AI calls). Can run in parallel with US2.
- **US4 (Error handling)**: Depends on US1 (wraps error paths). Can run in parallel with US2/US3.

### Within Each User Story

- Backend before frontend
- Service before endpoints
- Endpoints before Main.scala wiring
- Backend API before frontend integration

### Parallel Opportunities

- T002 and T003 (models) can run in parallel
- T005 and T006 (repository + adapter) can run in parallel
- US3 and US4 can run in parallel after US1
- T029, T030, T031, T032 (unit + integration test files) can run in parallel
- T011b (contract test) runs in Phase 3, before integration wiring (T013)

---

## Implementation Strategy

### MVP First (User Stories 1 + 2)

1. Complete Phase 1: Setup (T001-T003)
2. Complete Phase 2: Foundational (T004-T007)
3. Complete Phase 3: US1 — Basic message exchange (T008-T016)
4. **STOP and VALIDATE**: Send a message, verify real AI response appears
5. Complete Phase 4: US2 — Streaming (T017-T020)
6. **STOP and VALIDATE**: Verify tokens appear progressively
7. Complete Phase 5: US3 — Multi-turn (T021-T022)
8. Complete Phase 6: US4 — Error handling (T023-T028)
9. Complete Phase 7: Tests (T029-T034, note: T011b contract test already done in Phase 3)
10. Complete Phase 8: Polish (T035-T037)

### Incremental Delivery

1. Phase 1+2 → Data layer ready
2. Phase 3 (US1) → Users can chat with real AI (MVP!)
3. Phase 4 (US2) → Responses stream progressively (polished UX)
4. Phase 5 (US3) → Multi-turn conversations work
5. Phase 6 (US4) → Errors handled gracefully
6. Phase 7 → Test coverage
7. Phase 8 → Cleanup and verify

### Suggested MVP Scope

User Stories 1 + 2 together form the minimum viable chat. US1 alone (non-streaming) works but provides a poor UX (blank screen while waiting). US2 adds the streaming that makes the chat feel responsive. US3 (history) and US4 (errors) are important polish but the chat delivers value without them.

---

## Notes

- All backend changes are in `control-plane/src/main/scala/com/orthanc/controlplane/` — 8 new source files + 1 contract test file, 2 modified files
- All frontend changes are in `control-plane/src/main/resources/static/js/` — 2 modified files, 1 deleted file
- 1 new Flyway migration (V027)
- The chat API uses role ID (UUID) in paths, not role label strings — this is a change from the mock which used labels
- The SSE stream endpoint is a raw Pekko HTTP route (not Tapir) because Tapir doesn't support SSE streaming
- AI provider calls happen on the control plane (see research.md Decision 1) — no Uruk spawning on nodes
- E2E tests need a mock AI response mechanism since CI has no real AI credentials
- Commit after each phase for clean git history
