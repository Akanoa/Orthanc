# Research: Human-Workflow Interaction

**Feature Branch**: `007-human-workflow-interaction`
**Date**: 2026-02-11
**Source**: [spec.md](spec.md), [plan.md](plan.md)

## Research Areas

### 1. Integration with the Task State Machine

**Decision**: Reuse the existing `TASK_STATUS_WAITING` state (ADR-0014) for tasks paused on human interaction. Introduce a new `WaitReason` enum to distinguish between waiting-for-child (existing) and waiting-for-human (new). The Uruk checkpoints before entering the waiting state, and the control plane holds the interaction request until a human responds.

**Rationale**: The task state machine (ADR-0014) already defines 8 states including `TASK_STATUS_WAITING`, which is used when an organizer Uruk waits for a child task to complete (ADR-0016). The waiting-for-human pattern is structurally identical: the Uruk pauses execution, checkpoints its state, and waits for an external signal to resume. Adding a new task state would require changes across all state machine consumers; reusing `WAITING` with a reason code is minimally invasive.

**Alternatives considered**:
- **New dedicated task state (e.g., `TASK_STATUS_AWAITING_HUMAN`)**: Rejected — adds a 9th state to the task state machine. All state-transition validators, UI displays, and observability dashboards would need updating. The functional behavior is identical to `WAITING`: Uruk is paused, checkpoint is persisted, signal wakes it up. Principle I prohibits unnecessary complexity.
- **Polling model (Uruk periodically checks for human response)**: Rejected — wastes compute resources while waiting, violates FR-003 ("without consuming compute resources for the paused task"). The signal-based wake-up via the Uruk's `select!` loop (ADR-0013) is the correct pattern.
- **Separate interaction-specific process alongside the Uruk**: Rejected — adds a parallel execution model. The Uruk already handles waiting via its signal channel (`mpsc::Receiver<UrukSignal>`). Human responses are routed as a new signal type.

**Design**: The interaction flow integrates with the existing Uruk signal mechanism:

```
1. Agent determines human interaction is needed
   (authorization gate, ambiguity detected, review required)

2. Uruk creates an InteractionRequest message:
   - interaction_type: AUTHORIZATION | CLARIFICATION | REVIEW
   - context: operation description, options, impact
   - correlation_id: links to current task + checkpoint
   - fencing_token: current task fencing token

3. Uruk sends InteractionRequest to control plane
   via a new RPC: InteractionService.RequestInteraction()
   → Control plane persists the request (PostgreSQL)
   → Control plane routes to appropriate human

4. Uruk checkpoints current state
   → Working memory entry: ENTRY_TYPE_STATUS_UPDATE
     (records that interaction was requested)
   → Task transitions: RUNNING → WAITING
   → WaitReason: WAIT_REASON_HUMAN_INTERACTION

5. Uruk enters select! loop waiting for signal:
   - UrukSignal::InteractionResponse(response)  [NEW]
   - UrukSignal::Cancel (existing)
   - UrukSignal::Revoke (existing)

6. When human responds:
   → Control plane validates response (identity, fencing token)
   → Control plane delivers via InteractionService.DeliverInteractionResponse()
   → Node routes to Uruk's signal channel
   → Uruk wakes up, processes response
   → Working memory entry: ENTRY_TYPE_DECISION
     (records the human's decision/answer)
   → Task transitions: WAITING → RUNNING
   → Uruk resumes execution with response in context
```

This design adds one new signal type (`InteractionResponse`) to the existing `UrukSignal` enum and one new wait reason, keeping changes minimal.

---

### 2. Interaction Request Routing and Escalation

**Decision**: The control plane routes interaction requests based on a per-project `AuthorizationPolicy` stored in PostgreSQL. Routing uses a two-level lookup: (1) match the operation type to a policy rule, (2) resolve the rule's approver target (individual, group, or escalation chain). Escalation is timer-driven by the control plane, not by the Uruk.

**Rationale**: The Uruk should not manage escalation logic — it is paused and should not consume resources (FR-003). The control plane, which already manages task state and has access to the authorization policy, is the natural owner of escalation timers. This also centralizes the escalation logic in one place rather than distributing it across nodes.

**Alternatives considered**:
- **Uruk manages its own escalation timers**: Rejected — the Uruk is paused (FR-003). If it's running timers, it's consuming resources. Additionally, if the Uruk crashes, the escalation state is lost. The control plane survives node failures and can continue escalation.
- **External escalation service**: Rejected — adds a new component. The control plane already has a scheduler (Pekko Scheduler) and can run periodic checks on pending interactions. Principle I prohibits unnecessary services.
- **Human-side escalation (manual re-routing)**: Rejected as the sole mechanism — requires human initiative. Automatic escalation is needed for unattended scenarios (FR-006, FR-010). Manual re-routing can be offered as an additional option.

**Design**: The routing and escalation pipeline:

```
Authorization Policy structure (per project):
  rules:
    - operation_pattern: "merge:protected_branch"
      interaction_type: AUTHORIZATION
      approver: escalation_chain_ref("merge-approvers")
      timeout_action: ESCALATE
    - operation_pattern: "commit:adr"
      interaction_type: REVIEW
      approver: group_ref("architects")
      timeout_action: SUSPEND
    - operation_pattern: "*"
      interaction_type: CLARIFICATION
      approver: user_ref("project_owner")
      timeout_action: SUSPEND

  escalation_chains:
    - name: "merge-approvers"
      levels:
        - approvers: [user_ref("lead_dev")]
          timeout_seconds: 3600   # 1 hour
        - approvers: [group_ref("senior_devs")]
          timeout_seconds: 7200   # 2 hours
        - approvers: [user_ref("project_owner")]
          timeout_seconds: 14400  # 4 hours (final level)
      exhausted_action: EXPIRE    # Task moves to suspended state

Routing flow:
  1. Match request's operation_type against rules (first match wins)
  2. Resolve approver target:
     - user_ref → deliver to specific user
     - group_ref → deliver to all members (first response wins, FR-011)
     - escalation_chain_ref → start at level 0
  3. Persist routing decision in InteractionRequest record
  4. Notify the target human(s) via control plane's notification mechanism

Escalation flow (control plane scheduler):
  1. Periodically scan pending InteractionRequests (configurable interval)
  2. For each request past its current level's timeout:
     a. Transition: current_level.status = ESCALATED
     b. Advance to next level in escalation chain
     c. Notify new approver set
     d. Record escalation in audit trail
  3. If all levels exhausted:
     a. Execute exhausted_action (EXPIRE or SUSPEND)
     b. Transition InteractionRequest to EXPIRED
     c. Task remains in WAITING state with a notification to task owner
```

**Group delivery semantics**: When a group is the approver target, the interaction request is delivered to all group members simultaneously. The first valid response is accepted (FR-011). Subsequent responses receive a "request already resolved" notification. This prevents conflicts and ensures fast resolution when any group member is available.

---

### 3. Interaction Request Lifecycle State Machine

**Decision**: The Interaction Request follows a 5-state lifecycle: `PENDING` → `ACKNOWLEDGED` → `RESOLVED` / `ESCALATED` → `EXPIRED`. Transitions are validated and audited. The `ESCALATED` state is transitional — it re-enters `PENDING` with a new approver target.

**Rationale**: The clarification session (2026-02-11) established the full lifecycle with `ACKNOWLEDGED` as an intermediate state. This enables tracking responsiveness (time from pending to acknowledged) and prevents unnecessary escalation of requests already being reviewed.

**Alternatives considered**: Evaluated during the clarification session. Option A (Simple: Pending → Resolved/Expired) was rejected because it lacks acknowledgment tracking. Option C (Minimal: Pending → Resolved) was rejected because it lacks escalation as a distinct state.

**Design**: State transition table:

```
State           Valid Transitions              Trigger
─────────────   ────────────────────────────   ──────────────────────────
PENDING         → ACKNOWLEDGED                 Human views the request
                → ESCALATED                    Timeout at current level
                → EXPIRED                      All escalation levels exhausted
                                               (or timeout with no escalation chain)

ACKNOWLEDGED    → RESOLVED                     Human submits response
                → ESCALATED                    Timeout after acknowledgment
                                               (configurable: acknowledge resets or
                                                does not reset escalation timer)

ESCALATED       → PENDING                      Re-routed to next approver
                                               (new approver level, same request)

RESOLVED        (terminal)                     —
EXPIRED         (terminal)                     —
```

Each transition produces an `InteractionAuditEntry`:
- `timestamp`: when the transition occurred
- `from_state` / `to_state`: states involved
- `actor`: human identity (for ACKNOWLEDGED, RESOLVED) or "system" (for ESCALATED, EXPIRED)
- `details`: structured payload (response content for RESOLVED, escalation level for ESCALATED)

**Acknowledge-resets-timer behavior**: Configurable per escalation chain. When enabled, acknowledging a request resets the escalation timer (giving the human more time to decide). When disabled, the timer runs from the original PENDING timestamp regardless of acknowledgment. Default: enabled (acknowledgment resets timer), because a human actively reviewing a request should not be prematurely escalated.

---

### 4. Intervention via Existing Directive Mechanism

**Decision**: Human intervention in running workflows reuses the existing `Directive` mechanism (ADR-0013, ADR-0018). A new `DIRECTIVE_HUMAN_INTERVENTION` type is added to the `DirectiveType` enum. The directive carries corrective guidance in its `reason` field. The Uruk processes this directive at its next checkpoint.

**Rationale**: The directive mechanism already provides: (1) control-plane-to-node delivery via heartbeat responses or direct RPC (ADR-0018), (2) idempotency via `directive_id` (FR-011 in 005-node-comms), (3) task targeting via `target_task_id`. Building a separate intervention channel would duplicate this infrastructure.

**Alternatives considered**:
- **Separate intervention RPC**: Rejected — duplicates the directive delivery pipeline. The control plane already delivers directives to nodes; adding another delivery mechanism increases complexity for no functional benefit.
- **Intervention as a special InteractionRequest**: Rejected — InteractionRequests flow from agent to human. Intervention flows from human to agent. Different direction, different semantics. Using InteractionRequest would require the Uruk to be "listening" for unsolicited requests, which conflicts with its signal-driven model.

**Design**:

```
New DirectiveType value:
  DIRECTIVE_HUMAN_INTERVENTION = 5

Directive message (existing structure, new usage):
  type: DIRECTIVE_HUMAN_INTERVENTION
  reason: "<structured corrective guidance from human>"
  directive_id: "<unique UUID>"
  target_task_id: "<task to intervene in>"

Uruk handling:
  1. Uruk receives directive via signal channel (existing path)
  2. At next checkpoint boundary, Uruk pauses
  3. Uruk creates WorkingMemoryEntry:
     entry_type: ENTRY_TYPE_STATUS_UPDATE
     payload: "Human intervention: <guidance>"
  4. Uruk incorporates guidance into context
     (guidance becomes part of conversation history)
  5. Uruk resumes execution with corrective context

The guidance is injected as a high-priority user message in the
next prompt assembly, ensuring the AI model sees it before producing
its next response.
```

This approach adds one enum value to `DirectiveType` and one handler in the Uruk's signal processing — no new services, RPCs, or delivery mechanisms.

---

### 5. Fencing Token Validation for Human Responses

**Decision**: The control plane validates the fencing token stored in the `InteractionRequest` against the task's current fencing token before delivering the response to the Uruk. If the tokens do not match (task was reassigned), the response is rejected, the interaction request is marked as `EXPIRED` with reason "fencing token mismatch", and the human is notified.

**Rationale**: Between the time a human receives an interaction request and the time they respond, the task may have been reassigned to a different node (node failure, rebalancing). The original Uruk's fencing token is no longer valid. Applying a human decision to a different Uruk instance without validation could cause inconsistent state. ADR-0014 establishes fencing tokens as the concurrency control mechanism; this feature extends that principle to human responses.

**Alternatives considered**:
- **No fencing token validation**: Rejected — a stale approval could be applied to a task that has already been reassigned and potentially completed or failed. This violates FR-007.
- **Allow stale responses with a warning**: Rejected — partial safety. Either the fencing token is valid (response is applied) or it's not (response is rejected). A warning without enforcement provides no real protection.
- **Re-issue the interaction request to the new Uruk**: Considered for future iteration. If a task is reassigned while an interaction is pending, the new Uruk would need to re-request the same interaction. This adds complexity (detecting pending interactions during task assignment) but could improve UX. Deferred to implementation.

**Design**:

```
Response delivery validation:
  1. Human submits response to InteractionRequest(id=X)
  2. Control plane loads InteractionRequest(id=X) from PostgreSQL
  3. Control plane loads current task state:
     task = getTask(interaction.task_id)
  4. Validate:
     a. interaction.fencing_token == task.fencing_token?
        → If NO: reject response, mark interaction EXPIRED,
          notify human: "Task was reassigned; your response
          is no longer applicable"
     b. interaction.status == PENDING or ACKNOWLEDGED?
        → If NO (already RESOLVED or EXPIRED): reject as duplicate
     c. task.status == WAITING?
        → If NO: reject (task may have been cancelled)
  5. If all valid:
     → Mark interaction RESOLVED
     → Deliver response to Uruk via signal channel
     → Record in audit trail
```

---

### 6. Review Gate Design

**Decision**: Review gates use the same `InteractionRequest` entity as authorization and clarification, with `interaction_type: REVIEW`. The key difference is the response schema: review responses include a `verdict` (approve/modify/reject) and optional `feedback` (structured comments). A "modify" verdict triggers a re-review cycle: the agent incorporates feedback, produces a new version, and submits a new review request.

**Rationale**: Reusing the same entity and lifecycle for reviews avoids creating a parallel system. The review flow is a variant of authorization (approve/reject) with an additional "modify" outcome that feeds back into the agent's workflow. The agent's handling of "modify" is analogous to how a Developer handles an Architect's revision request (ADR-0011).

**Alternatives considered**:
- **Separate ReviewRequest entity**: Rejected — duplicates the routing, escalation, auditing, and state machine infrastructure. The only difference is the response schema, which can be a variant within InteractionResponse.
- **Git-based review (pull request model)**: Deferred — a natural fit for code review (User Story 3), but requires git integration infrastructure not yet available. The current design supports it as a future delivery mechanism: the control plane could create a PR and route the review request via the git channel. For now, the text channel is sufficient.

**Design**: Review-specific response schema:

```
InteractionResponse for REVIEW type:
  verdict: APPROVE | MODIFY | REJECT
  feedback: [
    {
      section: "<which part of the deliverable>",
      comment: "<specific feedback>",
      severity: REQUIRED | SUGGESTION
    }
  ]

Agent handling:
  APPROVE → proceed to commit, record approval
  MODIFY  → incorporate REQUIRED feedback into deliverable,
            optionally incorporate SUGGESTION feedback,
            produce new version,
            submit new InteractionRequest(type: REVIEW)
            (new request, not same lifecycle — fresh ID)
  REJECT  → abort the deliverable, log rejection,
            escalate to parent task or report failure
```

**Re-review cycle limit**: To prevent infinite modify loops, a configurable maximum re-review count (default: 3) is enforced. After the limit, the next "modify" verdict automatically escalates to the next approver in the escalation chain (or suspends if no chain exists).
