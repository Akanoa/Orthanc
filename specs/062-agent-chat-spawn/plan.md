# Implementation Plan: Agent Chat Spawn

**Branch**: `062-agent-chat-spawn` | **Date**: 2026-02-24 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/062-agent-chat-spawn/spec.md`

## Summary

Replace the mock chat layer with real AI-powered conversations. When a user sends a message, the control plane looks up the selected agent role's description and the linked AI provider credentials, calls the AI provider API with streaming, and delivers the response token-by-token to the browser via Server-Sent Events (SSE). Conversations are persisted in PostgreSQL so message history survives page reloads. Multi-turn context is accumulated per (project, role) pair.

**Key architectural decision**: AI provider calls happen on the control plane (Scala), not on the node agent (Rust). The Uruk execution pipeline (TaskService, ExecutionService) is not yet implemented — deferring node-side execution to a follow-up feature. See [research.md](research.md) for rationale.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane backend), Vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0 (REST + SSE), Tapir 1.11.11 (REST endpoints), Circe (JSON), ScalikeJDBC 4.3.2 (DB), java.net.http.HttpClient (AI provider streaming calls)
**Storage**: PostgreSQL (Flyway V027 for conversations + messages tables)
**Testing**: sbt test (unit + integration), Playwright (e2e)
**Target Platform**: Linux server (Clever Cloud) / JVM
**Project Type**: Web application (Scala backend + vanilla JS frontend)
**Performance Goals**: First token within 3 seconds of sending, SSE heartbeat every 30s
**Constraints**: Single control plane instance handles all AI calls (no horizontal scaling for chat in MVP)
**Scale/Scope**: Single concurrent conversation per (project, role) pair; conversation history unbounded (pagination via cursor)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained: replaces mock with real AI chat. MVP = send message + get streaming response. No dependency on unimplemented Uruk pipeline. |
| II. Contract-First Design | PASS | Chat API contract defined in 059-agent-chat-ui. Refined and implemented here. OpenAPI docs on all new endpoints. AI provider adapter interface defines the boundary. |
| III. Security by Default | PASS | Session cookie auth on all chat endpoints. Project membership authorization. Credentials decrypted only server-side, never sent to browser. |
| IV. Technology Agnosticism | PASS | Common `AiChatAdapter` interface abstracts provider differences (Anthropic, OpenAI, Gemini, Ollama, Azure OpenAI). No provider-specific types leak into chat service. |
| V. Distributed Resilience | JUSTIFIED | AI calls from control plane, not nodes. Single point of failure for chat. Justified: Uruk execution pipeline not implemented. Future migration to node-side execution will add resilience. See Complexity Tracking. |
| VI. Formal Verification | EXEMPT | De minimis: no new distributed protocols. Chat is request-response + streaming. No task state machine changes. |

## Project Structure

### Documentation (this feature)

```text
specs/062-agent-chat-spawn/
├── plan.md              # This file
├── research.md          # Phase 0: key decisions
├── data-model.md        # Phase 1: conversations + messages schema
├── quickstart.md        # Phase 1: integration test scenarios
├── contracts/
│   └── chat-api.md      # Phase 1: REST + SSE endpoint contracts
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/scala/com/orthanc/controlplane/
├── api/
│   └── ChatEndpoints.scala              # Tapir REST endpoints (GET/POST messages) + raw SSE route
├── model/
│   ├── Conversation.scala               # ConversationEntity, ConversationResponse
│   └── ConversationMessage.scala        # MessageEntity, MessageResponse, SendMessageRequest
├── repository/
│   ├── ConversationRepository.scala     # CRUD for conversations
│   └── ConversationMessageRepository.scala  # CRUD for messages + batch queries
├── service/
│   ├── ChatService.scala                # Orchestrates message flow, conversation lifecycle
│   ├── AiChatService.scala              # Streaming AI provider calls + response parsing
│   └── ChatStreamManager.scala          # In-memory SSE connection registry + pub/sub
└── Main.scala                           # Wire ChatEndpoints into route composition

control-plane/src/main/resources/
├── db/migration/
│   └── V027__conversations.sql          # conversations + conversation_messages tables
└── static/js/
    ├── api.js                           # Replace mock imports with real REST + EventSource
    ├── chat-mock.js                     # DELETE (replaced by real backend)
    └── views/chat.js                    # Update connectStream to use native EventSource

control-plane/src/test/scala/com/orthanc/controlplane/
├── service/
│   ├── ChatServiceSpec.scala            # Unit tests
│   └── AiChatServiceSpec.scala          # Unit tests for provider adapters
├── repository/
│   ├── ConversationRepositorySpec.scala # Integration tests
│   └── ConversationMessageRepositorySpec.scala
└── api/
    └── ChatEndpointsSpec.scala          # Contract tests

e2e/
└── chat.spec.ts                         # Playwright e2e tests for chat flow
```

**Structure Decision**: Follows existing control-plane patterns — Tapir endpoints, ScalikeJDBC repositories, service layer orchestration. New files only in existing packages. Frontend changes are minimal (replace mock imports, add EventSource).

## Complexity Tracking

> **Justification for Constitution Principle V (Distributed Resilience) deviation**

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| AI calls from control plane instead of node agents | Uruk execution pipeline (TaskService, ExecutionService) is unimplemented on both node agent (Rust) and control plane (Scala). Implementing the full pipeline would be 3-5x the scope of this feature. | Implementing minimal Uruk task assignment + AI call in Rust was considered but rejected: requires new Rust HTTP streaming code, gRPC bidirectional streaming for chat, cross-language integration testing. The control plane already has java.net.http.HttpClient and provider-specific logic (AiModelQuery). Future feature will migrate to node-side execution when the Uruk pipeline is ready. |

## Architecture

### Message Flow

```
Browser                    Control Plane                   AI Provider
  │                            │                              │
  ├──POST /messages──────────→ │                              │
  │  {content: "Hello"}       │ 1. Persist user message      │
  │                            │ 2. Look up role + provider   │
  │                            │ 3. Decrypt credentials       │
  │ ←── 201 {message} ────────┤                              │
  │                            │ 4. Build chat request        │
  │                            ├──POST (streaming)──────────→ │
  │                            │                              │
  │                            │ ←── SSE tokens ──────────────┤
  │ ←── SSE: token ───────────┤ 5. Forward each token        │
  │ ←── SSE: token ───────────┤                              │
  │ ←── SSE: token ───────────┤                              │
  │ ←── SSE: message ─────────┤ 6. Persist agent message     │
  │                            │                              │
  │──GET /messages───────────→ │                              │
  │ ←── {messages: [...]} ────┤ 7. Return from DB            │
```

### SSE Event Types

| Event | Data | Description |
|-------|------|-------------|
| `token` | `{"text": "partial"}` | Streaming token from AI provider |
| `message` | Full message JSON | Complete message (agent response finalized) |
| `chat_error` | `{"error": "...","retryable":true}` | Error from AI provider or system (named `chat_error` to avoid collision with native EventSource `error` event) |
| `heartbeat` | (empty) | Keep-alive every 30s |

### AI Provider Adapter Interface

```
AiChatAdapter
  ├── buildRequestBody(messages, systemPrompt, model) → String    // JSON body
  ├── buildUrl(endpointUrl, model) → String                       // full URL
  ├── buildAuthHeaders(apiKey) → List[(String, String)]           // auth headers
  ├── parseTokenFromLine(line) → Option[String]                   // extract token text
  └── isDone(line) → Boolean                                      // stream complete?

Implementations:
  ├── AnthropicAdapter    (/v1/messages, stream:true, x-api-key header)
  ├── OpenAiAdapter       (/v1/chat/completions, stream:true, Bearer token)
  ├── GeminiAdapter       (/v1beta/models/{m}:streamGenerateContent, x-goog-api-key)
  ├── OllamaAdapter       (/api/chat, stream:true, no auth)
  └── AzureOpenAiAdapter  (/openai/deployments/{d}/chat/completions, api-key header)
```

### In-Process Pub/Sub (ChatStreamManager)

```
ChatStreamManager
  ├── subscribe(projectId, roleId) → Source[ServerSentEvent, _]
  │   Creates a SourceQueue, registers in ConcurrentHashMap
  ├── publish(projectId, roleId, event: SseEvent)
  │   Pushes to all registered queues for that (project, role)
  └── unsubscribe(projectId, roleId, queueId)
      Removes queue on SSE disconnect
```
