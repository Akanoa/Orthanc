# Contracts: Agent Roles & Communication Architecture

**Feature**: 002-agent-roles-communication
**Date**: 2026-02-09

## Overview

This feature is exploratory -- the deliverables are ADRs/RFCs, not
running code. The contracts defined here are **conceptual schemas**
describing the message formats and channel protocols. They will be
formalized into Protobuf/gRPC schemas (per ADR-0003) when
implementation begins.

## Text Channel Message Contract (v0.1)

The textual order/response channel carries structured messages
between agents.

```
Message {
  id:              string     // Unique message ID (UUID)
  correlation_id:  string     // Groups related messages for one task
  sender_role:     string     // Role name of sender (e.g., "architect")
  recipient_role:  string     // Role name of recipient (e.g., "developer")
  type:            enum       // order | response | escalation | peer | status
  task_ref:        string?    // Optional task ID reference
  payload:         string     // Message content (structured text)
  timestamp:       datetime   // ISO 8601 timestamp
}
```

### Routing Rules

| Sender Grade | Recipient Grade | Allowed Types |
|-------------|----------------|---------------|
| Organizer | Executor | order, status |
| Executor | Organizer | response, escalation, status |
| Organizer | Organizer | peer, status |
| Executor | Executor | **NOT ALLOWED** |

### Validation Rules

- `sender_role` MUST exist in the role registry.
- `recipient_role` MUST exist in the role registry.
- `type` MUST be permitted by sender's PermissionSet.
- Executor-to-executor messages MUST be rejected.
- `correlation_id` MUST be present and non-empty.

## Git Channel Operation Contract (v0.1)

The git-based channel carries codebase modifications as recorded
operations.

```
GitOperation {
  id:              string     // Unique operation ID (UUID)
  correlation_id:  string     // Same space as text channel messages
  agent_role:      string     // Role of the performing agent
  operation:       enum       // commit | create_branch | merge | tag
  branch:          string     // Target branch name
  protected:       boolean    // Whether target is a protected branch
  human_approved:  boolean?   // Required true if protected + merge
  details:         string     // Commit message, branch name, tag, etc.
  timestamp:       datetime   // ISO 8601 timestamp
}
```

### Branch Protection Rules

| Operation | Feature Branch | Protected Branch (main, release) |
|-----------|---------------|----------------------------------|
| commit | Allowed (if role has permission) | Not allowed directly |
| create_branch | Allowed | Not allowed |
| merge | Allowed (autonomous) | Requires `human_approved = true` |
| tag | Allowed | Requires `human_approved = true` |

### Validation Rules

- `agent_role` MUST have the corresponding git permission.
- If `protected = true` and `operation = merge`, `human_approved` MUST be `true`.
- All operations MUST be attributable (agent identity traceable).

## Versioning

These contracts follow semantic versioning:
- **v0.1**: Conceptual schemas (this document). Not implemented.
- **v1.0**: Formalized as Protobuf messages when implementation begins.
- Breaking changes require a MAJOR version bump per Constitution
  Principle II (Contract-First Design).
