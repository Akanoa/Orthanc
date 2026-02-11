# Data Model: Human-Workflow Interaction

**Feature Branch**: `007-human-workflow-interaction`
**Date**: 2026-02-11
**Source**: [spec.md](spec.md) entities + [research.md](research.md) findings

## Entity Overview

This feature introduces new **persisted entities** for interaction lifecycle management and authorization policy configuration, plus extensions to existing entities for task state integration. The interaction entities are managed by the control plane and stored in PostgreSQL.

```
┌──────────────────────┐         ┌─────────────────────┐
│  AuthorizationPolicy │────────►│  PolicyRule          │
│  (per project)       │ 1:many  │  - operation_pattern │
│                      │         │  - interaction_type  │
│                      │         │  - approver_target   │
│                      │         │  - timeout_action    │
└──────────────────────┘         └─────────────────────┘
                                          │
                                          │ references
                                          ▼
┌──────────────────────┐         ┌─────────────────────┐
│  EscalationChain     │────────►│  EscalationLevel     │
│  (named, per project)│ 1:many  │  - approvers         │
│                      │         │  - timeout_seconds   │
└──────────────────────┘         └─────────────────────┘

┌──────────────────────┐         ┌─────────────────────────┐
│  InteractionRequest  │────────►│  InteractionAuditEntry  │
│  (per interaction)   │ 1:many  │  - state transition     │
│  - lifecycle state   │         │  - actor                │
│  - fencing_token     │         │  - timestamp            │
│  - correlation_id    │         └─────────────────────────┘
│  - approver_target   │
└──────────┬───────────┘
           │ 0..1
           ▼
┌──────────────────────┐
│  InteractionResponse │
│  (per resolution)    │
│  - responder identity│
│  - verdict / answer  │
│  - feedback          │
└──────────────────────┘
```

---

## Persisted Entities

### InteractionRequest

A structured message from an agent to a human, representing a request for authorization, clarification, or review. Persisted in PostgreSQL for durability across control-plane restarts.

| Field | Type | Description |
|-------|------|-------------|
| `id` | String (UUID) | Unique identifier for this interaction request |
| `task_id` | String | The task that created this request |
| `project_id` | String | Project scope (for policy lookup and routing) |
| `correlation_id` | String | Links to the task's correlation ID space (ADR-0012) |
| `fencing_token` | uint64 | Task fencing token at time of request creation (for validation on response) |
| `step_sequence` | uint64 | Step at which the interaction was requested (for checkpoint alignment) |
| `interaction_type` | InteractionType (enum) | `AUTHORIZATION`, `CLARIFICATION`, `REVIEW` |
| `operation_type` | String | The operation that triggered the request (matched against policy rules) |
| `context` | JSON | Structured context: operation description, impact, relevant artifacts |
| `options` | JSON (optional) | For CLARIFICATION: questions with suggested options. For AUTHORIZATION: operation details. For REVIEW: deliverable content + summary. |
| `status` | InteractionStatus (enum) | Current lifecycle state |
| `current_approver_target` | ApproverTarget | Who is currently responsible for responding |
| `escalation_chain_id` | String (optional) | Reference to escalation chain (if applicable) |
| `current_escalation_level` | uint32 | Current level in the escalation chain (0-indexed) |
| `requesting_role` | String | Agent role that created the request (e.g., "architect", "merge_master") |
| `created_at` | Timestamp | When the request was created |
| `acknowledged_at` | Timestamp (optional) | When the request was first acknowledged by a human |
| `resolved_at` | Timestamp (optional) | When the request was resolved (terminal) |
| `expired_at` | Timestamp (optional) | When the request expired (terminal) |

**InteractionType enum**: `AUTHORIZATION`, `CLARIFICATION`, `REVIEW`

**InteractionStatus enum**: `PENDING`, `ACKNOWLEDGED`, `RESOLVED`, `ESCALATED`, `EXPIRED`

**Lifecycle state transitions** (from research.md):

| From | To | Trigger |
|------|----|---------|
| `PENDING` | `ACKNOWLEDGED` | Human views the request |
| `PENDING` | `ESCALATED` | Timeout at current level |
| `PENDING` | `EXPIRED` | All escalation levels exhausted (or timeout with no chain) |
| `ACKNOWLEDGED` | `RESOLVED` | Human submits response |
| `ACKNOWLEDGED` | `ESCALATED` | Timeout after acknowledgment (configurable) |
| `ESCALATED` | `PENDING` | Re-routed to next approver (new level, same request) |
| `RESOLVED` | (terminal) | — |
| `EXPIRED` | (terminal) | — |

---

### InteractionResponse

A human's decision or answer in response to an interaction request. Created when a human resolves a request. Stored as a child of the InteractionRequest.

| Field | Type | Description |
|-------|------|-------------|
| `id` | String (UUID) | Unique identifier for this response |
| `interaction_request_id` | String (FK) | The request being responded to |
| `responder_id` | String | Authenticated human identity |
| `response_type` | ResponseType (enum) | Type of response (maps to interaction type) |
| `verdict` | String (optional) | For AUTHORIZATION: `APPROVE` or `REJECT`. For REVIEW: `APPROVE`, `MODIFY`, or `REJECT`. |
| `answers` | JSON (optional) | For CLARIFICATION: structured answers to questions |
| `feedback` | JSON (optional) | For REVIEW with MODIFY verdict: structured feedback items |
| `reason` | String (optional) | Human-provided explanation for the decision |
| `created_at` | Timestamp | When the response was submitted |

**ResponseType enum**: `AUTHORIZATION_DECISION`, `CLARIFICATION_ANSWER`, `REVIEW_VERDICT`

**Review feedback structure** (within `feedback` JSON):

| Field | Type | Description |
|-------|------|-------------|
| `section` | String | Which part of the deliverable the feedback applies to |
| `comment` | String | Specific feedback text |
| `severity` | String | `REQUIRED` (must be addressed) or `SUGGESTION` (optional improvement) |

---

### AuthorizationPolicy

Per-project configuration that defines which operations require human interaction, who approves them, and what happens on timeout.

| Field | Type | Description |
|-------|------|-------------|
| `id` | String (UUID) | Unique identifier |
| `project_id` | String (FK) | Project this policy applies to |
| `rules` | Vec<PolicyRule> | Ordered list of rules (first match wins) |
| `created_at` | Timestamp | When the policy was created |
| `updated_at` | Timestamp | When the policy was last modified |
| `version` | uint32 | Policy version (incremented on each update) |

---

### PolicyRule

A single rule within an authorization policy, matching operations to approver targets.

| Field | Type | Description |
|-------|------|-------------|
| `id` | String (UUID) | Unique identifier |
| `policy_id` | String (FK) | Parent authorization policy |
| `priority` | uint32 | Evaluation order (lower = higher priority, first match wins) |
| `operation_pattern` | String | Glob pattern matching operation types (e.g., `merge:protected_branch`, `commit:adr`, `*`) |
| `interaction_type` | InteractionType | Which interaction category this rule triggers |
| `approver_target` | ApproverTarget | Who should respond |
| `timeout_action` | TimeoutAction (enum) | What to do on timeout: `ESCALATE`, `SUSPEND`, `EXPIRE` |
| `timeout_seconds` | uint32 | Seconds before timeout action triggers (for rules without escalation chains) |

**TimeoutAction enum**: `ESCALATE` (move to next escalation level), `SUSPEND` (pause task indefinitely), `EXPIRE` (mark request as expired, task fails)

---

### ApproverTarget

Polymorphic reference to who should approve an interaction request. Embedded within PolicyRule and InteractionRequest.

| Variant | Fields | Description |
|---------|--------|-------------|
| `UserRef` | `user_id: String` | Specific individual |
| `GroupRef` | `group_id: String` | All members of a group (first response wins) |
| `EscalationChainRef` | `chain_id: String` | Reference to an EscalationChain entity |

---

### EscalationChain

A named, ordered list of approver levels with timeout thresholds.

| Field | Type | Description |
|-------|------|-------------|
| `id` | String (UUID) | Unique identifier |
| `project_id` | String (FK) | Project this chain belongs to |
| `name` | String | Human-readable name (e.g., "merge-approvers") |
| `levels` | Vec<EscalationLevel> | Ordered list of escalation levels |
| `exhausted_action` | TimeoutAction | What to do when all levels are exhausted |
| `acknowledge_resets_timer` | bool | Whether acknowledgment resets the escalation timer (default: true) |

---

### EscalationLevel

A single level in an escalation chain.

| Field | Type | Description |
|-------|------|-------------|
| `level_index` | uint32 | Position in the chain (0-indexed) |
| `approvers` | Vec<ApproverTarget> | Approver targets at this level (can mix UserRef and GroupRef) |
| `timeout_seconds` | uint32 | Seconds before escalation to the next level |

---

### InteractionAuditEntry

Immutable record of a state transition in the interaction lifecycle. Append-only.

| Field | Type | Description |
|-------|------|-------------|
| `id` | String (UUID) | Unique identifier |
| `interaction_request_id` | String (FK) | The request this entry belongs to |
| `from_status` | InteractionStatus | State before transition |
| `to_status` | InteractionStatus | State after transition |
| `actor` | String | Human identity (for human-initiated transitions) or `"system"` (for timeouts, escalations) |
| `details` | JSON | Transition-specific payload (response content for RESOLVED, escalation level for ESCALATED, timeout reason for EXPIRED) |
| `timestamp` | Timestamp | When the transition occurred |

---

## Extensions to Existing Entities

### TaskStatus enum (from uruk_task.proto)

No new states added. `TASK_STATUS_WAITING` is reused for tasks paused on human interaction.

### WaitReason enum (NEW — added to uruk_task.proto)

Distinguishes why a task is in `WAITING` state.

| Value | Description |
|-------|-------------|
| `WAIT_REASON_UNSPECIFIED` | Default / unknown |
| `WAIT_REASON_CHILD_TASK` | Waiting for a child Uruk to complete (existing behavior) |
| `WAIT_REASON_HUMAN_INTERACTION` | Waiting for a human to respond to an InteractionRequest |

**Where stored**: Added as a field on `AssignTaskRequest` response or task state metadata. The control plane uses this to distinguish waiting tasks in fleet status queries.

### UrukSignal enum (from ADR-0013, internal to Uruk)

One new signal variant:

| Value | Description |
|-------|-------------|
| `InteractionResponse` | Human response delivered to the waiting Uruk. Payload: `InteractionResponse` message. |

### DirectiveType enum (from uruk_observability.proto)

One new directive type:

| Value | Number | Description |
|-------|--------|-------------|
| `DIRECTIVE_HUMAN_INTERVENTION` | 5 | Corrective guidance from a human. `reason` field carries the guidance text. |

### UrukEventType enum (from uruk_observability.proto)

New event types (continuing from 19, the highest value in 006-uruk-ai-interaction):

| Value | Number | Description |
|-------|--------|-------------|
| `EVENT_TYPE_INTERACTION_REQUESTED` | 20 | Uruk requested human interaction. Details: interaction_type, operation_type, request_id. |
| `EVENT_TYPE_INTERACTION_RESPONSE_RECEIVED` | 21 | Uruk received a human response. Details: interaction_type, verdict/answer summary. |
| `EVENT_TYPE_INTERACTION_EXPIRED` | 22 | Interaction request expired without resolution. Details: request_id, escalation_levels_attempted. |
| `EVENT_TYPE_HUMAN_INTERVENTION_RECEIVED` | 23 | Uruk received a human intervention directive. Details: directive_id, guidance_excerpt. |

### WorkingMemoryEntryType enum (from uruk_task.proto)

One new entry type:

| Value | Number | Description |
|-------|--------|-------------|
| `ENTRY_TYPE_HUMAN_DECISION` | 10 | Human decision or clarification answer incorporated into working memory. Payload contains the `InteractionResponse` content. |

---

## Data Flow

### Interaction Request Lifecycle

```
Agent (Uruk)                   Control Plane                    Human
    │                              │                              │
    │  InteractionRequest          │                              │
    ├─────────────────────────────►│                              │
    │                              │  Persist in PostgreSQL       │
    │                              │  Route via AuthorizationPolicy│
    │  Checkpoint + WAITING        │                              │
    │                              │  Notification                │
    │                              ├─────────────────────────────►│
    │                              │                              │
    │                              │         [time passes]        │
    │                              │                              │
    │                              │  Acknowledge                 │
    │                              │◄─────────────────────────────┤
    │                              │  Record: PENDING→ACKNOWLEDGED│
    │                              │                              │
    │                              │  Submit response             │
    │                              │◄─────────────────────────────┤
    │                              │  Validate fencing token      │
    │                              │  Record: ACKNOWLEDGED→RESOLVED│
    │  InteractionResponse         │                              │
    │◄─────────────────────────────┤                              │
    │  Record in working memory    │                              │
    │  Resume: WAITING→RUNNING     │                              │
    │                              │                              │
```

### Escalation Flow

```
Control Plane Scheduler
    │
    │  Periodic scan of PENDING/ACKNOWLEDGED requests
    │
    ├── For each request past timeout:
    │     │
    │     ├── Has escalation chain with next level?
    │     │     │
    │     │     YES → Transition: ESCALATED → PENDING (new level)
    │     │           Notify new approver set
    │     │           Record audit entry
    │     │
    │     │     NO  → Execute exhausted_action
    │     │           (EXPIRE: mark EXPIRED, notify task owner)
    │     │           (SUSPEND: keep PENDING, alert admin)
    │     │
    │     └── Record audit entry
    │
```
