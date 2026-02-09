# 0010: Agent Capability Grades (Executor / Organizer)

**Status**: Accepted
**Date**: 2026-02-09

## Context

Orthanc orchestrates multiple AI agents organized as a "virtual
company." These agents perform fundamentally different types of work:

- Some agents execute scoped tasks (write code, run tests, format
  documents). They need only the immediate task context and can use
  cheaper, faster models.
- Other agents make strategic decisions (architecture, design review,
  merge approval). They need broad project context and benefit from
  more capable models.

Without a formal distinction between these two modes, every agent
would need to receive full project context and use the most capable
(and expensive) model available, regardless of task complexity.

The [Orthanc Constitution](../../.specify/memory/constitution.md)
mandates:
- **Principle IV (Technology Agnosticism)**: No coupling to specific
  AI providers or models. Domain logic must be expressible
  independently of infrastructure.
- **Principle I (Incremental Complexity)**: Premature abstraction is
  prohibited; keep the model simple.

Prior art from multi-agent frameworks (CrewAI, AutoGen, MetaGPT,
Amazon Bedrock) shows a consistent trend: successful systems use
**configurable model suggestions**, not mandatory bindings. See
[research](../../specs/002-agent-roles-communication/research.md)
section 1 for detailed analysis.

## Decision

Orthanc defines two **capability grades**: **executor** and
**organizer**. Grades are preset recommendations, not hard bindings.

### Grade Definitions

| Grade | Context Scope | Reasoning Depth | Typical Use |
|-------|--------------|-----------------|-------------|
| **Executor** | `task_scoped` -- receives only the assigned task and its immediate dependencies | `shallow` -- apply instructions, execute known patterns | Code implementation, test execution, formatting, file operations |
| **Organizer** | `project_scoped` -- receives full project vision (constitution, ADRs, specs, architecture) | `deep` -- make decisions, evaluate trade-offs, resolve ambiguity | Architecture design, code review, merge decisions, spec writing |

### Preset System

Each role (defined in [ADR-0011](0011-agent-roles.md)) has a
**default capability grade** expressed as a preset. The preset
suggests which grade of model is most suitable for that role's
context needs.

**Presets are advisory, not mandatory.** The system grades models
by **pertinence** (suitability for the role's context requirements)
but the user retains full override authority:

- You can run an Opus-class model as a developer (executor-grade
  role) if the task warrants it.
- You can run a Sonnet-class model as an architect (organizer-grade
  role) if cost is a concern.

The system provides pertinence scores to help users make informed
choices, but never blocks an assignment.

### Cost Optimization

The grade system enables cost optimization through good defaults:

- Executor-grade tasks (the majority of work) can use cheaper,
  faster models with constrained token budgets.
- Organizer-grade tasks (fewer, higher-stakes decisions) justify
  more expensive, capable models.
- Users who accept the defaults get reasonable cost efficiency
  without configuration effort.

## Consequences

**What becomes easier:**
- Cost optimization through sensible defaults -- most tasks use
  cheaper models without explicit configuration.
- Adding new roles: each role simply declares its default grade
  (executor or organizer) and the system suggests appropriate
  models.
- Technology agnosticism: grades describe context needs, not
  specific models. Any provider's models can be graded by
  pertinence.
- Context management: the system knows how much context to
  inject based on the grade (task-scoped vs project-scoped).

**What becomes harder:**
- No enforcement means the user must choose wisely. Running a
  small model for an organizer-grade task may produce poor
  decisions.
- Pertinence scoring needs calibration: the system must define
  what makes a model suitable for each grade (context window
  size, reasoning capability, cost) without coupling to specific
  providers.
- Edge case: when an executor-grade agent encounters a decision
  that exceeds its context, it must escalate to an organizer
  (see [ADR-0011](0011-agent-roles.md) for escalation path).

**Failure and recovery:**
- If an organizer agent crashes or becomes unavailable mid-decision,
  the system must handle this gracefully per Constitution Principle V
  (Distributed Resilience). The task state must be persisted so that
  work can be recovered or reassigned to another organizer-capable
  agent. This is not a tier-specific concern but the organizer tier
  is higher-risk because organizer decisions affect the broader
  project.

**Anti-patterns to avoid:**
- **Model lock-in**: Tying a grade to a specific provider or model
  name (e.g., "organizer = GPT-4"). Grades describe capability
  needs, not products.
- **Unbounded context**: Giving every agent full project context
  regardless of grade. This defeats cost optimization and may
  exceed model context windows.
- **Grade inflation**: Classifying everything as organizer-grade.
  If most tasks genuinely need full context, the grade system adds
  no value.

## Constitution Compliance

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Two grades is the minimum viable distinction. No premature abstraction. |
| II. Contract-First Design | PASS | Grade definitions serve as the contract between role system and model selection. |
| III. Security by Default | PASS | Grades do not introduce new attack surface. Organizer crash recovery documented. |
| IV. Technology Agnosticism | PASS | Grades describe context needs, not specific models or providers. Pertinence-based, not brand-based. |
| V. Distributed Resilience | PASS | Organizer failure scenario documented. Task state persistence required for recovery. |
