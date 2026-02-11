# Quickstart: Human-Workflow Interaction

**Feature Branch**: `007-human-workflow-interaction`
**Date**: 2026-02-11

## What This Feature Does

Defines the protocols for human-in-the-loop interactions within Orthanc's automated agent workflows. Four interaction patterns:

1. **Authorization Gates** — Agents request human approval before restricted operations (merges to protected branches, configuration changes). The task pauses until a human approves or rejects.
2. **Clarification Requests** — Agents ask structured questions with suggested options when facing ambiguity. The human's answers become part of the task's working memory.
3. **Review Gates** — Humans review significant deliverables (ADRs, specs, critical code) before the agent commits them. Supports approve/modify/reject with structured feedback.
4. **Intervention** — Humans send corrective guidance to running workflows that go off track. Reuses the existing directive mechanism.

## Key Design Decisions

| Decision | Choice | Rationale |
|----------|--------|-----------|
| Task state for waiting | Reuse `TASK_STATUS_WAITING` + `WaitReason` enum | Avoids adding a 9th task state; functionally identical to waiting-for-child |
| Escalation ownership | Control plane (not Uruk) | Uruk is paused and should not consume resources; control plane survives node failures |
| Interaction lifecycle | 5-state: Pending → Acknowledged → Resolved / Escalated → Expired | Acknowledged enables responsiveness tracking; Escalated is transitional |
| Intervention mechanism | New `DIRECTIVE_HUMAN_INTERVENTION` directive type | Reuses existing directive delivery pipeline; no new services needed |
| Fencing token validation | On every response application | Prevents stale approvals from being applied after task reassignment |
| Review re-review limit | Configurable max (default: 3) | Prevents infinite modify loops |
| Proto package | New `orthanc.interaction.v1` | First domain outside Uruk execution; keeps interaction concerns separate |

## Architecture Overview

```
┌─────────────────────────────────────────────────────────────────┐
│                     Control Plane (Scala/Pekko)                 │
│                                                                 │
│  ┌──────────────────┐    ┌─────────────────┐    ┌───────────┐  │
│  │ InteractionService│    │ Authorization   │    │ Escalation│  │
│  │ (gRPC + REST)    │    │ Policy Engine   │    │ Scheduler │  │
│  │                  │    │                 │    │           │  │
│  │ - RequestInteract│    │ - rule matching │    │ - timeout │  │
│  │ - DeliverResponse│    │ - approver      │    │   scan    │  │
│  │ - Acknowledge    │    │   resolution    │    │ - level   │  │
│  │ - Resolve        │    │ - policy CRUD   │    │   advance │  │
│  └────────┬─────────┘    └────────┬────────┘    └─────┬─────┘  │
│           │                       │                    │        │
│           ▼                       ▼                    ▼        │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │              PostgreSQL (InteractionRequest,             │    │
│  │              AuthorizationPolicy, EscalationChain,       │    │
│  │              InteractionAuditEntry)                      │    │
│  └─────────────────────────────────────────────────────────┘    │
└───────────────┬─────────────────────────┬───────────────────────┘
                │ gRPC                    │ REST API
                ▼                         ▼
┌───────────────────────┐    ┌────────────────────────┐
│   Node Agent (Rust)   │    │   Human Client (UI)    │
│                       │    │                        │
│  ┌─────────────────┐  │    │  - View pending        │
│  │  Uruk            │  │    │    requests            │
│  │  - select! loop  │  │    │  - Acknowledge         │
│  │  - checkpoint    │  │    │  - Approve/reject      │
│  │  - WAITING state │  │    │  - Submit answers      │
│  │  - resume on     │  │    │  - Review deliverables │
│  │    signal        │  │    │  - Send intervention   │
│  └─────────────────┘  │    └────────────────────────┘
└───────────────────────┘
```

## Interaction Request Lifecycle

```
                    ┌──────────┐
                    │ PENDING  │◄────────────────────┐
                    └────┬─────┘                     │
                         │                           │
          ┌──────────────┼──────────────┐            │
          ▼              ▼              ▼            │
 ┌──────────────┐ ┌─────────────┐ ┌──────────┐     │
 │ ACKNOWLEDGED │ │  ESCALATED  │ │ EXPIRED  │     │
 └──────┬───────┘ └──────┬──────┘ │(terminal)│     │
        │                │        └──────────┘     │
   ┌────┼────┐           │                         │
   ▼    ▼    ▼           ▼                         │
 RES  ESC  EXP        PENDING ─────────────────────┘
                      (new level)

 RES = RESOLVED (terminal)
 ESC = ESCALATED (→ re-routes to next level)
 EXP = EXPIRED (terminal)
```

## Files in This Feature

| File | Description |
|------|-------------|
| `spec.md` | Feature specification with 4 user stories, 14 functional requirements, and 7 success criteria |
| `plan.md` | Implementation plan with technical context and constitution check |
| `research.md` | Research decisions: task state integration, routing/escalation, lifecycle state machine, intervention via directives, fencing token validation, review gate design |
| `data-model.md` | Persisted entities (InteractionRequest, InteractionResponse, AuthorizationPolicy, EscalationChain) and extensions to existing entities |
| `contracts/interaction.proto` | New `orthanc.interaction.v1` package with `InteractionService` gRPC service and all message types. Also documents extensions to `orthanc.uruk.v1` |
| `contracts/README.md` | Contract overview and proto package hierarchy |
| `../../proto/orthanc/interaction/v1/interaction.proto` | **Canonical proto** — Promoted copy of `contracts/interaction.proto` in the project-wide proto hierarchy |
| `quickstart.md` | This file |
| `tasks.md` | Task list (created by `/speckit.tasks`) |
| `../../docs/ADR/0020-human-workflow-interaction.md` | **ADR-0020** — The deliverable: architecture decision record for human-workflow interaction |

## Dependencies

| Dependency | Feature | Status |
|------------|---------|--------|
| Task state & working memory | 003-uruk-data-plane (ADR-0014) | Accepted |
| Uruk execution model (signals, `select!` loop) | 003-uruk-data-plane (ADR-0013) | Accepted |
| Dual-channel communication | 002-agent-roles-communication (ADR-0012) | Accepted |
| Agent role taxonomy | 002-agent-roles-communication (ADR-0011) | Accepted |
| Directive mechanism | 005-node-comms (ADR-0018) | Accepted |
| Uruk–AI interaction (working memory entry types, event types) | 006-uruk-ai-interaction (ADR-0019) | Accepted |
| REST API framework | ADR-0004 (Pekko HTTP + Tapir) | Accepted |
| Storage | ADR-0005 (PostgreSQL + ScalikeJDBC) | Accepted |
