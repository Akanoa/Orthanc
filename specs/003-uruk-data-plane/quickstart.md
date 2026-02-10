# Quickstart: Uruk Data-Plane Architecture

**Feature Branch**: `003-uruk-data-plane`
**Date**: 2026-02-10

## What This Feature Covers

This feature defines the **data-plane architecture** for Orthanc — how node agents execute AI-driven tasks. The control plane (Scala/Pekko) was covered in ADRs 0001–0012. This feature extends the architecture with:

- **Uruks**: Worker processes on Rust node agents that execute tasks asynchronously
- **Working memory**: Append-only context that accumulates during multi-step AI tasks
- **Step-based checkpointing**: Crash recovery via redistribution to any available node
- **Pluggable capabilities**: Extensible operation types (AI calls, git, file I/O, etc.)
- **Task trees with quotas**: Parent-child Uruk spawning with resource budget enforcement

## Reading Order

### 1. Specification (start here)
**[spec.md](spec.md)** — The feature requirements: 7 user stories, 28 functional requirements, 10 success criteria, edge cases, security considerations, and failure modes. Read the **Clarifications** section for key design decisions made during review.

### 2. Research
**[research.md](research.md)** — Technical investigation of 4 architecture topics. Each topic includes a decision, rationale, alternatives considered, and key references. Covers:
- Async execution model (Tokio patterns)
- Checkpointing strategy (PostgreSQL via gRPC)
- Capability/tool model (trait-based registry)
- Task tree and quota enforcement (PostgreSQL adjacency + fencing tokens)

### 3. Data Model
**[data-model.md](data-model.md)** — Entity definitions, field descriptions, relationships, state machine diagram, validation rules, and context windowing rules. Key entities: Task, TaskQuota, Checkpoint, WorkingMemoryEntry, Capability, SpawnRequest.

### 4. Contracts
**[contracts/](contracts/)** — Protobuf schemas defining the gRPC interfaces:
- `uruk_task.proto` — Task assignment, checkpoint persistence, cancellation
- `uruk_execution.proto` — Spawn requests, step completion reporting, quota queries
- `uruk_observability.proto` — Heartbeat, lifecycle events, fleet status, trace context

### 5. Implementation Plan
**[plan.md](plan.md)** — Technical context, constitution compliance check, project structure, and ADR mapping.

### 6. Architecture Decision Records
**[docs/ADR/](../../docs/ADR/)** — The deliverables of this feature:
- `0013-uruk-execution-model.md` — Async runtime, concurrency, signal-driven wake-up
- `0014-task-state-and-working-memory.md` — State machine, checkpointing, redistribution
- `0015-capability-model.md` — Pluggable trait, registry, ReAct loop
- `0016-task-tree-and-quotas.md` — Task trees, spawn protocol, quota enforcement

### 7. Finalized Contracts
**[proto/orthanc/uruk/v1/](../../proto/orthanc/uruk/v1/)** — Production-location Protobuf contracts (copied from `contracts/` after all analysis passes).

## Target ADRs

This feature produces 4 Architecture Decision Records:

| ADR | Title | File | Key Decision |
|-----|-------|------|-------------|
| **0013** | Uruk Execution Model | [0013](../../docs/ADR/0013-uruk-execution-model.md) | Channel-driven actors with CancellationToken hierarchy, Semaphore-bounded concurrency, signal-driven wake-up |
| **0014** | Task State and Working Memory | [0014](../../docs/ADR/0014-task-state-and-working-memory.md) | 8-state lifecycle, append-only working memory, step-based checkpointing, redistribution (not rewind), fencing tokens |
| **0015** | Capability Model | [0015](../../docs/ADR/0015-capability-model.md) | Async trait-based registry, JSON Schema contracts, AI-driven ReAct loop composition within structural templates |
| **0016** | Task Tree and Quotas | [0016](../../docs/ADR/0016-task-tree-and-quotas.md) | Hybrid spawning (organizer Uruks request children), PostgreSQL adjacency tree, atomic quota enforcement, orphan handling |

## Key Design Principles

1. **Uruks are stateless** — All durable state lives in the centralized control plane (PostgreSQL). Any node can resume any task.
2. **Redistribution, not rewind** — Failed tasks are handed to a new Uruk on any node, not restarted on the same one.
3. **Hybrid workflow** — Organizers provide structural templates; AI agents decide step-by-step execution dynamically.
4. **Quotas prevent runaway** — Every task tree has resource budgets (max Uruks, token budget, compute time) enforced by the control plane.
5. **Capabilities are tools** — The capability registry maps directly to AI tool-calling (Claude `tool_use`, OpenAI functions). Adding a capability = adding a tool.

## How This Connects to Existing Architecture

```
┌──────────────────────────────────────────────────────┐
│                  Control Plane (Scala/Pekko)          │
│  ADR 0001-0012: Cluster, roles, channels, auth       │
│                                                      │
│  NEW: Task tree (PostgreSQL), quota enforcement,     │
│       checkpoint storage, spawn request validation    │
└────────────────┬─────────────────────────────────────┘
                 │ gRPC (ADR-0003/0006)
                 │ + NEW contracts (uruk_*.proto)
                 │
┌────────────────▼─────────────────────────────────────┐
│                  Node Agent (Rust/Tokio)              │
│  ADR 0001-0002: Static binary, zero dependencies     │
│                                                      │
│  NEW: Uruk runtime (ADR-0013), working memory        │
│       (ADR-0014), capability registry (ADR-0015),    │
│       spawn requests (ADR-0016)                      │
└──────────────────────────────────────────────────────┘
```

## Glossary

| Term | Definition |
|------|-----------|
| **Uruk** | A worker process on a node agent that executes a single task. Named to avoid confusion with "AI agent" (the role) |
| **Working Memory** | Append-only context log attached to a task. Accumulates prompts, AI responses, artifacts, decisions |
| **Checkpoint** | Snapshot of task state persisted after every capability step. Enables crash recovery via redistribution |
| **Capability** | A pluggable operation type (AI call, git commit, file I/O, etc.) with input/output contracts |
| **Task Tree** | Parent-child hierarchy of tasks when organizer Uruks spawn child Uruks |
| **Task Quota** | Resource budget (max Uruks, tokens, compute time) attached to a task tree root |
| **Fencing Token** | Monotonically increasing token (PostgreSQL BIGSERIAL) ensuring only one Uruk can commit results for a task |
| **Step** | A single capability invocation within an Uruk's execution. Each step produces a checkpoint and working memory entries. Identified by `step_sequence` (uint64, monotonically increasing per task) |
| **Structural Template** | High-level team composition provided by organizer (e.g., "1 analyst, 2 developers") |
| **ReAct Loop** | Reasoning + Acting cycle where AI decides next capability to invoke based on working memory |
| **Context Windowing** | Strategy for selecting which working memory entries to include in AI prompts when the full log exceeds the provider's context window |

## Success Criteria Traceability

Each success criterion (SC-001 through SC-010) maps to the ADR
design decisions that enable meeting it:

| SC | Description | Supporting ADR(s) | Key Design Decision |
|----|-------------|-------------------|---------------------|
| SC-001 | Task pickup within 5s | ADR-0013 | Semaphore-bounded admission with O(1) permit check; Uruk spawn via `tokio::spawn` is sub-millisecond |
| SC-002 | 50 concurrent tasks, sub-linear growth | ADR-0013 | Cooperative async scheduling (Tokio); suspended Uruks consume only heap state, not OS threads; `Semaphore` caps concurrency at `NodeResourceEnvelope.max_uruks` |
| SC-003 | Crash recovery within 10s | ADR-0014 | Heartbeat-based failure detection → redistribution from last checkpoint via `AssignTaskRequest.resume_state`; new Uruk resumes from `last_step_sequence + 1` |
| SC-004 | Checkpoint after every step, at most 1 step lost | ADR-0014 | `PersistCheckpoint` RPC after every completed capability step; transactional PostgreSQL write (entry + checkpoint + task update); CRC32 integrity validation |
| SC-005 | 99% accurate state transition audit | ADR-0014 | Two-level validation (application state machine check + database CHECK constraint); append-only working memory as audit log; `UrukEvent` structured log entries (FR-026) |
| SC-006 | New capabilities without engine changes | ADR-0015 | `#[async_trait] Capability` trait + `CapabilityRegistry` with `HashMap<String, Box<dyn Capability>>`; adding a capability = one struct + one `register()` call |
| SC-007 | Fleet status query within 2s | ADR-0013 | `GetFleetStatus` RPC aggregates `UrukState` from heartbeats; `SubscribeFleetStatus` streams real-time updates; eventually-consistent state acceptable |
| SC-008 | Split-brain resolved, zero corruption | ADR-0014 | PostgreSQL BIGSERIAL fencing tokens; every `PersistCheckpoint` validated against current token; `RevokeAssignment` RPC invalidates stale tokens; rejected writes return `PERMISSION_DENIED` |
| SC-009 | Spawn with quota enforcement | ADR-0016 | Atomic `UPDATE task_quotas ... WHERE consumed + N <= max`; PostgreSQL row-level locking serializes concurrent spawns; grade check (organizer-only) |
| SC-010 | Full tree observability | ADR-0016 | `root_task_id` denormalization enables O(1) tree queries; `GetFleetStatus` with `root_task_filter`; spawn events (REQUESTED/APPROVED/REJECTED) via `ReportEvent` |
