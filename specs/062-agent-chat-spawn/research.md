# Research: Agent Chat Spawn

**Feature**: 062-agent-chat-spawn
**Date**: 2026-02-24

## Decision 1: Control-Plane-Side AI Calls (No Uruk Spawning)

### Decision
AI provider calls happen on the Scala control plane, not as Uruk processes on Rust node agents.

### Rationale
The Uruk execution pipeline is fully specified in protobuf (uruk_task.proto, uruk_execution.proto) but completely unimplemented on both sides:
- **Node agent (Rust)**: Only heartbeat is implemented. TaskService (AssignTask, PersistCheckpoint, CancelTask), ExecutionService (RequestSpawn, ReportStepCompletion), and the actual Uruk process model are all stubs returning UNIMPLEMENTED.
- **Control plane (Scala)**: Only HeartbeatServiceImpl is implemented. No task assignment, no spawn orchestration, no signal routing.

Implementing the full pipeline would require:
1. Rust HTTP client (reqwest) with streaming for AI provider calls
2. gRPC bidirectional streaming for forwarding chat tokens
3. Uruk process lifecycle management (spawn, heartbeat, terminate)
4. Task state machine (8 states) with checkpoint persistence
5. Cross-language integration testing (Scala ↔ Rust ↔ AI provider)

This is 3-5x the scope of the chat feature itself.

### Alternatives Considered
| Alternative | Rejected Because |
|-------------|-----------------|
| Full Uruk pipeline implementation | Massive scope, blocks chat delivery for weeks/months |
| Minimal Rust "chat task" bypassing pipeline | Still requires new Rust streaming HTTP code, gRPC streaming, and cross-language testing. Control plane already has provider logic. |
| **Control-plane AI calls (chosen)** | Delivers core value immediately. Same java.net.http.HttpClient pattern as existing AiModelQuery. Easy to test in single process. |

### Migration Path
When the Uruk execution pipeline is implemented (future feature), migrate by:
1. The ChatService delegates to a `ChatExecutor` interface
2. Current implementation: `ControlPlaneChatExecutor` (makes AI calls directly)
3. Future: `UrukChatExecutor` (assigns task to node, receives tokens via gRPC stream)
4. The conversation/message persistence layer stays identical

### Constitution Justification
- **Principle I (Incremental Complexity)**: "Each increment MUST compile, pass all tests, and be demonstrable in isolation." — control-plane chat is a self-contained increment.
- **Principle V (Distributed Resilience)**: Deviation justified — single-process AI calls are less resilient but deliver user value. Documented in Complexity Tracking.

---

## Decision 2: SSE Streaming Architecture

### Decision
Use Pekko HTTP's native SSE support (`pekko.http.scaladsl.model.sse.ServerSentEvent`) for browser-to-control-plane streaming. Use raw Pekko HTTP route (not Tapir) for the SSE endpoint.

### Rationale
- Tapir does not natively support SSE response streaming
- Pekko HTTP has first-class SSE support via `EventStreamMarshalling` and `Source[ServerSentEvent, _]`
- The REST endpoints (GET/POST messages) use Tapir normally
- The SSE endpoint is a separate raw Pekko HTTP route composed alongside Tapir routes (same pattern as gRPC handler composition in Main.scala)

### Implementation
```
// Tapir endpoints (REST)
GET  /api/v1/projects/{pid}/chat/{role}/messages  → Tapir
POST /api/v1/projects/{pid}/chat/{role}/messages  → Tapir

// Raw Pekko HTTP route (SSE)
GET  /api/v1/projects/{pid}/chat/{role}/stream    → Pekko HTTP SSE
```

The SSE route:
1. Authenticates via session cookie (reuses `AuthDirectives.authenticateSession`)
2. Creates a `Source.queue[ServerSentEvent]` and registers with `ChatStreamManager`
3. Returns the source as `text/event-stream` response
4. Sends heartbeat comments every 30 seconds via `Source.tick`
5. On disconnect, unregisters the queue

---

## Decision 3: AI Provider Streaming API Formats

### Decision
Implement a provider-specific adapter for each supported AI provider that handles request building and SSE response parsing.

### Provider-Specific Details

**Anthropic** (`/v1/messages`):
- Request: `{"model": "...", "max_tokens": 4096, "system": "...", "messages": [...], "stream": true}`
- Auth: `x-api-key: {key}`, `anthropic-version: 2023-06-01`
- Stream events: `event: content_block_delta` → `data: {"delta": {"text": "token"}}`
- Done signal: `event: message_stop`

**OpenAI** (`/v1/chat/completions`):
- Request: `{"model": "...", "messages": [{"role":"system","content":"..."},{"role":"user","content":"..."}], "stream": true}`
- Auth: `Authorization: Bearer {key}`
- Stream events: `data: {"choices":[{"delta":{"content":"token"}}]}`
- Done signal: `data: [DONE]`

**Gemini** (`/v1beta/models/{model}:streamGenerateContent`):
- Request: `{"contents": [{"role":"user","parts":[{"text":"..."}]}], "systemInstruction": {"parts":[{"text":"..."}]}}`
- Auth: `x-goog-api-key: {key}` (query param or header)
- Stream: NDJSON with `{"candidates":[{"content":{"parts":[{"text":"token"}]}}]}`
- Done: `{"candidates":[{"finishReason":"STOP"}]}`

**Ollama** (`/api/chat`):
- Request: `{"model": "...", "messages": [...], "stream": true}`
- Auth: None
- Stream: NDJSON `{"message":{"content":"token"},"done":false}`
- Done: `{"done":true}`

**Azure OpenAI** (`/openai/deployments/{deployment}/chat/completions`):
- Same format as OpenAI
- Auth: `api-key: {key}` header
- URL construction: `{endpoint}/openai/deployments/{model}/chat/completions?api-version=2024-06-01`

### Implementation Approach
- `AiChatService` holds a `Map[String, AiChatAdapter]` keyed by provider type
- Each adapter implements: `buildStreamingRequest()`, `parseTokenFromLine()`, `isDone()`
- Uses `java.net.http.HttpClient.send()` with `BodyHandlers.ofInputStream()` wrapped in a Future on a blocking dispatcher
- Lines are read from the InputStream, parsed per adapter, and published to `ChatStreamManager`

---

## Decision 4: Conversation Scoping and Persistence

### Decision
One conversation per (project_id, role_id) pair. Messages are persisted in PostgreSQL with cursor-based pagination.

### Rationale
- The spec defines conversation as "Uniquely identified by project + role combination"
- The mock layer uses the same key: `${projectId}:${agentRole}`
- Having a `conversations` table (vs. just messages with composite key) allows:
  - Tracking conversation metadata (created_at, last_message_at)
  - Future extension to multiple conversations per role
  - Clean foreign key for messages

### Schema
- `project_conversations`: id (UUID PK), project_id (FK), role_id (FK), created_by (FK to accounts), created_at, updated_at
- `conversation_messages`: id (UUID PK), conversation_id (FK), sender_type (VARCHAR: 'user'/'agent'/'system'), content (TEXT), created_at
- Unique constraint on (project_id, role_id) ensures one active conversation per pair
- Messages ordered by created_at for display

### Conversation Lifecycle
1. **First message**: Create conversation + persist user message + start AI call
2. **Subsequent messages**: Reuse conversation + persist user message + start AI call
3. **Role switch**: New conversation created for the new role (old conversation persists)
4. **Page reload**: Messages loaded from DB, no active streaming session (new session on next send)

---

## Decision 5: Node Validation Without Spawning

### Decision
Validate that at least one ACTIVE node exists when sending a message, but do not actually spawn anything on the node.

### Rationale
- The spec requires enrolled ACTIVE nodes (FR-011)
- The startup wizard already gates on ACTIVE nodes, but nodes can go STALE after wizard completion
- Checking node status is a simple DB query (already exists: `NodeRegistrationRepository`)
- This validates infrastructure readiness without requiring the Uruk pipeline

### Behavior
- On `POST /messages`: check `node_registrations` for at least one ACTIVE node in the project
- If no ACTIVE nodes: return error message indicating node disconnection
- If ACTIVE nodes exist: proceed with AI call from control plane

---

## Decision 6: Frontend Integration Strategy

### Decision
Replace mock imports in `api.js` with real REST calls. Replace `connectStream()` in `chat.js` with native `EventSource`.

### Changes
1. **api.js**: `getMessages()` → `GET /api/v1/projects/{pid}/chat/{role}/messages`
2. **api.js**: `sendMessage()` → `POST /api/v1/projects/{pid}/chat/{role}/messages`
3. **chat.js**: Replace `import { connectStream } from "/js/chat-mock.js"` with native `EventSource` pointing to `/api/v1/projects/{pid}/chat/{role}/stream`
4. **chat-mock.js**: Delete entirely (no longer needed)

### EventSource Integration
```javascript
const stream = new EventSource(`/api/v1/projects/${pid}/chat/${role}/stream`);
stream.addEventListener("token", e => { /* append token to current message bubble */ });
stream.addEventListener("message", e => { /* finalize message bubble */ });
stream.addEventListener("error", e => { /* show error in chat */ });
```

The existing `appendMessage()` and markdown rendering in `chat.js` remain unchanged — only the data source changes.
