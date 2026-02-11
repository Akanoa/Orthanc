# Feature Specification: Uruk–AI Agent Interaction

**Feature Branch**: `006-uruk-ai-interaction`
**Created**: 2026-02-11
**Status**: Draft
**Input**: User description: "ADR on Uruk interaction with AI agent. How we feed the context to the agent, how the Uruk talks with the agent, and how the context is summarized when it grows too much and threatens to lose important information."

## Clarifications

### Session 2026-02-11

- Q: Should the summarization AI provider be independently configurable, or always the same as the task's primary provider? → A: Default to the task's primary provider, with a configurable override to a different (typically lighter/cheaper) provider at the per-task or per-project level.
- Q: How does the Uruk distinguish a task completion signal from a mid-conversation text response? → A: The Uruk provides a dedicated `task_complete` tool that the AI must call explicitly to signal completion with a structured result. A text-only response without a `task_complete` call is not treated as completion — the Uruk continues the conversation.
- Q: When the AI returns multiple tool calls in a single response, should they execute sequentially or in parallel? → A: Sequential. Tool calls are dispatched one at a time in the order the AI listed them. Parallelism belongs at the task tree level (multiple Uruks), not within a single Uruk. Sequential execution keeps working memory ordering deterministic and avoids concurrent resource conflicts.
- Q: Should there be a maximum number of conversation turns per task? → A: No. A fixed turn limit is artificial — tasks have diverse complexity requiring unpredictable numbers of steps. Existing guardrails (token quota, step timeout, stuck loop detection, heartbeat/checkpoint monitoring, organizer cancellation) already cover all legitimate runaway scenarios. The organizer can monitor checkpoint advancement and intervene via cancellation if a task appears stalled.

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Uruk Assembles Context and Sends a First Prompt to the AI Agent (Priority: P1)

An organizer dispatches a task (e.g., "implement the login form component") to a node. A new Uruk is spawned, receives the task definition and scoped context (relevant source files, spec excerpts, ADR references). The Uruk assembles a prompt by combining: (1) a system message describing the Uruk's role, available capabilities, and behavioral constraints; (2) the task definition from the organizer's order; (3) the scoped context documents provided at assignment time; and (4) the list of available tool definitions from the capability registry. The Uruk sends this assembled prompt to the configured AI provider and receives a response — either a tool-call request or a final text answer.

**Why this priority**: This is the foundational AI interaction. Without a correctly assembled first prompt, the AI agent has no understanding of its task, its tools, or its constraints. Every subsequent interaction depends on this.

**Independent Test**: Can be fully tested by dispatching a single task to a single Uruk, verifying that the AI provider receives a prompt containing the task definition, scoped context, role description, and tool definitions, and that the Uruk processes the AI's response.

**Acceptance Scenarios**:

1. **Given** a newly spawned Uruk with a task definition and scoped context, **When** the Uruk prepares its first AI prompt, **Then** the prompt includes: a system message with role identity and behavioral rules, the full task definition, all scoped context documents, and tool definitions for every capability in the Uruk's whitelist.
2. **Given** an executor-grade Uruk (developer role), **When** the prompt is assembled, **Then** the scoped context contains only the assigned task and its immediate dependencies (relevant source files, test suites for the module being modified) — never full project context.
3. **Given** an organizer-grade Uruk (architect role), **When** the prompt is assembled, **Then** the scoped context includes broad project context (constitution, ADRs, specs, architecture, source tree structure).
4. **Given** a Uruk with 4 whitelisted capabilities out of 6 registered, **When** tool definitions are generated, **Then** only the 4 whitelisted capabilities appear in the prompt.

---

### User Story 2 — Uruk Executes a Multi-Turn ReAct Conversation with the AI Agent (Priority: P1)

After the initial prompt, the AI agent responds with one or more tool-call requests (e.g., "read file X", "run tests"). The Uruk dispatches each tool call to the corresponding capability, collects the results, appends both the tool call and its result to working memory, and sends the results back to the AI agent as the next conversation turn. The AI agent processes these results and may issue more tool calls or produce a final text response signaling task completion. This loop continues until the AI signals completion or a termination condition is met.

**Why this priority**: The multi-turn loop is the core execution model. A single-shot prompt-response is insufficient for real tasks — agents need to read files, run tests, fix errors, and iterate.

**Independent Test**: Can be tested by dispatching a multi-step task (e.g., "write a function and ensure tests pass") and verifying that: multiple AI turns occur, each tool call produces a working memory entry, tool results are fed back to the AI, and the conversation terminates with a final result.

**Acceptance Scenarios**:

1. **Given** an AI response containing two tool-call requests, **When** the Uruk processes the response, **Then** it dispatches both tool calls to their respective capabilities, collects both results, and sends them back to the AI in a single conversation turn.
2. **Given** a multi-turn conversation, **When** each turn completes, **Then** the tool call and tool result are appended to working memory as `tool_call` and `tool_result` entries with correct `step_sequence` and `capability_type`.
3. **Given** a tool call that fails with an `InvalidInput` error, **When** the error is returned to the AI, **Then** the AI receives a structured error message describing what was wrong with the input, and the AI can correct its tool-call arguments in the next turn.
4. **Given** a tool call that fails with a `Transient` error, **When** the error is handled, **Then** the Uruk retries the capability with exponential backoff up to the configured retry limit before returning the error to the AI.
5. **Given** the AI invokes the `task_complete` tool with a structured result summary, **When** the Uruk processes the tool call, **Then** it records the completion result in working memory, transitions the task toward completion, and stops the ReAct loop.
6. **Given** the AI produces a text-only response (no tool calls, no `task_complete`), **When** the Uruk processes the response, **Then** it records the response as an `ai_response` entry in working memory and continues the conversation by sending the updated history back to the AI for the next turn.

---

### User Story 3 — Uruk Feeds Accumulated Working Memory into Subsequent AI Turns (Priority: P1)

As the conversation progresses, the Uruk accumulates working memory entries: prompts sent, AI responses, tool calls, tool results, decisions, and errors. On each new turn, the Uruk reconstructs the full conversation history from working memory and includes it in the next AI prompt. This ensures the AI agent has continuity — it can reference earlier tool results, remember its own decisions, and build on prior work without losing context.

**Why this priority**: Without conversation history, each AI turn starts from zero. The agent would not know what files it has already read, what errors it encountered, or what decisions it made. Multi-step tasks would produce incoherent results.

**Independent Test**: Can be tested by dispatching a task that requires referencing earlier outputs (e.g., "read the config, then modify it based on what you found") and verifying that the AI's later turns reference content from earlier turns.

**Acceptance Scenarios**:

1. **Given** a conversation with 5 completed turns, **When** the Uruk prepares the 6th prompt, **Then** the prompt includes the full history of all 5 prior turns (system message, user messages, assistant messages, tool calls, tool results) reconstructed from working memory entries.
2. **Given** a task resumed from a checkpoint on a different Uruk, **When** the new Uruk prepares its first prompt, **Then** it reconstructs the full conversation history from the checkpoint's working memory entries, producing a prompt indistinguishable from what the original Uruk would have sent.
3. **Given** working memory entries from both the current Uruk and delivered child results, **When** the prompt is assembled, **Then** child results are included as contextual information alongside the conversation history, clearly labeled as outputs from child tasks.

---

### User Story 4 — Uruk Summarizes Context When Working Memory Exceeds the AI Provider's Context Window (Priority: P1)

A long-running task has accumulated 30 working memory entries across many steps. The total size of the conversation history now exceeds 70% of the AI provider's context window limit. Before sending the next prompt, the Uruk detects that the context is over budget. It applies a summarization strategy: the task definition and the 3 most recent entries are always preserved in full; older entries are ranked by priority (decisions and errors retained longest, status updates summarized first); entries selected for summarization are condensed via a dedicated AI summarization call. The summarized prompt fits within the context budget while preserving the most important information.

**Why this priority**: AI providers have finite context windows. Without summarization, long-running tasks would either fail (prompt too large) or lose critical context (naive truncation). Intelligent summarization is what enables complex, multi-step agent work.

**Independent Test**: Can be tested by dispatching a task that requires many steps (e.g., 20+ tool calls), verifying that: summarization is triggered when context exceeds the budget, the summary preserves decisions and errors, the AI continues to produce coherent results after summarization, and the original entries remain intact in working memory storage.

**Acceptance Scenarios**:

1. **Given** working memory totaling 120,000 tokens and a provider with a 128,000-token context window (budget = 89,600 tokens), **When** the Uruk prepares the next prompt, **Then** it triggers context summarization because total context exceeds the 70% budget.
2. **Given** context summarization is triggered, **When** entries are selected for summarization, **Then** the task definition and the 3 most recent entries are always preserved in full, regardless of the budget pressure.
3. **Given** 25 working memory entries to rank for summarization, **When** the priority ranking is applied, **Then** `decision` entries are retained longest, followed by `error`, `tool_result`, `child_result`, `ai_response`, `tool_call`, `artifact`, `status_update`, and `prompt_sent` (in that order).
4. **Given** entries selected for summarization, **When** the summarization AI call is made, **Then** the summary is stored as a new working memory entry (type `ai_response`, capability `context_summarization`) and replaces the original entries in the prompt only — the originals remain intact in persistent working memory storage for audit purposes.
5. **Given** a summarization has been performed, **When** subsequent turns do not add enough new content to push context over budget again, **Then** the cached summary is reused without triggering another summarization call.

---

### User Story 5 — Uruk Handles Streaming AI Responses for Real-Time Progress (Priority: P2)

The AI provider supports streaming completions (e.g., Server-Sent Events). The Uruk receives response chunks incrementally as the AI generates them. For tool-call responses, the Uruk buffers chunks until a complete tool-call is received before dispatching. For text responses, the Uruk can emit progress events as chunks arrive, enabling real-time observability of the AI's reasoning.

**Why this priority**: Streaming is important for user experience (seeing the agent "think" in real time) and for early error detection (aborting a clearly wrong response mid-stream), but the system can function with non-streaming responses.

**Independent Test**: Can be tested by configuring a streaming-capable AI provider, dispatching a task, and verifying that: response chunks arrive incrementally, tool calls are buffered until complete, and progress events are emitted during streaming.

**Acceptance Scenarios**:

1. **Given** a streaming AI provider, **When** the AI generates a tool-call response, **Then** the Uruk buffers chunks until the complete tool-call structure is received, then dispatches the tool call.
2. **Given** a streaming text response, **When** chunks arrive, **Then** the Uruk emits progress events through the observability system, allowing subscribers to see the AI's output in near real-time.
3. **Given** a non-streaming AI provider, **When** the provider returns a complete response at once, **Then** the Uruk processes it identically to a fully-buffered streaming response — no behavioral difference.

---

### User Story 6 — Uruk Enforces Conversation Guardrails and Termination Conditions (Priority: P2)

The Uruk enforces boundaries on the AI conversation to prevent runaway execution. Termination conditions include: exhaustion of the task's token quota, stuck loop detection, or organizer-initiated cancellation via the control plane. There is no fixed limit on conversation turns — tasks have diverse complexity requiring unpredictable numbers of steps. The organizer can monitor checkpoint advancement and intervene if a task appears stalled. Additionally, the Uruk prevents the AI from invoking capabilities outside its whitelist and rejects malformed tool-call arguments that fail schema validation.

**Why this priority**: Without guardrails, an AI agent could loop indefinitely, exhaust quotas, or invoke unauthorized capabilities. These protections are essential for production safety but are secondary to the core interaction loop.

**Independent Test**: Can be tested by dispatching a task with a low token quota, verifying that the Uruk terminates the conversation when the quota is exhausted, records the termination reason, and reports it to the control plane.

**Acceptance Scenarios**:

1. **Given** a task with a token quota of 50,000 tokens, **When** cumulative token usage across all AI calls reaches the quota, **Then** the Uruk terminates the conversation with reason "token quota exhausted".
2. **Given** an AI response requesting a tool call to a capability not in the Uruk's whitelist, **When** the Uruk processes the response, **Then** it rejects the tool call, returns an error to the AI explaining the capability is not available, and the AI can choose a different approach.
3. **Given** an AI response with tool-call arguments that fail JSON Schema validation, **When** the Uruk validates the input, **Then** it rejects the call, returns the validation error to the AI, and the AI can correct its arguments.
4. **Given** an organizer monitoring a long-running task, **When** no checkpoint advancement is observed for an extended period, **Then** the organizer can query the task's state via the control plane and cancel it if deemed stalled.

---

### User Story 7 — Summarization Preserves Critical Information Across Multiple Rounds (Priority: P2)

Over a long task, the Uruk triggers summarization multiple times as working memory continues to grow. Each successive summarization must not lose information that was explicitly preserved in prior summaries. The system ensures that decisions, key errors, and architectural choices accumulate rather than degrade — each summary builds on the previous one rather than re-summarizing from scratch.

**Why this priority**: A single summarization event is covered by US4. This story addresses the harder problem of repeated summarization across a very long task, where naive approaches would progressively lose information (summary of a summary of a summary).

**Independent Test**: Can be tested by dispatching a very long task (40+ steps) that makes an explicit decision at step 5 and verifying that the decision is still referenced in the AI's context at step 40, after multiple summarization rounds.

**Acceptance Scenarios**:

1. **Given** a summary produced at step 15 that includes a decision made at step 5, **When** a second summarization is triggered at step 30, **Then** the decision from step 5 is preserved in the new summary because it was retained as a high-priority `decision` entry.
2. **Given** multiple prior summaries exist in working memory, **When** a new summarization is triggered, **Then** the summarization input includes the most recent prior summary (not all prior summaries), plus any new entries since that summary, avoiding redundant re-summarization.
3. **Given** a task that has undergone 3 rounds of summarization, **When** the Uruk prepares a prompt, **Then** the prompt contains: the task definition, the most recent summary, all entries created after the most recent summary, and the 3 most recent entries — with no duplicate content.

---

### Edge Cases

- What happens when the AI provider returns an empty response (no tool calls, no text)? The Uruk treats it as a transient error, retries with the same prompt up to the configured retry limit, then fails the step.
- What happens when the AI provider returns a tool call for a capability that exists in the registry but is not in the Uruk's whitelist? The Uruk returns an error to the AI explaining the capability is not permitted for this role, and the AI can choose an alternative approach.
- What happens when the summarization AI call itself fails? The Uruk falls back to a deterministic truncation strategy: keep the task definition, keep the 3 most recent entries, keep all `decision` and `error` entries, and drop the rest. This is a degraded but safe mode.
- What happens when the summarization produces a summary larger than expected, still exceeding the budget? The Uruk applies a hard truncation to the summary itself, keeping the first N tokens that fit within the budget, and logs a warning. The original entries remain in persistent storage.
- What happens when the AI produces a tool call with a valid capability name but the capability execution takes longer than the step timeout? The capability is cancelled via `CancellationToken`, the timeout error is returned to the AI, and the AI can decide whether to retry or take a different approach.
- What happens when the AI repeatedly makes the same invalid tool call? After 3 consecutive identical invalid tool calls (same capability, same arguments), the Uruk terminates the conversation with reason "stuck loop detected" to prevent infinite loops.
- What happens when a resumed Uruk has working memory entries but the AI provider has changed (different model or provider)? The Uruk reconstructs the conversation from working memory entries into a provider-agnostic format, then translates it to the new provider's expected format. The conversation continues seamlessly because working memory stores logical content, not provider-specific wire format.
- What happens when the context is exactly at the budget threshold? The Uruk proceeds without summarization. Summarization is triggered only when context strictly exceeds the budget, not when it equals it.

## Requirements *(mandatory)*

### Functional Requirements

#### Context Assembly

- **FR-001**: The Uruk MUST assemble a prompt from four components: (1) a system message containing role identity, behavioral constraints, and output format expectations; (2) the task definition from the organizer's order; (3) scoped context documents provided at assignment time; and (4) tool definitions from the capability registry filtered by the Uruk's capability whitelist.
- **FR-002**: The system message MUST include: the Uruk's role name, a description of its responsibilities, explicit constraints on behavior (e.g., "you are a developer; do not make architectural decisions — escalate them"), and instructions to signal task completion exclusively by calling the `task_complete` tool with a structured result summary.
- **FR-003**: Scoped context documents MUST be included in the prompt with clear labeling (e.g., source file path, document type) so the AI agent can reference them by name.
- **FR-004**: Tool definitions MUST follow the standard tool-calling format expected by the AI provider adapter (name, description, JSON Schema input) as defined by the capability registry's `tool_definitions()` method.
- **FR-005**: The initial context assembly MUST respect the scoped context model from ADR-0011: executor-grade Uruks receive task-scoped context only; organizer-grade Uruks receive project-scoped context.

#### Multi-Turn Conversation

- **FR-006**: The Uruk MUST implement a ReAct (Reasoning + Acting) loop: send prompt to AI, receive response, dispatch tool calls, collect results, feed results back to AI, repeat until termination.
- **FR-007**: Each AI response MUST be classified as one of: (a) one or more tool-call requests (including a possible `task_complete` call signaling completion), (b) a text-only response (treated as intermediate reasoning — the conversation continues), or (c) an error/empty response. Task completion is signaled exclusively by the AI invoking the `task_complete` tool with a structured result summary.
- **FR-008**: When the AI returns multiple tool calls in a single response, the Uruk MUST dispatch them sequentially in the order the AI listed them, collect all results, and return all results to the AI in a single subsequent turn. Parallel execution within a single Uruk is not supported — parallelism belongs at the task tree level (multiple Uruks).
- **FR-009**: Each tool call and its corresponding result MUST be appended to working memory as paired `tool_call` and `tool_result` entries before the next AI turn begins.
- **FR-010**: When a tool call fails, the error MUST be returned to the AI as a structured error message (not silently swallowed), enabling the AI to adapt its approach.
- **FR-011**: The Uruk MUST validate tool-call arguments against the capability's `input_schema` before dispatching the capability. Invalid arguments MUST be rejected and the validation error returned to the AI.
- **FR-012**: The Uruk MUST reject tool calls to capabilities not in its whitelist, returning an error to the AI explaining which capabilities are available.

#### Conversation History Reconstruction

- **FR-013**: On each AI turn, the Uruk MUST reconstruct the full conversation history from working memory entries, translating them into the AI provider's expected conversation format (system message, user messages, assistant messages, tool use/results).
- **FR-014**: Working memory entries MUST be stored in a provider-agnostic format so that conversation history can be reconstructed for any AI provider.
- **FR-015**: When a Uruk resumes a task from a checkpoint, it MUST reconstruct the full conversation history from persisted working memory entries, producing a prompt functionally equivalent to what the original Uruk would have sent.
- **FR-016**: Child task results delivered to a parent Uruk MUST be incorporated into the conversation as clearly labeled contextual information, distinguishable from the parent's own tool-call results.

#### Context Summarization

- **FR-017**: Before each AI turn, the Uruk MUST calculate the total context size (sum of all working memory entry sizes plus system message and task definition) and compare it against the context budget (provider's context window multiplied by a configurable budget ratio, default 0.7).
- **FR-018**: When total context exceeds the budget, the Uruk MUST trigger summarization. The following elements are always preserved in full: (a) the task definition; (b) the system message; (c) the 3 most recent working memory entries.
- **FR-019**: Entries eligible for summarization MUST be ranked by entry type priority: `decision` (highest) > `error` > `tool_result` > `child_result` > `ai_response` > `tool_call` > `artifact` > `status_update` > `prompt_sent` (lowest). Higher-priority entries are retained in full longer before being summarized.
- **FR-020**: Summarization MUST be performed by invoking a dedicated AI call that condenses the selected entries into a concise summary. The summarization provider defaults to the task's primary AI provider but MAY be overridden to a different (typically lighter/cheaper) provider via per-task or per-project configuration. The summarization prompt MUST instruct the AI to preserve: all decisions and their rationale, all errors and their resolution, key intermediate results, and the logical progression of the task.
- **FR-021**: The resulting summary MUST be stored as a working memory entry (type `ai_response`, capability type `context_summarization`) and used in subsequent prompts in place of the entries it summarizes. The original entries MUST remain in persistent storage unchanged.
- **FR-022**: When multiple summarization rounds occur, each new summarization MUST take the most recent prior summary as input (along with entries created since that summary), not re-summarize all original entries. This prevents progressive information loss.
- **FR-023**: If the summarization AI call fails, the Uruk MUST fall back to a deterministic truncation strategy: retain the task definition, the 3 most recent entries, and all `decision` and `error` entries; drop all other entries from the prompt.
- **FR-030**: When summarization is triggered and a prior summary already exists in working memory, the most recent prior summary MUST be preserved in the prompt alongside the newly produced summary (which incorporates it). This ensures incremental summarization builds on prior summaries rather than discarding them.

#### Streaming

- **FR-024**: The Uruk MUST support both streaming and non-streaming AI provider responses through the adapter trait (ADR-0009). Behavior MUST be identical regardless of streaming mode — only delivery timing differs.
- **FR-025**: For streaming responses containing tool calls, the Uruk MUST buffer chunks until a complete tool-call structure is received before dispatching the capability.

#### Guardrails and Termination

- **FR-026**: The Uruk MUST track cumulative token usage across all AI calls in a task and enforce the task's token quota. When exceeded, the task is terminated with a clear reason.
- **FR-027**: The Uruk MUST detect stuck loops (3 or more consecutive identical invalid tool calls) and terminate the conversation to prevent infinite loops.
- **FR-028**: Each AI call MUST respect the per-step timeout configured in the task. Timeouts are handled as transient errors per the task's error strategy.
- **FR-029**: There is no fixed maximum on conversation turns. Task duration is bounded by the token quota, step timeouts, and stuck loop detection. The organizer can monitor checkpoint advancement and cancel a task via the control plane if it appears stalled.
- **FR-031**: Token consumption from summarization AI calls MUST be accounted against the task's token quota. Summarization is not "free" — it reduces available tokens for the task's primary AI interaction.

### Key Entities

- **Prompt Assembly**: The process of combining system message, task definition, scoped context, conversation history, and tool definitions into a single prompt for the AI provider. The assembly is performed before every AI call, reconstructing the full conversational state from working memory.
- **System Message**: A structured message prepended to every AI prompt that defines the Uruk's identity (role name, responsibilities), behavioral constraints (what the agent should and should not do), output format expectations, and instructions for signaling task completion. The system message is constant throughout the task's lifetime.
- **Conversation Turn**: One round-trip in the ReAct loop: the Uruk sends a prompt (including conversation history), the AI responds (with tool calls or a final answer), the Uruk processes the response. Each turn produces one or more working memory entries and may trigger a checkpoint.
- **Context Budget**: The maximum amount of context (measured in tokens or bytes) that can be included in a single AI prompt. Calculated as the AI provider's context window size multiplied by a configurable ratio (default 0.7). The remaining capacity is reserved for the AI's response.
- **Context Summary**: A condensed representation of older working memory entries, produced by a dedicated AI summarization call. Replaces the original entries in prompts only — originals persist in storage. Summaries accumulate incrementally: each new summary builds on the previous one rather than re-summarizing everything from scratch.
- **`task_complete` Tool**: A built-in tool (always present in every Uruk's tool definitions, regardless of whitelist) that the AI MUST call to signal task completion. Accepts a structured result summary as input. When invoked, the Uruk records the result, stops the ReAct loop, and transitions the task toward completion. This is the only mechanism for signaling completion — text-only responses do not end the conversation.
- **Stuck Loop**: A condition where the AI agent makes 3 or more consecutive identical invalid tool calls (same capability name, same arguments). Detected by the Uruk as a guardrail to prevent infinite loops.

## Assumptions

- The AI provider adapter trait (ADR-0009) provides the `complete()` and `stream()` methods that the Uruk uses for AI interaction. The adapter handles authentication, request formatting, and response parsing for each provider.
- The capability registry and whitelist mechanism (ADR-0015) are operational. The Uruk receives its capability whitelist as part of the task assignment's structural template.
- Working memory persistence (ADR-0014) is operational. The Uruk appends entries to working memory and persists checkpoints after each completed step via the control plane.
- The scoped context model (ADR-0011) determines what context documents are included at assignment time. This spec covers how those documents are incorporated into the prompt, not how they are selected.
- Token counting is approximate. The Uruk uses a configurable token estimation method (e.g., character count divided by a factor, or a provider-specific tokenizer) to calculate context size. Exact token counts are not required — a conservative estimate is sufficient to prevent prompt overflow.
- The summarization AI call consumes tokens from the task's quota. This cost is accounted for in quota tracking.
- The AI provider's conversation format (system/user/assistant message structure, tool-call format) varies by provider. The adapter trait abstracts these differences, but the Uruk must store working memory in a provider-agnostic format to support provider changes during task resumption.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An Uruk executing a multi-step task produces coherent results across at least 10 consecutive conversation turns, with each turn correctly referencing outputs from prior turns.
- **SC-002**: After context summarization, the AI agent retains awareness of all decisions and critical errors from earlier in the task — verified by the AI correctly referencing a decision made before the summarization boundary.
- **SC-003**: A task resumed from a checkpoint on a different Uruk (potentially with a different AI provider) produces a continuation indistinguishable in quality from the original Uruk's execution.
- **SC-004**: Context summarization keeps the prompt size within the provider's context window for tasks with up to 50 conversation turns, without losing any `decision` or `error` entries.
- **SC-005**: Guardrails terminate runaway conversations within 3 turns of detecting a stuck loop, and within 1 turn of exceeding the token quota.
- **SC-006**: Tool-call validation catches 100% of schema-invalid arguments before they reach capability execution.
- **SC-007**: The system supports at least 3 different AI providers (e.g., Claude, GPT, Gemini) through the adapter trait without changes to the Uruk's conversation management logic.
