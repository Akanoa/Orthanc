# Data Model: Agent Roles & Communication Architecture

**Feature**: 002-agent-roles-communication
**Date**: 2026-02-09

This data model describes the entities, relationships, and state
transitions for the agent tier/role/channel system. It is
technology-agnostic -- no specific database, language, or serialization
format is prescribed.

## Entities

### CapabilityGrade

Defines a recommended level of model capability.

| Attribute | Type | Description |
|-----------|------|-------------|
| name | string | Unique identifier (e.g., "executor", "organizer") |
| context_scope | enum | `task_scoped` or `project_scoped` |
| reasoning_depth | enum | `shallow` (apply instructions) or `deep` (make decisions) |
| description | text | Human-readable explanation of when to use this grade |

**Constraints**:
- `name` is unique.
- System ships with two built-in grades (executor, organizer).
- Grades are informational -- they suggest, not enforce.

### Role

Defines a named set of responsibilities and context ingestion rules.

| Attribute | Type | Description |
|-----------|------|-------------|
| name | string | Unique identifier (e.g., "architect", "merge_master", "developer") |
| description | text | Human-readable explanation of what this role does |
| context_profile | ContextProfile | What project context this role receives |
| permissions | PermissionSet | What actions this role may perform |
| default_grade | reference → CapabilityGrade | Suggested capability grade (preset) |
| peer_communication | boolean | Whether this role can communicate with same-tier peers |

**Constraints**:
- `name` is unique.
- System ships with three built-in roles (architect, merge_master, developer).
- New roles added via configuration, not code changes.

### ContextProfile

Defines what project context an agent in this role receives.

| Attribute | Type | Description |
|-----------|------|-------------|
| includes | list of string | Context categories to include (e.g., "constitution", "adrs", "specs", "source_files", "test_results") |
| scope | enum | `full` (entire project) or `filtered` (only task-relevant subset) |
| max_depth | optional int | How many levels of dependency context to include |

### PermissionSet

Defines what actions an agent in this role may perform.

| Attribute | Type | Description |
|-----------|------|-------------|
| text_channel | list of enum | Allowed text operations: `send_order`, `send_response`, `send_peer_message`, `escalate` |
| git_channel | list of enum | Allowed git operations: `commit`, `create_branch`, `merge_feature`, `request_protected_merge`, `tag` |
| authority | list of string | Domain-specific authorities: `approve_design`, `approve_merge`, `assign_task` |

### Message (Text Channel)

A structured message on the textual order/response channel.

| Attribute | Type | Description |
|-----------|------|-------------|
| id | string | Unique message identifier |
| correlation_id | string | Groups related messages (e.g., all messages for one task) |
| sender_role | reference → Role | Role of the sending agent |
| recipient_role | reference → Role | Role of the intended recipient |
| type | enum | `order`, `response`, `escalation`, `peer`, `status` |
| task_ref | optional reference → Task | Associated task, if any |
| payload | text | Message content |
| timestamp | datetime | When the message was sent |

**Constraints**:
- If sender's role has `peer_communication = false`, `type` MUST NOT be `peer`.
- If `type` is `order`, sender MUST have `assign_task` authority.
- If `type` is `escalation`, sender is an executor requesting organizer intervention.

### GitOperation (Git Channel)

A recorded operation on the git-based codebase channel.

| Attribute | Type | Description |
|-----------|------|-------------|
| id | string | Unique operation identifier |
| correlation_id | string | Same correlation space as text messages |
| agent_role | reference → Role | Role of the agent performing the operation |
| operation | enum | `commit`, `create_branch`, `merge`, `tag` |
| branch | string | Target branch |
| protected | boolean | Whether the target branch is protected |
| human_approved | optional boolean | Required if `protected = true` and `operation = merge` |
| details | text | Commit message, branch name, tag name, etc. |
| timestamp | datetime | When the operation occurred |

**Constraints**:
- If `protected = true` and `operation = merge`, then `human_approved` MUST be `true`.
- Agent MUST have the corresponding git permission in their role's PermissionSet.

### Task

A unit of work flowing through the system.

| Attribute | Type | Description |
|-----------|------|-------------|
| id | string | Unique task identifier |
| description | text | What needs to be done |
| assigned_role | reference → Role | Which role is responsible |
| dispatched_by | reference → Role | Which role created this task |
| status | enum | See state transitions below |
| result_channel | enum | `text`, `git`, `both` -- how the result is delivered |
| correlation_id | string | Groups all messages and git ops for this task |

## State Transitions

### Task Lifecycle

```
                    ┌──────────┐
                    │ created  │
                    └────┬─────┘
                         │ dispatch (text channel: order)
                         ▼
                    ┌──────────┐
              ┌─────│ assigned │
              │     └────┬─────┘
              │          │ agent starts work
              │          ▼
              │     ┌──────────┐
              │     │ running  │
              │     └────┬─────┘
              │          │
              │    ┌─────┼──────────┐
              │    │     │          │
              │    ▼     ▼          ▼
              │ ┌──────┐ ┌────────┐ ┌───────────┐
              │ │ done │ │ failed │ │ escalated │
              │ └──────┘ └───┬────┘ └─────┬─────┘
              │              │            │
              │              ▼            ▼
              │         (reassign)   (organizer
              │              │        handles)
              └──────────────┘
```

- **created → assigned**: Organizer dispatches task to executor via text channel.
- **assigned → running**: Executor acknowledges and begins work.
- **running → done**: Executor completes; result delivered via text and/or git channel.
- **running → failed**: Executor cannot complete; reports failure via text channel.
- **running → escalated**: Executor encounters decision beyond its authority; escalates to organizer via text channel.
- **failed → assigned**: Task reassigned (same or different agent).
- **escalated**: Organizer resolves the escalation, may split into sub-tasks.

## Relationships

```
CapabilityGrade  ◄─── default_grade ──── Role
                                          │
                          ┌───────────────┼───────────────┐
                          │               │               │
                    ContextProfile   PermissionSet      Task
                                                         │
                                              ┌──────────┼──────────┐
                                              │                     │
                                           Message            GitOperation
                                    (text channel)          (git channel)
```

- A **Role** has one **ContextProfile**, one **PermissionSet**, and a default **CapabilityGrade**.
- A **Task** is assigned to a **Role** and produces **Messages** and/or **GitOperations**.
- **Messages** and **GitOperations** share a `correlation_id` space for traceability.
