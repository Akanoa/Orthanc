# ADR-0019: Uruk–AI Agent Interaction

**Status**: Accepted
**Date**: 2026-02-11
**Feature**: 006-uruk-ai-interaction
**Depends on**: ADR-0009 (AI Provider Integration), ADR-0011 (Agent Role Taxonomy), ADR-0013 (Uruk Execution Model), ADR-0014 (Task State and Working Memory), ADR-0015 (Capability Model), ADR-0016 (Task Tree and Quotas), ADR-0018 (Node-to-Control-Plane Communication)
**Supersedes** (partial): ADR-0015 (completion signaling — §ReAct Loop steps 2 and 6)

## Context

ADRs 0013–0015 define the Uruk execution engine, capability model, and working memory, but they do not specify how the Uruk actually communicates with an AI agent. Specifically:

- **ADR-0013** defines the Uruk's `select!` execution loop, signal channel dispatch, and cancellation hierarchy — but not what happens inside a conversation turn.
- **ADR-0014** defines working memory entry types, step-based checkpointing, and context windowing rules — but not how entries are assembled into a coherent AI prompt or how context is summarized when it exceeds the provider's window.
- **ADR-0015** defines the `Capability` trait, `CapabilityRegistry`, and the AI-driven ReAct loop at a structural level — but not the prompt format, response classification, or completion signaling mechanism.
- **ADR-0009** defines the AI provider adapter trait (`complete()`, `stream()`) — but not how the Uruk prepares the input or processes the output.

This ADR fills that gap by defining three concerns:

1. **Prompt assembly pipeline**: How the Uruk builds a prompt from role identity, task definition, scoped context, conversation history, and tool definitions.
2. **Multi-turn ReAct conversation lifecycle**: How the Uruk manages the send → receive → dispatch → loop cycle, including the `task_complete` tool for explicit completion signaling.
3. **Incremental context summarization**: How the Uruk handles working memory that exceeds the AI provider's context window using priority-ranked, incremental summarization.

The deliverable is this ADR and the proto extension contract in `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto`. No application code is produced — implementation follows in a subsequent feature branch.

## Decision

### Section 1: Prompt Assembly Pipeline

The Uruk assembles a prompt before every AI call by combining five components into a single provider-specific request. The assembly is a pure function of the Uruk's current state — it does not require network calls (except when summarization is triggered, covered in Section 6).

**Component 1 — System Message**: A structured message prepended to every prompt that defines:
- The Uruk's role name and responsibilities (from ADR-0011 role taxonomy).
- Behavioral constraints per capability grade: executor-grade Uruks receive instructions to stay within their task scope and escalate decisions beyond their authority; organizer-grade Uruks receive broader latitude to decompose work and coordinate.
- Explicit instructions to signal task completion exclusively by calling the `task_complete` tool with a structured result summary.
- Output format expectations (e.g., structured tool calls for actions, text for reasoning).

The system message is constant throughout the task's lifetime — it is built once at task start and reused on every turn.

**Component 2 — Task Definition**: The organizer's order, included verbatim from `AssignTaskRequest`. This is the immutable description of what the Uruk must accomplish.

**Component 3 — Scoped Context Documents**: Files, spec excerpts, ADR references, and other documents provided at assignment time, following the scoped context model from ADR-0011:
- Executor-grade Uruks receive task-scoped context only: the assigned task and its immediate dependencies (relevant source files, test suites for the module being modified).
- Organizer-grade Uruks receive project-scoped context: constitution, ADRs, specs, architecture, source tree structure.

Each document is labeled with its path and type (e.g., `[source: src/auth/login.rs]`, `[spec: specs/004/spec.md]`) so the AI can reference them by name. Scoped context is included in the first turn's prompt. On subsequent turns, it is part of the conversation history (already captured in working memory as context provided in turn 1). On resume from checkpoint, scoped context is reconstructed from working memory — it is not re-fetched from the control plane.

**Component 4 — Conversation History**: The full history of prior conversation turns, reconstructed from working memory entries (see Section 4).

**Component 5 — Tool Definitions**: Capability definitions from the `CapabilityRegistry`, filtered by the Uruk's capability whitelist (from the structural template in `AssignTaskRequest`). Each definition follows the standard tool-calling format expected by the AI provider adapter: name, description, and JSON Schema input. The `task_complete` tool is always included regardless of the whitelist (see Section 3).

**First-Turn vs. Subsequent-Turn Assembly**: On the first turn, the prompt includes scoped context documents as part of the initial user message, alongside the task definition. On subsequent turns, scoped context is already in working memory from turn 1 and is reconstructed as part of the conversation history. The system message and tool definitions are included on every turn.

**Provider Translation**: The assembled prompt uses the provider-agnostic `ConversationMessage` format (see Section 2). The AI provider adapter trait (ADR-0009) translates this format to the provider's wire format before sending and translates the response back. The Uruk never constructs provider-specific payloads directly.

### Section 2: Provider-Agnostic Conversation Format

Working memory entries are stored in a logical, provider-agnostic format. Translation to and from provider-specific wire format happens at prompt assembly time via the adapter trait (ADR-0009).

**ConversationMessage**: A runtime structure (not persisted as a proto message) that represents a single message in the AI conversation:

| Field | Type | Description |
|-------|------|-------------|
| `role` | `ConversationRole` | Who produced this message |
| `content` | `String` | Text content of the message |
| `tool_calls` | `Vec<ToolCallRecord>` (optional) | Tool calls requested by the assistant |
| `tool_call_id` | `String` (optional) | ID of the tool call this message responds to (for `tool_result` role only) |
| `metadata` | `Map<String, String>` | Additional context: entry type, capability type, step sequence |

**ConversationRole enum**: `system`, `user`, `assistant`, `tool_result`.

**ToolCallRecord**: A provider-agnostic representation of a single tool call:

| Field | Type | Description |
|-------|------|-------------|
| `id` | `String` | Unique identifier for this tool call (generated by the AI provider) |
| `name` | `String` | Capability name (matches `Capability::name()`) |
| `arguments` | `serde_json::Value` | Arguments for the capability (validated against `input_schema`) |

**Provider Mapping**: This format maps cleanly to all major providers:

| Provider | Assistant tool calls | Tool results |
|----------|---------------------|-------------|
| Claude | `tool_use` content blocks | `tool_result` content blocks |
| GPT | `tool_calls` array in assistant message | `tool` role message |
| Gemini | `functionCall` parts | `functionResponse` parts |

The adapter trait's `complete()` and `stream()` methods handle bidirectional translation. The Uruk stores only the logical `ConversationMessage` representation in working memory — never the provider's wire format. This enables cross-provider task resumption: a task started on Claude can be resumed on GPT without data migration (SC-003, SC-007).

### Section 3: ReAct Conversation Loop

The ReAct (Reasoning + Acting) loop is a sub-loop within the Uruk's main `select!` loop (ADR-0013). Each conversation turn is a capability step, producing checkpoints per ADR-0014.

**Loop Structure**:

```
1. ASSEMBLE prompt (Section 1)
   Check context budget → trigger summarization if over (Section 6)

2. CALL ai_complete capability
   ai_complete is the built-in capability (from the AI provider adapter
   trait, ADR-0009) that wraps a single prompt → response round-trip.
   → Checkpoint after response received
   → Working memory: prompt_sent + ai_response entries

3. CLASSIFY response:
   (a) Tool calls (including possible task_complete) → Step 4
   (b) Text-only (no tool calls, no task_complete) → Step 5
   (c) Error/empty → Step 6

4. DISPATCH tool calls (sequential, in listed order):
   For each tool call:
     a. Validate arguments against capability's input_schema (FR-011)
        If invalid → return validation error to AI, check stuck loop
     b. Validate capability is in whitelist (FR-012)
        If not whitelisted → return error explaining available capabilities
     c. If tool is task_complete → record structured result, EXIT LOOP
     d. Dispatch capability via CapabilityRegistry
     e. Checkpoint after capability completes
     f. Working memory: tool_call + tool_result entries
   Collect all results → continue to next iteration

5. TEXT-ONLY response:
   Record as ai_response entry in working memory
   Continue loop (text is intermediate reasoning, not completion)

6. ERROR/EMPTY response:
   Treat as transient error
   Retry with same prompt up to configured retry limit (exponential backoff)
   If retries exhausted → fail the step

TERMINATION CHECKS (before each iteration):
  - task_complete invoked → exit with success
  - Token quota exhausted → exit with reason "token quota exhausted"
  - Stuck loop detected → exit with reason "stuck loop detected"
  - Cancellation signal received → checkpoint and exit
```

**Sequential Tool Execution**: When the AI returns multiple tool calls in a single response, the Uruk dispatches them one at a time in the order the AI listed them. All results are collected and returned to the AI in a single subsequent turn. Parallelism belongs at the task-tree level (multiple Uruks executing concurrently via ADR-0016), not within a single Uruk. Sequential execution keeps working memory ordering deterministic and avoids concurrent resource conflicts.

**Integration with the `select!` Loop**: Each conversation turn maps to one or more capability invocations within the Uruk's `select!` loop (ADR-0013). The `ai_complete` call is one capability step; each subsequent tool dispatch is another. Between steps, the Uruk checks for signals on its signal channel (cancellation, child result delivery). This preserves ADR-0014's crash recovery guarantee: at most one in-progress step is lost on crash, and the Uruk resumes from the last checkpoint.

**No Maximum Turn Limit**: There is no fixed cap on conversation turns. Task duration is bounded by the token quota (cumulative across all AI calls), step timeouts, stuck loop detection, and organizer-initiated cancellation via the control plane (ADR-0018). A fixed turn limit would be artificial — tasks have diverse complexity requiring unpredictable numbers of steps.

### Section 4: `task_complete` Tool

`task_complete` is a built-in capability registered in every Uruk's `CapabilityRegistry`. It is always present in tool definitions regardless of the capability whitelist. It is the sole mechanism for signaling task completion — text-only AI responses do not end the conversation.

**Input Schema**:

```json
{
  "name": "task_complete",
  "description": "Signal that the task is complete. Call this tool when you have finished all required work.",
  "input_schema": {
    "type": "object",
    "properties": {
      "summary": {
        "type": "string",
        "description": "A concise summary of the work completed"
      },
      "artifacts": {
        "type": "array",
        "items": { "type": "string" },
        "description": "List of artifacts produced (file paths, commit SHAs, etc.)"
      },
      "status": {
        "type": "string",
        "enum": ["success", "partial", "blocked"],
        "description": "Overall completion status"
      },
      "blockers": {
        "type": "array",
        "items": { "type": "string" },
        "description": "If status is partial or blocked, what prevented full completion"
      }
    },
    "required": ["summary", "status"]
  }
}
```

**Behavior**: When the AI invokes `task_complete`:
1. The Uruk captures the structured result (`TaskCompleteResult`) in working memory as a `tool_result` entry with `capability_type = "task_complete"`.
2. The Uruk exits the ReAct loop.
3. The Uruk transitions the task toward completion via the task state machine (ADR-0014).

The `task_complete` capability does not perform any external action — it is purely a signaling mechanism. The `status` field allows the AI to distinguish between full success, partial completion, and blocked states, giving the organizer actionable information about whether follow-up work is needed.

**Why Not Text-Only Completion**: Text-only responses are ambiguous. AI models frequently produce text mid-conversation (thinking aloud, summarizing progress, asking for clarification). Treating any text-only response as completion would cause premature task termination. A special marker in text (e.g., `[TASK_COMPLETE]`) would be fragile — markers can appear in code snippets or quoted text. An explicit tool call is unambiguous and structured.

### Section 5: Conversation History Reconstruction

On each AI turn, the Uruk reconstructs the full conversation history from working memory entries, translating them into `ConversationMessage` instances. This mapping is deterministic and reversible.

**Working Memory → ConversationMessage Mapping**:

| WorkingMemoryEntry.entry_type | ConversationMessage.role | Notes |
|-------------------------------|--------------------------|-------|
| `prompt_sent` | `user` | The assembled prompt sent to the AI (excluding system message) |
| `ai_response` | `assistant` | AI's text response (no tool calls) |
| `tool_call` | `assistant` (with `tool_calls`) | AI's tool-call request(s) |
| `tool_result` | `tool_result` | Result returned from capability execution |
| `decision` | `assistant` | AI's explicit decision (tagged in metadata) |
| `error` | `user` | Error context provided to AI for recovery |
| `child_result` | `user` | Child task output, labeled as `[child result: {child_task_id}]` |
| `status_update` | `user` | Progress notification (contextual) |
| `artifact` | `user` | Generated output provided as context |

**Resume Case**: When a Uruk resumes a task from a checkpoint (potentially on a different node, potentially with a different AI provider), it:
1. Loads the checkpoint's working memory entries from the control plane (ADR-0014).
2. Reconstructs the full conversation history using the mapping table above.
3. Translates to the new provider's format via the adapter trait.
4. Produces a prompt functionally equivalent to what the original Uruk would have sent.

Because working memory stores provider-agnostic content (not raw API payloads), this reconstruction works across providers without data migration.

**Child Result Incorporation**: When a child task completes and the result is delivered to the parent Uruk (via `ChildResultDelivery`, ADR-0018, Section 7), the result is stored as a `child_result` working memory entry. During prompt assembly, it is included as a labeled user message: `[child result: {child_task_id}] {result_payload}`. This is clearly distinguishable from the parent's own tool-call results.

### Section 6: Context Budget and Summarization Trigger

Before each AI turn, the Uruk calculates the total context size and compares it against a budget. When the budget is exceeded, summarization is triggered.

**Budget Calculation**:
- `total_context = system_message_size + task_definition_size + sum(all_entry_sizes)`
- `budget = provider_context_window × budget_ratio` (default `budget_ratio = 0.7`)
- The remaining 30% is reserved for the AI's response.

Token counting is approximate — the Uruk uses a configurable token estimation method (e.g., character count divided by a factor, or a provider-specific tokenizer). A conservative estimate is sufficient to prevent prompt overflow.

**Trigger Condition**: Summarization is triggered only when `total_context` **strictly exceeds** `budget`. When context equals the budget, the Uruk proceeds without summarization.

**Protected Elements** (never summarized):
- The system message (always included).
- The task definition (always included).
- The 3 most recent working memory entries (always preserved in full).
- The most recent prior summary, if one exists (always preserved — see Section 8).

**Configuration**: The `SummarizationConfig` message (delivered via `AssignTaskRequest` field 18) controls summarization behavior:

| Field | Default | Description |
|-------|---------|-------------|
| `budget_ratio` | 0.7 | Fraction of provider context window for prompt content |
| `protected_recent_count` | 3 | Number of most recent entries always preserved |
| `summarization_provider_id` | (unset — use primary) | Override provider for summarization calls |
| `summarization_model_id` | (unset — use primary) | Override model for summarization calls |

### Section 7: Priority-Based Entry Ranking

When summarization is triggered, entries eligible for summarization are ranked by type priority. Higher-priority entries are retained in full longer before being summarized.

**Priority Ranking** (highest to lowest):

| Priority | Entry Type | Rationale |
|----------|-----------|-----------|
| 1 (highest) | `decision` | Decisions shape the entire task — losing a decision causes contradictions |
| 2 | `error` | Errors inform recovery — losing an error causes repeated mistakes |
| 3 | `tool_result` | Tool results are the AI's observations of the world |
| 4 | `child_result` | Child task outputs inform parent decisions |
| 5 | `ai_response` | AI reasoning provides continuity but can be re-derived |
| 6 | `tool_call` | Tool call records are paired with results; results carry more information |
| 7 | `artifact` | Generated artifacts are referenced by path, not by full content |
| 8 | `status_update` | Progress notifications are transient |
| 9 (lowest) | `prompt_sent` | The task definition already captures core intent |

**Partitioning Algorithm**:
1. Remove protected elements (system message, task definition, 3 most recent entries, most recent prior summary).
2. Sort remaining entries by priority (highest first), with ties broken by recency (newer first).
3. Starting from highest priority, add entries to the "retain" set until the budget is reached.
4. All remaining entries go to the "summarize" set.

This ranking aligns with ADR-0014's Context Windowing rules, extending them with AI-aware priority semantics.

### Section 8: Summarization AI Call

Entries in the "summarize" set are condensed via a dedicated AI call.

**Summarization Prompt**: The summarization call sends the "summarize" set entries to the AI with instructions to produce a concise summary that preserves:
- All decisions and their rationale.
- All errors and their resolution or status.
- Key intermediate results that inform subsequent work.
- The logical progression of the task (what was done, in what order, and why).

**Summarization Provider**: Defaults to the task's primary AI provider. Can be overridden to a lighter/cheaper model via `SummarizationConfig.summarization_provider_id` and `summarization_model_id`. This enables cost optimization — for example, using Claude Haiku for summarization while the task uses Claude Opus for primary work.

**Summary Storage**: The resulting summary is stored as a new working memory entry:
- `entry_type = ai_response`
- `capability_type = "context_summarization"`

The original entries remain unchanged in persistent storage for audit purposes. The summary replaces them only in the assembled prompt — not in the working memory store.

**Post-Summarization Prompt Assembly**:
```
system_message
+ task_definition
+ summary (replaces summarized entries)
+ retained entries (kept in full)
+ 3 most recent entries (protected)
```

No duplicate content — entries that appear in the "3 most recent" set are not also included in the "retained" set.

**Token Quota Accounting**: Token consumption from the summarization AI call is accounted against the task's token quota (`TaskQuota.consumed_tokens` via `StepCompletionReport.metrics.tokens_consumed`). Summarization is not "free" — it reduces available tokens for the task's primary AI interaction.

### Section 9: Incremental Summarization

When multiple summarization rounds occur over a long task, each new summarization builds on the previous summary rather than re-summarizing all original entries.

**Incremental Strategy**: When summarization is triggered and a prior summary already exists in working memory:
1. The prior summary is included as input to the new summarization call, alongside entries created since that summary.
2. The AI produces a new summary that incorporates the prior summary's content plus the new entries' content.
3. The new summary replaces the prior summary's role in prompt assembly.

This prevents progressive information loss. A decision made at step 5 is preserved in the step-15 summary, which is preserved in the step-30 summary, and so on. Each summary is a superset of its predecessor's essential information.

**Prior Summary Preservation**: The most recent prior summary is always preserved in the prompt alongside the newly produced summary during the summarization process itself. This ensures the summarization AI has full visibility of what was previously summarized.

**Prompt After Multiple Rounds**:
```
system_message
+ task_definition
+ most recent summary (incorporates all prior summaries)
+ entries created after the most recent summary
+ 3 most recent entries (protected, no duplicates)
```

**Why Not Full Re-Summarization**: Re-summarizing all original entries on each round has quadratic cost — a task with 50 steps would re-process all entries at each summarization event. Incremental summarization (prior summary + delta) is linear in the number of new entries per round.

### Section 10: Summarization Fallback

If the summarization AI call fails (provider error, timeout, or unexpected response), the Uruk falls back to deterministic truncation.

**Fallback Strategy**:
- **Retain**: task definition, 3 most recent entries, all `decision` entries, all `error` entries.
- **Drop**: everything else from the prompt.

This is a degraded but safe mode. The AI loses intermediate context but retains the task definition, all decisions (preventing contradictions), all errors (preventing repeated mistakes), and recent context (maintaining conversation flow). The original entries remain in persistent storage unchanged.

**Observability**: When fallback is used, the Uruk emits `EVENT_TYPE_SUMMARIZATION_FALLBACK` (value 19) with details including the failure reason, number of entries dropped, and number of entries retained.

### Section 11: Streaming Response Handling

The Uruk supports both streaming and non-streaming AI provider responses through the adapter trait (ADR-0009).

**Streaming Behavior**:
- For tool-call responses: the Uruk buffers chunks until a complete tool-call structure is received before dispatching. Partial tool calls are never dispatched.
- For text responses: the Uruk can emit progress events through the observability system (`UrukSignal::ProviderResponse` from ADR-0013) as chunks arrive, enabling real-time visibility into the AI's reasoning.

**Behavioral Equivalence**: The Uruk's behavior is identical regardless of streaming mode — only delivery timing differs. A streaming response that produces a tool call has the same effect as a non-streaming response with the same tool call. This simplifies the conversation loop: it handles complete responses uniformly, whether they arrived all at once or were assembled from chunks.

### Section 12: Guardrails and Termination

The Uruk enforces boundaries on the AI conversation to prevent runaway execution.

**Token Quota Enforcement**: The Uruk tracks cumulative token usage across all AI calls in a task (both primary conversation calls and summarization calls). When the task's token quota is exhausted, the Uruk terminates the conversation with reason "token quota exhausted" and emits `EVENT_TYPE_TOKEN_QUOTA_EXHAUSTED` (value 17). The `ConversationConfig.max_token_budget` field (delivered via `AssignTaskRequest` field 19) allows setting a per-task conversation-level token limit that is a sub-quota of the task-tree-level `TaskQuota.token_budget` (ADR-0016). When either limit is reached, the conversation terminates.

**Stuck Loop Detection**: The Uruk tracks the last 3 tool calls using a ring buffer of `(capability_name, arguments_hash)` pairs. After each **invalid** tool call (schema validation failure or whitelist rejection), if all 3 buffer entries are identical, the Uruk terminates with reason "stuck loop detected" and emits `EVENT_TYPE_STUCK_LOOP_DETECTED` (value 16). The buffer is cleared on any successful tool call or any tool call with different arguments. Only consecutive identical **invalid** calls trigger detection — valid calls reset the tracker. The threshold is configurable via `ConversationConfig.stuck_loop_threshold` (default 3).

**Schema Validation**: Before dispatching any tool call, the Uruk validates the arguments against the capability's `input_schema` (JSON Schema). Invalid arguments are rejected and the validation error is returned to the AI, enabling it to correct its arguments.

**Whitelist Enforcement**: Tool calls to capabilities not in the Uruk's whitelist are rejected with an error explaining which capabilities are available. This prevents the AI from invoking unauthorized capabilities.

**Organizer-Initiated Cancellation**: The organizer can monitor checkpoint advancement and cancel a task via the control plane (ADR-0018, Section 4). The cancellation signal is delivered to the Uruk's signal channel and processed at the next signal check point in the `select!` loop. The Uruk checkpoints its current state and exits gracefully.

**Per-Step Timeout**: Each AI call respects the per-step timeout configured in the task. Timeouts are handled as transient errors per the task's error strategy (retry with backoff, then fail the step).

## Consequences

**What becomes easier**:
- **Multi-turn coherent AI interaction**: The ReAct loop, working memory integration, and conversation history reconstruction provide a structured framework for AI agents to execute complex, multi-step tasks with full continuity.
- **Cross-provider task resumption**: The provider-agnostic `ConversationMessage` format and adapter-based translation allow a task to be resumed on any supported AI provider without data migration.
- **Intelligent context management**: Priority-ranked incremental summarization preserves the most important information (decisions, errors) while keeping the prompt within the provider's context window, enabling tasks with 50+ conversation turns.
- **Explicit completion signaling**: The `task_complete` tool removes ambiguity about task state transitions and provides the organizer with structured result information (status, artifacts, blockers).
- **Observability**: New event types (`CONTEXT_SUMMARIZED`, `STUCK_LOOP_DETECTED`, `TOKEN_QUOTA_EXHAUSTED`, `TASK_COMPLETE_INVOKED`, `SUMMARIZATION_FALLBACK`) provide visibility into the conversation lifecycle.

**What becomes harder**:
- **Prompt assembly latency**: Assembling the prompt from working memory adds latency to each AI turn. For long conversations, reconstruction and budget checking may take tens of milliseconds. This is negligible compared to AI provider response time (seconds).
- **Summarization cost**: Summarization AI calls consume tokens from the task's quota. Long-running tasks with frequent summarization may exhaust their quota faster. Mitigated by the configurable override to a cheaper summarization provider.
- **Provider-agnostic format limitations**: The `ConversationMessage` format captures the logical intent but cannot represent all provider-specific features (e.g., Claude's thinking blocks, GPT's vision inputs). Provider-specific features require adapter-level handling outside the common format.

**Contracts affected**:
- `AssignTaskRequest` (uruk_task.proto): Two new fields — `SummarizationConfig` (field 18), `ConversationConfig` (field 19).
- `StepCompletionReport` (uruk_execution.proto): One new field — `ConversationTurnReport` (field 6).
- `UrukEventType` (uruk_observability.proto): Five new values — `EVENT_TYPE_CONTEXT_SUMMARIZED` (15), `EVENT_TYPE_STUCK_LOOP_DETECTED` (16), `EVENT_TYPE_TOKEN_QUOTA_EXHAUSTED` (17), `EVENT_TYPE_TASK_COMPLETE_INVOKED` (18), `EVENT_TYPE_SUMMARIZATION_FALLBACK` (19).

All extensions are backward-compatible additive fields following the pattern established by `node_comms_ext.proto` (ADR-0018). Field numbers do not conflict with existing base contracts or prior extensions (005-node-comms `AssignTaskRequest` field 17).

**Success Criteria Traceability**:

| Criterion | ADR Section(s) |
|-----------|---------------|
| SC-001: Coherent results across 10+ turns | Sections 3, 5 (ReAct loop, history reconstruction) |
| SC-002: Decisions/errors retained after summarization | Sections 7, 8, 9 (priority ranking, incremental summarization) |
| SC-003: Cross-provider task resumption | Sections 2, 5 (provider-agnostic format, resume case) |
| SC-004: Prompt within context window for 50+ turns | Sections 6, 7, 8, 9 (budget, ranking, summarization, incremental) |
| SC-005: Guardrails terminate within 3 turns (stuck) / 1 turn (quota) | Section 12 (stuck loop detection, token quota enforcement) |
| SC-006: 100% schema-invalid arguments caught | Section 12 (schema validation before dispatch) |
| SC-007: 3+ providers without conversation logic changes | Section 2 (provider-agnostic format, adapter translation) |

## Alternatives Considered

### Prompt Assembly: Raw Provider Format Storage (Rejected)

Store working memory entries in the AI provider's native wire format (e.g., Claude's `content` blocks, GPT's `tool_calls` arrays). **Rejected** because this locks working memory to a single provider. Resuming a task on a different provider would require reverse-engineering the original provider's format — making cross-provider resumption (FR-014, FR-015, SC-003) impossible without a complex translation layer.

### Prompt Assembly: Common-Subset Format (Rejected)

Store entries in a format that is the intersection of all providers' capabilities. **Rejected** because the common subset is too small. Each provider has unique features (Claude's thinking blocks, GPT's function calling vs. tool calling, Gemini's function declarations). A common subset loses information. The chosen approach — provider-agnostic logical format with adapter-based translation — captures the full logical intent while deferring provider-specific serialization to the adapter.

### Completion Signaling: Text-Only Response (Rejected)

Treat any text-only AI response (no tool calls) as task completion. **Rejected** because this is ambiguous — AI models frequently produce text mid-conversation for reasoning, summarizing progress, or requesting clarification. This would cause premature task termination.

### Completion Signaling: Special Marker in Text (Rejected)

Require the AI to include a marker like `[TASK_COMPLETE]` in its text response. **Rejected** because markers are fragile — they can appear in code snippets, quoted text, or AI hallucinations. An explicit tool call is unambiguous, structured, and validated.

### Summarization: Naive Truncation (Rejected)

Drop the oldest working memory entries when context exceeds the budget. **Rejected** because this loses decisions and errors. The AI would repeat mistakes or contradict its own earlier decisions.

### Summarization: Sliding Window (Rejected)

Keep only the last N entries in the prompt. **Rejected** because early decisions that shape the entire task are lost. A decision made at step 2 may be critical at step 50.

### Summarization: Full Re-Summarization (Rejected)

Re-summarize all original entries from scratch on each summarization event. **Rejected** because of quadratic cost — a task with 50 steps would re-process all entries at each event. Incremental summarization (prior summary + delta) is linear.

### Summarization: Embedding-Based Retrieval / RAG (Deferred)

Use vector embeddings to retrieve relevant entries on each turn instead of summarizing. **Deferred** because this adds significant complexity (vector store, embedding model, retrieval pipeline). May be appropriate for a future iteration when tasks routinely exceed 100 steps. For MVP, priority-ranked incremental summarization is sufficient and aligns with Constitution Principle I (Incremental Complexity).

### Tool Execution: Parallel (Rejected)

Execute multiple tool calls from a single AI response in parallel. **Rejected** because it adds complexity (concurrent capability dispatch, non-deterministic working memory ordering, potential resource conflicts). Parallelism belongs at the task-tree level — multiple Uruks executing concurrently via ADR-0016. Sequential execution within a single Uruk keeps working memory ordering deterministic and the implementation simple.

## Constitution Compliance

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Self-contained increment: defines the AI interaction layer between existing ADRs (0013 execution engine, 0009 adapter trait, 0015 capability model). No new abstractions beyond what's needed — prompt assembler, conversation manager, and context summarizer are internal Uruk components, not new services or entities. The `task_complete` tool is a single capability added to the existing registry. Embedding-based RAG is explicitly deferred to avoid premature complexity. |
| **II. Contract-First Design** | PASS | Proto extensions defined in `specs/006-uruk-ai-interaction/contracts/uruk_ai_interaction.proto` before any implementation. New messages (`SummarizationConfig`, `ConversationConfig`, `ConversationTurnReport`) and event types are fully specified with field numbers, types, and documentation. All dependency contracts (ADR-0009, 0013, 0014, 0015) are in Accepted status. |
| **III. Security by Default** | PASS | No new attack surface. Working memory stores provider-agnostic content — no raw API keys or credentials. Summarization uses the same credential injection path as regular AI calls (via `CapabilityContext`, ADR-0015). Tool-call validation (schema + whitelist) prevents unauthorized capability invocation. Credentials are never persisted in working memory or conversation history. |
| **IV. Technology Agnosticism** | PASS | `ConversationMessage` stores logical content (role, text, tool calls) without provider-specific wire format. The adapter trait handles translation to Claude, GPT, and Gemini formats. A task can be resumed on a different provider without data migration. The summarization provider is independently configurable. |
| **V. Distributed Resilience** | PASS | Conversation history is reconstructed from checkpointed working memory — any Uruk on any node can resume any task with full context continuity. Summarization entries are persisted in working memory like any other entry — on crash recovery, the resumed Uruk has the summary and can continue without re-summarizing. The deterministic truncation fallback ensures the Uruk can continue even when the summarization AI call fails. |
