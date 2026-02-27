# Tasks: Tool Definition Injection

**Input**: Design documents from `/specs/067-tool-definition-inject/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md, data-model.md, quickstart.md

**Tests**: Included — constitution mandates unit tests for business logic and contract tests for cross-boundary interactions.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

- **Node agent (Rust)**: `node-agent/src/`, `node-agent/Cargo.toml`
- **Proto**: `proto/orthanc/uruk/v1/`
- **Control plane (Scala)**: `control-plane/`
- **ADR reference**: `docs/ADR/0026-uruk-tool-definitions.md`

---

## Phase 1: Setup

**Purpose**: Add dependencies, create module structure, extend proto contract.

- [X] T001 Add `jsonschema = { version = "0.42", default-features = false }` and `async-trait = "0.1"` dependencies to node-agent/Cargo.toml
- [X] T002 Add `repeated string capability_whitelist = 9;` field to `ChatTaskAssignment` message in proto/orthanc/uruk/v1/uruk_chat.proto
- [X] T003 Create node-agent/src/capability/ directory with mod.rs, validation.rs, builtin.rs files; declare `pub mod capability;` in node-agent/src/lib.rs

---

## Phase 2: Foundational — Core Types

**Purpose**: Define the Capability trait, registry, error types, and AI message types that ALL user stories depend on.

- [X] T004 Implement Capability trait (`name()`, `description()`, `input_schema()`, `output_schema()`, `execute()`), CapabilityError enum (InvalidInput, Transient, Permanent, Cancelled), and minimal CapabilityContext struct (task_id, fencing_token) in node-agent/src/capability/mod.rs. Use `#[async_trait]` for the async execute method.
- [X] T005 Implement ToolDefinition struct (name, description, input_schema as serde_json::Value) and CapabilityRegistry struct with methods: `register()` (panics on duplicate name), `get()` (lookup by name), `tool_definitions(whitelist)` (filters by whitelist, always includes task_complete, excludes ai_complete, logs warning for unrecognized names). Pre-compile jsonschema::Validator per capability at registration time. All in node-agent/src/capability/mod.rs.
- [X] T006 Implement ValidationError struct (`error`: always "schema_validation_failed", `capability`: String, `violations`: Vec<Violation>, `expected_schema`: serde_json::Value), Violation struct (path, message), and `validate_args(name, args)` method on CapabilityRegistry that uses pre-compiled jsonschema::Validator to validate arguments and returns structured errors per ADR-0026 Section 3. In node-agent/src/capability/validation.rs.
- [X] T007 Implement ConversationMessage enum (Text{role, content}, ToolUse{id, name, input}, ToolResult{tool_call_id, content, is_error}), ToolCall struct (id, name, arguments as Value), and ToolResult struct (tool_call_id, content, is_error) in node-agent/src/ai/mod.rs. These are provider-agnostic types used by the new adapter methods.

**Checkpoint**: Core type system is complete. All user story implementations build on these types.

---

## Phase 3: User Story 1 — AI Agent Receives Tool Definitions in Prompt (Priority: P1)

**Goal**: When a task is assigned, the assembled prompt includes complete tool definitions for every whitelisted capability in the correct provider format.

**Independent Test**: Build a registry with 6 stubs, call `tool_definitions()` with various whitelists, verify the returned definitions have correct schemas. Build AI requests with tool definitions and verify provider-specific JSON format.

- [X] T008 [US1] Implement all 6 built-in capability stubs in node-agent/src/capability/builtin.rs — GitReadCapability, GitCommitCapability, FileWriteCapability, ShellExecCapability, SpawnChildCapability, TaskCompleteCapability. Each implements Capability trait: `name()` returns snake_case name, `description()` returns the AI prompt description text from ADR-0026, `input_schema()`/`output_schema()` return the exact JSON Schemas from ADR-0026 Sections 2.1-2.6, `execute()` returns CapabilityError::Permanent("not yet implemented") for all except TaskCompleteCapability which returns the input as-is (signals completion).
- [X] T009 [US1] Implement `register_builtins()` function in node-agent/src/capability/builtin.rs that creates a CapabilityRegistry, registers all 6 built-in capabilities, and returns the populated registry. Export from capability/mod.rs.
- [X] T010 [US1] Extend AiAdapter trait in node-agent/src/ai/mod.rs with three new methods: `build_request_body_with_tools(&self, model, system_prompt, messages: &[ConversationMessage], tools: &[ToolDefinition]) -> String` for building requests with tools, `parse_tool_calls(&self, line: &str) -> Option<ToolCallParseEvent>` for extracting tool calls from streaming response lines, and `format_tool_results(&self, results: &[ToolResult]) -> Vec<ConversationMessage>` for converting results to provider message format. Add a `ToolCallParseEvent` enum (Start{id, name}, ArgumentsDelta{id, delta}, End{id}, TextDelta{content}, Done) to handle incremental streaming.
- [X] T011 [P] [US1] Implement `build_request_body_with_tools()` for Anthropic adapter in node-agent/src/ai/anthropic.rs — use serde_json to build JSON with "model", "max_tokens", "system", "messages" (converting ConversationMessage to Anthropic format: Text→{role,content}, ToolUse→{role:"assistant",content:[{type:"tool_use",id,name,input}]}, ToolResult→{role:"user",content:[{type:"tool_result",tool_use_id,content}]}), "tools" (array of {name, description, input_schema}), "stream": true.
- [X] T012 [P] [US1] Implement `build_request_body_with_tools()` for OpenAI adapter in node-agent/src/ai/openai.rs — use serde_json to build JSON with "model", "messages" (converting ConversationMessage to OpenAI format: Text→{role,content}, ToolUse→{role:"assistant",tool_calls:[{id,type:"function",function:{name,arguments}}]}, ToolResult→{role:"tool",tool_call_id,content}), "tools" (array of {type:"function", function:{name, description, parameters}}), "stream": true.
- [X] T013 [P] [US1] Implement `build_request_body_with_tools()` for Gemini adapter in node-agent/src/ai/gemini.rs — use serde_json to build JSON with "contents" (converting ConversationMessage to Gemini format with "parts"), "tools" (array of {functionDeclarations:[{name, description, parameters}]}), optional "systemInstruction", "generationConfig": {"candidateCount": 1}.
- [X] T014 [US1] Implement `build_request_body_with_tools()` for Ollama, Azure, and OpenAI-compat adapters in node-agent/src/ai/{ollama.rs, azure.rs, openai_compat.rs} — all three use OpenAI message format. Implement by reusing OpenAI's serialization helpers (extract shared formatting functions from openai.rs into ai/mod.rs if needed).
- [X] T015 [US1] Integrate tool definitions into chat execution in node-agent/src/chat.rs — in `execute_chat_task()`: build CapabilityRegistry via `register_builtins()`, extract capability_whitelist from ChatTaskAssignment (default to all user-facing if empty), call `registry.tool_definitions(&whitelist)`, convert existing `(String,String)` messages to ConversationMessage::Text, call `adapter.build_request_body_with_tools()` instead of `build_request_body()`.
- [X] T016 [US1] Write unit tests for CapabilityRegistry in node-agent/src/capability/mod.rs (or tests/ module) — test: (a) 6 stubs register without error, (b) `tool_definitions(["git_read","shell_exec"])` returns exactly git_read + shell_exec + task_complete, (c) `tool_definitions([])` returns only task_complete, (d) full whitelist returns 6 definitions (5 user-facing + task_complete), (e) ai_complete never appears, (f) duplicate registration panics, (g) unrecognized name in whitelist is omitted (check tracing log for warning), (h) each stub's schemas match ADR-0026.
- [X] T017 [US1] Write unit tests for provider tool definition format — test that `build_request_body_with_tools()` produces valid JSON for Anthropic (tools array with name/description/input_schema), OpenAI (tools array with type:"function"), and Gemini (tools with functionDeclarations). Parse output JSON and assert structure.

**Checkpoint**: Tool definitions appear in AI provider requests. Verify by running cargo test — all US1 tests pass.

---

## Phase 4: User Story 2 — Invalid Tool Calls Return Structured Errors (Priority: P1)

**Goal**: When the AI produces a tool call with invalid arguments, the system validates against the schema and returns a structured error. The conversation continues via multi-turn loop.

**Independent Test**: Feed sample AI response lines containing tool calls to the parser, validate arguments against schemas, verify structured errors match ADR-0026 format.

- [X] T018 [P] [US2] Implement `parse_tool_calls()` for Anthropic adapter in node-agent/src/ai/anthropic.rs — parse SSE lines for `content_block_start` (type:"tool_use" → emit Start{id,name}), `content_block_delta` (type:"input_json_delta" → emit ArgumentsDelta{id,delta}), `content_block_stop` (→ emit End{id}), and text `content_block_delta` (→ emit TextDelta). Implement `format_tool_results()` to convert ToolResult to Anthropic's `{role:"user",content:[{type:"tool_result",tool_use_id,content,is_error}]}`.
- [X] T019 [P] [US2] Implement `parse_tool_calls()` for OpenAI adapter in node-agent/src/ai/openai.rs — parse SSE data lines for `choices[0].delta.tool_calls` array (→ emit Start/ArgumentsDelta/End events based on function.name presence and finish_reason), and `choices[0].delta.content` (→ emit TextDelta). Implement `format_tool_results()` to convert ToolResult to OpenAI's `{role:"tool",tool_call_id,content}`.
- [X] T020 [P] [US2] Implement `parse_tool_calls()` for Gemini adapter in node-agent/src/ai/gemini.rs — parse JSON response for `candidates[0].content.parts[].functionCall` (→ emit Start+End with name/args). Implement `format_tool_results()` to convert ToolResult to Gemini's `{role:"function",parts:[{functionResponse:{name,response}}]}`.
- [X] T021 [US2] Implement `parse_tool_calls()` and `format_tool_results()` for Ollama, Azure, OpenAI-compat adapters in node-agent/src/ai/{ollama.rs, azure.rs, openai_compat.rs} — delegate to OpenAI parsing logic (extract shared functions to ai/mod.rs if needed, accounting for Ollama's NDJSON format difference).
- [X] T022 [US2] Implement multi-turn conversation loop in node-agent/src/chat.rs — replace single-turn flow with loop (max 20 iterations): (1) send request with tools+messages, (2) stream response accumulating text + tool calls via adapter's parse_tool_calls(), (3) if text-only response → send to CP and exit, (4) if tool calls found → process each (validate, dispatch, collect results), (5) append tool results as ConversationMessage::ToolResult to messages, (6) loop back to step 1. Send streaming text tokens to CP as they arrive (ChatToken events). Send ChatComplete when loop exits.
- [X] T023 [US2] Implement tool call dispatch in the multi-turn loop in node-agent/src/chat.rs — for each parsed ToolCall: (a) check capability is in whitelist → if not, return ToolResult with is_error=true listing available capabilities, (b) validate args via `registry.validate_args()` → if invalid, return ToolResult with serialized ValidationError JSON, (c) if tool is "task_complete" → record result and exit loop, (d) dispatch to `registry.get(name).execute()` → convert result/error to ToolResult.
- [X] T024 [US2] Implement stuck loop detection in node-agent/src/chat.rs — maintain a ring buffer of last 3 (capability_name, arguments_hash) pairs from invalid tool calls. After each validation error: push to buffer; if all 3 entries are identical → terminate loop with "stuck loop detected" error sent to CP. Clear buffer on any successful tool call or different arguments. Use a simple struct StuckLoopDetector with push() and is_stuck() methods.
- [X] T025 [US2] Write unit tests for schema validation in node-agent — test each ADR-0026 valid/invalid example: git_read valid (file_path present), git_read invalid (file_path missing), git_commit invalid (empty files array), shell_exec invalid (missing command), shell_exec type mismatch (timeout_seconds as string), spawn_child invalid (missing task_definition), task_complete invalid (missing status). Verify violation paths (e.g., "$.file_path") and messages.
- [X] T026 [US2] Write unit tests for tool call parsing — for each of Anthropic, OpenAI, Gemini: create sample SSE/JSON response lines containing tool calls, feed to adapter's parse_tool_calls(), verify extracted ToolCall structs have correct id, name, and arguments. Also test text-only responses produce no tool calls. Include a test with multiple simultaneous tool calls in a single response to verify sequential dispatch ordering per edge case 6.
- [X] T027 [US2] Write unit tests for whitelist enforcement and stuck loop detection — test: (a) tool call to non-whitelisted capability returns error with available capabilities listed, (b) 3 identical invalid calls triggers stuck loop termination, (c) successful call resets stuck loop buffer, (d) different arguments reset stuck loop buffer.

**Checkpoint**: Schema validation, tool call parsing, multi-turn loop, and stuck detection all work. Verify by running cargo test — all US2 tests pass.

---

## Phase 5: User Story 3 — Capability Registry Manages Tool Lifecycle (Priority: P2)

**Goal**: The registry supports dynamic registration, whitelist filtering, and integrates with the control plane via the proto whitelist field.

**Independent Test**: Register custom capabilities, verify they appear in tool definitions. Verify CP sends whitelist.

- [X] T028 [US3] Implement default whitelist behavior in node-agent/src/chat.rs — when `capability_whitelist` proto field is empty, default to `["git_read", "git_commit", "file_write", "shell_exec", "spawn_child"]`. Log the effective whitelist at INFO level. When non-empty, use the provided whitelist verbatim.
- [X] T029 [US3] Minimal Scala CP change — locate the code that builds ChatTaskAssignment in the control plane and populate the `capability_whitelist` field with the default whitelist `["git_read", "git_commit", "file_write", "shell_exec", "spawn_child"]`. No new classes or endpoints needed — just add the field to the existing builder.
- [X] T030 [US3] Write unit tests for registry lifecycle — test: (a) register a custom capability with unique name, verify it appears in tool_definitions when whitelisted, (b) register a custom capability, verify it does NOT appear when not in whitelist, (c) verify unrecognized whitelist entry logs warning at WARN level (use tracing test subscriber), (d) verify empty whitelist returns only task_complete, (e) verify tool_definitions always includes task_complete even if not in whitelist.

**Checkpoint**: Registry lifecycle is complete and tested. CP sends whitelist via proto.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation, compilation, and quality checks.

- [X] T031 Run `cargo build` and `cargo test` on node-agent — all compilation and tests must pass. Fix any issues found.
- [X] T032 Run `cargo clippy` on node-agent — address all warnings. Run `cargo fmt --check` to verify formatting.
- [X] T033 Run `sbt compile` on control-plane — verify the proto change (capability_whitelist field) and Scala CP change compile without errors. Verify existing tests still pass with `sbt test`.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — creates structure and proto contract
- **Foundational (Phase 2)**: Depends on Phase 1 — defines core types
- **US1 (Phase 3)**: Depends on Phase 2 — builds on core types
- **US2 (Phase 4)**: Depends on Phase 3 — builds on adapter extension and registry
- **US3 (Phase 5)**: Depends on Phase 3 — extends registry behavior and adds CP integration
- **Polish (Phase 6)**: Depends on Phases 3, 4, 5

### User Story Dependencies

- **US1 (P1)**: Can start after Foundational (Phase 2) — no story dependencies
- **US2 (P1)**: Depends on US1 (needs adapters extended with tool methods)
- **US3 (P2)**: Depends on US1 (needs registry and chat integration). Can run in parallel with US2.

### Within Phase 3 (US1)

- T008, T009 must complete first (stubs + registry builder)
- T010 must complete next (adapter trait extension)
- T011, T012, T013 can run in parallel (different adapter files)
- T014 depends on T012 (reuses OpenAI format helpers)
- T015 depends on T009, T010, T011-T014 (integrates all pieces)
- T016, T017 can run after T009, T011-T014 respectively

### Within Phase 4 (US2)

- T018, T019, T020 can run in parallel (different adapter files)
- T021 depends on T019 (reuses OpenAI parsing logic)
- T022 depends on T018-T021 (multi-turn loop uses all parsers)
- T023, T024 depend on T022 (dispatch and stuck detection within loop)
- T025, T026, T027 can run after their corresponding implementations

### Parallel Opportunities

```text
# After T010 (adapter trait extension), launch provider implementations in parallel:
T011 [P] Anthropic adapter tool definitions
T012 [P] OpenAI adapter tool definitions
T013 [P] Gemini adapter tool definitions

# After T018-T019 pattern, launch parsing in parallel:
T018 [P] Anthropic tool call parsing
T019 [P] OpenAI tool call parsing
T020 [P] Gemini tool call parsing

# US2 and US3 can overlap after US1:
T028-T030 (US3) can run in parallel with T018-T027 (US2)
```

---

## Implementation Strategy

### MVP First (Phase 1 + Phase 2 + Phase 3: US1)

1. T001-T003: Setup deps, proto, module structure
2. T004-T007: Core types (Capability trait, registry, validation, message types)
3. T008-T017: Built-in stubs, registry, adapter extension, chat integration, tests
4. **STOP and VALIDATE**: Tool definitions appear in AI provider requests with correct format
5. This alone delivers the core value — AI agents can see what tools are available

### Incremental Delivery

1. Phase 1 + 2 → Core types and module structure exist
2. Phase 3 (US1) → Tool definitions in AI prompts (MVP!)
3. Phase 4 (US2) → Tool calls validated, multi-turn loop works
4. Phase 5 (US3) → Registry lifecycle complete, CP integration
5. Phase 6 → All quality checks pass

---

## Notes

- Total tasks: 33
- Phase 1 (Setup): 3 tasks
- Phase 2 (Foundational): 4 tasks
- Phase 3 (US1): 10 tasks (3 adapter implementations parallelizable)
- Phase 4 (US2): 10 tasks (3 parser implementations parallelizable)
- Phase 5 (US3): 3 tasks (can overlap with US2)
- Phase 6 (Polish): 3 tasks
- Parallel opportunities: T011/T012/T013 (adapters), T018/T019/T020 (parsers), US2/US3 overlap
- Suggested MVP scope: Phase 1 + Phase 2 + Phase 3 (tool definitions in prompts)
- All schemas come from docs/ADR/0026-uruk-tool-definitions.md — the single source of truth
