# Implementation Plan: Uruk–AI Agent Interaction

**Branch**: `006-uruk-ai-interaction` | **Date**: 2026-02-11 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/006-uruk-ai-interaction/spec.md`

## Summary

This feature defines how an Uruk interacts with an AI agent during task execution: how the prompt is assembled from scoped context, working memory, and tool definitions; how the multi-turn ReAct (Reasoning + Acting) conversation loop operates; and how context is summarized when working memory grows beyond the AI provider's context window. The deliverable is an ADR documenting the Uruk–AI interaction model, including the conversation lifecycle, prompt assembly pipeline, `task_complete` tool for explicit completion signaling, and incremental summarization strategy.

## Technical Context

**Language/Version**: Rust (stable) for node agents (ADR-0002); Scala 3.5+/JVM 21 for control-plane side (ADR-0002)
**Primary Dependencies**: Tokio (async runtime), tonic/prost (gRPC), reqwest (HTTP/AI calls), serde/serde_json (JSON handling) on Rust side; Pekko Cluster, ScalaPB, sttp on Scala side (ADR-0002/0006/0009)
**Storage**: PostgreSQL (control plane — working memory entries, checkpoints, quota ledger via ADR-0005/0014)
**Testing**: cargo test (Rust unit/integration), contract tests for proto boundaries
**Target Platform**: Linux server (node agents), JVM 21 (control plane)
**Project Type**: Distributed system — Rust node agents + Scala control plane
**Performance Goals**: Prompt assembly <100ms; summarization call latency dominated by AI provider response time (seconds); sub-linear resource growth at 50 concurrent Uruks per node (SC-002 from 003-uruk-data-plane)
**Constraints**: Context budget = provider context window × 0.7; working memory is append-only and centralized; Uruks are stateless between tasks
**Scale/Scope**: 50 concurrent Uruks per node; tasks with up to 50+ conversation turns; working memory potentially exceeding 100K tokens

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Pre-Design Assessment | Post-Design Assessment |
|-----------|----------------------|----------------------|
| **I. Incremental Complexity** | PASS — Feature is self-contained: defines the AI interaction layer between the existing Uruk execution engine (ADR-0013) and AI provider adapter (ADR-0009). No dependency on unimplemented features. | PASS — ADR is the deliverable. No new abstractions beyond what's needed: prompt assembler, conversation manager, context summarizer. The `task_complete` tool is a single capability added to the existing registry. |
| **II. Contract-First Design** | PASS — Extends existing proto contracts (uruk_task.proto, uruk_execution.proto) with new messages for AI interaction. All boundaries are pre-defined. | PASS — New proto messages (`SummarizationConfig`, `ConversationConfig`, `ConversationTurnReport`) extend existing contracts. `task_complete` is a registered capability with defined input/output schemas. `ConversationMessage` is a runtime structure (data-model.md), not a proto message. |
| **III. Security by Default** | PASS — AI credentials handled via CapabilityContext (ADR-0015, never persisted). Tool whitelist enforcement prevents unauthorized capability invocation. Schema validation on all tool-call arguments. | PASS — No new attack surface. Working memory stores provider-agnostic content (no raw API keys). Summarization uses the same credential injection path as regular AI calls. |
| **IV. Technology Agnosticism** | PASS — Working memory is provider-agnostic (FR-014). Prompt assembly translates to provider-specific format via adapter trait (ADR-0009). Provider change during task resumption is supported. | PASS — `ConversationMessage` stores logical content (role, content, tool calls) without provider-specific wire format. The adapter trait handles translation to Claude/GPT/Gemini formats. |
| **V. Distributed Resilience** | PASS — Conversation history reconstructed from checkpointed working memory. Any Uruk on any node can resume a task with full context continuity (FR-015). | PASS — Summarization entries are persisted in working memory like any other entry. On crash recovery, the resumed Uruk has the summary and can continue without re-summarizing. |

## Project Structure

### Documentation (this feature)

```text
specs/006-uruk-ai-interaction/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   ├── README.md
│   └── uruk_ai_interaction.proto
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
# No source code changes in this feature — deliverable is ADR + contracts.
# Implementation will follow in a subsequent feature branch.
```

**Structure Decision**: This feature produces an ADR (in `docs/ADR/`) and contract extensions (in `specs/006-uruk-ai-interaction/contracts/`). No source code is written — the ADR and contracts are the deliverables, consistent with the project's research-first approach for architectural decisions (per MEMORY.md: "For exploratory/research features, ADRs are better deliverables than PoC skeletons").

## Complexity Tracking

No constitution violations to justify. The feature stays within the boundaries of existing abstractions (capability trait, adapter trait, working memory model).
