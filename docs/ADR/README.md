# Architecture Decision Records

This directory contains the Architecture Decision Records (ADRs) for
the Orthanc project -- a distributed orchestrator for AI agents.

## Format

Each ADR follows this structure:

```markdown
# NNNN: Title

**Status**: Accepted | Superseded | Deprecated
**Date**: YYYY-MM-DD
**Supersedes**: (if applicable)
**Superseded by**: (if applicable)

## Context

What is the issue that we're seeing that is motivating this decision?

## Decision

What is the change that we're proposing and/or doing?

## Consequences

What becomes easier or more difficult to do because of this change?
```

## Numbering Convention

ADRs are numbered sequentially: `0001`, `0002`, etc. Numbers are never
reused. If a decision is reversed, the original ADR is marked
"Superseded" and a new ADR is created.

## Index

| ADR | Title | Status |
|-----|-------|--------|
| [0001](0001-hybrid-architecture.md) | Hybrid Architecture: Scala Control Plane + Rust Node Agents | Accepted |
| [0002](0002-primary-languages.md) | Primary Languages: Scala 3.5+ and Rust | Accepted |
| [0003](0003-cross-language-idl.md) | Cross-Language IDL: Protobuf/gRPC | Accepted |
| [0004](0004-control-plane-web-framework.md) | Control Plane Web Framework: Pekko HTTP + Tapir | Accepted |
| [0005](0005-persistent-storage.md) | Persistent Storage: ScalikeJDBC + PostgreSQL + Flyway | Accepted |
| [0006](0006-inter-node-transport.md) | Inter-Node Transport: Pekko gRPC + Pekko Cluster | Accepted |
| [0007](0007-authentication.md) | Authentication: Passkey/WebAuthn via Yubico | Accepted |
| ~~0008~~ | ~~Frontend: Scala.js + Laminar (MVP)~~ | Moved to [RFC](../RFC/0008-frontend.md) |
| [0009](0009-ai-provider-integration.md) | AI Provider Integration: Custom Adapter Trait | Accepted |
| [0010](0010-agent-tiers.md) | Agent Capability Grades: Executor / Organizer | Accepted |
| [0011](0011-agent-roles.md) | Agent Role Taxonomy | Accepted |
| [0012](0012-communication-channels.md) | Communication Channels: Dual-Channel Architecture | Accepted |
| [0013](0013-uruk-execution-model.md) | Uruk Execution Model | Accepted |
| [0014](0014-task-state-and-working-memory.md) | Task State and Working Memory | Accepted |
| [0015](0015-capability-model.md) | Capability Model | Accepted |
| [0016](0016-task-tree-and-quotas.md) | Task Tree and Quotas | Accepted |
| [0017](0017-node-enrollment.md) | Node Enrollment and Project Identity | Accepted |
| [0018](0018-node-comms.md) | Node-to-Control-Plane Communication | Accepted |
| [0019](0019-uruk-ai-interaction.md) | Uruk–AI Agent Interaction | Accepted |
| [0020](0020-human-workflow-interaction.md) | Human-Workflow Interaction | Accepted |
| [0021](0021-agent-git-interaction.md) | Agent-Git Interaction | Accepted |
| [0022](0022-formal-verification-tooling.md) | Formal Verification Tooling | Accepted |

## Technology Decisions

| Domain | Decision | ADR |
|--------|----------|-----|
| Architecture | Hybrid: Scala control plane + Rust node agents | [ADR-0001](0001-hybrid-architecture.md) |
| Languages | Scala 3.5+ / JVM 21 + Rust stable | [ADR-0002](0002-primary-languages.md) |
| IDL / RPC | Protobuf / gRPC | [ADR-0003](0003-cross-language-idl.md) |
| Web framework | Pekko HTTP + Tapir | [ADR-0004](0004-control-plane-web-framework.md) |
| Storage | ScalikeJDBC + PostgreSQL + Flyway | [ADR-0005](0005-persistent-storage.md) |
| Transport | Pekko gRPC + Pekko Cluster Remoting | [ADR-0006](0006-inter-node-transport.md) |
| Authentication | Passkey / WebAuthn (Yubico) | [ADR-0007](0007-authentication.md) |
| AI integration | Custom adapter trait (sttp / reqwest) | [ADR-0009](0009-ai-provider-integration.md) |
| Agent tiers | Executor / Organizer capability grades | [ADR-0010](0010-agent-tiers.md) |
| Agent roles | Architect, Developer, Merge Master, etc. | [ADR-0011](0011-agent-roles.md) |
| Communication | Dual-channel: text + git | [ADR-0012](0012-communication-channels.md) |
| Execution model | Tokio-based channel-driven actors (Uruk) | [ADR-0013](0013-uruk-execution-model.md) |
| Task state | 8-state machine with step-based checkpointing | [ADR-0014](0014-task-state-and-working-memory.md) |
| Capabilities | Pluggable trait system with ReAct loop | [ADR-0015](0015-capability-model.md) |
| Task trees | Parent-child decomposition with quota enforcement | [ADR-0016](0016-task-tree-and-quotas.md) |
| Node enrollment | Token-based enrollment with mTLS credentials | [ADR-0017](0017-node-enrollment.md) |
| Node comms | Routing table + dispatch pipeline | [ADR-0018](0018-node-comms.md) |
| AI interaction | Prompt assembly + ReAct conversation + summarization | [ADR-0019](0019-uruk-ai-interaction.md) |
| Human workflow | Authorization, clarification, review, intervention | [ADR-0020](0020-human-workflow-interaction.md) |
| Git interaction | Workspace provisioning + credential injection + merge coordination | [ADR-0021](0021-agent-git-interaction.md) |
| Formal verification | TLA+ (model checking) + Dafny (algorithmic proofs) | [ADR-0022](0022-formal-verification-tooling.md) |

## Agent Interaction Model

ADRs 0010-0012 define Orthanc's agent architecture. This section
shows how they work together.

### Interaction Matrix (Role x Channel x Operation)

| Role | Text Channel | Git Channel |
|------|-------------|-------------|
| **Architect** (organizer) | Send orders to developers, peer messages to merge master, receive responses/escalations | Commit specs/designs to feature branches |
| **Merge Master** (organizer) | Send orders, peer messages to architect, request human approval | Merge feature branches, request protected merges |
| **Developer** (executor) | Receive orders, send responses/escalations | Commit code to feature branches |
| **Human** | Receive/approve merge requests | Approve protected branch merges |

### End-to-End Workflow: Feature Request

```
Step  Role           Tier       Channel   Action
----  ----           ----       -------   ------
 1    Human          --         text  →   Submit feature request to Architect
 2    Architect      organizer  text      Design approach, write spec
 3    Architect      organizer  git       Commit spec to feature branch
 4    Architect      organizer  text  →   Dispatch implementation tasks to Developer(s)
 5    Developer      executor   git       Implement on feature branch (commits)
 6    Developer      executor   text  →   Report completion with commit reference
 7    Architect      organizer  text  →   Request Merge Master review
 8    Merge Master   organizer  git       Review feature branch diff
 9    Merge Master   organizer  git       Merge to feature integration branch (autonomous)
10    Merge Master   organizer  text  →   Request human approval for main merge
11    Human          --         git       Approve merge to main
```

Every step maps to a specific role, capability grade, and channel
with no ambiguity. Correlation IDs link all text messages and git
operations for full traceability.

### Escalation Flow

```
Developer (executor) encounters decision beyond authority
  → sends escalation message (text channel) to Architect
  → Architect resolves (may split task, make decision, re-scope)
  → Developer receives updated instructions (text channel)
  → Developer resumes work (git channel)
```

### Gap Check

Every role has at least one channel for every operation it needs:
- Architect: orders (text), designs (git), peer coordination (text)
- Merge Master: merge (git), approval requests (text), peer (text)
- Developer: code (git), responses (text), escalation (text)
- No role is missing a channel for any required operation.

## Data-Plane Architecture

ADRs 0013-0016 define Orthanc's data-plane execution model -- how
tasks are actually executed on Rust node agents once the control
plane dispatches them.

### ADR Relationships

```
ADR-0013: Uruk Execution Model
  └─ Defines the async runtime: tokio::spawn, mpsc channels,
     CancellationToken, Semaphore, TaskTracker
  └─ Foundation for all data-plane behavior

ADR-0014: Task State and Working Memory
  └─ 8-state lifecycle, fencing tokens, step-based checkpointing
  └─ Crash recovery via redistribution from last checkpoint
  └─ Depends on ADR-0013 (Uruk lifecycle drives state transitions)

ADR-0015: Capability Model
  └─ Pluggable #[async_trait] Capability trait + registry
  └─ ReAct loop: AI-driven tool selection within structural templates
  └─ Depends on ADR-0013 (select! loop dispatches capabilities)
  └─ Depends on ADR-0014 (steps produce checkpoints and working memory)

ADR-0016: Task Tree and Quotas
  └─ Parent-child task trees, quota enforcement, orphan handling
  └─ Spawn protocol: organizer requests → control plane validates
  └─ Depends on ADR-0013 (UrukSignal::ChildCompleted for fan-in)
  └─ Depends on ADR-0014 (fencing tokens, task state machine)
  └─ Depends on ADR-0015 (spawn_child capability)
```

### Data-Plane Workflow: Task Execution

```
Step  Component        Action
----  ---------        ------
 1    Control Plane    Dispatch AssignTaskRequest via gRPC (uruk_task.proto)
 2    Node Agent       Acquire Semaphore permit, spawn Uruk (tokio::spawn)
 3    Uruk             Enter select! loop, execute capability steps
 4    Uruk             After each step: PersistCheckpoint → ReportStepCompletion
 5    Uruk             If spawn needed: RequestSpawn → await ChildCompleted
 6    Uruk             On completion: send response (text channel) + commit (git channel)
 7    Node Agent       Release Semaphore permit, Uruk task exits
```

On failure at any step, the control plane detects the missed
heartbeat, redistributes the task to a new Uruk on any available
node, and the new Uruk resumes from the last checkpoint.

### Contracts

The data-plane defines three Protobuf service contracts in
`proto/orthanc/uruk/v1/`:

| Proto File | Service | Direction | Scope |
|---|---|---|---|
| `uruk_task.proto` | `TaskService` | Node Agent → Control Plane | Task assignment, checkpoints, cancellation |
| `uruk_execution.proto` | `ExecutionService` | Bidirectional | Spawning, step completion, child results |
| `uruk_observability.proto` | `ObservabilityService` | Bidirectional | Heartbeats, events, fleet status |

## Node Enrollment

ADR-0017 defines how data-plane nodes securely join projects and
how work is scoped to organizational units.

### Architecture

```
ADR-0017: Node Enrollment and Project Identity
  └─ Project entity: organizational unit owning nodes and tasks
  └─ Token-based enrollment (GitLab CI runner model)
  └─ Per-project mTLS credentials for all post-enrollment RPCs
  └─ Multi-project resource partitioning via reservation ledger
  └─ Heartbeat-based automatic decommissioning per project
  └─ Depends on ADR-0007 (passkey auth for project owners)
  └─ Depends on ADR-0013 (heartbeat mechanism, drain directives)
  └─ Depends on ADR-0014 (task redistribution on credential revocation)
```

### Enrollment Flow

```
Step  Component        Action
----  ---------        ------
 1    Project Owner    CreateEnrollmentToken (resource envelope, expiration)
 2    (out-of-band)    Deliver token + control plane URL to node operator
 3    Node Agent       EnrollNode (token, capacity declaration)
 4    Control Plane    Validate token, check capacity, enforce tenant caps
 5    Control Plane    Atomic: insert registration + issue X.509 certificate
 6    Node Agent       Receive credential, begin per-project heartbeat stream
```

### Contracts

| Proto File | Service | Package | Scope |
|---|---|---|---|
| `node_enrollment.proto` | `NodeEnrollmentService` | `orthanc.enrollment.v1` | Token lifecycle, enrollment, unenrollment, credential rotation |
| `node_enrollment_ext.proto` | *(documentation only)* | `orthanc.enrollment.v1` | Backward-compatible extensions to existing `orthanc.uruk.v1` messages |

## Node Communication

ADR-0018 defines how the Scala/JVM control plane and Rust node agents
communicate after enrollment. It builds on ADR-0017 (enrollment) and
the data-plane ADRs (0013-0016).

### Message Flow

```
Control Plane (Scala/Pekko)
       │
       │  Per-project gRPC channel (mTLS)
       │
       ▼
  Node Agent (Rust)
       │
       ├─ 1. Authenticate: extract project_id from TLS cert
       ├─ 2. Extract: task_id from proto message
       ├─ 3. Route: lookup (project_id, task_id) in routing table
       ├─ 4. Validate: check fencing_token matches
       ├─ 5. Dispatch: send to Uruk's signal channel
       └─ 6. Return: DispatchResult to caller
              │
              ├──► Uruk-A (Project X, Task 1)
              ├──► Uruk-B (Project X, Task 2)
              └──► Uruk-C (Project Y, Task 3)
```

### Contracts

| Proto File | Package | Type | Scope |
|---|---|---|---|
| `uruk_task.proto` | `orthanc.uruk.v1` | Extended | `project_id` on `AssignTaskRequest` (field 17) |
| `uruk_execution.proto` | `orthanc.uruk.v1` | Extended | `project_id` on `SpawnRequest` (5), `parent_project_id` on `ChildResultDelivery` (7) |
| `uruk_observability.proto` | `orthanc.uruk.v1` | Extended | `project_id` on `HeartbeatRequest`/`ResourceUsage` (8), `directive_id`/`target_task_id` on `Directive` (3,4), `DIRECTIVE_UNENROLL_PROJECT` (4) |
| `node_routing.proto` | `orthanc.node.v1` | New | `RoutingTableEntry`, `ProjectConnection`, `ProjectConnectionStatus`, `DispatchResult` |

## Uruk–AI Interaction

ADR-0019 defines how the Uruk communicates with AI agents during
task execution. It builds on the data-plane ADRs (0013-0016) and
the AI provider adapter (ADR-0009).

### Architecture

```
ADR-0019: Uruk–AI Agent Interaction
  └─ Prompt assembly pipeline (role + task + context + history + tools)
  └─ Provider-agnostic ConversationMessage format
  └─ ReAct conversation loop (ai_complete → classify → dispatch → loop)
  └─ task_complete built-in tool for explicit completion signaling
  └─ Incremental context summarization with priority ranking
  └─ Depends on ADR-0009 (AI provider adapter trait)
  └─ Depends on ADR-0011 (agent roles, scoped context)
  └─ Depends on ADR-0013 (select! loop, signal channels)
  └─ Depends on ADR-0014 (working memory, checkpointing)
  └─ Depends on ADR-0015 (capability model, ReAct loop)
```

### Contracts

| Proto File | Package | Type | Scope |
|---|---|---|---|
| `uruk_task.proto` | `orthanc.uruk.v1` | Extended | `SummarizationConfig` (field 18), `ConversationConfig` (field 19) on `AssignTaskRequest` |
| `uruk_execution.proto` | `orthanc.uruk.v1` | Extended | `ConversationTurnReport` (field 6) on `StepCompletionReport` |
| `uruk_observability.proto` | `orthanc.uruk.v1` | Extended | 5 new `UrukEventType` values (15-19) |

## Human-Workflow Interaction

ADR-0020 defines how humans interact with automated agent workflows.
It builds on the dual-channel architecture (ADR-0012), task state
machine (ADR-0014), directive mechanism (ADR-0018), and working
memory (ADR-0019).

### Architecture

```
ADR-0020: Human-Workflow Interaction
  └─ InteractionRequest entity (5-state lifecycle, PostgreSQL-persisted)
  └─ 4 interaction patterns: authorization, clarification, review, intervention
  └─ AuthorizationPolicy: per-project routing rules (first match wins)
  └─ EscalationChain: control-plane-owned timeout-driven escalation
  └─ Fencing token validation on human responses
  └─ Intervention via DIRECTIVE_HUMAN_INTERVENTION (reuses directive pipeline)
  └─ Depends on ADR-0012 (dual-channel, correlation IDs)
  └─ Depends on ADR-0013 (select! loop, UrukSignal)
  └─ Depends on ADR-0014 (TASK_STATUS_WAITING, fencing tokens, checkpointing)
  └─ Depends on ADR-0018 (directive delivery, inbound dispatch pipeline)
  └─ Depends on ADR-0019 (working memory, prompt assembly, event types)
```

### Interaction Flow

```
Agent (Uruk)                   Control Plane                    Human
    │                              │                              │
    │  InteractionRequest          │                              │
    ├─────────────────────────────►│  Persist + route via policy  │
    │                              ├─────────────────────────────►│
    │  Checkpoint + WAITING        │                              │
    │                              │  Acknowledge                 │
    │                              │◄─────────────────────────────┤
    │                              │  Submit response             │
    │                              │◄─────────────────────────────┤
    │                              │  Validate fencing token      │
    │  UrukSignal::InteractionResp │                              │
    │◄─────────────────────────────┤                              │
    │  Record in working memory    │                              │
    │  Resume: WAITING → RUNNING   │                              │
```

### Contracts

| Proto File | Package | Type | Scope |
|---|---|---|---|
| `interaction.proto` | `orthanc.interaction.v1` | New | `InteractionService` (4 RPCs), request/response messages, policy configuration, audit entries |
| `uruk_task.proto` | `orthanc.uruk.v1` | Extended | `WaitReason` enum (new), `ENTRY_TYPE_HUMAN_DECISION = 10` |
| `uruk_observability.proto` | `orthanc.uruk.v1` | Extended | `DIRECTIVE_HUMAN_INTERVENTION = 5`, `UrukEventType` values 20-23 |

## Agent-Git Interaction

ADR-0021 formalizes the git channel declared in ADR-0012. It defines
how Uruks clone repositories, commit changes, handle divergence,
merge branches, and manage credentials — all without exposing
credential material to AI working memory.

### Architecture

```
Control Plane (Scala/Pekko)
       │
       ├─ CredentialService ──────► Provision/Renew/Revoke credentials
       ├─ MergeCoordinationService ► Serialize merges, authorization gates
       │
       │  Per-project gRPC channel (mTLS)
       │
       ▼
  Node Agent (Rust)
       │
       ├─ Credential Broker (Unix socket per Uruk)
       │     └─ GIT_ASKPASS helper → HTTPS tokens
       │     └─ ssh-agent + memfd_create → SSH keys
       │
       ├─ GitWorkspace (per Uruk, per project)
       │     └─ Shallow clone (executor) or full clone (organizer)
       │     └─ Lazy provisioning on first git capability invocation
       │
       └─ Git Capabilities
             ├─ git_read (executor) ── git2-rs local reads
             ├─ git_commit (executor) ── git2-rs stage/commit + git CLI push
             ├─ git_branch (organizer) ── git CLI branch/tag management
             └─ git_merge (organizer) ── git CLI merge + control-plane lock
```

### Key Decisions

| Topic | Decision | ADR Section |
|-------|----------|-------------|
| Workspace provisioning | `git clone` per Uruk (not worktrees) | §1 |
| Git library | Hybrid: git2-rs (local) + git CLI (network) | §2 |
| Divergence handling | Fetch + rebase; escalate on content conflicts | §4 |
| Credential injection | GIT_ASKPASS + socket broker (HTTPS); ssh-agent + memfd_create (SSH) | §5 |
| Merge serialization | Control-plane distributed lock per target branch | §8 |
| Provider abstraction | Control-plane-only configuration; zero agent changes on provider switch | §13 |

### Contracts

| Proto File | Package | Type | Scope |
|---|---|---|---|
| `git_operations.proto` | `orthanc.git.v1` | New | `CredentialService` (3 RPCs), `MergeCoordinationService` (2 RPCs), workspace/event/policy messages |
| `uruk_task.proto` | `orthanc.uruk.v1` | Extended | `WorkspaceConfig` (field 20) on `AssignTaskRequest` |
| `uruk_execution.proto` | `orthanc.uruk.v1` | Extended | `GitStepResult` (field 7) on `StepCompletionReport` |
| `uruk_observability.proto` | `orthanc.uruk.v1` | Extended | `EVENT_TYPE_GIT_OPERATION = 24` |

## ADR Pre-Merge Checklist

Before merging any new or modified ADR, verify the following:

1. **Cross-reference validation**: All `[ADR-NNNN](NNNN-filename.md)`
   links resolve to existing files. Run a link-check across all ADRs
   in `docs/ADR/` to catch broken references.

2. **Policy-table-vs-rule consistency**: Any table listing operations
   or permissions (e.g., protection policy tables, capability grade
   matrices) must align with the validation rules text in the same
   ADR. If a table says an operation requires approval, the
   corresponding validation rule must enforce it.

3. **Supersession declaration**: If the new or modified ADR changes
   runtime semantics previously defined in another ADR, add explicit
   `**Supersedes** (partial): ADR-NNNN (topic — §Section)` and
   `**Superseded by** (partial): ADR-NNNN (topic — §Section)`
   metadata to both ADR headers, with section-level granularity.

4. **Proto enum conflict check**: Any new proto enum values must not
   collide with values claimed by other ADRs. Check the highest
   claimed value in all dependent ADRs before assigning new numbers.

## Related Documents

Detailed research backing these decisions is in
`specs/001-tech-stack-exploration/`:
- `research.md` -- Comparison matrix, TDRs, hybrid/IDL analysis
- `research-rust.md` -- Full Rust ecosystem report
- `research-scala.md` -- Full Scala ecosystem report

## Constitution Compliance

All ADRs have been validated against the
[Orthanc Constitution](../../.specify/memory/constitution.md):
- **Principle I** (Incremental Complexity): Each decision enables incremental delivery
- **Principle II** (Contract-First Design): ADR-0003/0004/0006 establish contract mechanisms
- **Principle III** (Security by Default): ADR-0007 mandates passkey auth; ADR-0006 mandates TLS
- **Principle IV** (Technology Agnosticism): ADR-0009 mandates adapter trait for AI providers; ADR-0010 defines capability grades without provider coupling
- **Principle V** (Distributed Resilience): ADR-0001/0006 select Pekko Cluster for resilience; ADR-0010/0012 address agent failure recovery; ADR-0014 implements step-based checkpointing and redistribution for crash resilience
