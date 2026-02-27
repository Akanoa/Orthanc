# Feature Specification: Tool Definition Injection

**Feature Branch**: `067-tool-definition-inject`
**Created**: 2026-02-26
**Status**: Draft
**Input**: Implement the tool definition injection defined per ADR-0026

## User Scenarios & Testing *(mandatory)*

### User Story 1 - AI Agent Receives Tool Definitions in Prompt (Priority: P1)

When a task is assigned to an AI agent (Uruk), the system assembles a prompt that includes complete tool definitions for every capability the agent is allowed to use. Each tool definition contains its name, a description explaining its purpose and constraints, and a structured schema describing the expected arguments. The AI agent can then produce correctly-structured tool calls on its first attempt because it sees exactly what arguments each tool expects.

**Why this priority**: Without tool definitions in the prompt, the AI agent has no knowledge of available tools and cannot perform any actions. This is the foundational building block for all agent-driven work.

**Independent Test**: Can be fully tested by assigning a task to an agent with a specific capability whitelist and verifying the assembled prompt contains exactly the expected tool definitions in the correct provider format. Delivers value by enabling AI agents to see and understand their available tools.

**Acceptance Scenarios**:

1. **Given** a task assigned with capability whitelist `[git_read, file_write, shell_exec]`, **When** the system assembles the prompt for the AI provider, **Then** the prompt contains tool definitions for `git_read`, `file_write`, `shell_exec`, and `task_complete` (always included).
2. **Given** a task assigned with capability whitelist `[git_read, git_commit, file_write, shell_exec, spawn_child]`, **When** the system assembles the prompt, **Then** all 5 whitelisted tools plus `task_complete` appear in the tool definitions (6 total).
3. **Given** any task assignment, **When** tool definitions are assembled, **Then** the `ai_complete` capability never appears in tool definitions, even if registered internally.
4. **Given** a task using the Anthropic provider, **When** tool definitions are sent, **Then** each tool maps to Claude's `tool_use` format (name, description, input_schema). **Given** a task using OpenAI, **Then** tools map to the `function` format. **Given** Gemini, **Then** tools map to `functionDeclaration` format.

---

### User Story 2 - Invalid Tool Calls Return Structured Errors (Priority: P1)

When an AI agent attempts to invoke a tool with arguments that don't match the expected schema (e.g., missing a required field, wrong data type), the system validates the arguments against the tool's input schema and returns a structured error explaining exactly what went wrong. The AI agent can inspect the error, understand which fields are invalid, and retry with corrected arguments.

**Why this priority**: Schema validation prevents capabilities from receiving malformed input that could cause crashes or undefined behavior. The structured error format enables the AI to self-correct, which is essential for autonomous operation.

**Independent Test**: Can be tested by sending a tool call with deliberately invalid arguments (missing required field, wrong type) and verifying the structured validation error is returned with the correct violation details and expected schema.

**Acceptance Scenarios**:

1. **Given** a tool call to `git_read` without the required `file_path` argument, **When** validation runs, **Then** the system returns a structured error with `error: "schema_validation_failed"`, the `capability` name, a violation pointing to `$.file_path` with message "required field missing", and the full expected schema.
2. **Given** a tool call to `shell_exec` with `timeout_seconds` as a string instead of integer, **When** validation runs, **Then** the system returns a validation error with the specific type mismatch violation.
3. **Given** a tool call to a capability not in the agent's whitelist, **When** dispatch is attempted, **Then** the system rejects the call with an error listing the capabilities the agent may use.
4. **Given** an AI agent that produces the same invalid tool call arguments 3 consecutive times, **When** the stuck loop detector evaluates, **Then** the system terminates the conversation to prevent infinite retries.

---

### User Story 3 - Capability Registry Manages Tool Lifecycle (Priority: P2)

The system maintains a registry of all available capabilities. Each capability self-describes its name, description, and schemas. New capabilities can be added to the registry without modifying the prompt assembly logic, the execution loop, or the provider adapters. The registry produces filtered tool definition lists based on each agent's whitelist.

**Why this priority**: The registry is the architectural foundation that makes tool definitions extensible. While US1 could hard-code the 6 built-in tools, the registry pattern ensures the system scales to custom capabilities without code changes in the core loop.

**Independent Test**: Can be tested by registering a set of capabilities, querying the registry with different whitelists, and verifying the returned tool definitions match expectations. Can also test that duplicate registration is rejected.

**Acceptance Scenarios**:

1. **Given** a registry with 6 built-in capabilities registered, **When** `tool_definitions()` is called with whitelist `[git_read, shell_exec]`, **Then** only `git_read`, `shell_exec`, and `task_complete` definitions are returned.
2. **Given** a registry with built-in capabilities, **When** a new capability is registered with a unique name, **Then** it appears in subsequent `tool_definitions()` calls for whitelists that include it.
3. **Given** a capability already registered with name `git_read`, **When** another capability with the same name is registered, **Then** the system rejects the duplicate immediately.
4. **Given** a whitelist referencing `nonexistent_tool`, **When** tool definitions are assembled, **Then** the unrecognized capability is omitted with a warning, and the remaining valid tools are still included.

---

### Edge Cases

- What happens when the combined size of all tool definitions exceeds the AI provider's context window? The system fails the task with a clear error indicating the whitelist is too large.
- What happens when the whitelist is empty? Only `task_complete` appears in tool definitions (it is always included).
- What happens when an AI fabricates a tool call to `ai_complete` (which should never appear in definitions)? The whitelist enforcement rejects it with an error listing available capabilities.
- What happens when a capability's schema changes between registration and prompt assembly? Schemas are read from the capability at assembly time, so the latest version is always used.
- What happens when the AI returns multiple tool calls in a single response? They are dispatched sequentially in listed order, with all results returned to the AI in the next turn.
- What happens when the multi-turn loop reaches 20 iterations without `task_complete` and without triggering stuck loop detection? The system terminates the loop with an "iteration budget exhausted" error sent to the control plane.

## Security Considerations

- **Whitelist enforcement**: Tool calls to capabilities not in the agent's whitelist are rejected immediately, preventing unauthorized capability use (FR-008).
- **ai_complete exclusion**: The `ai_complete` capability is not registered in this feature, preventing the AI from recursively invoking itself (FR-004).
- **Description-embedded constraints**: Each tool's description includes security-relevant constraints (shell_exec sandbox limits, git_commit branch scoping, file_write workspace scoping) so the AI is informed of boundaries at prompt time (FR-011).
- **No new attack surface**: This feature adds tool definitions to existing AI provider requests over existing authenticated gRPC channels. No new endpoints, ports, or authentication mechanisms are introduced.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST implement a capability registry that stores registered capabilities and produces filtered tool definition lists.
- **FR-002**: System MUST register all 6 built-in capabilities (git_read, git_commit, file_write, shell_exec, spawn_child, task_complete) at startup with the schemas defined in ADR-0026.
- **FR-003**: System MUST always include `task_complete` in tool definitions regardless of the agent's capability whitelist.
- **FR-004**: System MUST NOT register `ai_complete` as a capability for this feature. It is excluded from the registry entirely, preventing it from appearing in tool definitions or being dispatched.
- **FR-005**: System MUST translate the provider-agnostic tool definition format to each AI provider's native format (Claude tool_use, OpenAI function, Gemini functionDeclaration).
- **FR-006**: System MUST validate tool call arguments against the capability's input schema before dispatching execution.
- **FR-007**: System MUST return a structured validation error (with error type, capability name, violations, and expected schema) when arguments fail schema validation.
- **FR-008**: System MUST reject tool calls to capabilities not in the agent's whitelist, returning an error that lists available capabilities.
- **FR-009**: System MUST reject duplicate capability registration (same name) immediately at registration time.
- **FR-010**: System MUST omit unrecognized capability names in the whitelist with a warning log, continuing with the remaining valid capabilities.
- **FR-011**: System MUST include each tool's description with security constraints (sandbox limits for shell_exec, branch scoping for git_commit, workspace scoping for file_write) in the prompt.
- **FR-012**: System MUST support multi-turn conversation to send tool results back to the AI provider and continue the conversation, enabling iterative tool use within a single task (max 20 iterations).
- **FR-013**: When the multi-turn loop reaches the maximum iteration limit (20) without a `task_complete` call or stuck loop detection, the system MUST terminate the loop and report an iteration-budget-exhausted error to the control plane.

### Key Entities

- **Capability**: A self-describing tool that an AI agent can invoke. Has a unique name, description, input schema, output schema, and an execution function.
- **CapabilityRegistry**: A collection of registered capabilities. Produces filtered tool definition lists based on whitelists. Rejects duplicate registrations.
- **ToolDefinition**: A structured representation of a capability's metadata (name, description, input_schema) sent to the AI provider during prompt assembly.
- **ToolCallValidationError**: A structured error returned to the AI when tool call arguments fail schema validation. Contains the error type, capability name, list of violations, and expected schema.

### Assumptions

- The 6 built-in capabilities are registered as schema-only stubs for this feature. Full execution logic (e.g., actual git operations, filesystem writes, shell sandboxing) is implemented in subsequent features.
- The existing AI chat streaming infrastructure (feature 064) provides the transport layer. This feature adds tool definition injection and schema validation on top of it.
- Provider adapters already exist for Anthropic, OpenAI, Gemini, Ollama, Azure, and OpenAI-compatible endpoints. This feature extends them to include tool definitions in their request payloads.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: All 6 built-in tool definitions are included in AI prompts when the corresponding capabilities are whitelisted, with 100% schema accuracy matching ADR-0026.
- **SC-002**: Tool definitions are correctly translated to at least 3 provider-specific formats (Claude, OpenAI, Gemini) and validated via automated tests.
- **SC-003**: Invalid tool call arguments are rejected with structured validation errors in 100% of test cases, enabling AI self-correction.
- **SC-004**: The capability registry supports dynamic registration and whitelist-based filtering, verified by unit tests covering registration, deduplication, and filtering scenarios.
- **SC-005**: `task_complete` appears in every prompt regardless of whitelist, and `ai_complete` never appears in any prompt, verified by automated tests.
