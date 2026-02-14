# 0020: Human-Workflow Interaction

**Status**: Accepted
**Date**: 2026-02-11
**Feature**: 007-human-workflow-interaction
**Depends on**: ADR-0012 (Communication Channels), ADR-0013 (Uruk Execution Model), ADR-0014 (Task State and Working Memory), ADR-0018 (Node-to-Control-Plane Communication), ADR-0019 (Uruk–AI Agent Interaction)

## Context

ADRs 0011 through 0019 define fully autonomous agent workflows:
agents receive tasks, execute them through AI-driven ReAct loops,
checkpoint progress, and deliver results — all without human
involvement. This works for routine operations, but leaves a gap
for scenarios that demand human judgment:

- **Authorization**: ADR-0012 established that merges to protected
  branches require `human_approved = true`, but defined no protocol
  for obtaining that approval. The routing summary lists a "Human"
  row for merge approvals without specifying the request format,
  routing logic, timeout handling, or audit requirements.
- **Clarification**: When an agent encounters ambiguous requirements
  (e.g., an underspecified feature request), no mechanism exists to
  pause execution and ask a human for guidance. The agent must either
  guess or fail.
- **Review**: High-stakes deliverables (ADRs, specifications,
  critical code) benefit from human quality gates before commit, but
  no structured review protocol exists within the agent workflow.
- **Intervention**: A human observing a running workflow that is
  heading in the wrong direction has no way to inject corrective
  guidance without cancelling and restarting the task.

The Orthanc Constitution requires:

> **Principle III (Security by Default)**: All agent interactions
> must be authenticated and auditable.

> **Principle V (Distributed Resilience)**: Agent task state MUST be
> persisted such that a crashed agent's work can be recovered or
> reassigned.

This ADR defines the human-workflow interaction model: four
interaction patterns (authorization, clarification, review,
intervention) built on top of the existing task state machine
(ADR-0014), signal channel (ADR-0013), directive mechanism
(ADR-0018), and working memory (ADR-0019). It introduces one new
proto package (`orthanc.interaction.v1`) and backward-compatible
extensions to `orthanc.uruk.v1`.

## Decision

### Section 1: Interaction Request Entity and Lifecycle

An **InteractionRequest** is a structured message from an agent to
a human, persisted in PostgreSQL by the control plane for durability
across restarts and node failures. Each request carries:

| Field | Type | Description |
|-------|------|-------------|
| `request_id` | string (UUID) | Unique identifier |
| `task_id` | string | The task that created this request |
| `project_id` | string | Project scope for policy lookup and routing |
| `correlation_id` | string | Links to the task's correlation ID space (ADR-0012) |
| `fencing_token` | uint64 | Task fencing token at request creation (ADR-0014) |
| `step_sequence` | uint64 | Step at which the interaction was requested |
| `interaction_type` | InteractionType | `AUTHORIZATION`, `CLARIFICATION`, or `REVIEW` |
| `operation_type` | string | Operation that triggered the request (matched against policy rules) |
| `requesting_role` | string | Agent role that created the request (e.g., `"architect"`) |
| `context` | InteractionContext | Structured context for human decision-making |
| `created_at` | Timestamp | When the request was created |

The `InteractionContext` message provides the human with the
information needed to make an informed decision:

| Field | Type | Description |
|-------|------|-------------|
| `description` | string | Human-readable description of the operation |
| `impact` | string | Impact assessment: what happens if approved vs. rejected |
| `payload` | bytes | Type-specific content (operation details, questions, deliverable) |
| `payload_content_type` | string | Content type of the payload (e.g., `"application/json"`) |
| `artifact_refs` | repeated string | References to related artifacts (commit SHAs, file paths) |

The control plane additionally tracks server-side lifecycle state
on the persisted request record: `status` (InteractionStatus),
`current_approver_target`, `escalation_chain_id`,
`current_escalation_level`, `acknowledged_at`, `resolved_at`, and
`expired_at`. These fields are managed by the control plane and
do not appear on the wire message sent by the Uruk.

#### Lifecycle State Machine

The InteractionRequest follows a 5-state lifecycle:

```
                          ┌──────────────┐
                          │   PENDING    │
                          └──────┬───────┘
                  ┌──────────────┼──────────────┐
                  │              │              │
                  ▼              ▼              ▼
          ┌──────────┐  ┌──────────────┐  ┌─────────┐
          │ACKNOWLEDGED│  │  ESCALATED   │  │ EXPIRED │
          └─────┬──────┘  └──────┬───────┘  └─────────┘
          ┌─────┼─────┐          │           (terminal)
          │           │          │
          ▼           ▼          ▼
   ┌──────────┐  ┌──────────┐  ┌─────────┐
   │ RESOLVED │  │ESCALATED │  │ PENDING │
   └──────────┘  └──────────┘  └─────────┘
    (terminal)                  (new level)
```

**State transition table:**

| From | To | Trigger |
|------|----|---------|
| PENDING | ACKNOWLEDGED | Human views the request |
| PENDING | ESCALATED | Timeout at current escalation level |
| PENDING | EXPIRED | All escalation levels exhausted, or timeout with no chain |
| ACKNOWLEDGED | RESOLVED | Human submits response |
| ACKNOWLEDGED | ESCALATED | Timeout after acknowledgment (configurable) |
| ESCALATED | PENDING | Re-routed to next approver (new level, same request) |
| RESOLVED | _(terminal)_ | — |
| EXPIRED | _(terminal)_ | — |

Each transition produces an **InteractionAuditEntry** — an
immutable, append-only record:

| Field | Type | Description |
|-------|------|-------------|
| `audit_id` | string (UUID) | Unique identifier |
| `request_id` | string | The interaction request |
| `from_status` | InteractionStatus | State before transition |
| `to_status` | InteractionStatus | State after transition |
| `actor` | string | Human identity or `"system"` (for timeouts) |
| `details` | string (JSON) | Transition-specific payload |
| `timestamp` | Timestamp | When the transition occurred |

This satisfies FR-005 (audit trail) and FR-014 (lifecycle
state tracking).

### Section 2: Task State Integration

When an agent determines that human interaction is needed, the
Uruk integrates with the existing task state machine (ADR-0014)
and signal channel (ADR-0013) as follows:

```
1. Agent logic determines interaction is needed
   (authorization gate triggered, ambiguity detected, review required)

2. Uruk creates an InteractionRequest and sends it to the control
   plane via InteractionService.RequestInteraction() (new gRPC RPC).
   → Control plane persists the request in PostgreSQL
   → Control plane routes to the appropriate approver (Section 3)
   → Control plane returns InteractionRequestAck

3. Uruk checkpoints current state:
   → WorkingMemoryEntry: ENTRY_TYPE_STATUS_UPDATE
     (records that an interaction was requested, with request_id)
   → Task transitions: RUNNING → WAITING

4. Uruk enters the select! loop (ADR-0013) waiting for:
   - UrukSignal::InteractionResponse  [NEW signal variant]
   - UrukSignal::Cancel               [existing]
   - CancellationToken                 [existing]

5. While WAITING: no AI calls, no token consumption, no compute
   resources beyond the dormant Tokio task (satisfies FR-003).

6. When the human responds:
   → Control plane validates the response (Section 5)
   → Control plane delivers via DeliverInteractionResponse() RPC
   → Node agent translates to UrukSignal::InteractionResponse
     and sends on the Uruk's mpsc channel (ADR-0018 dispatch pipeline)
   → Uruk wakes, processes response
   → WorkingMemoryEntry: ENTRY_TYPE_HUMAN_DECISION (new, value 10)
   → Task transitions: WAITING → RUNNING
   → Uruk resumes execution with the human decision in context
```

**New `WaitReason` enum** (added to `uruk_task.proto`):

| Value | Number | Description |
|-------|--------|-------------|
| `WAIT_REASON_UNSPECIFIED` | 0 | Default |
| `WAIT_REASON_CHILD_TASK` | 1 | Waiting for child Uruk (existing behavior) |
| `WAIT_REASON_HUMAN_INTERACTION` | 2 | Waiting for human response |

This enum distinguishes why a task is in `TASK_STATUS_WAITING`
without adding a new task state, following the design principle
from ADR-0014: the 8-state machine covers all behavioral states;
sub-reasons are metadata, not states. Note:
`WAIT_REASON_UNSPECIFIED` is the default for WAITING causes not
explicitly enumerated (e.g., AI provider response, internal
timer). New values are added only when the control plane or
human-facing surfaces need to distinguish the waiting cause for
routing, display, or escalation purposes.

**New `UrukSignal` variant**: `InteractionResponse { response }`.
Delivered through the existing `mpsc::Receiver<UrukSignal>` channel
(ADR-0013). The node agent translates the `DeliverInteractionResponse`
gRPC call into this signal using the same 6-step inbound dispatch
pipeline defined in ADR-0018 Section 1.

**Crash recovery**: If a node crashes while a task is WAITING for
human interaction, the control plane redistributes the task to a
new Uruk with the last checkpoint (ADR-0014 redistribution flow).
The pending InteractionRequest remains in PostgreSQL. During
redistribution, the control plane rebinds the fencing tokens of
all pending InteractionRequests to the new assignment's token
(see Section 5, Fencing Token Rebinding). When the human responds,
the control plane delivers it to the new Uruk on the new node.
The interaction request is control-plane-owned, not Uruk-owned.

### Section 3: Authorization Policy and Routing

The control plane routes interaction requests based on a per-project
**AuthorizationPolicy** stored in PostgreSQL. The policy defines
which operations require human interaction, who approves them, and
what happens on timeout.

**AuthorizationPolicy structure:**

| Field | Type | Description |
|-------|------|-------------|
| `policy_id` | string (UUID) | Unique identifier |
| `project_id` | string | Project this policy applies to |
| `rules` | repeated PolicyRule | Ordered rules (first match wins) |
| `version` | uint32 | Incremented on each update |
| `created_at` | Timestamp | Creation time |
| `updated_at` | Timestamp | Last modification time |

**PolicyRule structure:**

| Field | Type | Description |
|-------|------|-------------|
| `rule_id` | string (UUID) | Unique identifier |
| `priority` | uint32 | Evaluation order (lower = higher priority) |
| `operation_pattern` | string | Glob pattern (e.g., `"merge:protected_branch"`, `"commit:adr"`, `"*"`) |
| `interaction_type` | InteractionType | Which interaction category this rule triggers |
| `approver` | ApproverTarget | Who should respond |
| `timeout_action` | TimeoutAction | Action on timeout: `ESCALATE`, `SUSPEND`, or `EXPIRE` |
| `timeout_seconds` | uint32 | Seconds before timeout action triggers |

**Routing algorithm** (first match wins):

```
1. Load AuthorizationPolicy for the request's project_id
2. For each rule in priority order:
     if glob_match(rule.operation_pattern, request.operation_type):
       return rule
3. If no rule matches: request proceeds without human interaction
```

**ApproverTarget resolution:**

| Target Type | Behavior |
|-------------|----------|
| `UserRef(user_id)` | Deliver to specific individual |
| `GroupRef(group_id)` | Deliver to all group members; first valid response wins (FR-011) |
| `EscalationChainRef(chain_id)` | Start at level 0 of the referenced escalation chain |

Example policy configuration:

```yaml
rules:
  - operation_pattern: "merge:protected_branch"
    interaction_type: AUTHORIZATION
    approver: escalation_chain("merge-approvers")
    timeout_action: ESCALATE
  - operation_pattern: "commit:adr"
    interaction_type: REVIEW
    approver: group("architects")
    timeout_action: SUSPEND
  - operation_pattern: "*"
    interaction_type: CLARIFICATION
    approver: user("project_owner")
    timeout_action: SUSPEND
```

This satisfies FR-002 (routing based on operation type and
authorization policy) and FR-013 (configurable restricted
operations per project).

### Section 4: Escalation Chain

An **EscalationChain** is a named, ordered list of approver levels
with timeout thresholds, managed by the control plane.

| Field | Type | Description |
|-------|------|-------------|
| `chain_id` | string (UUID) | Unique identifier |
| `project_id` | string | Project this chain belongs to |
| `name` | string | Human-readable name (e.g., `"merge-approvers"`) |
| `levels` | repeated EscalationLevel | Ordered approver levels |
| `exhausted_action` | TimeoutAction | Action when all levels are exhausted |
| `acknowledge_resets_timer` | bool | Whether acknowledgment resets the escalation timer (default: true) |

Each **EscalationLevel** specifies:

| Field | Type | Description |
|-------|------|-------------|
| `level_index` | uint32 | Position in chain (0-indexed) |
| `approvers` | repeated ApproverTarget | Approvers at this level (can mix UserRef and GroupRef) |
| `timeout_seconds` | uint32 | Seconds before escalation to next level |

**Escalation flow** (control-plane-owned):

```
Control Plane Scheduler (periodic scan of pending requests):

  For each InteractionRequest past its current level's timeout:
    │
    ├── Has escalation chain with next level?
    │     │
    │     YES → Record audit: PENDING|ACKNOWLEDGED → ESCALATED
    │           Advance to next level
    │           Record audit: ESCALATED → PENDING (new level)
    │           Notify new approver set
    │
    │     NO  → Execute exhausted_action:
    │           EXPIRE → Mark EXPIRED, notify task owner
    │           SUSPEND → Keep PENDING, alert admin
    │
    └── Record InteractionAuditEntry for each transition
```

The escalation timer is managed entirely by the control plane
using its Pekko Scheduler — the Uruk is dormant in `WAITING`
state and does not participate. This satisfies FR-003 (no compute
resources consumed by paused tasks).

**Acknowledge-resets-timer**: When enabled (default), a human
acknowledging a request resets the escalation timer, giving more
time for deliberation. When disabled, the timer runs from the
original PENDING timestamp regardless of acknowledgment. This
prevents premature escalation of requests actively being reviewed.

This satisfies FR-006 (configurable timeout policies), FR-010
(escalation chains), and SC-004 (escalation within time threshold).

### Section 5: Fencing Token Validation

Every human response is validated by the control plane before
delivery to the Uruk. The validation extends the fencing token
model from ADR-0014 to cover human decisions:

```
Response validation (3-step):

1. Fencing token match:
   interaction.fencing_token == task.current_fencing_token?
   → If NO: reject. Reason: "Task was reassigned; your response
     is no longer applicable." Mark request EXPIRED.
     (Task was redistributed but fencing token was not rebound —
     this occurs only for interactions that were already resolved
     or expired before redistribution. Pending interactions are
     rebound during redistribution; see Fencing Token Rebinding
     below.)

2. Interaction status check:
   interaction.status ∈ {PENDING, ACKNOWLEDGED}?
   → If NO: reject. Reason: "Request already resolved."
     (Another responder already answered, or the request expired.)

3. Task status check:
   task.status == WAITING?
   → If NO: reject. Reason: "Task is no longer waiting."
     (Task may have been cancelled or completed by other means.)
```

If all three checks pass:
- Mark InteractionRequest as RESOLVED
- Record InteractionAuditEntry (ACKNOWLEDGED → RESOLVED or
  PENDING → RESOLVED, actor = responder identity)
- Deliver response to Uruk via `DeliverInteractionResponse` RPC
- The Uruk's signal channel receives `UrukSignal::InteractionResponse`

This satisfies FR-007 (fencing token validation before resume).

#### Fencing Token Rebinding

When the control plane redistributes a task (ADR-0014), the new
`AssignTaskRequest` carries a new fencing token. To preserve
pending human interactions across redistribution, the control
plane rebinds fencing tokens:

```
Redistribution rebinding (control-plane-owned):

1. Control plane assigns task to new Uruk with new fencing token F'.
2. Update task.current_fencing_token ← F'.
3. For each InteractionRequest associated with the task
   WHERE status ∈ {PENDING, ACKNOWLEDGED}:
     Update interaction.fencing_token ← F'.
     Record InteractionAuditEntry:
       action: "fencing_token_rebound"
       details: { old_token: F, new_token: F' }
4. Already-resolved or expired interactions are not rebound.
```

After rebinding, step 1 of the response validation (above) passes
for rebound requests because `interaction.fencing_token` matches
`task.current_fencing_token`. The human's pending response is
delivered to the new Uruk without requiring re-approval.

### Section 6: Duplicate Response Prevention

When the approver target is a `GroupRef`, the interaction request
is delivered to all group members simultaneously. The first valid
response is accepted; subsequent responses are rejected.

**Mechanism**: The fencing token validation (Section 5, step 2)
naturally prevents duplicates. Once the first response transitions
the request to RESOLVED (terminal state), subsequent responses
fail the interaction status check ("Request already resolved").
The rejected responder receives a notification explaining that
another group member already responded.

**Race condition handling**: If two responses arrive concurrently,
PostgreSQL's serializable isolation on the InteractionRequest
row ensures exactly one transition to RESOLVED. The losing
transaction retries, finds RESOLVED status, and returns the
rejection.

This satisfies FR-011 (only first valid response accepted).

### Section 7: Clarification Request Pattern

The `INTERACTION_TYPE_CLARIFICATION` variant uses the same
InteractionRequest lifecycle as authorization, with a different
payload structure and response schema.

**Request payload** (in `InteractionContext.payload`): A structured
set of questions, each with an identifier, question text, and
suggested options with implications:

```json
{
  "questions": [
    {
      "question_id": "q1",
      "text": "Should the authentication use OAuth2 or JWT tokens?",
      "options": [
        {"value": "oauth2", "implication": "Requires external IdP integration"},
        {"value": "jwt", "implication": "Self-contained, no external dependency"}
      ]
    }
  ]
}
```

**Response schema**: The `ClarificationAnswer` message contains
a list of `QuestionAnswer` entries:

| Field | Type | Description |
|-------|------|-------------|
| `question_id` | string | Matches a question in the original request |
| `answer` | string | The human's answer (free text or selected option) |
| `is_custom_answer` | bool | Whether the answer was free-form vs. a suggested option |

**Partial answer handling**: If the human answers only some
questions, the agent proceeds with the answered questions and uses
reasonable defaults for unanswered ones, noting the assumptions
made in a working memory entry. The unanswered questions do not
trigger a new interaction request — the agent accepts partial
information and documents its assumptions. This balances
thoroughness with forward progress.

This satisfies FR-008 (structured clarification requests with
questions and suggested options).

### Section 8: Working Memory Integration

When a human responds to any interaction type (authorization,
clarification, or review), the response is recorded in the task's
working memory as a new entry type:

**New `WorkingMemoryEntryType` value:**

| Value | Number | Description |
|-------|--------|-------------|
| `ENTRY_TYPE_HUMAN_DECISION` | 10 | Human decision or clarification answer |

This continues from `ENTRY_TYPE_STATUS_UPDATE = 9` (ADR-0014).

**Entry structure** (using the existing `WorkingMemoryEntry` fields
from ADR-0014):

| Field | Value |
|-------|-------|
| `entry_type` | `ENTRY_TYPE_HUMAN_DECISION` |
| `step_sequence` | Matches the checkpoint step at which the interaction was resolved |
| `capability_type` | `"human_interaction"` |
| `payload` | Serialized `InteractionResponse` content |

**Prompt assembly mapping** (extending ADR-0019 Section 5):
The `ENTRY_TYPE_HUMAN_DECISION` entry maps to a `ConversationMessage`
with `role: user` and a label prefix:

```
[Human decision: {interaction_type}] {response_summary}
```

This follows the pattern established for `ENTRY_TYPE_CHILD_RESULT`
(mapped as a labeled user message). The AI sees the human's
decision as part of its conversation context on all subsequent
turns, including after checkpoint resume and redistribution.

**Context summarization priority**: The `ENTRY_TYPE_HUMAN_DECISION`
entry inherits `decision`-level priority (rank 1, highest) in the
priority ranking table from ADR-0019 Section 7. Human decisions
are at least as consequential as AI decisions and must never be
summarized away during context windowing.

This satisfies FR-009 (incorporate responses into working memory)
and SC-002 (resume without loss of context).

### Section 9: Review Gate Pattern

The `INTERACTION_TYPE_REVIEW` variant uses the InteractionRequest
lifecycle with a review-specific response schema.

**Request payload** (in `InteractionContext.payload`): The full
deliverable content (or a reference to it) plus a change summary.
The `artifact_refs` field in `InteractionContext` carries commit
SHAs, file paths, or ADR numbers for the human to inspect.

**Response schema**: The `ReviewVerdict` message:

| Field | Type | Description |
|-------|------|-------------|
| `decision` | ReviewDecision | `APPROVE`, `MODIFY`, or `REJECT` |
| `feedback` | repeated ReviewFeedbackItem | Structured feedback (for MODIFY or REJECT) |

Each `ReviewFeedbackItem`:

| Field | Type | Description |
|-------|------|-------------|
| `section` | string | Which part of the deliverable |
| `comment` | string | Specific feedback text |
| `severity` | ReviewFeedbackSeverity | `REQUIRED` (must address) or `SUGGESTION` (optional) |

**Agent handling of review verdicts:**

| Verdict | Agent Behavior |
|---------|----------------|
| `APPROVE` | Proceed to commit; record approval in audit trail |
| `MODIFY` | Incorporate REQUIRED feedback; optionally incorporate SUGGESTION feedback; produce updated deliverable; submit new InteractionRequest (fresh ID, fresh lifecycle) |
| `REJECT` | Abort the deliverable; log rejection reason; escalate to parent task or report failure via `task_complete(status: "blocked")` |

### Section 10: Modify-Feedback-Resubmit Cycle

When a reviewer returns a `MODIFY` verdict, the agent enters a
feedback cycle:

```
1. Agent receives MODIFY verdict with feedback items
2. Agent incorporates REQUIRED feedback into the deliverable
3. Agent optionally incorporates SUGGESTION feedback
4. Agent produces updated deliverable
5. Agent submits a NEW InteractionRequest (fresh request_id,
   fresh lifecycle) with the updated deliverable
6. Reviewer reviews the updated version
7. Cycle repeats until APPROVE or REJECT
```

Each re-review is a fresh InteractionRequest — it gets its own
lifecycle, its own audit trail, and its own fencing token snapshot.
The `correlation_id` links all iterations together for traceability.

**Re-review limit**: A configurable maximum re-review count
(default: 3) prevents infinite modify loops. When the limit is
reached, the next MODIFY verdict automatically escalates to the
next approver in the escalation chain. If no escalation chain
exists, the task is suspended pending manual resolution. The
re-review count is tracked as metadata on the InteractionRequest's
`context.payload`.

This satisfies SC-007 (review gates catch issues before commit).

### Section 11: Human Intervention via Directives

Unlike authorization, clarification, and review (which flow from
agent to human), intervention flows from human to agent. It
reuses the existing directive mechanism (ADR-0018) rather than
the InteractionRequest lifecycle.

**New `DirectiveType` value:**

| Value | Number | Description |
|-------|--------|-------------|
| `DIRECTIVE_HUMAN_INTERVENTION` | 5 | Corrective guidance from a human |

This continues from `DIRECTIVE_UNENROLL_PROJECT = 4` (ADR-0018).

**Directive structure** (existing `Directive` message, no new fields):

| Field | Usage |
|-------|-------|
| `type` | `DIRECTIVE_HUMAN_INTERVENTION` |
| `directive_id` | Unique UUID (idempotency key, per ADR-0018 Section 9) |
| `target_task_id` | Task to intervene in |
| `reason` | Corrective guidance text from the human |

**Delivery**: Via the dual-path mechanism from ADR-0018:
primary delivery through direct gRPC, fallback via heartbeat
response piggybacking. Idempotency tracking via `directive_id`
prevents duplicate processing.

**Uruk handling:**

```
1. Uruk receives directive via UrukSignal::Directive (existing)
2. At next checkpoint boundary, Uruk pauses
3. Uruk checks applied_directives set (ADR-0018 Section 9):
   if directive_id already applied → silently drop (idempotent replay)
4. Uruk records WorkingMemoryEntry:
   entry_type: ENTRY_TYPE_STATUS_UPDATE
   payload: "Human intervention: <guidance excerpt>"
   Uruk adds directive_id to applied_directives set
5. Guidance is injected as a high-priority user message at the
   end of the conversation history in the next prompt assembly
6. Uruk resumes execution with corrective context
```

The guidance is placed after all existing conversation history
in the prompt, ensuring the AI processes it before generating
its next response. This is analogous to how `task_complete`
tool results are positioned in ADR-0019's prompt assembly.

**New `UrukEventType` values** (continuing from 19, the highest
value claimed by 006-uruk-ai-interaction):

| Value | Number | Description |
|-------|--------|-------------|
| `EVENT_TYPE_INTERACTION_REQUESTED` | 20 | Agent requested human interaction |
| `EVENT_TYPE_INTERACTION_RESPONSE_RECEIVED` | 21 | Agent received human response |
| `EVENT_TYPE_INTERACTION_EXPIRED` | 22 | Interaction expired without resolution |
| `EVENT_TYPE_HUMAN_INTERVENTION_RECEIVED` | 23 | Agent received human intervention directive |

These events are emitted to the observability stream for
monitoring and alerting. They enable dashboards tracking
interaction latency, escalation rates, and intervention frequency.

This satisfies FR-012 (human intervention via corrective guidance).

## Consequences

### What Becomes Easier

- **Structured human oversight without breaking automation**: Agents
  can request authorization, clarification, or review through a
  unified protocol. The workflow pauses cleanly and resumes exactly
  where it left off, with the human's decision in working memory.

- **Configurable per-project authorization policies**: Each project
  defines its own rules for which operations require human
  interaction, who approves them, and what happens on timeout.
  No hardcoded authorization logic.

- **Auditable human decisions**: Every interaction produces an
  immutable audit trail with the full request-response lifecycle,
  responder identity, and timestamps. SC-003 is met by design.

- **Escalation handling for approver unavailability**: The
  control-plane-owned escalation mechanism ensures no interaction
  request is permanently stuck. SC-006 is met by the escalation
  chain + exhausted action.

- **Crash-resilient interaction lifecycle**: InteractionRequests
  are PostgreSQL-persisted and control-plane-owned. Node failures
  do not lose pending requests. Task redistribution (ADR-0014)
  works unchanged — the new Uruk receives the human response
  when it arrives.

### What Becomes Harder

- **Interaction latency**: Human wait times add latency to task
  execution. A task waiting for authorization may be blocked for
  hours. This is inherent to human-in-the-loop workflows and
  mitigated by escalation chains and timeout policies.

- **Escalation chain configuration**: Projects must configure
  authorization policies and escalation chains. This is a one-time
  setup cost per project, but adds operational complexity.

- **Fencing token rebinding preserves pending responses**: When a
  task is redistributed while an interaction is pending, the
  control plane rebinds the interaction's fencing token to the new
  assignment's token (Section 5, Fencing Token Rebinding). Valid
  human responses are preserved across redistribution. Only
  responses to interactions that were already resolved or expired
  before redistribution are rejected.

### Affected Contracts

**New package** — `orthanc.interaction.v1`:
- `InteractionService` with 4 RPCs: `RequestInteraction`,
  `DeliverInteractionResponse`, `AcknowledgeInteraction`,
  `ResolveInteraction`
- Message types: `InteractionRequest`, `InteractionContext`,
  `InteractionRequestAck`, `InteractionResponseDelivery`,
  `InteractionResponse`, `AuthorizationDecision`,
  `ClarificationAnswer`, `ReviewVerdict`, `ReviewFeedbackItem`,
  `AcknowledgeRequest/Response`, `ResolveRequest/Response`,
  `AuthorizationPolicy`, `PolicyRule`, `ApproverTarget`,
  `EscalationChain`, `EscalationLevel`, `InteractionAuditEntry`
- Enums: `InteractionType`, `InteractionStatus`,
  `AuthorizationVerdict`, `ReviewDecision`,
  `ReviewFeedbackSeverity`, `TimeoutAction`

**Extensions to `orthanc.uruk.v1`** (backward-compatible):
- New enum: `WaitReason` (3 values)
- New `WorkingMemoryEntryType` value: `ENTRY_TYPE_HUMAN_DECISION = 10`
- New `DirectiveType` value: `DIRECTIVE_HUMAN_INTERVENTION = 5`
- New `UrukEventType` values: 20–23

### Success Criteria Traceability

| Criterion | ADR Section(s) |
|-----------|----------------|
| SC-001 (zero unauthorized executions) | Section 3 (Authorization Policy), Section 5 (Fencing Token Validation) |
| SC-002 (resume without context loss) | Section 2 (Task State Integration), Section 8 (Working Memory Integration) |
| SC-003 (100% audit coverage) | Section 1 (InteractionAuditEntry), Section 8 (Working Memory) |
| SC-004 (escalation within threshold) | Section 4 (Escalation Chain) |
| SC-005 (correct checkpoint resume) | Section 2 (Task State Integration), Section 5 (Fencing Token) |
| SC-006 (no permanently unresolved requests) | Section 4 (Escalation Chain, exhausted_action) |
| SC-007 (review gates catch issues) | Section 9 (Review Gate), Section 10 (Modify-Feedback-Resubmit Cycle) |

## Alternatives Considered

### Task State: New State vs. Reuse WAITING

**Option A — New `TASK_STATUS_AWAITING_HUMAN` state**: Adds a 9th
state to the task state machine. All state-transition validators,
UI displays, and observability dashboards need updating. The
functional behavior is identical to WAITING: Uruk is paused,
checkpoint is persisted, signal wakes it up.

**Chosen — Reuse `TASK_STATUS_WAITING` + new `WaitReason` enum**:
Keeps the 8-state machine unchanged. The `WaitReason` enum
distinguishes waiting-for-child from waiting-for-human as metadata.
All existing WAITING consumers (ADR-0014 redistribution, ADR-0016
quota tracking, ADR-0018 heartbeat) work without modification.
Follows Constitution Principle I (Incremental Complexity).

### Escalation Ownership: Uruk vs. Control Plane

**Option A — Uruk manages its own escalation timers**: Rejected.
The Uruk is paused in WAITING state (FR-003 prohibits resource
consumption). If it is running timers, it is consuming resources.
Additionally, if the Uruk crashes, escalation state is lost. The
control plane survives node failures and has a scheduler (Pekko
Scheduler) already available.

**Chosen — Control-plane-owned escalation**: The control plane
periodically scans pending InteractionRequests and advances
escalation levels. Escalation state is PostgreSQL-persisted and
survives node crashes. The Uruk is completely dormant.

### Intervention Mechanism: Separate RPC vs. InteractionRequest vs. Directive

**Option A — Separate intervention RPC**: Duplicates the directive
delivery pipeline. The control plane already delivers directives
to nodes (ADR-0018); adding another delivery mechanism increases
complexity for no functional benefit.

**Option B — Intervention as InteractionRequest**: Wrong direction.
InteractionRequests flow agent → human. Intervention flows
human → agent. Using InteractionRequest would require the Uruk
to listen for unsolicited requests, conflicting with its
signal-driven model (ADR-0013).

**Chosen — Directive extension**: Add `DIRECTIVE_HUMAN_INTERVENTION = 5`
to the existing `DirectiveType` enum. Reuses the dual-path
delivery (direct RPC + heartbeat fallback), idempotency tracking,
and task targeting. One new enum value, one new handler.

### Lifecycle States: 2-State vs. 3-State vs. 5-State

**Option A — Simple 3-state (Pending → Resolved/Expired)**: No
acknowledgment tracking. Cannot distinguish between "human hasn't
seen the request" and "human is reviewing but hasn't decided."
Escalation becomes coarse-grained.

**Option B — Minimal 2-state (Pending → Resolved)**: No escalation
as a distinct state. No expiry. Requests can be stuck forever.

**Chosen — Full 5-state lifecycle**: PENDING → ACKNOWLEDGED →
RESOLVED / ESCALATED → EXPIRED. Enables responsiveness tracking
(time to acknowledge), acknowledgment-resets-timer behavior, and
clear escalation semantics. The ESCALATED state is transitional
(re-enters PENDING at new level), keeping the steady-state
simple.

### Review Entity: Separate vs. Shared

**Option A — Separate `ReviewRequest` entity**: Duplicates routing,
escalation, auditing, and state machine infrastructure. The only
difference from InteractionRequest is the response schema.

**Chosen — Shared `InteractionRequest` with `interaction_type: REVIEW`**:
One entity, one lifecycle, one routing mechanism. The response
schema varies by type (`AuthorizationDecision`, `ClarificationAnswer`,
`ReviewVerdict`). Follows Constitution Principle I.

## Constitution Compliance

| Principle | Assessment |
|-----------|------------|
| **I — Incremental Complexity** | Single `InteractionRequest` entity shared by 3 interaction types. Intervention reuses directives. No new task states — `WaitReason` enum extends existing WAITING semantics. One new proto package with self-contained service definition. |
| **II — Contract-First Design** | New `orthanc.interaction.v1` package with versioned Protobuf messages. Documented extensions to `orthanc.uruk.v1` follow the extension pattern from 005-node-comms and 006-uruk-ai-interaction. All contracts defined before implementation. |
| **III — Security by Default** | Fencing token validation on every response. Authenticated responder identity on every decision. Duplicate response prevention via serializable PostgreSQL isolation. Per-project authorization policies. Immutable audit entries for every state transition. |
| **IV — Technology Agnosticism** | All contracts in Protobuf. ApproverTarget is a polymorphic reference (UserRef/GroupRef/EscalationChainRef) with no identity provider coupling. The notification mechanism for reaching humans is deliberately unspecified — implementations may use email, Slack, web UI, or any other channel. |
| **V — Distributed Resilience** | InteractionRequests persisted in PostgreSQL, surviving node and control-plane restarts. Checkpoint-before-wait ensures no work is lost. Escalation is control-plane-owned and survives node crashes. Task redistribution (ADR-0014) works unchanged — the new Uruk receives the human response on the new node. Fencing tokens prevent stale decisions from being applied after redistribution. |
