# Quickstart: Uruk–AI Agent Interaction

**Feature Branch**: `006-uruk-ai-interaction`
**Date**: 2026-02-11

## What This Feature Does

Defines how an Uruk (the execution worker on a node agent) interacts with an AI provider to execute tasks. Three core concerns:

1. **Prompt Assembly** — How the Uruk builds a prompt from role identity, task definition, scoped context, conversation history, and tool definitions.
2. **ReAct Loop** — How the Uruk manages the multi-turn conversation: send prompt → receive tool calls → dispatch capabilities → feed results back → repeat until `task_complete` is invoked.
3. **Context Summarization** — How the Uruk handles working memory that exceeds the AI provider's context window, using priority-ranked incremental summarization.

## Key Design Decisions

| Decision | Choice | Rationale |
|----------|--------|-----------|
| Completion signal | `task_complete` tool (explicit) | Removes ambiguity — text-only responses continue the conversation |
| Tool call execution | Sequential (one at a time) | Parallelism at task-tree level (multiple Uruks), not within a single Uruk |
| Max conversation turns | No fixed limit | Token quota, stuck loop detection, and organizer cancellation are sufficient guardrails |
| Summarization provider | Primary provider (configurable override) | Correct by default, cost-optimizable when needed |
| Working memory format | Provider-agnostic | Enables cross-provider task resumption |
| Summarization strategy | Incremental (summary + delta) | Prevents progressive information loss and avoids quadratic cost |

## Architecture Overview

```
┌──────────────────────────────────────────────────────────────┐
│                    Uruk (Tokio task)                          │
│                                                              │
│  ┌──────────────┐    ┌────────────────┐    ┌──────────────┐ │
│  │ Prompt       │───►│ AI Provider    │───►│ Response     │ │
│  │ Assembler    │    │ Adapter        │    │ Processor    │ │
│  │              │    │ (ADR-0009)     │    │              │ │
│  │ - system msg │    │ - complete()   │    │ - classify   │ │
│  │ - task def   │    │ - stream()     │    │ - validate   │ │
│  │ - context    │    └────────────────┘    │ - dispatch   │ │
│  │ - history    │                          └──────┬───────┘ │
│  │ - tools      │                                 │         │
│  └──────┬───────┘                                 │         │
│         │                                         │         │
│         │ triggers if over budget                  │         │
│         ▼                                         ▼         │
│  ┌──────────────┐                     ┌──────────────────┐  │
│  │ Context      │                     │ Capability       │  │
│  │ Summarizer   │                     │ Registry         │  │
│  │              │                     │ (ADR-0015)       │  │
│  │ - budget     │                     │ - ai_complete    │  │
│  │ - priority   │                     │ - git_commit     │  │
│  │ - incremental│                     │ - file_write     │  │
│  └──────────────┘                     │ - shell_exec     │  │
│                                       │ - task_complete  │  │
│                                       └──────────────────┘  │
│                                                              │
│  Working Memory (append-only, persisted via ADR-0014)        │
│  ┌───┬───┬───┬───┬───┬───┬───┬───┬───┐                      │
│  │P  │AR │TC │TR │AR │TC │TR │AR │TC │  ← conversation     │
│  │   │   │   │   │   │   │   │   │✓  │    (✓ = task_complete)│
│  └───┴───┴───┴───┴───┴───┴───┴───┴───┘                      │
│   P=prompt AR=ai_response TC=tool_call TR=tool_result        │
└──────────────────────────────────────────────────────────────┘
```

## Conversation Lifecycle

```
Uruk spawned with task
        │
        ▼
   Assemble first prompt
   (system + task def + context + tools)
        │
        ▼
   ┌─── Send to AI provider ◄──────────────────┐
   │         │                                  │
   │         ▼                                  │
   │    Receive response                        │
   │         │                                  │
   │    ┌────┴─────────┬───────────────┐        │
   │    ▼              ▼               ▼        │
   │  Tool calls    Text only      Error/empty  │
   │    │              │               │        │
   │    │              │          Retry (backoff)│
   │    │              │               │        │
   │    │         Record in WM    Retries left? │
   │    │         Continue loop    ├─ Yes ──────┘
   │    │              │           └─ No: FAIL STEP
   │    │              │              (exit loop)
   │    ▼              │                        │
   │    │              └────────────────────────┘
   │  For each tool call (sequential):
   │    │
   │    ├── task_complete? → Record result, EXIT LOOP ──► Task completed
   │    │
   │    ├── Validate schema + whitelist
   │    │     │
   │    │     ├── Invalid → Return error to AI
   │    │     │              (stuck loop check)
   │    │     │
   │    │     └── Valid → Dispatch capability
   │    │                   │
   │    │              Record tool_call + tool_result in WM
   │    │              Checkpoint
   │    │
   │    └── Next tool call
   │
   │  All tool results collected
   │  Check: token quota exceeded? → EXIT LOOP (quota exhausted)
   │  Check: stuck loop detected?  → EXIT LOOP (stuck loop)
   │  Check: cancellation signal?  → Checkpoint, EXIT LOOP
   │
   │  Context budget check:
   │    Over budget? → Summarize older entries
   │
   └── Assemble next prompt (history + results + tools)
```

## Files in This Feature

| File | Description |
|------|-------------|
| `spec.md` | Feature specification with user stories, requirements, and success criteria |
| `plan.md` | Implementation plan with technical context and constitution check |
| `research.md` | Research decisions: provider-agnostic format, ReAct integration, task_complete design, summarization strategy |
| `data-model.md` | Runtime structures: ConversationMessage, ToolCallRecord, SummarizationConfig, StuckLoopTracker, TaskCompleteResult |
| `contracts/uruk_ai_interaction.proto` | Proto extensions: SummarizationConfig, ConversationConfig, ConversationTurnReport, new event types |
| `tasks.md` | 29 tasks across 7 phases for writing ADR-0019 |
| `quickstart.md` | This file |
| `../../docs/ADR/0019-uruk-ai-interaction.md` | **ADR-0019** — The deliverable: architecture decision record covering prompt assembly, ReAct loop, and context summarization |

## Dependencies

| Dependency | Feature | Status |
|------------|---------|--------|
| Uruk execution model | 003-uruk-data-plane (ADR-0013) | Accepted |
| Task state & working memory | 003-uruk-data-plane (ADR-0014) | Accepted |
| Capability model | 003-uruk-data-plane (ADR-0015) | Accepted |
| AI provider adapter trait | ADR-0009 | Accepted |
| Agent role scoped context | ADR-0011 | Accepted |
| Node-to-control-plane comms | 005-node-comms (ADR-0018) | Accepted |
