# Quickstart: Tool Definition Injection

**Feature**: 067-tool-definition-inject
**Date**: 2026-02-26

## What This Feature Produces

Implements the capability system foundation on the node agent (Rust):
- `Capability` trait with 6 built-in schema-only stubs
- `CapabilityRegistry` with whitelist-based filtering
- Tool definition injection into AI provider requests (Claude, OpenAI, Gemini, Ollama, Azure)
- JSON Schema validation for tool call arguments
- Tool call response parsing from AI providers
- Multi-turn conversation loop for tool call → result → continue
- Structured validation error format per ADR-0026

## How to Verify

### 1. Cargo Build and Test

```bash
cd node-agent
cargo build
cargo test
cargo clippy
```

All compilation, tests, and lints must pass.

### 2. Unit Tests — CapabilityRegistry

Verify:
- 6 built-in capabilities register without error
- `tool_definitions(["git_read", "shell_exec"])` returns git_read, shell_exec, and task_complete (3 total)
- `tool_definitions(["git_read", "nonexistent"])` returns git_read and task_complete, logs a warning for "nonexistent"
- `tool_definitions([])` returns only task_complete
- Full whitelist returns all 5 user-facing + task_complete (6 total)
- ai_complete never appears in any tool_definitions() output
- Duplicate registration panics/errors

### 3. Unit Tests — Schema Validation

Verify per ADR-0026 examples:
- Valid `git_read` args `{ "file_path": "src/main.rs" }` passes validation
- Invalid `git_read` args `{ "git_ref": "main" }` fails with violation at `$.file_path`
- Valid `shell_exec` args `{ "command": "cargo", "args": ["test"] }` passes
- Invalid `shell_exec` args `{ "args": ["--version"] }` fails with violation at `$.command`
- Type mismatch: `{ "command": "cargo", "timeout_seconds": "30" }` fails with type error

### 4. Unit Tests — Provider Format Translation

Verify tool definitions are correctly formatted for each provider:
- **Anthropic**: `tools` array with `name`, `description`, `input_schema` per tool
- **OpenAI**: `tools` array with `type: "function"`, nested `function.name`, `function.description`, `function.parameters`
- **Gemini**: `tools` array with `functionDeclarations` containing `name`, `description`, `parameters`

### 5. Integration Test — Tool Call Round-Trip (Optional)

If an AI provider API key is available:
- Send a prompt with tool definitions to the AI
- Verify the AI produces a tool call response
- Verify the tool call is parsed correctly
- Verify the tool result is sent back and the AI continues

### 6. Proto Compatibility

```bash
cd control-plane
sbt compile
```

Verify the proto change (capability_whitelist field) compiles on both Rust and Scala sides.

## Prerequisites

- Rust stable toolchain
- Existing node-agent codebase (feature 064 merged)
- ADR-0026 (tool schemas) for reference
- sbt for Scala compilation check

## What Comes Next

After this feature, follow-up features implement:
- Actual capability execution (git operations, file writes, shell sandboxing)
- Full ReAct loop with working memory persistence
- Context budget management and summarization
- Task completion state machine integration
