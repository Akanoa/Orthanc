# Quickstart: Agent Roles & Communication Architecture

**Feature**: 002-agent-roles-communication
**Date**: 2026-02-09

## What This Feature Produces

This is an exploratory feature. No code is written. The deliverables
are architecture decision records that define how Orthanc's AI agents
are organized and communicate.

## Key Concepts

### 1. Capability Grades (Executor / Organizer)

Agents are graded into two tiers based on the **context they need**,
not the model that runs them:

- **Executor**: Task-scoped context. Receives a specific assignment
  and returns a result. Suggested for cheaper, faster models.
- **Organizer**: Project-scoped context. Holds the full vision,
  makes architectural and merge decisions. Suggested for more
  capable models.

Grades are **presets, not bindings**. You can run any model in any
role. The system suggests; you decide.

### 2. Roles (Context Ingestion Profiles)

A role defines what an agent does and what context it receives:

| Role | Does What | Sees What | Default Grade |
|------|-----------|-----------|---------------|
| Architect | Design decisions, spec approval | Full project context | Organizer |
| Merge Master | Branch review, merge control | Branch state, PRs, CI | Organizer |
| Developer | Code implementation | Assigned task + relevant files | Executor |

Roles are extensible: add new roles via configuration, not code.

### 3. Communication Channels

Agents communicate through two channels:

- **Text Channel**: Orders, responses, status updates, escalations.
  Think of it as the team chat.
- **Git Channel**: Code commits, branches, merges, tags. Think of
  it as the shared codebase.

Routing rules:
- Organizers can talk to each other (peer-to-peer).
- Executors only talk to their dispatching organizer (no lateral
  communication).
- Protected branches (main, release) require human approval to
  merge.

## How to Read the ADRs

When this feature completes, it produces ADRs in `docs/ADR/`:

1. **ADR-0010: Agent Capability Grades** -- Defines executor and
   organizer tiers, pertinence grading, preset system.
2. **ADR-0011: Agent Role Taxonomy** -- Defines the three initial
   roles, extensibility mechanism, authority boundaries.
3. **ADR-0012: Communication Channels** -- Defines the two-channel
   model, message formats, routing rules, branch protection.

Each ADR follows the standard format (Context, Decision,
Consequences) and includes a constitution compliance check.

## Example Workflow

A user requests a new feature:

```
1. User → Architect (text):    "Add user profile page"
2. Architect designs approach   (thinks, writes spec)
3. Architect → Developer (text): "Implement profile component per spec"
4. Developer implements          (git: commits on feature branch)
5. Developer → Architect (text): "Done, see commit abc123"
6. Architect → Merge Master (text): "Review and merge feature/profile"
7. Merge Master reviews          (git: reads branch diff)
8. Merge Master merges           (git: merge to feature integration)
9. Merge Master → Human (text):  "Ready for main, approve?"
10. Human approves               (git: merge to main)
```

## Related Documents

- [Specification](spec.md)
- [Research](research.md)
- [Data Model](data-model.md)
- [Contracts](contracts/README.md)
- [Constitution](../../.specify/memory/constitution.md)
