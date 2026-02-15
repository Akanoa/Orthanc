# Agent Model and Collaboration

This document describes the agent model at the heart of the Orthanc orchestrator. It covers how agents are structured, how they execute tasks, how they collaborate through communication channels and task trees, and how humans participate in agent workflows. The audience is technical readers familiar with distributed systems and agent-based architectures who want to understand Orthanc's design without reading every individual ADR.

---

## 1. Agent Capability Grades

Orthanc organizes agents into two capability grades that govern how much context an agent receives and what authority it holds. This two-tier model is the foundation upon which roles, communication rules, and task decomposition are built.

**Executor grade** agents are task-scoped workers. They receive only the immediate task definition and its dependencies -- the source files to modify, the test suite to run, the spec to implement. They apply instructions and execute known patterns. Executors cannot spawn child tasks or make strategic decisions. When an executor encounters ambiguity or a decision beyond its scope, it escalates to its dispatching organizer.

**Organizer grade** agents operate with full project context: the constitution, ADRs, specifications, architecture documents, and source tree structure. They decompose complex objectives into sub-tasks, assign those sub-tasks to executors (or other organizers), and synthesize the results. Organizers make architectural decisions, evaluate trade-offs, and resolve ambiguity.

The grades are preset recommendations, not hard bindings. Each role carries a default grade that suggests the appropriate class of AI model, but users can override this. An executor role can be backed by a highly capable model if the task warrants it; an organizer role can use a lighter model if cost is a concern. The system provides pertinence scores to inform the choice without enforcing it.

For full details, see [ADR-0010: Agent Capability Grades](../ADR/0010-agent-tiers.md).

---

## 2. Role Taxonomy

A **role** in Orthanc is a context ingestion profile: a named combination of responsibilities, context rules, permissions, and a default capability grade. Roles define what an agent does, what it can see, and what actions it may perform. They are the primary organizational unit of the "virtual company."

### Role Hierarchy

The following diagram shows the initial role taxonomy and the relationship between organizer and executor tiers.

```mermaid
flowchart TD
    subgraph Organizer Tier
        A[Architect]
        MM[Merge Master]
        PO[Product Owner]
        D[Designer]
        SA[Security Assessor]
    end

    subgraph Executor Tier
        DEV[Developer]
    end

    A -- "assigns tasks" --> DEV
    A -- "peer collaboration" --> MM
    A -- "peer collaboration" --> PO
    A -- "peer collaboration" --> SA
    MM -- "merge coordination" --> A
    MM -- "assigns tasks" --> DEV
    PO -- "defines requirements" --> A
    D -- "peer collaboration" --> A
    SA -- "security review" --> A

    DEV -- "escalates decisions" --> A
    DEV -- "delivers results" --> A
    DEV -- "delivers results" --> MM
```

### Role Definitions

| Role | Grade | Responsibilities | Key Permissions |
|------|-------|-----------------|-----------------|
| **Architect** | Organizer | Design decisions, specification writing, code review against architecture, task decomposition and assignment | `send_order`, `send_peer_message`, `commit`, `create_branch`, `assign_task`, `approve_design` |
| **Merge Master** | Organizer | Branch management, PR review, merge decisions, CI/CD oversight | `send_order`, `send_peer_message`, `commit`, `merge_feature`, `request_protected_merge`, `approve_merge` |
| **Product Owner** | Organizer | Requirements definition, feature prioritization, acceptance criteria | `send_order`, `send_peer_message`, `approve_requirements` |
| **Designer** | Organizer | UI/UX design, interaction patterns, visual specifications | `send_peer_message`, `commit`, `approve_design` |
| **Security Assessor** | Organizer | Security audits, vulnerability analysis, compliance review | `send_peer_message`, `commit`, `approve_security_review` |
| **Developer** | Executor | Code implementation, test writing, bug fixing | `send_response`, `escalate`, `commit`, `create_branch` |

Developers are **strict actuators**: they receive orders from organizer-grade roles and return results. No lateral developer-to-developer communication is permitted. This constraint simplifies the communication topology and prevents uncoordinated decision-making at the executor level.

### Extensibility

New roles are added through configuration, not code changes. Define a role name, its context profile (which project artifacts to include), its permission set, its default grade, and whether it may communicate with peers. The orchestrator dispatches work based on role metadata, not hardcoded role names. Adding a "QA Engineer" or "Technical Writer" role requires no orchestration code changes.

A single agent instance may hold multiple roles simultaneously. In that case, context profiles and permissions are unioned, and the effective grade is the highest among assigned roles.

For full details, see [ADR-0011: Agent Role Taxonomy](../ADR/0011-agent-roles.md).

---

## 3. Communication Channels

Agents produce two fundamentally different kinds of output: coordination messages (instructions, status updates, decisions, escalations) and codebase modifications (commits, branches, merges, tags). Orthanc separates these into two dedicated channels.

### Text Channel (Orders and Responses)

The text channel carries all coordination traffic between agents. Each message has a type, a sender role, a recipient role, and a correlation ID that groups related messages for traceability.

Routing rules enforce the grade hierarchy:

| Sender | Recipient | Allowed Message Types |
|--------|-----------|----------------------|
| Organizer | Executor | `order`, `status` |
| Executor | Organizer | `response`, `escalation`, `status` |
| Organizer | Organizer | `peer`, `status` |
| Executor | Executor | **Not allowed** |

Orders and escalations are asynchronous by default. Status messages are fire-and-forget. Responses complete a request-response cycle linked by correlation ID.

### Git Channel (Codebase Modifications)

The git channel carries all repository operations as structured, auditable records. Each operation includes the agent role, target branch, and a flag indicating whether human approval is required.

Protected branch rules enforce human oversight for production-affecting changes:

- Commits to protected branches (e.g., `main`, `release/*`) are rejected.
- Merges and tags on protected branches require `human_approved = true`.
- Feature branch operations are autonomous within the agent's permission set.

### Cross-Channel Correlation

Both channels share a single correlation ID space. A text channel order dispatches a task with `correlation_id = "abc123"`. The executor's git commits for that task carry the same correlation ID. The executor's response message references the commit hash. This creates a complete audit trail: for any task, all text messages and all git operations are discoverable by filtering on a single correlation ID.

For full details, see [ADR-0012: Communication Channels](../ADR/0012-communication-channels.md).

---

## 4. The Uruk Execution Model

The worker process that executes a task is called an **Uruk**. The term distinguishes the execution process from the role concept: an "architect agent" is a role with defined responsibilities; the Uruk is the runtime process that carries out work on behalf of that role. This naming prevents ambiguity in a system where "agent" could refer to either.

### Stateless Workers

Uruks hold no durable state. All persistence -- task state, working memory, checkpoints, quota counters -- is centralized in the control plane's PostgreSQL database and object store. If a node crashes, the control plane reassigns the task to a new Uruk on any available node, which resumes from the last persisted checkpoint. No node affinity, no local state migration.

### Lifecycle Modes

Uruks operate in one of two modes determined by their capability grade:

- **Executor Uruks** (e.g., Developer role) are task-scoped. They receive a task, execute it, report results, and exit. Their semaphore permit is released on task completion.
- **Organizer Uruks** (e.g., Architect role) are long-lived. They execute a task, and upon completion remain active to receive subsequent assignments on the same signal channel. Their workspace and local clone state are retained across task boundaries. They exit only on explicit decommission or idle timeout.

### Channel-Driven Actor Pattern

Each Uruk is implemented as a Tokio task using a channel-driven actor pattern. The core primitives are:

- `tokio::spawn` for each Uruk as an independent async task.
- `mpsc::Receiver<UrukSignal>` as the signal channel for external events.
- `CancellationToken` hierarchy for structured cancellation propagation.
- `Semaphore`-bounded concurrency for resource control.
- `TaskTracker` for graceful shutdown coordination.

The heart of each Uruk is a `tokio::select!` loop that multiplexes three concerns: the current capability step's async work, incoming signals (child completed, cancel, pause, resume, provider response), and cancellation token firing. This provides actor-like isolation without introducing an actor framework dependency.

### Concurrency

Node-level concurrency is bounded by two mechanisms: a `Semaphore` initialized to the node's maximum Uruk count (fast, synchronous admission control), and a memory ceiling that prevents out-of-memory conditions even when permits remain available. Suspended Uruks waiting for AI responses consume only their heap-allocated state, not an OS thread, enabling 50+ concurrent Uruks per node with sub-linear resource growth.

### Graceful Shutdown

When a node receives a shutdown signal, the root `CancellationToken` propagates to all child Uruk tokens. Each Uruk checkpoints its current state. `TaskTracker::wait()` blocks the shutdown path until all Uruks have completed their checkpoint-and-exit sequence, with a configurable timeout. In-flight work is not silently lost.

For full details, see [ADR-0013: Uruk Execution Model](../ADR/0013-uruk-execution-model.md).

---

## 5. Task Lifecycle

Every task in Orthanc follows a well-defined lifecycle expressed as a finite state machine with eight states.

### State Diagram

```mermaid
stateDiagram-v2
    [*] --> Pending
    Pending --> Assigned : Control plane assigns to node
    Assigned --> Running : Uruk begins execution
    Assigned --> Failed : Node crash or spawn failure

    Running --> Waiting : Suspend for async operation
    Running --> Checkpointed : Step completes, checkpoint persisted
    Running --> Failed : Unrecoverable error

    Waiting --> Running : Signal received (response, child result)
    Waiting --> Failed : Timeout with no signal

    Checkpointed --> Running : Resume next step
    Checkpointed --> Completed : Final step done
    Checkpointed --> Failed : Resume failure

    Failed --> Assigned : Redistribute (retry_count < max)

    Pending --> Cancelled : Cancel
    Assigned --> Cancelled : Cancel
    Running --> Cancelled : Cancel
    Waiting --> Cancelled : Cancel
    Checkpointed --> Cancelled : Cancel

    Completed --> [*]
    Failed --> [*] : max retries exhausted
    Cancelled --> [*]
```

### State Descriptions

| State | Description |
|-------|-------------|
| **Pending** | Task created, not yet assigned to any node. |
| **Assigned** | Control plane has dispatched the task to a node; Uruk not yet executing. |
| **Running** | Uruk is actively executing a capability step. |
| **Waiting** | Uruk has suspended, awaiting an async result (AI response, child completion, human decision). |
| **Checkpointed** | A capability step has completed and its checkpoint has been durably persisted. |
| **Completed** | All steps finished; final output produced. Terminal. |
| **Failed** | Unrecoverable error or retries exhausted. Terminal (unless redistributed). |
| **Cancelled** | Explicitly cancelled by an organizer. Terminal. |

### Fencing Tokens

Every task assignment generates a new fencing token via a PostgreSQL `BIGSERIAL` sequence -- strictly monotonic, gap-free, and crash-safe. The fencing token is the authority credential for all writes: every `PersistCheckpoint` call is validated against the task's current token. A stale Uruk whose token has been superseded by redistribution cannot corrupt state. This implements Martin Kleppmann's fencing pattern for distributed mutual exclusion without application-level locks.

### Cancellation

Cancellation is initiated via the `CancelTask` RPC with a fencing token for verification. When `cascade=true`, the control plane recursively cancels all children in the task tree. When `cascade=false`, only the target task is cancelled; orphaned children are escalated to the dispatching organizer.

For full details, see [ADR-0014: Task State and Working Memory](../ADR/0014-task-state-and-working-memory.md).

---

## 6. Working Memory

Working memory is the structured, append-only context log attached to each task. It accumulates everything the Uruk learns and produces during execution: prompts sent to AI providers, responses received, artifacts generated, decisions made, tool invocations, child task results, and errors encountered.

### Entry Types

Nine entry types capture the full taxonomy of Uruk activity:

| Type | Description |
|------|-------------|
| `prompt_sent` | Prompt dispatched to an AI provider |
| `ai_response` | Response received from an AI provider |
| `artifact` | Generated output (code diff, document, analysis) |
| `decision` | Explicit decision point recorded by the Uruk |
| `tool_call` | Capability invocation request |
| `tool_result` | Result returned from a capability invocation |
| `child_result` | Output received from a completed child Uruk |
| `error` | Error encountered during execution |
| `status_update` | Lifecycle or progress notification |

A tenth type, `human_decision`, is added by [ADR-0020](../ADR/0020-human-workflow-interaction.md) for human interaction responses.

### Step-Based Checkpointing

After every completed capability step, the Uruk persists a checkpoint to the control plane via a synchronous gRPC call. The checkpoint, working memory entry, and task status update are written in a single PostgreSQL transaction. At most one in-progress step of work is lost on failure.

On redistribution, the control plane assembles the last valid checkpoint and all accumulated working memory entries into a `TaskCheckpointState` message, which is delivered to the new Uruk in its `AssignTaskRequest`. The new Uruk reconstructs its state and continues from the last checkpoint -- no replay of completed steps.

### Split-Brain Resolution

When a network partition heals and two Uruks hold tokens for the same task, the control plane sends a `RevokeAssignment` RPC to the stale Uruk. Any checkpoint writes from the revoked Uruk are rejected because the fencing token no longer matches. At most one Uruk can successfully commit checkpoints for a given task at any point in time.

For full details, see [ADR-0014: Task State and Working Memory](../ADR/0014-task-state-and-working-memory.md).

---

## 7. Capability Model

An Uruk's operational repertoire is defined by its **capabilities** -- pluggable units of work that implement a common trait. Every operation an Uruk can perform, from calling an AI provider to committing code to spawning a child task, is a capability.

### The Capability Trait

The `Capability` trait mirrors the universal AI tool-calling contract:

- `name()` -- unique identifier (e.g., `"git_commit"`, `"ai_complete"`).
- `description()` -- human-readable explanation included in AI prompts.
- `input_schema()` -- JSON Schema defining expected input.
- `output_schema()` -- JSON Schema defining output structure.
- `execute()` -- the async implementation, receiving structured input and a `CapabilityContext` with scoped access to working memory, filesystem, credentials, and tracing.

Capabilities are collected in a `CapabilityRegistry`. Adding a new capability is a single `register()` call at node startup -- no engine code changes, no recompilation of the execution loop, no proto contract modifications.

### Built-In Capabilities

| Capability | Purpose | Security Scope |
|------------|---------|----------------|
| `ai_complete` | Call an AI provider | Network access to configured provider only |
| `git_commit` | Stage, commit, and push | Write access to task's assigned branch |
| `git_read` | Read files from repository | Read access to full repository |
| `file_write` | Write files to workspace | Write access to task's scoped workspace |
| `shell_exec` | Execute shell commands | Sandboxed: no network, restricted filesystem |
| `spawn_child` | Spawn child Uruks | Organizer-grade only; subject to quota |
| `task_complete` | Signal task completion | Always available; signaling only |

### The ReAct Loop

The Uruk does not follow a predetermined script. Instead, the AI model decides which capabilities to invoke, in what order, using the ReAct (Reasoning + Acting) pattern:

1. **Assemble prompt** from role identity, task definition, scoped context, conversation history, and tool definitions.
2. **Call AI provider** via the adapter trait.
3. **Dispatch tool calls** -- validate input against schema, execute capability, collect output.
4. **Append to working memory** -- record what was requested and what was returned.
5. **Persist checkpoint and report** -- durable state write, then quota accounting.
6. **Loop or terminate** -- if `task_complete` was invoked, or a termination condition was met (quota exhausted, stuck loop), stop. Otherwise, repeat with updated context.

Organizers constrain this loop with **structural templates**: a capability whitelist (which tools the Uruk may use), termination conditions (max steps, elapsed time, quota), and resource limits (per-step timeout, retry budget). Within these constraints, the AI has full autonomy.

For full details, see [ADR-0015: Capability Model](../ADR/0015-capability-model.md).

---

## 8. Task Trees and Quotas

Complex objectives are decomposed into task trees. An organizer Uruk spawns child tasks, each of which may be assigned to a different node and executed by a different Uruk. This is the mechanism that makes a "virtual company" more than a sequential pipeline.

### Tree Structure

Tasks form a tree via a PostgreSQL adjacency list. Each task carries a `parent_task_id` (nullable for roots) and a denormalized `root_task_id` that enables O(1) quota lookups without recursive queries. A `depth` field prevents runaway recursive spawning (default maximum: 2 levels deep).

### Spawn Protocol

Only organizer-grade Uruks may spawn children. The spawn request goes through the control plane, which validates:

1. The parent is organizer-grade.
2. The fencing token is current.
3. The root task's quota has capacity.
4. The depth limit is not exceeded.
5. The requested roles exist in the role registry.

Quota reservation is atomic via a single PostgreSQL `UPDATE ... WHERE` statement. Row-level locking serializes concurrent spawn requests against the same root task without application-level locks.

### Quota Dimensions

| Dimension | Enforcement Point | Behavior |
|-----------|-------------------|----------|
| **Uruk count** | Spawn time | Hard limit; spawn rejected if exceeded |
| **Token budget** | Step completion | Soft limit; running steps finish, no new token-consuming steps authorized |
| **Compute time** | Task completion | Soft limit; running tasks finish, no new spawns approved |
| **Depth** | Spawn time | Per-spawn; task at max depth cannot spawn children |

When quotas are exhausted, existing Uruks continue to completion (their partial results have value), but no new spawns are approved. The organizer must absorb remaining work into its own execution.

### Orphan Handling

When a parent Uruk crashes, children continue independently -- they are not automatically cancelled. On parent redistribution, the new parent discovers its children, collects completed results, and awaits running children. If the parent cannot be recovered, orphans escalate to the root task's dispatching organizer.

For full details, see [ADR-0016: Task Tree and Quotas](../ADR/0016-task-tree-and-quotas.md).

---

## 9. Human-Workflow Interaction

Fully autonomous agent workflows cover routine operations, but some scenarios demand human judgment. Orthanc defines four interaction patterns built on top of the existing task state machine, signal channel, and working memory.

### The Four Patterns

**Authorization requests.** When an agent attempts a restricted operation (e.g., merging to a protected branch), the system creates an `InteractionRequest` persisted in PostgreSQL. The task transitions to `Waiting` (with `WaitReason::HumanInteraction`) and the Uruk goes dormant -- no AI calls, no token consumption. When the human approves or rejects, the response is delivered via the Uruk's signal channel and the task resumes.

**Clarification requests.** When an agent encounters ambiguous requirements, it pauses execution and sends a structured set of questions with suggested options and their implications. The human's answers are incorporated into working memory, and the agent proceeds with the clarification in context.

**Review gates.** High-stakes deliverables (ADRs, specifications, critical code) can be routed through a human review gate before commit. The reviewer returns `APPROVE`, `MODIFY` (with structured feedback), or `REJECT`. On `MODIFY`, the agent incorporates feedback and resubmits -- a cycle bounded by a configurable maximum re-review count.

**Manual intervention.** Unlike the other three patterns (which flow from agent to human), intervention flows from human to agent. A human observing a workflow heading in the wrong direction injects corrective guidance via a directive. The guidance is placed at the end of the conversation history so the AI processes it before generating its next response.

### Routing and Escalation

The control plane routes interaction requests based on per-project authorization policies that define which operations require human interaction, who approves them, and what happens on timeout. Escalation chains ensure that no request is permanently stuck: if the initial approver does not respond within a configurable timeout, the request escalates to the next level. When all levels are exhausted, the request either expires or suspends pending manual resolution.

### Fencing and Crash Recovery

Every human response is validated against the task's current fencing token before delivery. If the task was redistributed while waiting, the control plane rebinds the pending interaction's fencing token to the new assignment, preserving valid human responses across redistribution.

For full details, see [ADR-0020: Human-Workflow Interaction](../ADR/0020-human-workflow-interaction.md).

---

## 10. Agent-Git Interaction

The git channel is the artifact delivery mechanism for all code-producing agent workflows. Agents interact with git repositories through dedicated capabilities that handle workspace provisioning, credential security, concurrent coordination, and merge authorization.

### Workspace Provisioning

Each Uruk receives an isolated git working directory via `git clone`. Executor Uruks use shallow clones (`--depth 1`) to minimize bandwidth; organizer Uruks use full clones for history access. Provisioning is lazy -- agents that never invoke git capabilities pay no cost.

### Credential Injection

Git credentials must reach the Uruk's git operations without appearing in AI working memory, process environment, logs, or checkpoint state. Orthanc uses a `GIT_ASKPASS` + Unix socket broker architecture: the node agent holds credentials in memory and serves them through a per-Uruk socket with owner-only permissions. The askpass helper connects to the socket and prints the token to stdout. The AI agent never sees credentials. SSH keys are loaded via `memfd_create` (anonymous in-memory file descriptors) and served through per-Uruk `ssh-agent` instances.

### Concurrent Commit Coordination

Multiple agents working on the same feature branch is the primary collaboration pattern. Three complementary mechanisms keep history consistent:

1. **FileScope partitioning** (preventive): the organizer assigns non-overlapping writable file globs to concurrent agents. Disjoint write sets prevent content conflicts.
2. **Fetch + rebase** (reactive): when a push fails because the remote has advanced, the agent fetches, rebases, and retries. With disjoint file scopes, the rebase always auto-resolves.
3. **Organizer escalation** (conflicting): when file scopes overlap and a rebase produces content conflicts, the system escalates to the parent organizer for resolution.

### Merge Coordination

Merges are serialized per target branch via a control-plane distributed lock. The Merge Master validates pre-merge checks (all tasks complete, no conflicts, source rebased on target), then executes the merge according to the project's configured strategy (fast-forward, merge commit, or squash). Merges to protected branches trigger an authorization request through the human-workflow interaction system.

### Provider Abstraction

The git capability interface abstracts the hosting provider. Switching from GitHub to GitLab requires only control-plane configuration changes (repository URLs, credential types). No agent logic, task definitions, or proto contracts change.

For full details, see [ADR-0021: Agent-Git Interaction](../ADR/0021-agent-git-interaction.md).

---

## 11. AI Provider Interaction

The Uruk communicates with AI providers through a layered pipeline that assembles prompts, manages multi-turn conversations, and handles context growth.

### Prompt Assembly

Before every AI call, the Uruk assembles a prompt from five components:

1. **System message** -- role identity, behavioral constraints, completion instructions. Constant throughout the task.
2. **Task definition** -- the organizer's order, included verbatim.
3. **Scoped context documents** -- files and spec excerpts appropriate to the agent's grade.
4. **Conversation history** -- prior turns reconstructed from working memory entries.
5. **Tool definitions** -- capability definitions filtered by the Uruk's whitelist.

All content uses a provider-agnostic `ConversationMessage` format. The AI provider adapter translates to and from each provider's wire format. This enables cross-provider task resumption: a task started on Claude can be resumed on GPT without data migration.

### Completion Signaling

Task completion is signaled exclusively by the AI invoking the `task_complete` tool -- a built-in capability that is always available regardless of the whitelist. Text-only AI responses are treated as intermediate reasoning, not completion. This removes ambiguity: the `task_complete` tool call is unambiguous and carries structured metadata (summary, artifacts, status, blockers).

### Context Summarization

When accumulated working memory exceeds the AI provider's context window, the Uruk triggers incremental summarization. Entries eligible for summarization are ranked by type priority: decisions and errors are retained longest (they are the most consequential), while status updates and sent prompts are summarized first. A dedicated AI call condenses older entries into a summary that preserves decisions, errors, key results, and logical progression. The original entries remain in persistent storage for audit; only the prompt is modified.

Each summarization round builds on the previous summary rather than re-processing all original entries, keeping the cost linear rather than quadratic. If the summarization AI call fails, the Uruk falls back to deterministic truncation: retain task definition, recent entries, all decisions, and all errors; drop everything else.

### Guardrails

- **Token quota enforcement**: cumulative token usage across all AI calls is tracked. When the quota is exhausted, the conversation terminates.
- **Stuck loop detection**: if the last 3 consecutive invalid tool calls are identical (same capability, same arguments), the conversation terminates.
- **Schema validation**: every tool call is validated against the capability's input schema before dispatch.
- **Per-step timeout**: each AI call respects a configurable timeout with exponential backoff on transient failure.

For full details, see [ADR-0019: Uruk-AI Interaction](../ADR/0019-uruk-ai-interaction.md).

---

## Related Documents

- [Architecture Overview](00-overview.md) -- high-level system architecture and component responsibilities.
- [Design Philosophy](02-design-philosophy.md) -- the principles and trade-offs that shaped these decisions.
