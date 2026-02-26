# Data Model: Tool Definition Injection

**Feature**: 067-tool-definition-inject
**Date**: 2026-02-26

## Rust Types (node-agent)

### Capability Trait

```rust
#[async_trait]
pub trait Capability: Send + Sync {
    fn name(&self) -> &str;
    fn description(&self) -> &str;
    fn input_schema(&self) -> serde_json::Value;
    fn output_schema(&self) -> serde_json::Value;
    async fn execute(
        &self,
        input: serde_json::Value,
        ctx: &CapabilityContext,
    ) -> Result<serde_json::Value, CapabilityError>;
}
```

From ADR-0015. For this feature, `execute()` returns `CapabilityError::Permanent` for all stubs.

### CapabilityContext (Stub)

```rust
pub struct CapabilityContext {
    pub task_id: String,
    pub fencing_token: u64,
}
```

Minimal context for stubs. Full context (working_memory, fs_scope, credentials, trace_span) added when capabilities are implemented.

### CapabilityError

```rust
pub enum CapabilityError {
    InvalidInput { message: String },
    Transient { message: String, retry_after_ms: Option<u64> },
    Permanent { message: String },
    Cancelled,
}
```

From ADR-0015. Used for stub responses and validation errors.

### CapabilityRegistry

```rust
pub struct CapabilityRegistry {
    capabilities: HashMap<String, Box<dyn Capability>>,
    validators: HashMap<String, jsonschema::Validator>,
}
```

| Method | Input | Output | Description |
|--------|-------|--------|-------------|
| `register()` | `Box<dyn Capability>` | `Result<(), RegistrationError>` | Registers capability; panics/errors on duplicate name |
| `get()` | `&str` name | `Option<&dyn Capability>` | Lookup for dispatch |
| `tool_definitions()` | `&[String]` whitelist | `Vec<ToolDefinition>` | Filtered definitions; always includes task_complete; excludes ai_complete; warns on unrecognized names |
| `validate_args()` | `&str` name, `&Value` args | `Result<(), ValidationError>` | Validates tool call arguments against pre-compiled schema |

### ToolDefinition

```rust
pub struct ToolDefinition {
    pub name: String,
    pub description: String,
    pub input_schema: serde_json::Value,
}
```

Provider-agnostic representation. Adapter translates to provider-specific format.

### ToolCallParseEvent (Streaming)

```rust
pub enum ToolCallParseEvent {
    Start { id: String, name: String },
    ArgumentsDelta { id: String, delta: String },
    End { id: String },
    TextDelta { content: String },
    Done,
}
```

Emitted by `AiAdapter::parse_tool_calls(line)` during streaming. The caller accumulates `ArgumentsDelta` fragments per tool call `id` and assembles a complete `ToolCall` on `End`. This aligns with the existing line-by-line streaming architecture (SSE for Anthropic/OpenAI, NDJSON for Ollama).

### ToolCall (Assembled from Parse Events)

```rust
pub struct ToolCall {
    pub id: String,
    pub name: String,
    pub arguments: serde_json::Value,
}
```

Provider-agnostic representation assembled from `ToolCallParseEvent` stream. After `End` event, accumulated argument fragments are parsed as JSON into the `arguments` field.

### ToolResult

```rust
pub struct ToolResult {
    pub tool_call_id: String,
    pub content: String,
    pub is_error: bool,
}
```

Result sent back to the AI. `is_error: true` for validation errors and stub "not implemented" responses.

### ValidationError (Structured, for AI)

```rust
pub struct ValidationError {
    pub error: String,           // Always "schema_validation_failed"
    pub capability: String,
    pub violations: Vec<Violation>,
    pub expected_schema: serde_json::Value,
}

pub struct Violation {
    pub path: String,
    pub message: String,
}
```

Serialized as JSON and returned as a `ToolResult` with `is_error: true`. Format from ADR-0026 Section 3.

## Built-In Capability Stubs (6)

Each stub implements the `Capability` trait with schemas from ADR-0026.

| Capability | name() | Schemas From | execute() Behavior |
|-----------|--------|--------------|-------------------|
| `GitReadCapability` | `"git_read"` | ADR-0026 §2.1 | Permanent error: "not yet implemented" |
| `GitCommitCapability` | `"git_commit"` | ADR-0026 §2.2 | Permanent error: "not yet implemented" |
| `FileWriteCapability` | `"file_write"` | ADR-0026 §2.3 | Permanent error: "not yet implemented" |
| `ShellExecCapability` | `"shell_exec"` | ADR-0026 §2.4 | Permanent error: "not yet implemented" |
| `SpawnChildCapability` | `"spawn_child"` | ADR-0026 §2.5 | Permanent error: "not yet implemented" |
| `TaskCompleteCapability` | `"task_complete"` | ADR-0026 §2.6 | Signals task completion (exits ReAct loop) |

Note: `ai_complete` is NOT registered in this feature — it is excluded from the registry entirely, preventing it from appearing in tool definitions or being dispatched. It will be added when the full ReAct loop with AI provider calls is implemented.

## Proto Changes

### ChatTaskAssignment Extension

```protobuf
message ChatTaskAssignment {
  // ... existing fields 1-8 ...
  repeated string capability_whitelist = 9;
}
```

Additive field. Empty list means "use default capabilities" (all user-facing).

## Relationships

- **Capability → CapabilityRegistry** (N:1): Capabilities are registered in a single registry.
- **CapabilityRegistry → ToolDefinition** (1:N): Registry produces filtered ToolDefinition lists.
- **ToolDefinition → AiAdapter** (N:1): Adapter translates definitions to provider-specific format.
- **ToolCall → Capability** (1:1): Each parsed tool call targets one registered capability.
- **ToolCall → ValidationError** (1:0..1): Invalid tool calls produce validation errors.
- **ToolCall → ToolResult** (1:1): Every tool call produces a result (success or error).
