# Research: Tool Definition Injection

**Feature**: 067-tool-definition-inject
**Date**: 2026-02-26

## R1: JSON Schema Validation Crate

**Decision**: Use `jsonschema` crate version 0.42 with default features disabled.

**Rationale**: Dominant Rust JSON Schema validation library (4.96M downloads/month, actively maintained, last release 2026-02-17). Supports Draft 4/6/7/2019-09/2020-12. `Validator` struct is `Send + Sync` — can be compiled once at startup and reused across async tasks. Supports all needed keywords: `required`, `type`, `enum`, `minItems`, `minLength`, `minimum`, `maximum`, `properties`.

**Alternatives considered**:
- `boon` (0.6.1): 2-52x slower, much smaller community (119 stars vs 748). No advantage.
- `valico` (4.0.0): Draft 7 only, not updated in 2+ years, 75-645x slower. Effectively abandoned.

**Usage pattern**: Build `Validator` per capability at registration time. Use `is_valid()` for fast path, `iter_errors()` for structured error reporting.

**Cargo.toml**:
```toml
jsonschema = { version = "0.42", default-features = false }
```

## R2: CapabilityRegistry Location

**Decision**: CapabilityRegistry lives on the node agent (Rust), not on the control plane (Scala).

**Rationale**: ADR-0015 defines the `Capability` trait as a Rust `#[async_trait]`. Capabilities execute on the node agent where the AI provider calls happen. The registry must be collocated with execution for dispatch. The control plane sends a capability whitelist (list of strings) via the proto; the node agent filters the local registry.

**Alternatives considered**:
- CP-side registry with pre-built tool definitions sent via proto: Splits schema definition from execution location. Would require duplicating schemas in Scala when capabilities start executing.
- No registry, hardcoded tool definitions: Violates extensibility (FR-001, ADR-0015 registry pattern).

## R3: Tool Definition Transport via Proto

**Decision**: Add `repeated string capability_whitelist = 9` to `ChatTaskAssignment` proto. Node agent builds tool definitions locally from its registry, filtered by this whitelist.

**Rationale**: The CP knows which capabilities a task should have (from task assignment / project config). The node agent knows the schemas (from its CapabilityRegistry). Sending just the whitelist is a minimal proto change. An empty whitelist means "use default capabilities."

**Alternatives considered**:
- Send pre-built `ToolDefinition` messages via proto: Requires CP to know schemas. Duplicates schema source of truth.
- No proto change, hardcode whitelist: Prevents CP from controlling per-task capabilities. Violates whitelist filtering requirements.

## R4: AiAdapter Request Body Construction

**Decision**: Refactor AiAdapter implementations to use `serde_json::Value` for request body construction instead of raw `format!()` string concatenation.

**Rationale**: Current adapters build request JSON via `format!()` with manual string escaping. Tool definitions contain nested JSON Schema objects (objects within objects, arrays, enum arrays). Building these via string concatenation is fragile and error-prone. `serde_json::json!()` macro and `serde_json::to_string()` are safe and composable.

**Alternatives considered**:
- Keep string concatenation and append `,"tools":[...]`: Too fragile for nested schemas. One unescaped quote breaks the entire request.

## R5: Tool Call Response Parsing

**Decision**: Extend each AI adapter with a `parse_tool_calls()` method that extracts tool calls from provider-specific response formats.

**Rationale**: Each provider returns tool calls differently:
- **Anthropic**: `content_block_start` with `type: "tool_use"`, input accumulated across `content_block_delta` events
- **OpenAI/Azure/Ollama**: `delta.tool_calls` array with `function.name` and `function.arguments` (streamed incrementally)
- **Gemini**: `candidates[].content.parts[].functionCall` with `name` and `args`

A provider-agnostic `ToolCall` struct (name, id, arguments as `serde_json::Value`) normalizes across providers.

## R6: Stub Execution Behavior

**Decision**: Stub capabilities' `execute()` method returns `CapabilityError::Permanent { message: "Capability '{name}' is not yet implemented" }`.

**Rationale**: A permanent error (not transient) tells the AI not to retry. The ReAct loop records it as a tool_result error, and the AI can decide to use `task_complete` with status "blocked". Returning a mock success would mislead the AI into thinking work was done.

## R7: Multi-Turn Conversation for Tool Results

**Decision**: Extend the chat execution flow to support multi-turn conversations. After parsing tool calls and validating/executing them, send tool results back to the AI as the next turn, then continue streaming the AI's response.

**Rationale**: Tool use is inherently multi-turn: AI sends tool call → system executes → system sends result → AI continues. The current chat flow is single-turn (one request, stream response). The ReAct loop requires multiple request-response cycles.

**Implementation approach**: Replace the single `stream_response()` call with a loop:
1. Send request with tool definitions
2. Stream response, accumulating tool calls
3. If response contains tool calls: validate, execute stubs, build tool result messages
4. Send new request with tool results appended to messages
5. Repeat until AI sends text-only response (or task_complete)
6. Cap at a configurable max iterations (default: 20) for safety

## R8: Scala Control Plane Changes

**Decision**: Minimal Scala change — populate the new `capability_whitelist` proto field with a default whitelist when building `ChatTaskAssignment`.

**Rationale**: The current chat flow (feature 062/064) creates ChatTaskAssignment in the CP. Adding the whitelist is a one-line change. The default whitelist for user-initiated chat includes all user-facing capabilities: `["git_read", "git_commit", "file_write", "shell_exec", "spawn_child"]`.

**Scope**: Only the code that builds ChatTaskAssignment needs to change. No new endpoints, no DB changes, no new Scala classes.
