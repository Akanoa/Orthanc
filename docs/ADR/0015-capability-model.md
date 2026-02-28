# 0015: Capability Model

**Status**: Accepted
**Date**: 2026-02-10
**Superseded by** (partial): ADR-0019 (completion signaling — §ReAct Loop steps 2 and 6)

## Context

An Uruk (the node-level execution worker defined in ADR-0013) needs
to do more than call AI providers. Real-world agent tasks involve
git operations, file I/O, shell commands, test execution, and child
Uruk spawning. A fixed set of operations hardcoded in the execution
engine would require engine changes for every new operation type --
violating FR-007 ("New capabilities MUST be addable without modifying
the Uruk core execution engine") and Constitution Principle I
(premature abstraction is prohibited, but so is premature rigidity).

The problem has three dimensions:

1. **Extensibility**: The initial capability set (AI calls, git,
   file I/O, shell) is known, but future capabilities (HTTP
   requests, database queries, image generation, code analysis
   tools) are not. The model must accommodate growth without
   engine changes.

2. **AI tool-calling alignment**: Every major AI provider exposes a
   tool-calling mechanism -- Claude `tool_use`, OpenAI function
   calling, Gemini function declarations. These mechanisms share a
   common shape: name, description, JSON Schema input, execute,
   JSON output. A capability model that mirrors this shape enables
   the Uruk to expose its capabilities directly as AI tools, with
   no translation layer.

3. **Heterogeneous composition**: An Uruk must hold a registry of
   capabilities with different input/output types in a single
   collection, dispatch dynamically based on AI tool-call requests,
   and compose capabilities into multi-step workflows at runtime.

ADR-0009 (AI Provider Integration) established the pattern for this
project: define a trait that captures the essential contract, then
implement it per provider. The capability model applies the same
pattern -- define a `Capability` trait that captures the essential
contract for any operation an Uruk can perform, then implement it
per operation type.

## Decision

### The Capability Trait

Every operation an Uruk can perform implements the `Capability`
trait:

```rust
#[async_trait]
pub trait Capability: Send + Sync {
    /// Unique identifier used in AI tool-call dispatch.
    /// Convention: snake_case (e.g., "ai_complete", "git_commit").
    fn name(&self) -> &str;

    /// Human-readable description included in AI prompts.
    /// Should explain what the capability does and when to use it.
    fn description(&self) -> &str;

    /// JSON Schema defining the expected input structure.
    /// The AI provider uses this to generate valid tool-call arguments.
    fn input_schema(&self) -> serde_json::Value;

    /// JSON Schema defining the output structure.
    /// Used for documentation and downstream validation.
    fn output_schema(&self) -> serde_json::Value;

    /// Execute the capability with the given input and context.
    /// Returns structured output or a typed error.
    async fn execute(
        &self,
        input: serde_json::Value,
        ctx: &CapabilityContext,
    ) -> Result<serde_json::Value, CapabilityError>;
}
```

This shape directly mirrors the AI tool-calling contract: `name` and
`description` become the tool name and description in the prompt,
`input_schema` becomes the tool's parameter schema, and `execute`
is what runs when the AI selects the tool. The `output_schema` is
used for documentation and validation but is not sent to the AI
provider (providers define their own response handling).

### CapabilityContext

All capabilities receive a shared context object that provides
access to scoped services:

```rust
pub struct CapabilityContext {
    /// Handle to the task's append-only working memory.
    /// Capabilities read prior context and append new entries.
    pub working_memory: WorkingMemoryHandle,

    /// Scoped file system access restricted to the task's workspace.
    /// Prevents capabilities from accessing files outside their sandbox.
    pub fs_scope: ScopedFileSystem,

    /// Credential injection for provider API keys and tokens.
    /// Credentials are held in memory only for the call duration,
    /// never persisted to working memory or checkpoints.
    pub credentials: CredentialProvider,

    /// Distributed trace span for this capability invocation.
    /// Propagates parent/child correlation across the task tree (FR-027).
    pub trace_span: tracing::Span,

    /// The current task's fencing token, for operations that need
    /// to prove assignment validity (e.g., checkpoint persistence).
    pub fencing_token: u64,
}
```

`CapabilityContext` is constructed by the Uruk execution loop before
each capability invocation. It is not stored between steps -- each
invocation gets a fresh context with the current trace span and
credentials.

### CapabilityRegistry

Capabilities are collected in a registry that supports dynamic
lookup and AI prompt generation:

```rust
pub struct CapabilityRegistry {
    capabilities: HashMap<String, Box<dyn Capability>>,
}

impl CapabilityRegistry {
    /// Register a new capability. Panics if a capability with the
    /// same name is already registered (fail-fast on misconfiguration).
    pub fn register(&mut self, capability: Box<dyn Capability>) {
        let name = capability.name().to_string();
        if self.capabilities.contains_key(&name) {
            panic!("Duplicate capability name: {}", name);
        }
        self.capabilities.insert(name, capability);
    }

    /// Look up a capability by name for dispatch.
    pub fn get(&self, name: &str) -> Option<&dyn Capability> {
        self.capabilities.get(name).map(|c| c.as_ref())
    }

    /// Produce the tool definition list for AI prompts.
    /// Each entry contains name, description, and input_schema --
    /// the exact fields that Claude tool_use / OpenAI function
    /// calling expect.
    pub fn tool_definitions(&self) -> Vec<ToolDefinition> {
        self.capabilities.values().map(|c| ToolDefinition {
            name: c.name().to_string(),
            description: c.description().to_string(),
            input_schema: c.input_schema(),
        }).collect()
    }
}
```

Adding a new capability to the system is a single operation:

```rust
registry.register(Box::new(MyNewCapability::new(config)));
```

No engine code changes. No recompilation of the execution loop. The
new capability is immediately available in AI prompts via
`tool_definitions()` and dispatchable via `get()`.

### AI-Driven Composition (ReAct Loop)

The Uruk does not follow a predetermined script of capability
invocations. Instead, the AI model decides which capabilities to
invoke, in what order, based on the task definition and accumulated
working memory. This is the ReAct (Reasoning + Acting) pattern.

The execution loop:

```
1. PREPARE PROMPT
   - Task definition (from organizer's order)
   - Working memory entries (subject to context windowing)
   - Tool definitions from registry.tool_definitions()
   - Structural template constraints (if any)

2. CALL AI PROVIDER
   - Send prompt via the adapter trait (ADR-0009)
   - AI responds with either:
     (a) One or more tool_use calls, or
     (b) A text-only response (no tool calls). Note: text-only
         responses do not signal task completion; see ADR-0019
         for completion semantics via the `task_complete` tool.

3. DISPATCH TOOL CALLS
   - For each tool_use in the AI response:
     - Look up capability via registry.get(tool_name)
     - Validate input against capability's input_schema
     - Execute capability with CapabilityContext
     - Collect output (or error)

4. APPEND TO WORKING MEMORY
   - Record tool_call entry (what the AI requested)
   - Record tool_result entry (what the capability returned)

5. PERSIST AND REPORT
   - PersistCheckpoint (TaskService) -- durable state write
   - ReportStepCompletion (ExecutionService) -- quota accounting
   - Ordering constraint: PersistCheckpoint MUST succeed before
     ReportStepCompletion is called. If PersistCheckpoint fails,
     no step completion is reported.

6. LOOP OR TERMINATE
   - If the AI signaled completion via the `task_complete` tool
     (ADR-0019): done
   - If termination condition met (max steps, quota exhausted,
     stuck loop detection): done
   - Otherwise: go to step 1 with updated working memory
```

### Structural Template Constraints

An organizer does not dictate the exact sequence of capability
calls -- that would defeat the purpose of AI-driven reasoning.
Instead, the organizer provides a **structural template** that
constrains the execution envelope:

- **Capability whitelist**: Which capabilities the Uruk may use.
  A developer Uruk might have access to `ai_complete`, `git_commit`,
  `git_read`, `file_write`, and `shell_exec`, but not `spawn_child`.
  The registry filters `tool_definitions()` to include only
  whitelisted capabilities.

- **Termination conditions**: Maximum number of steps, maximum
  elapsed time, or quota limits from the task tree (ADR-0016).
  Specific output patterns may trigger guardrail actions (e.g.,
  stuck loop detection) but do not constitute task completion.
  Task completion is signaled exclusively via the `task_complete`
  tool (ADR-0019).

- **Resource limits**: Per-step timeout (`step_timeout_ms` in the
  Task entity), retry budget (`max_step_retries`), and the broader
  task quota (`TaskQuota`) governing total tokens and compute time.

Within these constraints, the AI has full autonomy to choose which
capabilities to invoke and in what order.

### Built-In Capabilities

The initial capability set covers the operations needed for the
MVP agent workflows:

| Capability | Input | Output | Security Scope |
|---|---|---|---|
| `ai_complete` | Prompt text, model parameters | AI response text | Network access to configured provider only (ADR-0009 adapter) |
| `git_commit` | File paths, commit message | Commit SHA | Write access to task's assigned branch only (ADR-0012 git channel) |
| `git_read` | File path, git ref | File contents | Read access to task's assigned repository |
| `file_write` | Path, content | Written path | Write access to task's scoped workspace only (`ScopedFileSystem`) |
| `shell_exec` | Command, args, timeout | stdout, stderr, exit code | Sandboxed: no network, restricted filesystem, configurable timeout |
| `spawn_child` | Role, task definition, context | Child task IDs | Organizer-grade only (FR-020); subject to task tree quota (ADR-0016) |
| `internet_search` | Query, max_results | Array of {title, url, snippet} | Network access to configured search provider only |
| `web_fetch` | URL, max_length | Markdown/text content, final URL, content-type, truncation flag | Network access to public HTTP(S) only; SSRF protection blocks private/reserved IPs |

Each built-in capability is a struct implementing the `Capability`
trait. For example, a simplified `git_commit`:

```rust
pub struct GitCommitCapability {
    // Configuration injected at registration time
}

#[async_trait]
impl Capability for GitCommitCapability {
    fn name(&self) -> &str { "git_commit" }

    fn description(&self) -> &str {
        "Commit staged changes to the task's assigned git branch. \
         Input: file paths to stage and a commit message. \
         Output: the resulting commit SHA."
    }

    fn input_schema(&self) -> serde_json::Value {
        serde_json::json!({
            "type": "object",
            "properties": {
                "files": {
                    "type": "array",
                    "items": { "type": "string" },
                    "description": "File paths to stage for commit"
                },
                "message": {
                    "type": "string",
                    "description": "Commit message"
                }
            },
            "required": ["files", "message"]
        })
    }

    fn output_schema(&self) -> serde_json::Value {
        serde_json::json!({
            "type": "object",
            "properties": {
                "sha": { "type": "string" }
            },
            "required": ["sha"]
        })
    }

    async fn execute(
        &self,
        input: serde_json::Value,
        ctx: &CapabilityContext,
    ) -> Result<serde_json::Value, CapabilityError> {
        // 1. Deserialize input to strong types internally
        // 2. Validate file paths are within ctx.fs_scope
        // 3. Stage files and commit via git2 or shell
        // 4. Return commit SHA as JSON
        todo!()
    }
}
```

### Adding a New Capability

To add a capability (e.g., an HTTP request capability), a developer:

1. **Defines a struct** implementing `Capability`:
   - Choose a `name` (e.g., `"http_request"`).
   - Write a `description` that tells the AI when and how to use it.
   - Define `input_schema` (URL, method, headers, body) and
     `output_schema` (status code, response body) as JSON Schema.
   - Implement `execute` with the actual HTTP logic, using
     `CapabilityContext` for credentials and tracing.

2. **Registers it** at node agent startup:
   ```rust
   registry.register(Box::new(HttpRequestCapability::new(config)));
   ```

3. **Whitelists it** in structural templates for roles that should
   have access.

No changes to the Uruk execution loop, the registry, the
checkpointing system, or the proto contracts. The new capability
appears in `tool_definitions()` automatically and the AI can
invoke it immediately.

### CapabilityError

Capability failures are typed to enable the execution loop to
apply the task's error strategy (`retry`, `skip`, or `abort`):

```rust
pub enum CapabilityError {
    /// Input did not match the capability's input_schema.
    /// Not retryable -- the AI must fix the input.
    InvalidInput { message: String },

    /// Transient failure (network timeout, rate limit, temporary
    /// unavailability). Retryable with backoff.
    Transient { message: String, retry_after_ms: Option<u64> },

    /// Permanent failure (permission denied, resource not found,
    /// invalid state). Not retryable.
    Permanent { message: String },

    /// The capability was cancelled via CancellationToken.
    Cancelled,
}
```

The execution loop maps these variants to behavior:
- `InvalidInput`: Append the error to working memory and loop back
  to the AI, which can correct the tool-call arguments.
- `Transient`: Retry with exponential backoff up to
  `max_step_retries`, then apply the task's `error_strategy`.
- `Permanent`: Apply the task's `error_strategy` immediately.
- `Cancelled`: Exit the execution loop; the task transitions to
  `cancelled`.

### Proto Contract Integration

The `StepCompletionReport` message in `uruk_execution.proto`
includes a `capability_type` field (string) that records which
capability produced each step:

```protobuf
message StepCompletionReport {
  string task_id = 1;
  uint64 fencing_token = 2;
  uint64 step_sequence = 3;
  string capability_type = 4;  // Maps to Capability::name()
  StepMetrics metrics = 5;
}
```

This enables the control plane to track per-capability metrics
(token consumption by capability type, error rates by capability,
execution duration distributions) without needing to understand
capability internals. The `capability_type` is also recorded in
`Checkpoint.capability_type` and
`WorkingMemoryEntry.capability_type` for audit and observability.

## Consequences

**What becomes easier:**

- **Adding capabilities without engine changes** (FR-007): A new
  capability is one struct + one `register()` call. The execution
  loop, checkpoint system, and proto contracts are unchanged.

- **AI tool-calling alignment**: The trait shape mirrors the
  universal tool-calling contract. `tool_definitions()` produces
  the exact structure AI providers expect. No translation layer,
  no impedance mismatch.

- **Per-capability sandboxing**: Each capability receives a
  `CapabilityContext` with scoped access. `file_write` can only
  write to the task's workspace. `shell_exec` runs in a sandbox
  with no network. `spawn_child` is gated to organizer-grade only.
  Security boundaries are per-capability, not per-Uruk.

- **Testability**: Each capability is independently testable -- pass
  a mock `CapabilityContext` and assert on the output. The registry
  can be populated with test doubles for integration testing the
  execution loop.

- **Observability**: Every step records its `capability_type`,
  enabling per-capability dashboards and alerting without
  capability-specific instrumentation code.

**What becomes harder:**

- **`serde_json::Value` boundary loses compile-time type safety**:
  The trait uses `serde_json::Value` for input and output to enable
  heterogeneous storage. Each capability implementation must
  internally deserialize to its own strong types and handle
  malformed input at runtime. Schema validation catches most issues,
  but type errors surface at execution time, not compile time.

- **Schema validation overhead at runtime**: Every capability
  invocation should validate the AI's input against `input_schema`
  before executing. This is a runtime cost (JSON Schema validation)
  that a statically typed dispatch would avoid. For the expected
  invocation frequency (seconds between steps, not milliseconds),
  this overhead is negligible.

- **Schema authoring burden**: Each capability must define correct
  JSON Schema for its inputs and outputs. Incorrect schemas lead to
  AI hallucination (the AI generates arguments matching the wrong
  schema) or silent failures. The `schemars` crate can derive
  schemas from Rust types, reducing manual authoring.

**Contracts affected:**

- `uruk_execution.proto`: `StepCompletionReport.capability_type`
  carries the capability name for every completed step.
- `uruk_task.proto`: `Checkpoint.capability_type` records which
  capability produced each checkpoint.
- Data model: `WorkingMemoryEntry.capability_type` records which
  capability produced each working memory entry (FR-017).
- `uruk_observability.proto` `ReportEvent` -- each capability step
  emits `EVENT_TYPE_STEP_STARTED` and `EVENT_TYPE_STEP_COMPLETED`
  (or `EVENT_TYPE_STEP_FAILED`) events (FR-026). The event's
  `details` JSON payload includes `capability_type`, enabling
  per-capability metrics without the control plane needing to
  parse `StepCompletionReport`. `TraceContext` spans propagate
  through `CapabilityContext.trace_span` (FR-027), correlating
  capability execution with parent task and child task spans.
  Per-capability latency and error rates are queryable via
  `GetFleetStatus` filtered by role or root task (FR-016).

## Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Fixed enum of operations | Rejected | Every new capability requires adding an enum variant, modifying the dispatch match, and recompiling the engine. Violates FR-007. |
| Scripting/DSL (Rhai, Lua) | Rejected for MVP | Adds a language runtime, a new security surface (sandbox escapes, resource exhaustion), and cognitive overhead for contributors. The model supports adding a `ScriptCapability` later that wraps a scripting engine as one capability -- deferring complexity without closing the door. |
| `inventory` crate for static registration | Deferred | Enables decentralized registration across crates (`#[inventory::submit]` at definition site, collected automatically at link time). Elegant for a large plugin ecosystem, but overkill for 5-10 initial capabilities where explicit `register()` calls are clearer and easier to audit. Adopt when the capability count grows beyond a single crate. |
| Generic `Capability<I, O>` trait | Rejected | A `trait Capability<I: Serialize, O: DeserializeOwned>` preserves compile-time types but prevents heterogeneous storage: `Box<dyn Capability<GitInput, GitOutput>>` and `Box<dyn Capability<AiInput, AiOutput>>` are different types and cannot coexist in a single `HashMap`. Achieving dynamic dispatch would require type erasure that reintroduces `serde_json::Value` at the registry boundary anyway. |
| Actor-per-capability model | Rejected | Wrapping each capability in its own actor (channel + task) adds concurrency overhead for sequential invocations. The ReAct loop is inherently sequential within a single Uruk -- the AI calls one tool, waits for the result, then decides the next tool. Parallelism belongs at the task tree level (multiple Uruks), not the capability level. |

## Constitution Compliance

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Six built-in capabilities is the minimum set for MVP agent workflows. The extension mechanism (`register()`) avoids premature framework abstraction. Advanced features (scripting, `inventory` crate) are explicitly deferred. |
| II. Contract-First Design | PASS | The `Capability` trait is the contract. JSON Schema defines input/output boundaries. `StepCompletionReport` in the proto contract carries `capability_type` for every step. |
| III. Security by Default | PASS | Each capability operates within `CapabilityContext` security boundaries: scoped filesystem, credential injection (never persisted), sandboxed shell execution. `spawn_child` is gated to organizer-grade only (FR-020). |
| IV. Technology Agnosticism | PASS | Capabilities are defined by a Rust trait with JSON Schema contracts, not by provider-specific constructs. The `ai_complete` capability delegates to the provider adapter (ADR-0009), keeping provider-specific code behind the adapter boundary. |
| V. Distributed Resilience | PASS | Capability outputs are checkpointed after every step (ADR-0014). On Uruk failure, the replacement Uruk resumes from the last checkpoint with full working memory -- no capability re-execution needed. Fencing tokens prevent stale Uruks from committing results. |
