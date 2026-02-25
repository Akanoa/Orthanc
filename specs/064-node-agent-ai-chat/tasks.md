# Tasks: Node-Agent AI Chat Execution

**Input**: Design documents from `/specs/064-node-agent-ai-chat/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/uruk_chat.proto

**Organization**: Tasks are grouped by user story. US1 and US2 are combined (both P1, inseparable — credentials are part of the task assignment proto). US3 and US4 are combined (both P2, node selection depends on disconnect cleanup).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US3, US4)

## Phase 1: Setup

**Purpose**: Proto definition, dependencies, module structure

- [x] T001 Copy proto from specs/064-node-agent-ai-chat/contracts/uruk_chat.proto to proto/orthanc/uruk/v1/uruk_chat.proto
- [x] T002 Add uruk_chat.proto to Rust build list in node-agent/build.rs — append to `compile_protos` array
- [x] T003 Add `reqwest` (with `stream` and `rustls-tls` features) and `serde_json` dependencies to node-agent/Cargo.toml
- [x] T004 Create node-agent/src/ai/mod.rs — define `AiAdapter` trait (`build_url`, `build_auth_headers`, `build_request_body`, `parse_token_from_line`, `is_done`) and adapter registry function mapping provider_type string to adapter

**Note**: On Windows, run Docker command from build.sbt comments to regenerate Scala protobuf sources after T001. On Linux/CI, codegen is automatic.

---

## Phase 2: Foundational — Rust AI Provider Adapters

**Purpose**: Implement all 6 AI provider adapters in Rust, mirroring the Scala AiChatAdapter implementations. These MUST be complete before chat tasks can execute.

- [x] T005 [P] Implement Anthropic adapter in node-agent/src/ai/anthropic.rs — URL: `/v1/messages`, auth: `x-api-key` + `anthropic-version`, SSE parsing: `content_block_delta.delta.text`, done: `event: message_stop`
- [x] T006 [P] Implement OpenAI adapter in node-agent/src/ai/openai.rs — URL: `/v1/chat/completions`, auth: `Bearer`, SSE parsing: `choices[0].delta.content`, done: `data: [DONE]`
- [x] T007 [P] Implement Gemini adapter in node-agent/src/ai/gemini.rs — URL: `/v1beta/models/{model}:streamGenerateContent?alt=sse`, auth: `x-goog-api-key`, SSE parsing: `candidates[0].content.parts[0].text`, done: `finishReason: STOP`
- [x] T008 [P] Implement Ollama adapter in node-agent/src/ai/ollama.rs — URL: `/api/chat`, auth: none, NDJSON parsing: `message.content`, done: `done: true`
- [x] T009 [P] Implement Azure OpenAI adapter in node-agent/src/ai/azure.rs — URL: `/openai/deployments/{model}/chat/completions?api-version=2024-06-01`, auth: `api-key`, parsing: same as OpenAI
- [x] T010 [P] Implement OpenAI-compatible adapter in node-agent/src/ai/openai_compat.rs — delegates to OpenAI adapter for all methods
- [x] T011 Add unit tests for all 6 adapters in node-agent/tests/ai_adapters.rs — test URL construction, auth headers, request body, token parsing, and done detection for each adapter. Include a large-payload test (1000+ tokens) to verify streaming parser handles long sequences without memory issues.
- [x] T012 Verify `cargo build` and `cargo test` pass with all adapter code

**Checkpoint**: All Rust AI adapters are implemented and tested independently of gRPC wiring.

---

## Phase 3: User Story 1+2 — Core Chat Routing + Secure Credentials (Priority: P1) 🎯 MVP

**Goal**: Route chat AI calls through the node agent via gRPC bidirectional streaming. Credentials transmitted securely in task assignment. User sees identical streaming experience.

**Independent Test**: Send a chat message and verify the node agent (not the control plane) makes the AI provider HTTP call. Tokens stream to browser via SSE as before.

### Scala — Control Plane

- [x] T013 [US1] Create ChatNodeManager in control-plane/src/main/scala/com/orthanc/controlplane/service/ChatNodeManager.scala — tracks connected nodes (ConcurrentHashMap[UUID, ConnectedNode]), `registerNode(nodeId, projectId, queue)`, `unregisterNode(nodeId, projectId)`, `assignTask(projectId, task): Either[String, UUID]` (picks any connected node for the project), `getActiveTask(taskId)` for callback routing
- [x] T014 [US1] Create ChatExecutionServiceImpl in control-plane/src/main/scala/com/orthanc/controlplane/grpc/ChatExecutionServiceImpl.scala — implement `chatChannel` bidirectional stream handler: on NodeReady → register in ChatNodeManager, on ChatToken → publish SSE token event via ChatStreamManager, on ChatComplete → persist agent message + publish SSE message event, on stream close → unregister node
- [x] T015 [US1] Register ChatExecutionService in control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcRoutes.scala — add `ChatExecutionServicePowerApiHandler.partial(chatImpl)` to `nativeHandler` ServiceHandler.concatOrNotFound, add to ServerReflection list
- [x] T016 [US1] Wire ChatNodeManager + ChatExecutionServiceImpl in control-plane/src/main/scala/com/orthanc/controlplane/Main.scala — instantiate ChatNodeManager, create ChatExecutionServiceImpl with ChatNodeManager + ChatStreamManager + ConversationMessageRepository + ConversationRepository dependencies, pass to GrpcRoutes.nativeHandler
- [x] T017 [US1] Modify ChatService.sendMessage() in control-plane/src/main/scala/com/orthanc/controlplane/service/ChatService.scala — replace `Future { aiChatService.streamResponse(...) }` with `chatNodeManager.assignTask(projectId, chatTask)` that pushes ChatTaskAssignment through the node's bidirectional stream. Keep user message persistence, conversation history lookup, concurrency guard, and error handling. Pass onToken/onDone/onError callbacks through ChatNodeManager/ChatExecutionServiceImpl.

### Rust — Node Agent

- [x] T018 [US1] Implement chat channel + task execution in node-agent/src/chat.rs — open ChatChannel bidirectional stream on mTLS channel, send NodeReady on connect, receive ChatTaskAssignment → select adapter → call AI provider with reqwest streaming → parse tokens → send ChatToken/ChatComplete/ChatError events back through stream. Include reconnection with exponential backoff (mirror heartbeat pattern). Credentials (api_key) MUST NOT appear in any log statement — use redacted placeholders in debug logs.
- [x] T019 [US1] Spawn chat channel alongside heartbeat in node-agent/src/heartbeat.rs — in `run_daemon` and per-project loop, spawn `chat::chat_channel_loop(...)` alongside heartbeat loop using the same mTLS channel/credentials. Share shutdown signal.
- [x] T020 [US1] Register ai and chat modules in node-agent/src/lib.rs — add `pub mod ai;` and `pub mod chat;`

### Tests

- [x] T021 [US1] Add ChatNodeManager unit tests in control-plane/src/test/scala/com/orthanc/controlplane/service/ChatNodeManagerSpec.scala — test node registration/unregistration, task assignment to connected node, error when no nodes connected, correct node selected for project
- [x] T021b [US1] Add ChatExecutionServiceImpl contract tests in control-plane/src/test/scala/com/orthanc/controlplane/grpc/ChatExecutionServiceSpec.scala — test NodeReady registration, ChatToken relaying to SSE, ChatComplete persisting message + publishing event, ChatError propagation, stream close cleanup. Verify per-conversation concurrency guard still rejects concurrent sends after ChatService rewrite (FR-011).
- [x] T022 [US1] Run `sbt test` — verify all existing + new Scala tests pass

**Checkpoint**: End-to-end chat through node agent works. User sends message → node agent calls AI provider → tokens stream to browser. Credentials delivered securely via gRPC/mTLS, never logged or persisted on node.

---

## Phase 4: User Story 3+4 — Error Handling + Node Selection (Priority: P2)

**Goal**: Graceful error handling for node failures (disconnect, timeout, AI provider errors). Proper node selection when multiple nodes available or when previous node failed.

**Independent Test**: Disconnect node mid-stream → user sees error message → user re-sends → system picks different node or warns none available.

- [x] T023 [US3] Handle AI provider HTTP errors in node-agent/src/chat.rs — on HTTP 4xx/5xx or connection failure, send ChatError event with meaningful message (mirror control-plane AiChatService error messages: auth failed, rate limit, generic error)
- [x] T024 [US3] Detect stream disconnection in control-plane/.../grpc/ChatExecutionServiceImpl.scala — on bidirectional stream close, unregister node from ChatNodeManager, check for in-flight tasks, publish chat_error SSE if task was active, release concurrency guard
- [x] T025 [US3] Add 60-second no-token timeout in control-plane/.../service/ChatNodeManager.scala — if no ChatToken received within 60 seconds of task assignment, treat as failure, publish chat_error, release concurrency guard
- [x] T026 [US4] Verify node selection handles multiple nodes and failover in control-plane/.../service/ChatNodeManagerSpec.scala — add tests: multiple connected nodes → picks one, node disconnects → removed from registry → next assignment picks remaining node, no nodes → returns error

**Checkpoint**: All error paths tested. Users see meaningful errors on node failure. Next message after failure routes to a different active node.

---

## Phase 5: Polish & Cross-Cutting Concerns

**Purpose**: Debug logging, full test verification, final validation

- [x] T027 Add debug-level timing logs (FR-013) in control-plane/.../service/ChatService.scala — log task assignment (which node), first token received, task completion with duration
- [x] T028 Add debug-level timing logs in node-agent/src/chat.rs — log task received, AI provider call started, first token, completion with duration
- [x] T029 Run `sbt test` — verify all 491+ Scala tests pass (existing + new)
- [x] T030 Run `cargo test` — verify all Rust tests pass (existing + adapter tests)
- [x] T031 Run `cargo build` — verify compilation succeeds
- [x] T032 Verify e2e chat tests still pass in e2e/chat.spec.ts (may need minor updates for node-agent execution path)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (T001-T004)
- **US1+US2 (Phase 3)**: Depends on Phase 2 (adapters must be ready for node-side execution)
- **US3+US4 (Phase 4)**: Depends on Phase 3 (error handling builds on core routing)
- **Polish (Phase 5)**: Depends on Phase 4

### Within Phase 3 (US1+US2)

- **Scala and Rust work can partially overlap** but full integration requires both sides:
  - T013–T016 (Scala CP side) and T018–T020 (Rust node side) can be developed in parallel
  - T017 (ChatService modification) depends on T013 (ChatNodeManager) and T014 (ChatExecutionServiceImpl)
  - Full E2E testing requires both Scala and Rust sides complete

### Parallel Opportunities

- **Phase 2**: T005–T010 (all 6 adapters) can run in parallel — different files, no shared dependencies
- **Phase 3**: Scala tasks (T013–T017) and Rust tasks (T018–T020) can be developed in parallel
- **Phase 5**: T027 and T028 (logging) can run in parallel — different projects

---

## Parallel Example: Phase 2 Adapters

```bash
# All 6 adapters can be implemented simultaneously (different files):
T005: Anthropic adapter in node-agent/src/ai/anthropic.rs
T006: OpenAI adapter in node-agent/src/ai/openai.rs
T007: Gemini adapter in node-agent/src/ai/gemini.rs
T008: Ollama adapter in node-agent/src/ai/ollama.rs
T009: Azure OpenAI adapter in node-agent/src/ai/azure.rs
T010: OpenAI-compatible adapter in node-agent/src/ai/openai_compat.rs
```

---

## Implementation Strategy

### MVP First (Phase 1 + 2 + 3)

1. Complete Phase 1: Setup (proto, deps, module structure)
2. Complete Phase 2: Foundational (Rust adapters — testable independently)
3. Complete Phase 3: US1+US2 (core routing + credentials)
4. **STOP and VALIDATE**: Send a chat message, verify node agent handles it
5. Deploy/demo if ready — error handling and polish can follow

### Incremental Delivery

1. Setup + Foundational → Rust adapters working independently
2. US1+US2 → End-to-end chat through node agent (MVP!)
3. US3+US4 → Robust error handling and node selection
4. Polish → Debug logging, full test verification

---

## Notes

- US1 and US2 are combined because credentials are an inherent part of the task assignment proto — they cannot be separated
- US3 and US4 are combined because node selection depends on disconnect cleanup from error handling
- No database migrations required — all new entities are transient/in-memory
- No frontend changes required — SSE infrastructure and chat.js are unchanged
- Proto codegen: On Windows, run Docker after adding proto (see build.sbt comments). On Linux/CI, automatic.
- The Rust AI adapters mirror the Scala AiChatAdapter implementations exactly — same URL patterns, auth headers, body format, and token parsing
