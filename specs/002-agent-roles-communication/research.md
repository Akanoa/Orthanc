# Research: Agent Roles & Communication Architecture

**Feature**: 002-agent-roles-communication
**Date**: 2026-02-09

## 1. Agent Capability Grades (Executor / Organizer)

### Prior Art

Multi-agent frameworks (CrewAI, AutoGen, LangGraph, MetaGPT) all
support per-agent model configuration. The trend is toward
**configurable routing suggestions**, not mandatory model bindings:

- **CrewAI**: Each agent has a configurable `llm` parameter;
  roles suggest but don't enforce a model.
- **AutoGen**: Agents specify model preferences; the runtime
  selects from available models.
- **Amazon Bedrock**: Three-tier system (Priority/Standard/Flex)
  maps workload requirements to cost classes.
- **Cost optimization**: Tiered cascades (cheap model first,
  escalate to expensive model if needed) can cut costs 50%+.

### Decision: Capability Grades as Presets

Orthanc defines two capability grades:
- **Executor**: Suggests task-scoped, cheaper models. Receives
  narrow context (single task + immediate dependencies).
- **Organizer**: Suggests context-rich, more capable models.
  Receives broad context (project vision, architecture, history).

Grades are **presets, not bindings**. Users configure default
model-to-role mappings but can override freely. The system grades
models by pertinence (suitability for the role's context needs)
but never enforces a mandatory assignment.

### Rationale

- Aligns with Constitution Principle IV (Technology Agnosticism):
  no tier is coupled to a specific provider or model.
- Matches industry trend: successful frameworks use suggestions,
  not mandates.
- Enables cost optimization through good defaults without
  restricting power users.

### Alternatives Considered

| Alternative | Rejected Because |
|-------------|-----------------|
| Hard model binding per tier | Violates Principle IV; reduces flexibility |
| Single tier (all agents equal) | No cost optimization signal; ignores context differences |
| Three+ tiers (fine-grained) | Premature complexity; two grades cover known use cases |

## 2. Role Taxonomy

### Prior Art

- **MetaGPT**: Software company roles (Product Manager, Architect,
  Engineer, QA) communicating via structured artifacts.
- **ChatDev**: Conversational team (CEO, CTO, Programmer, Reviewer,
  Tester) using Chat Chain orchestration.
- **CrewAI**: Flexible role-based design mimicking human team
  dynamics with clear task delegation.

Common pattern: roles are **composable profiles** combining context
rules, permission sets, and capability suggestions.

### Decision: Roles as Context Ingestion Profiles

A role is: `Context Profile + Permission Set + Capability Preset`

Initial role taxonomy:

| Role | Context Profile | Permissions | Default Grade | Peer Communication |
|------|----------------|-------------|---------------|-------------------|
| **Architect** | Full project vision, constitution, ADRs, specs | Design decisions, spec approval | Organizer | Yes (peer-to-peer with other organizers) |
| **Merge Master** | Branch state, PR history, test results, CI status | Merge approval (feature branches), merge request (protected branches) | Organizer | Yes (peer-to-peer with other organizers) |
| **Developer** | Assigned task, relevant source files, test suite | Code commits, branch creation (feature only) | Executor | No (actuator: receives orders, returns results) |

Extension mechanism: new roles are added by defining a role
configuration (context profile + permission set + default grade)
without modifying orchestration logic. The orchestrator dispatches
based on role metadata, not hardcoded role names.

### Rationale

- Aligns with Constitution Architectural Constraints: "New roles
  MUST be addable without modifying orchestration logic."
- Roles define *what context* an agent sees and *what actions* it
  may perform, not *which model* runs it.
- Three initial roles cover the core workflow (design -> implement
  -> merge). Additional roles (security auditor, product owner,
  designer) are extension points.

### Alternatives Considered

| Alternative | Rejected Because |
|-------------|-----------------|
| Fixed enum of roles | Violates extensibility requirement |
| Flat roles (no tier mapping) | Loses cost optimization signal |
| Deep hierarchy (many sub-roles) | Premature complexity for MVP |

## 3. Communication Channels

### Prior Art

- **Hub-and-spoke**: Centralizes routing through orchestrator.
  Reduces connection complexity. Used by most frameworks.
- **Message queues** (Kafka, NATS): Async, durable, scalable.
  Common for production multi-agent systems.
- **Git-based artifact sharing**: Emerging pattern. Each agent
  works on own branch; merges go through review.
- **Structured logging**: JSON logs with correlation IDs for
  traceability. <5% overhead for audit trails.

### Decision: Dual-Channel Architecture

**Channel 1: Textual Order/Response**
- Carries instructions, status updates, decisions, escalations.
- Structured messages: sender role, recipient role, task reference,
  payload, correlation ID.
- Organizer-to-executor: dispatch orders, receive results.
- Organizer-to-organizer: peer collaboration (architecture
  discussions, merge decisions).
- Executor-to-organizer only: no lateral executor communication.

**Channel 2: Git-Based Codebase Modification**
- Carries code changes, documentation, configuration.
- Operations: commits, branch creation, merging, tagging.
- Agents work on feature branches autonomously.
- Protected branches (main, release) require human approval.
- Full audit trail via git history (author, timestamp, diff).

**Routing rules**:
- Text instructions flow on Channel 1.
- Code artifacts flow on Channel 2.
- Cross-references: a Channel 1 message may reference a Channel 2
  commit (e.g., "task complete, see commit abc123").

### Rationale

- Two channels match the two types of agent output: decisions
  (text) and artifacts (code).
- Git provides built-in audit trail, conflict detection, and
  review workflows.
- Textual channel provides real-time coordination without
  polluting git history.
- Human gate on protected branches aligns with Constitution
  Principle III (Security by Default).

### Alternatives Considered

| Alternative | Rejected Because |
|-------------|-----------------|
| Single channel (all via git) | Text coordination via commits is noisy and slow |
| Single channel (all via messages) | Code diffs don't fit message format; loses git audit trail |
| Three channels (add artifact storage) | Out of scope; can be added later without breaking two-channel model |
| Free mesh (any-to-any) | Executor peer communication adds complexity with no clear benefit |

## 4. Interaction Model

### Decision: Hub-and-Spoke with Organizer Peer Mesh

```
Human User
    │
    ▼
┌─────────────────────────────────────────┐
│            Organizer Tier               │
│  ┌───────────┐  ◄──►  ┌──────────────┐ │
│  │ Architect  │        │ Merge Master │ │
│  └─────┬─────┘        └──────┬───────┘ │
│        │  peer-to-peer       │         │
└────────┼─────────────────────┼─────────┘
         │ dispatch/result     │ dispatch/result
         ▼                     ▼
┌─────────────────────────────────────────┐
│            Executor Tier                │
│  ┌────────────┐  ┌────────────┐        │
│  │ Developer A│  │ Developer B│  ...   │
│  └────────────┘  └────────────┘        │
│  (no lateral communication)            │
└─────────────────────────────────────────┘
```

**Workflow example** (user requests a feature):
1. User submits feature request (text channel → architect).
2. Architect designs approach, creates spec (text + git channels).
3. Architect dispatches implementation tasks to developers (text).
4. Developers implement on feature branches (git channel).
5. Developers report completion (text channel → architect).
6. Architect reviews, requests merge master review (text channel).
7. Merge master reviews feature branch (git channel).
8. Merge master merges to feature integration branch (git, autonomous).
9. Merge master requests human approval for main merge (text channel).
10. Human approves; merge to main (git channel).

### Anti-Patterns to Avoid

- **God agent**: One agent that does everything. Defeats the
  purpose of the tier/role system.
- **Chatty executors**: Executors communicating laterally creates
  unmanageable complexity and audit gaps.
- **Implicit authority**: Roles must have explicit permission sets;
  no "it just works because it's the architect."
- **Model lock-in**: Tying roles to specific providers/models
  violates Technology Agnosticism.
- **Unbounded context**: Giving every agent the full project
  context defeats cost optimization.
