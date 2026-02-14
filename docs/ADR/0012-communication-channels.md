# 0012: Communication Channels -- Dual-Channel Architecture

**Status**: Accepted
**Date**: 2026-02-09

## Context

Orthanc agents produce two fundamentally different types of output:

1. **Decisions and coordination**: "Implement this feature,"
   "I've finished the task," "This needs architecture review."
   These are textual, conversational, and time-sensitive.
2. **Codebase modifications**: Commits, branches, merges, tags.
   These are structured, persistent, and auditable through git
   history.

Mixing both types in a single channel creates problems:
- Coordination messages in git commits pollute the codebase history.
- Code diffs in a text message stream are unwieldy and lose git's
  built-in conflict detection and review tooling.

The [Orthanc Constitution](../../.specify/memory/constitution.md)
mandates:
- **Principle II (Contract-First Design)**: All boundaries between
  components must be defined as explicit contracts before
  implementation.
- **Principle III (Security by Default)**: All agent interactions
  must be authenticated and auditable.

Prior art from multi-agent systems favors hub-and-spoke messaging
for coordination and git-based artifact sharing for code. See
[research](../../specs/002-agent-roles-communication/research.md)
section 3 for detailed analysis.

## Decision

Orthanc defines two communication channels. All agent interaction
flows through one or both of these channels.

### Channel 1: Text Channel (Order/Response)

The text channel carries instructions, status updates, decisions,
and escalations between agents.

**Message Schema:**

```
Message {
  id:              string     // Unique message ID (UUID)
  correlation_id:  string     // Groups related messages for one task
  sender_role:     string     // Role name of sender
  recipient_role:  string     // Role name of recipient
  type:            enum       // order | response | escalation | peer | status
  task_ref:        string?    // Optional task ID reference
  payload:         string     // Message content
  timestamp:       datetime   // ISO 8601
}
```

**Routing Rules:**

| Sender Grade | Recipient Grade | Allowed Message Types |
|-------------|----------------|----------------------|
| Organizer | Executor | `order`, `status` |
| Executor | Organizer | `response`, `escalation`, `status` |
| Organizer | Organizer | `peer`, `status` |
| Executor | Executor | **NOT ALLOWED** |

**Validation Rules:**
- `sender_role` and `recipient_role` must exist in the role registry
  ([ADR-0011](0011-agent-roles.md)).
- `type` must be permitted by the sender's PermissionSet.
- Executor-to-executor messages are rejected by the routing layer.
- `correlation_id` must be present and non-empty.
- If `type` is `order`, the sender must hold `assign_task` authority.
- If `type` is `escalation`, the sender must be an executor-grade
  agent requesting organizer intervention.

**Synchronous vs Asynchronous:**
- `order` and `escalation` messages are **asynchronous by default**:
  the sender dispatches and continues (or waits, depending on task
  design). The recipient processes when ready.
- `status` messages are fire-and-forget (asynchronous, no response
  expected).
- `response` messages complete a request-response cycle initiated
  by an `order`. The correlation_id links them.
- `peer` messages between organizers are asynchronous -- organizers
  collaborate without blocking each other.

### Channel 2: Git Channel (Codebase Modification)

The git channel carries all codebase changes as recorded operations.

**Operation Schema:**

```
GitOperation {
  id:              string     // Unique operation ID (UUID)
  correlation_id:  string     // Same correlation space as text messages
  agent_role:      string     // Role of the performing agent
  operation:       enum       // commit | create_branch | merge | tag
  branch:          string     // Target branch name
  protected:       boolean    // Whether target is a protected branch
  human_approved:  boolean?   // Required true if protected + merge
  details:         string     // Commit message, branch name, tag, etc.
  timestamp:       datetime   // ISO 8601
}
```

**Branch Protection Rules:**

| Operation | Feature Branch | Protected Branch (main, release) |
|-----------|---------------|----------------------------------|
| `commit` | Allowed (if role has permission) | Not allowed directly |
| `create_branch` | Allowed | Not allowed |
| `merge` | Allowed (autonomous) | Requires `human_approved = true` |
| `tag` | Allowed | Requires `human_approved = true` |

**Validation Rules:**
- `agent_role` must have the corresponding git permission in its
  PermissionSet ([ADR-0011](0011-agent-roles.md)).
- If `protected = true` and `operation ∈ {merge, tag}`,
  `human_approved` must be `true`. The system blocks the operation
  until a human approves.
- All operations are attributable: agent identity, role, and
  timestamp are recorded.

### Cross-Channel References

The two channels share a **correlation_id** space. This enables
traceability across channels:

- A text channel `order` message dispatches a task with
  `correlation_id = "abc123"`.
- The executor's git commits for that task carry the same
  `correlation_id = "abc123"`.
- The executor's `response` message references the commit hash:
  "Task complete, see commit def456 (correlation: abc123)."

This creates a full audit trail: for any task, you can find all
text messages and all git operations by filtering on correlation_id.

### Routing Summary by Role

| Role | Text Channel Usage | Git Channel Usage |
|------|-------------------|-------------------|
| **Architect** | Sends orders to developers, peer messages to merge master, receives responses and escalations | Commits specs and designs to feature branches |
| **Merge Master** | Sends orders, peer messages to architect, requests human approval for protected merges | Merges feature branches, requests protected merges |
| **Developer** | Receives orders, sends responses and escalations | Commits code to feature branches |
| **Human** | Receives merge approval requests, sends approvals | Approves protected branch merges |

## Consequences

**What becomes easier:**
- Clean separation of concerns: coordination stays in text,
  artifacts stay in git.
- Full audit trail: correlation IDs link text and git operations
  for any task.
- Standard tooling: git provides built-in diff, merge conflict
  detection, and code review workflows.
- Security: branch protection rules enforce human oversight for
  production-affecting changes.
- Routing simplicity: the routing table is small and deterministic
  (4 sender/recipient combinations for text, 4 operations x 2
  branch types for git).

**What becomes harder:**
- Two channels to monitor: agents and humans must track both text
  and git activity to get the full picture.
- Cross-channel consistency: if a text message says "task complete"
  but the git commit is missing, the system must detect and handle
  the inconsistency.
- Message ordering: asynchronous text messages may arrive out of
  order. The system must handle this gracefully (correlation IDs
  help but don't guarantee ordering).

**Anti-patterns to avoid:**
- **Chatty git**: Using commit messages for coordination (e.g.,
  "Hey architect, what do you think?"). Keep coordination on the
  text channel.
- **Code in text**: Sending code snippets via text messages instead
  of committing to a branch. Loses diff tracking and review
  tooling.
- **Missing correlation**: Forgetting to set correlation_id on git
  operations, breaking the audit trail.

## Constitution Compliance

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Two channels is the minimum viable separation. No premature third channel. |
| II. Contract-First Design | PASS | Both channels have explicit message/operation schemas with validation rules. Versioned at v0.1. |
| III. Security by Default | PASS | All messages authenticated via role identity. Protected branches require human approval. Audit trail via correlation IDs. |
| IV. Technology Agnosticism | PASS | Schemas are technology-agnostic. No specific message broker, git platform, or transport prescribed. |
| V. Distributed Resilience | PASS | Asynchronous messaging tolerates agent unavailability. Git operations are inherently durable. Channel failure handling documented in edge cases. |
