# Critical Discrepancies Across ADRs

## 1. Uruk Lifecycle: Task-Scoped vs Multi-Task Long-Lived Worker

### Evidence

- Task-scoped lifecycle in execution model:
  - `docs/ADR/0013-uruk-execution-model.md:102` maps Uruk lifecycle directly to task state machine.
  - `docs/ADR/0013-uruk-execution-model.md:105`-`docs/ADR/0013-uruk-execution-model.md:108` describes spawn on `AssignTaskRequest`.
  - `docs/ADR/0013-uruk-execution-model.md:123`-`docs/ADR/0013-uruk-execution-model.md:126` describes terminal exit at task completion/failure/cancel.
- Routing lifecycle reinforces per-task Uruk instances:
  - `docs/ADR/0018-node-comms.md:49`-`docs/ADR/0018-node-comms.md:54` creates routing entry and spawns Uruk per assignment.
  - `docs/ADR/0018-node-comms.md:58`-`docs/ADR/0018-node-comms.md:61` removes entry on Uruk termination.
- Stateless-between-tasks requirement:
  - `docs/ADR/0014-task-state-and-working-memory.md:31`-`docs/ADR/0014-task-state-and-working-memory.md:35` requires redistribution to new Uruk and centralized durable state; Uruks are stateless between tasks.
- Conflicting statement in git ADR:
  - `docs/ADR/0021-agent-git-interaction.md:85`-`docs/ADR/0021-agent-git-interaction.md:87` ties workspace lifecycle to Uruk and states long-lived organizer Uruks keep workspace across tasks.
  - `docs/ADR/0021-agent-git-interaction.md:350`-`docs/ADR/0021-agent-git-interaction.md:353` assumes same Uruk receives multiple assignments sequentially.

### Why This Matters

These models imply different runtime architecture:
- Task worker model: one Uruk per task (current 0013/0014/0018 pattern).
- Role worker model: one long-lived Uruk handling multiple tasks (0021 assumption).

Without resolution, routing, fencing, checkpoint, workspace cleanup, and scheduling behavior are not implementable consistently.

### Resolution Needed

Choose one model explicitly and mark supersession:
1. Keep task-scoped Uruks: update ADR-0021 workspace text to be task-scoped.
2. Move to long-lived role workers: update ADR-0013/0014/0018 contracts and state machine semantics.

---

## 2. Completion Signaling: Final Text vs `task_complete`

### Evidence

- ADR-0015 allows completion by final text:
  - `docs/ADR/0015-capability-model.md:191`-`docs/ADR/0015-capability-model.md:194`
  - `docs/ADR/0015-capability-model.md:213`-`docs/ADR/0015-capability-model.md:215`
- ADR-0019 requires explicit `task_complete` tool only:
  - `docs/ADR/0019-uruk-ai-interaction.md:34`
  - `docs/ADR/0019-uruk-ai-interaction.md:146`
  - `docs/ADR/0019-uruk-ai-interaction.md:182`-`docs/ADR/0019-uruk-ai-interaction.md:185`

### Why This Matters

This changes termination semantics of the core ReAct loop. Implementers cannot safely infer whether text-only responses should terminate tasks.

### Resolution Needed

Declare ADR-0019 as superseding the completion rule in ADR-0015 (or explicitly reject `task_complete`-only and adjust ADR-0019).

---

## 3. Protected Operation Policy Conflict for Tags

### Evidence

- ADR-0012 branch protection table states protected tags require human approval:
  - `docs/ADR/0012-communication-channels.md:112`-`docs/ADR/0012-communication-channels.md:117`
- ADR-0012 validation rules only mention merge (not tag):
  - `docs/ADR/0012-communication-channels.md:122`-`docs/ADR/0012-communication-channels.md:124`
- ADR-0021 states tags are not subject to branch protection:
  - `docs/ADR/0021-agent-git-interaction.md:567`-`docs/ADR/0021-agent-git-interaction.md:573`

### Why This Matters

Security policy is contradictory. Depending on which text is followed, protected release tagging may bypass or require human approval.

### Resolution Needed

Normalize policy in one canonical place and update dependent ADRs:
1. Either require human approval for protected tags.
2. Or explicitly exempt tags and update ADR-0012 table and validation rules.

---

## 4. Human Interaction on Redistribution: Accept vs Reject Response

### Evidence

- ADR-0020 section says pending request survives crash/redistribution and response is delivered to new Uruk:
  - `docs/ADR/0020-human-workflow-interaction.md:200`-`docs/ADR/0020-human-workflow-interaction.md:205`
- ADR-0020 fencing validation says redistributed task causes token mismatch and response is rejected/expired:
  - `docs/ADR/0020-human-workflow-interaction.md:344`-`docs/ADR/0020-human-workflow-interaction.md:349`
- ADR-0020 consequences repeat rejection behavior:
  - `docs/ADR/0020-human-workflow-interaction.md:649`-`docs/ADR/0020-human-workflow-interaction.md:652`

### Why This Matters

This directly impacts user experience, audit trails, and retry/escalation logic.

### Resolution Needed

Choose one behavior:
1. Rebind pending interaction requests to new fencing token on redistribution.
2. Invalidate request on redistribution and force a new request.

Then align all affected sections in ADR-0020.
