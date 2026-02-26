# Implementation Plan: Tool Definition Injection

**Branch**: `067-tool-definition-inject` | **Date**: 2026-02-26 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/067-tool-definition-inject/spec.md`

## Summary

ADR-0026 defines complete JSON Schemas for all 6 user-facing Uruk capabilities, but no implementation exists. This feature implements the capability system foundation on the node agent: the `Capability` trait, `CapabilityRegistry` with whitelist-based filtering, 6 built-in schema-only stubs, tool definition injection into AI provider requests, tool call response parsing, JSON Schema argument validation with structured error reporting, and a multi-turn conversation loop for tool call dispatch. The control plane receives a minimal proto change to send capability whitelists.

## Technical Context

**Language/Version**: Rust stable (node agent) + Scala 3.5+/JVM 21 (control plane, minimal change)
**Primary Dependencies**: jsonschema 0.42 (new), serde_json 1 (existing), tokio 1 (existing), tonic 0.14 (existing), reqwest 0.12 (existing), async-trait (new)
**Storage**: N/A (no database changes)
**Testing**: `cargo test` (unit tests), `sbt compile` (proto compatibility check)
**Target Platform**: Linux server (node agent deployment)
**Project Type**: Distributed system (node agent component)
**Performance Goals**: Schema validation < 1ms per tool call (pre-compiled validators)
**Constraints**: No new network ports; additive proto change only (backward-compatible)
**Scale/Scope**: 6 built-in capability stubs, 6 AI provider adapters updated, 1 proto field added

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Self-contained feature: capability registry + stubs + tool injection + validation. No dependency on unimplemented features. Stubs allow full testing of the injection pipeline without real capability execution. |
| **II. Contract-First Design** | PASS | ADR-0026 defines the tool definition contracts (JSON Schemas). ADR-0015 defines the Capability trait. Proto change is additive and versioned. Unit tests validate schemas against ADR-0026. |
| **III. Security by Default** | PASS | ai_complete excluded from tool definitions (prevents recursive self-calls). Whitelist enforcement rejects unauthorized capability calls. Security constraints embedded in tool descriptions (shell_exec sandbox, git_commit branch scoping). |
| **IV. Technology Agnosticism** | PASS | Provider-agnostic ToolDefinition format. Adapter pattern translates to Claude, GPT, Gemini, Ollama, Azure. No provider-specific types in registry or validation logic. |
| **V. Distributed Resilience** | N/A | No new distributed protocol. Tool definitions are stateless and computed locally on each node agent. |
| **VI. Formal Verification** | N/A | No new distributed protocol or algorithm requiring verification. Stuck loop detection is a simple ring buffer counter. |

## Project Structure

### Documentation (this feature)

```text
specs/067-tool-definition-inject/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/
├── Cargo.toml                          # Add jsonschema, async-trait deps
├── src/
│   ├── lib.rs                          # Add capability module declaration
│   ├── capability/
│   │   ├── mod.rs                      # Capability trait, CapabilityRegistry, ToolDefinition, errors
│   │   ├── validation.rs               # JSON Schema validation, ValidationError, Violation
│   │   └── builtin.rs                  # 6 built-in capability stubs (schemas from ADR-0026)
│   ├── ai/
│   │   ├── mod.rs                      # Extend AiAdapter with tool-aware methods + ToolCall type
│   │   ├── anthropic.rs                # Add tool definitions + tool call parsing
│   │   ├── openai.rs                   # Add tool definitions + tool call parsing
│   │   ├── gemini.rs                   # Add tool definitions + tool call parsing
│   │   ├── ollama.rs                   # Add tool definitions + tool call parsing
│   │   ├── azure.rs                    # Add tool definitions + tool call parsing
│   │   └── openai_compat.rs            # Delegate to openai
│   └── chat.rs                         # Multi-turn loop: tool call → validate → dispatch → respond

proto/orthanc/uruk/v1/
└── uruk_chat.proto                     # Add capability_whitelist field to ChatTaskAssignment

control-plane/
└── [minimal change to populate capability_whitelist when building ChatTaskAssignment]
```

**Structure Decision**: Extends existing `node-agent/src/` with a new `capability/` module. All AI adapter files are modified. Proto change is a single additive field. Control plane change is localized to the ChatTaskAssignment builder.

## Design Decisions

### AiAdapter Trait Extension

The existing `AiAdapter` trait has `build_request_body(&self, model, system_prompt, messages) -> String` which builds JSON via `format!()` string concatenation. This approach cannot safely handle nested JSON Schema objects in tool definitions.

**Decision**: Add a new method `build_request_body_with_tools()` that accepts tool definitions and uses `serde_json` for safe JSON construction. The existing `build_request_body()` is kept for backward compatibility (delegates to the new method with empty tools). This avoids breaking the existing call site during incremental migration.

```rust
pub trait AiAdapter: Send + Sync {
    // Existing methods unchanged
    fn build_url(&self, endpoint_url: &str, model: &str) -> String;
    fn build_auth_headers(&self, api_key: &str) -> Vec<(String, String)>;
    fn build_request_body(
        &self, model: &str, system_prompt: &str, messages: &[(String, String)]
    ) -> String;
    fn parse_token_from_line(&self, line: &str) -> Option<String>;
    fn is_done(&self, line: &str) -> bool;

    // New methods for tool support
    fn build_request_body_with_tools(
        &self, model: &str, system_prompt: &str,
        messages: &[ConversationMessage], tools: &[ToolDefinition]
    ) -> String;
    fn parse_tool_calls(&self, line: &str) -> Option<ToolCallParseEvent>;
    fn format_tool_results(&self, results: &[ToolResult]) -> Vec<ConversationMessage>;
}

/// Streaming parse events emitted line-by-line during response streaming.
/// The caller accumulates ArgumentsDelta fragments per tool call id and
/// assembles a complete ToolCall on End.
pub enum ToolCallParseEvent {
    Start { id: String, name: String },
    ArgumentsDelta { id: String, delta: String },
    End { id: String },
    TextDelta { content: String },
    Done,
}
```

### ConversationMessage (Internal)

The current adapter uses `(String, String)` tuples for (role, content). Tool use requires richer message types:

```rust
pub enum ConversationMessage {
    Text { role: String, content: String },
    ToolUse { id: String, name: String, input: serde_json::Value },
    ToolResult { tool_call_id: String, content: String, is_error: bool },
}
```

This replaces `(String, String)` in the new tool-aware methods only.

### Multi-Turn Chat Loop

The current `execute_chat_task()` is single-turn: one request → stream response → done. The new loop:

```
1. Build CapabilityRegistry (once per task)
2. Get tool definitions filtered by whitelist
3. LOOP (max 20 iterations):
   a. Build request with tools + messages (including tool results from prior iteration)
   b. Send to AI provider, accumulate full response
   c. Parse response: text content + tool calls
   d. If no tool calls → send final text response to CP, EXIT LOOP
   e. For each tool call:
      - Check whitelist → reject if not allowed
      - Validate args against schema → return validation error if invalid
      - If task_complete → record result, EXIT LOOP
      - Dispatch to stub execute() → get result
   f. Append tool results to messages
   g. Check stuck loop (3 identical invalid calls) → terminate if stuck
4. Send final response / completion signal to CP
```

### Provider Tool Definition Formats

| Provider | Request Body Key | Tool Format |
|----------|-----------------|-------------|
| Anthropic | `"tools"` | `{ "name", "description", "input_schema" }` |
| OpenAI | `"tools"` | `{ "type": "function", "function": { "name", "description", "parameters" } }` |
| Gemini | `"tools"` | `{ "functionDeclarations": [{ "name", "description", "parameters" }] }` |
| Ollama | `"tools"` | Same as OpenAI |
| Azure | `"tools"` | Same as OpenAI |
| OpenAI-compat | `"tools"` | Same as OpenAI |

### Provider Tool Call Response Formats

| Provider | Response Location | Format |
|----------|------------------|--------|
| Anthropic | `content_block_start/delta` events | `type: "tool_use"`, `id`, `name`, `input` (accumulated) |
| OpenAI | `choices[0].delta.tool_calls` | `id`, `function.name`, `function.arguments` (streamed) |
| Gemini | `candidates[0].content.parts[].functionCall` | `name`, `args` |
| Ollama | Same as OpenAI | Same as OpenAI |
| Azure | Same as OpenAI | Same as OpenAI |
