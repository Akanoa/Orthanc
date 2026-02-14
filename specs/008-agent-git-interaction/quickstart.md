# Quickstart: Agent-Git Interaction

**Feature**: 008-agent-git-interaction | **Date**: 2026-02-14

## What This Feature Defines

Architecture and contracts for how Uruks (AI agents) interact with git repositories: cloning, reading, committing, branching, and merging. The deliverables are:

1. **ADR-0021** — Architecture decision record capturing workspace provisioning, divergence handling, credential injection, and provider abstraction decisions
2. **Proto contracts** — `orthanc.git.v1` package extending the existing capability and observability model
3. **Data model** — Entity definitions for GitWorkspace, GitOperation, BranchPolicy, FileScope, MergeRequest

## Key Decisions

| Decision | Choice | Rationale |
|----------|--------|-----------|
| Workspace provisioning | `git clone` per Uruk (not worktrees) | Uruks are distributed across nodes; no shared filesystem |
| Clone depth | Shallow (`--depth 1`) for executors, full for organizers | Minimizes bandwidth/disk for Developer agents; Architect/Merge Master need history |
| Git library | Hybrid: git2-rs (local reads) + git CLI (network ops, rebase, merge) | git2-rs lacks shallow clone, reliable auth, and rebase correctness |
| Divergence handling | Fetch + rebase + push; escalate on content conflict | Keeps linear history; organizer intervention only when genuinely needed |
| Credential injection | GIT_ASKPASS + Unix socket broker (HTTPS); per-Uruk ssh-agent (SSH) | Credentials never in env vars, process listings, working memory, or logs |
| Merge serialization | Control-plane distributed lock per target branch | Prevents race conditions; integrates with ADR-0020 authorization gate |
| Workspace lifecycle | Tied to Uruk, not tasks; cleanup at decommissioning | Architect retains workspace across tasks; executor cleaned up with Uruk |

## Architecture Overview

```
┌─────────────────────────────────────────────────────────────┐
│ Control Plane (Scala/Pekko)                                 │
│                                                             │
│  BranchPolicy ──→ Task Assignment (WorkspaceConfig)         │
│  MergeCoordinationService ──→ Lock + Authorization (ADR-0020)│
│  CredentialService ──→ Provision/Renew/Revoke               │
│  GitOperationEvent ←── Observability Stream                 │
└──────────────────────┬──────────────────────────────────────┘
                       │ gRPC (mTLS) — ADR-0017/0018
┌──────────────────────┴──────────────────────────────────────┐
│ Node Agent (Rust/Tokio)                                     │
│                                                             │
│  Credential Broker ── Unix socket per Uruk                  │
│  ┌────────────────────────────────────────────────────────┐ │
│  │ Uruk (AI Agent ReAct Loop)                             │ │
│  │                                                        │ │
│  │  git_read ──→ git2-rs (local, at specific ref)         │ │
│  │  git_commit ──→ git CLI (stage + commit + push)        │ │
│  │  git_branch ──→ git CLI (create from base)             │ │
│  │  git_merge ──→ MergeCoordinationService + git CLI      │ │
│  │                                                        │ │
│  │  FileScope enforcement on all write operations         │ │
│  │  GIT_ASKPASS → broker socket → credential (HTTPS)      │ │
│  │  SSH_AUTH_SOCK → per-Uruk ssh-agent (SSH)              │ │
│  └────────────────────────────────────────────────────────┘ │
│  GitWorkspace: /workspaces/{uruk_id}/{project_id}/          │
└─────────────────────────────────────────────────────────────┘
```

## Capabilities Defined

Extending the capability model (ADR-0015):

| Capability | Grade | Description |
|-----------|-------|-------------|
| `git_read` | Executor | Read file(s) at a specific git ref. Unscoped (any file). Uses git2-rs. |
| `git_commit` | Executor | Stage files, commit with structured message, push to assigned branch. FileScope enforced. Uses git CLI. |
| `git_branch` | Organizer | Create/delete feature branches from a base. Uses git CLI. |
| `git_merge` | Organizer | Merge source into target branch via MergeCoordinationService. Uses git CLI. |

## Proto Contract Summary

**Package**: `orthanc.git.v1`

**Services**:
- `CredentialService` — Control plane → Node agent credential lifecycle
- `MergeCoordinationService` — Node agent → Control plane merge serialization

**Extensions to existing protos**:
- `AssignTaskRequest` ← `WorkspaceConfig` (workspace provisioning config)
- `StepCompletionReport` ← `GitStepResult` (commit SHA linkage)
- `UrukEventType` ← `EVENT_TYPE_GIT_OPERATION` (observability)

## Out of Scope

- CI/CD pipeline triggering (deferred to platform-integration feature)
- Git-LFS detailed handling (separate ADR)

## Prerequisites

- ADR-0012 (Dual-Channel Communication) — git channel formalization
- ADR-0015 (Capability Model) — `git_commit`, `git_read` built-in capabilities
- ADR-0020 (Human-Workflow Interaction) — merge authorization gates
- ADR-0017/0018 (Node Communication) — mTLS gRPC channel for credential delivery

## Deliverables (Complete)

| Artifact | Path | Status |
|----------|------|--------|
| ADR-0021 | `docs/ADR/0021-agent-git-interaction.md` | Accepted |
| Proto (canonical) | `proto/orthanc/git/v1/git_operations.proto` | Compiles |
| Proto (spec) | `specs/008-agent-git-interaction/contracts/git_operations.proto` | Documentation-only |
| ADR index | `docs/ADR/README.md` | Updated |

## Reading Order

1. This quickstart (overview)
2. `spec.md` — Requirements and user stories
3. `research.md` — Research topics (git library, credentials, merge serialization)
4. `data-model.md` — Entity definitions and state machines
5. `contracts/git_operations.proto` — Full proto contract with comments
6. `docs/ADR/0021-agent-git-interaction.md` — Architecture decision record (14 sections)
