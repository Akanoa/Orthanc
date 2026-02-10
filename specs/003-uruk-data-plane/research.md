# Research: Uruk Data-Plane Architecture

**Feature Branch**: `003-uruk-data-plane`
**Date**: 2026-02-10
**Status**: Complete — all unknowns resolved

## Overview

This research supports ADRs 0013–0016 covering the Uruk data-plane architecture. Four topics were investigated: async execution model, step-based checkpointing, pluggable capability model, and task tree with quota enforcement.

**Cross-cutting principle**: The Rust node agent (Uruk runtime) is a **stateless execution engine**; all durable state, coordination, and enforcement live in the centralized control plane (Scala/Pekko + PostgreSQL). This aligns with ADR-0001's hybrid architecture and Constitution Principle V.

---

## Topic 1: Async Task Execution Model

### Decision
Channel-driven actor-like pattern with `tokio::spawn`, `mpsc` signal channels, `CancellationToken` hierarchy, and `Semaphore`-bounded concurrency.

### Rationale
Each Uruk is a long-lived Tokio task that owns an `mpsc::Receiver<UrukSignal>` and loops in a `tokio::select!` over: the signal channel, the current capability step's async work, and a `CancellationToken::cancelled()` future. This is the "actors with Tokio" pattern (Alice Ryhl) adapted for the Uruk lifecycle.

Key design choices:
- **`CancellationToken` hierarchy** (tokio-util): Parent/child token trees map to the task tree. Cancelling a parent Uruk propagates to children, but child failure does not cancel the parent. The node agent holds a root token; each Uruk gets a child token.
- **`Semaphore`-bounded concurrency**: Before spawning a new Uruk, the node agent acquires a permit from a `Semaphore` initialized to the node's max concurrent Uruk count. Permits are automatically released on task drop (crash recovery).
- **`TaskTracker` for shutdown**: The node agent waits for all spawned Uruks to checkpoint and exit before completing shutdown.
- **Signal-driven wake-up**: The `UrukSignal` enum carries events: `ChildCompleted`, `Cancel`, `Pause`, `Resume`, `ProviderResponse`. The `select!` loop multiplexes between the current step and incoming signals.

### Alternatives Considered
| Alternative | Verdict | Reason |
|---|---|---|
| Actix actors | Rejected | Own runtime on top of Tokio. Supervision model (restart locally) contradicts redistribution model (send to different node) |
| Ractor / Kameo / Coerce | Rejected | Adds framework dependency for ~50 lines of channel code. Premature abstraction (Principle I) |
| Bare OS threads + crossbeam | Rejected | AI calls are I/O-bound. Blocking threads limits concurrency to thread count. Tokio cooperative scheduling essential |

### Key References
- Alice Ryhl: "Actors with Tokio" — canonical pattern
- tokio-util: `CancellationToken`, `TaskTracker`
- Tokio: `Semaphore`, `select!`
- Quickwit actor framework: priority mailboxes (future consideration)

---

## Topic 2: Step-Based Checkpointing with Centralized Storage

### Decision
Transactional append-only checkpoint writes to centralized PostgreSQL via gRPC to the control plane, with CRC32 integrity checks and stateless Uruk resume.

### Rationale
Each completed capability step triggers a single gRPC `PersistCheckpoint` call to the control plane, which transactionally writes the step output + working memory entry + checkpoint metadata to PostgreSQL.

Key design choices:
- **Append-only working memory in PostgreSQL**: INSERT-only tables with excellent write throughput. No UPDATE/DELETE — simplifies consistency and enables trivial audit.
- **gRPC to control plane (not direct PostgreSQL)**: Uruks don't access PostgreSQL directly. The control plane mediates all writes, enforcing fencing token validation, quota accounting, and audit logging.
- **CRC32 checksums** (via `crc32fast` crate): Sufficient for accidental corruption detection. Cryptographic integrity already covered by authenticated gRPC/TLS (ADR-0006).
- **Fencing token enforcement at storage layer**: The PostgreSQL UPDATE includes `WHERE fencing_token = $current`, ensuring stale Uruks cannot commit checkpoints. This is Kleppmann's fencing pattern.
- **Resume pattern**: Control plane loads latest checkpoint + all working memory entries and delivers them in the `AssignTask` gRPC message. New Uruk reconstructs state and continues from `step_sequence + 1`. Uruk never reads from PostgreSQL directly.
- **Large blob handling**: Responses exceeding a threshold are stored in centralized object store with a `blob_ref` in the working memory entry.

### Alternatives Considered
| Alternative | Verdict | Reason |
|---|---|---|
| Local WAL + async replication | Rejected | Introduces node-local state, violating "any node can resume any task." Unreplicated WAL tail lost on crash |
| Full event sourcing | Rejected for checkpoints | We never replay from beginning — always resume from last checkpoint. Working memory is naturally append-only (event-sourcing-like writes) but recovery is point-in-time |
| SQLx direct from Rust | Rejected | Bypasses control plane mediation. Violates ADR-0006 (all node-to-CP via gRPC) |
| Redis for hot checkpoints | Deferred | Not needed — one write per step (seconds between steps). Revisit if metrics show bottleneck |

### Key References
- Martin Kleppmann: "How to do distributed locking" — fencing token theory
- LangGraph Checkpointing: validates step-based PostgreSQL pattern at scale
- PostgreSQL `SKIP LOCKED`: complementary for initial task dispatch

---

## Topic 3: Pluggable Capability / Tool Model

### Decision
Async trait-based capability registry with `HashMap<String, Box<dyn Capability>>`, JSON Schema input/output contracts, and AI-driven dynamic composition within structural templates.

### Rationale
The `Capability` trait aligns with the universal AI tool-calling pattern (Claude `tool_use`, OpenAI function calling, Rig `Tool` trait, LangChain tools): name, description, input schema, execute function.

Key design choices:
- **`#[async_trait] Capability` trait**: `name()`, `description()`, `input_schema()`, `output_schema()`, `execute()`. Using `async_trait` macro for `dyn`-compatibility until Rust stabilizes `dyn`-compatible async traits.
- **`serde_json::Value` for I/O**: Enables heterogeneous capabilities in a single registry. Each implementation internally deserializes to its own strong types.
- **`CapabilityContext`**: Provides shared services to all capabilities: working memory handle, scoped file system access, credential injection, trace span context.
- **AI-driven composition (ReAct loop)**: The Uruk's execution loop prepares a prompt with task definition, working memory, and `tool_definitions()` from the registry. The AI responds with tool calls. The Uruk dispatches, appends output to working memory, loops. The structural template constrains which capabilities are available and sets termination conditions.
- **Registry-as-tool-list**: `registry.tool_definitions()` directly produces the tool list for AI prompts. Adding a new capability automatically exposes it as a tool.

### Alternatives Considered
| Alternative | Verdict | Reason |
|---|---|---|
| Fixed enum of operations | Rejected | Violates FR-007 (new capabilities without modifying engine). Every new capability requires recompilation |
| Scripting/DSL (Rhai, Lua) | Rejected for MVP | Adds complexity and security surface. A `ScriptCapability` can be added as one capability later |
| `inventory` crate for static registration | Deferred | Elegant for cross-crate plugins but overkill for 5-10 initial capabilities. Adopt when ecosystem grows |
| Generic `Capability<I, O>` trait | Rejected | Prevents heterogeneous storage in a single registry |

### Key References
- Rig: Rust AI Agent Framework — `Tool` trait pattern
- Claude Tool Use API — name/description/input_schema pattern
- `schemars` crate: derive JSON Schema from Rust types
- `async-trait` crate: dyn-compatible async trait methods

---

## Topic 4: Task Tree with Quota Enforcement

### Decision
Centralized task tree in PostgreSQL with `parent_task_id` adjacency, quota tracked via materialized aggregates on the tree root, fencing tokens via PostgreSQL sequences, and orphan adoption on parent failure.

### Rationale
The control plane maintains the task tree as rows in a `tasks` table with a nullable `parent_task_id` foreign key. A denormalized `root_task_id` column enables O(1) quota lookups.

Key design choices:
- **Adjacency list with `root_task_id` denormalization**: Avoids recursive CTEs for quota checks. Every child knows its root task directly.
- **Atomic quota enforcement**: `UPDATE task_quotas SET consumed_uruks = consumed_uruks + 1 WHERE root_task_id = $1 AND consumed_uruks < max_uruks AND $depth < max_depth`. Concurrent spawn requests are serialized by PostgreSQL row-level locking. No application-level locks needed.
- **Fencing tokens via PostgreSQL `BIGSERIAL`**: Strictly monotonic, gap-free, crash-safe. Reassignment generates a new token via `nextval()`. All checkpoint writes validated against the current token.
- **`SKIP LOCKED` for task dispatch**: Complementary to fencing tokens. Prevents double-assignment at dispatch time, while fencing tokens protect against delayed/stale operations.
- **Orphan handling**: "Let children finish, adopt on recovery." Running children continue. If parent recovers, it discovers children via the task tree. If parent is not recovered, orphaned children escalate to root dispatching organizer.
- **State machine validation**: Enforced in application code (Scala) before database UPDATE, with database CHECK constraint as safety net.

### Alternatives Considered
| Alternative | Verdict | Reason |
|---|---|---|
| Flat task queue with priority | Rejected | No parent-child relationships, no quota aggregation across related tasks, no fan-out/fan-in support |
| Centralized scheduler (all decisions) | Rejected | Bottleneck — routing all AI reasoning through one point. Hybrid model distributes decision-making |
| Redis for quota counters | Rejected | Quota data must be durable (lost counter = over-quota spawning). PostgreSQL transactional UPDATE is sufficient |
| Temporal workflow engine | Not adopted | Would duplicate orchestration infrastructure alongside Pekko Cluster. Patterns inform design without the dependency |

### Key References
- Martin Kleppmann: fencing token theory
- PostgreSQL `SKIP LOCKED`: non-blocking task dispatch
- Temporal: task queues and child workflows (pattern reference, not dependency)

---

## ADR Mapping

| Research Topic | Target ADR | Scope |
|---|---|---|
| Topic 1: Async Execution Model | ADR-0013: Uruk Execution Model | Uruk lifecycle, async execution, signal-driven wake-up, concurrency bounding, graceful shutdown |
| Topic 2: Step-Based Checkpointing | ADR-0014: Task State and Working Memory | Task state machine, working memory structure, step-based checkpointing, redistribution, fencing tokens |
| Topic 3: Pluggable Capabilities | ADR-0015: Capability Model | Capability trait, registry, AI-driven composition (ReAct loop), structural templates |
| Topic 4: Task Tree and Quotas | ADR-0016: Task Tree and Quotas | Spawn requests, task trees, quota enforcement, orphan handling, depth limits |

## Planned Future Optimizations (not in scope)

- **Numeric metrics pipeline** (counters, histograms, dashboards) — when project maturity justifies operational dependency
- **Local read cache** on nodes — if centralized-only storage shows performance issues
- **`inventory` crate** for decentralized capability registration — when capability ecosystem grows
- **Rhai scripting capability** — if runtime-defined capabilities become needed
- **Redis quota cache** — if spawn request frequency creates a PostgreSQL bottleneck
