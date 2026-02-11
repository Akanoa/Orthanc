# Research: Uruk–AI Agent Interaction

**Feature Branch**: `006-uruk-ai-interaction`
**Date**: 2026-02-11
**Source**: [spec.md](spec.md), [plan.md](plan.md)

## Research Areas

### 1. Provider-Agnostic Conversation Format

**Decision**: Store working memory entries in a logical, provider-agnostic format. Translate to provider-specific wire format at prompt assembly time via the adapter trait.

**Rationale**: The spec requires that a task can be resumed on a different Uruk with a different AI provider (FR-014, FR-015, SC-003). Storing provider-specific formats (e.g., Claude's `content` blocks with `tool_use`/`tool_result` types, or OpenAI's `function_call` / `tool_calls` fields) would make cross-provider resumption impossible without a complex translation layer.

**Alternatives considered**:
- **Store raw provider responses**: Rejected — locks working memory to a single provider. Resumption on a different provider requires reverse-engineering the original provider's format.
- **Store in a "common subset" format**: Rejected — the common subset is too small. Each provider has unique features (Claude's thinking blocks, GPT's function calling vs. tool calling, Gemini's function declarations). A common subset loses information.
- **Store logical intent + raw backup**: Considered but deferred — storing both a logical representation and the raw response doubles storage. The raw response is already captured in blob storage via `StoreBlob` (ADR-0014) for audit purposes. The logical format in working memory is sufficient for conversation reconstruction.

**Design**: A `ConversationMessage` entity captures the logical content of each message in the conversation:

| Role | Description |
|------|-------------|
| `system` | System message (role identity, constraints, instructions) |
| `user` | User-side messages: task definition, scoped context, tool results returned to the AI |
| `assistant` | AI-generated messages: reasoning text, tool-call requests |
| `tool_result` | Result of a tool invocation, keyed by tool-call ID |

Tool calls are represented as structured objects with `id`, `name`, and `arguments` (JSON). This maps cleanly to all major providers:
- **Claude**: `tool_use` content block → `assistant` message with tool calls; `tool_result` content block → `tool_result` message
- **GPT**: `tool_calls` array in assistant message → `assistant` message with tool calls; `tool` role message → `tool_result` message
- **Gemini**: `functionCall` part → `assistant` message with tool calls; `functionResponse` part → `tool_result` message

The adapter trait's `complete()`/`stream()` methods handle the translation in both directions.

---

### 2. ReAct Loop Integration with Uruk Execution Model

**Decision**: The ReAct loop is a sub-loop within the Uruk's main `select!` loop (ADR-0013). Each conversation turn is a capability step. The `ai_complete` capability (defined by the AI provider adapter trait in ADR-0009 as the capability that wraps a single prompt→response round-trip) handles one round-trip: send prompt → receive response → return structured result. The Uruk's execution loop then dispatches tool calls as separate capability invocations.

**Rationale**: The Uruk's execution model (ADR-0013) already defines a `select!` loop with signal handling, cancellation, and checkpointing. The ReAct loop must integrate with this model rather than replacing it.

**Alternatives considered**:
- **ReAct as a single long-running capability**: Rejected — a monolithic `react_loop` capability would bypass the checkpoint-per-step model (ADR-0014). Individual tool calls would not be checkpointed, losing crash recovery granularity.
- **ReAct as an external orchestrator**: Rejected — adds a layer between the Uruk and the AI provider. The Uruk already has the execution loop; adding another orchestrator violates Principle I (Incremental Complexity).

**Design**: The conversation loop operates as follows:

```
1. Uruk calls ai_complete capability (prompt assembly + AI call)
   → Checkpoint after response received
   → Working memory: prompt_sent + ai_response entries

2. If AI response contains tool calls:
   For each tool call (sequential):
     a. Validate against schema + whitelist
     b. If tool is task_complete → record result, exit loop
     c. Dispatch capability
     d. Checkpoint after capability completes
     e. Working memory: tool_call + tool_result entries

3. If AI response is text-only (no tool calls, no task_complete):
   → Working memory: ai_response entry
   → Continue loop (text is intermediate reasoning)

4. Repeat from step 1 with updated working memory

Termination conditions (checked before each iteration):
  - task_complete tool was invoked → success
  - Token quota exhausted → terminate with reason
  - Stuck loop detected → terminate with reason
  - Cancellation signal received → checkpoint and exit
```

Each step in this loop maps to one or more capability invocations, each producing a checkpoint. This preserves ADR-0014's crash recovery guarantee: at most one in-progress step is lost.

---

### 3. `task_complete` Tool Design

**Decision**: `task_complete` is a built-in capability registered in every Uruk's `CapabilityRegistry`, always present in tool definitions regardless of the whitelist. It is the sole mechanism for signaling task completion.

**Rationale**: The spec clarification (session 2026-02-11) established that text-only responses do not signal completion — only an explicit `task_complete` tool call does. This removes ambiguity about task state transitions and gives the AI a structured way to report its final output.

**Alternatives considered**:
- **Text-only response = completion**: Rejected by spec clarification — ambiguous. AI models frequently produce text responses mid-conversation (thinking aloud, asking for clarification).
- **Special marker in text (e.g., `[TASK_COMPLETE]`)**: Rejected by spec clarification — fragile. Markers can appear in code snippets or quoted text, causing false completions.

**Design**:

```json
{
  "name": "task_complete",
  "description": "Signal that the task is complete. Call this tool when you have finished all required work. Provide a structured summary of what was accomplished.",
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
        "description": "Overall completion status: success (all goals met), partial (some goals met, others could not be completed), blocked (cannot proceed without external input)"
      },
      "blockers": {
        "type": "array",
        "items": { "type": "string" },
        "description": "If status is 'partial' or 'blocked', list what prevented full completion"
      }
    },
    "required": ["summary", "status"]
  }
}
```

The `task_complete` capability does not perform any external action — it captures the structured result in working memory (as a `tool_result` entry with capability type `task_complete`), signals the Uruk to exit the ReAct loop, and the Uruk transitions the task toward completion. The `status` field allows the AI to distinguish between full success, partial completion, and blocked states — giving the organizer actionable information about whether follow-up work is needed.

---

### 4. Context Summarization Strategy

**Decision**: Incremental summarization using the task's primary AI provider (configurable override to a lighter model). Each summarization round builds on the previous summary, not from scratch.

**Rationale**: The spec (FR-020, FR-022) and clarification session established: (1) summarization defaults to the task's primary provider with a configurable override, and (2) each new summarization takes the most recent prior summary as input plus new entries, preventing progressive information loss.

**Alternatives considered**:
- **Naive truncation (drop oldest entries)**: Rejected — loses decisions and errors. The AI would repeat mistakes or contradict its own decisions.
- **Sliding window (keep last N entries)**: Rejected — loses early decisions that shape the entire task. A decision made at step 2 is critical at step 50.
- **Full re-summarization from all originals each time**: Rejected — quadratic cost. A task with 50 steps would re-process all entries on each summarization event. Incremental summarization (summary + delta) is linear.
- **Embedding-based retrieval (RAG)**: Deferred — adds significant complexity (vector store, embedding model, retrieval pipeline). May be appropriate for a future iteration when tasks routinely exceed 100 steps. For MVP, priority-ranked summarization is sufficient and aligns with Principle I.

**Design**: The summarization pipeline operates as follows:

```
1. CALCULATE total context size
   sum(system_message_size + task_definition_size + all_entry_sizes)

2. COMPARE against budget
   budget = provider_context_window × budget_ratio (default 0.7)
   If total ≤ budget → no summarization needed, proceed

3. LOCK protected entries
   - System message (always included)
   - Task definition (always included)
   - 3 most recent entries (always included)
   - Most recent prior summary (if exists, always included)

4. RANK remaining entries by priority
   decision > error > tool_result > child_result > ai_response >
   tool_call > artifact > status_update > prompt_sent

5. PARTITION into "retain" and "summarize" sets
   Starting from highest priority, add entries to "retain" until
   budget is reached. Remaining entries go to "summarize" set.

6. INVOKE summarization AI call
   Input: entries in "summarize" set + most recent prior summary
   Instructions: preserve decisions, errors, key results, task progression
   Provider: task's primary provider OR configured override

7. STORE summary
   Type: ai_response, capability_type: context_summarization
   Persisted as a working memory entry (append-only)

8. ASSEMBLE prompt
   system_message + task_definition + summary + retained_entries + 3_most_recent

If summarization AI call fails:
   FALLBACK to deterministic truncation
   Keep: task_definition + 3 most recent + all decision + all error entries
   Drop: everything else
```

**Summarization provider configuration**: A new `SummarizationConfig` field on the task (or project) defines the override provider. When unset, the task's primary provider is used. This allows cost optimization (e.g., use Claude Haiku for summarization while the task uses Claude Opus) without changing the Uruk's conversation management logic.

---

### 5. Prompt Assembly Pipeline

**Decision**: A `PromptAssembler` component (internal to the Uruk, not a separate service) is responsible for translating working memory entries into a provider-specific prompt on each conversation turn.

**Rationale**: Prompt assembly is a pure function: (system message, task definition, scoped context, working memory, tool definitions, provider format) → prompt. It does not require network calls (except when summarization is triggered). Keeping it as an internal component avoids unnecessary service boundaries.

**Design**: The assembly pipeline:

```
Input:
  - Role definition (from ADR-0011)
  - Task definition (from AssignTaskRequest)
  - Scoped context documents (from AssignTaskRequest)
  - Working memory entries (from checkpoint or accumulated)
  - Capability whitelist (from structural template)
  - Provider adapter (from ADR-0009)

Steps:
  1. Build system message from role definition
     - Role name and responsibilities
     - Behavioral constraints per grade
     - task_complete tool usage instructions
     - Output format expectations

  2. Build conversation history from working memory
     - For each entry, map to ConversationMessage:
       prompt_sent → user message
       ai_response → assistant message
       tool_call → assistant message with tool call
       tool_result → tool_result message
       decision → assistant message (tagged as decision)
       error → user message (error context for AI)
       child_result → user message (labeled as child output)
       status_update → user message (context)
       artifact → user message (context)

  3. Check context budget
     - If over budget → invoke summarization pipeline
     - If under budget → proceed

  4. Append scoped context (first turn only, or on resume)
     - Each document labeled with path/type

  5. Append tool definitions
     - Filter registry by whitelist
     - Always include task_complete
     - Format via adapter trait

  6. Translate to provider format
     - Adapter trait handles provider-specific serialization
```

**First turn vs. subsequent turns**: On the first turn, scoped context documents are included as part of the initial user message. On subsequent turns, they are part of the conversation history (already in working memory as context provided in turn 1). On resume from checkpoint, the scoped context is reconstructed from working memory — it is not re-fetched from the control plane.

---

### 6. Stuck Loop Detection

**Decision**: Track the last 3 tool calls. If all 3 are identical (same capability name and same serialized arguments) and all 3 were rejected as invalid, terminate the conversation.

**Rationale**: AI models occasionally get stuck in repetitive loops, especially when encountering errors they cannot resolve. The 3-attempt threshold is generous enough to allow legitimate retries (the AI may correct arguments between attempts) while catching true stuck loops.

**Design**: A simple ring buffer of the last 3 `(capability_name, arguments_hash)` pairs. After each invalid tool call, check if all 3 entries are identical. If so, terminate with reason "stuck loop detected". The buffer is reset on any successful tool call or any tool call with different arguments.

**Important distinction**: Only consecutive **invalid** tool calls count. A sequence like: invalid call A → same invalid call A → same invalid call A triggers detection (3 consecutive identical invalid calls). A preceding valid call does not matter as long as 3 identical invalid calls follow consecutively. But: invalid call A → valid call B → invalid call A → invalid call A would NOT trigger because the valid call B resets the ring buffer, leaving only 2 consecutive identical invalid calls after the reset.
