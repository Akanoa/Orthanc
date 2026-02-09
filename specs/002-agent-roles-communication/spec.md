# Feature Specification: Agent Roles & Communication Architecture

**Feature Branch**: `002-agent-roles-communication`
**Created**: 2026-02-09
**Status**: Draft
**Input**: User description: "Exploratory task leading to ADRs or RFCs. Define executor vs organizer agent tiers, role taxonomy (architect, merge master, developer), and two communication channels (order/response text + git-based codebase modification)."

## Overview

This is an **exploratory specification**. The deliverable is a set of
ADRs and/or RFCs that define the agent taxonomy, role system, and
communication architecture for Orthanc. No code is produced; the
output is ratified design decisions.

Orthanc orchestrates AI agents organized into a "virtual company."
This spec defines:

1. **Agent tiers**: Capability grades (executor, organizer) that
   recommend a level of reasoning depth and context scope. Tiers
   are preset defaults, not hard bindings -- users are free to
   assign any model to any role.
2. **Role taxonomy**: The named roles agents can hold (architect,
   merge master, developer, and others to be identified).
3. **Communication channels**: The two distinct channels through
   which agents interact -- textual order/response and git-based
   codebase modification.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Define Agent Tiers (Priority: P1)

As a project owner, I want the system to grade agents into
capability tiers (executor, organizer) so that I have sensible
defaults for cost optimization while retaining full freedom to
assign any model to any role.

Tiers are **capability grades, not hard bindings**. A role's tier
is a preset recommendation: executor-grade roles suggest cheaper,
task-scoped models; organizer-grade roles suggest more capable,
context-rich models. But the user is free to override -- you can
run an Opus-class model as a developer or a Sonnet-class model as
an architect if you choose.

A role is a **context ingestion profile**: it defines what project
context the agent receives (full vision vs scoped task), not which
specific model runs it. The system grades models by pertinence
(suitability for the role's context needs) but never enforces a
mandatory assignment.

**Why this priority**: The executor/organizer split is the foundational
concept. Every other decision (roles, channels) builds on this
distinction.

**Independent Test**: Can be validated by producing an ADR that
clearly defines the two tiers, their responsibilities, context
requirements, and cost implications. The ADR is testable against
the constitution's Technology Agnosticism principle (no tier should
be coupled to a specific AI provider).

**Acceptance Scenarios**:

1. **Given** the current architecture has no formal agent taxonomy,
   **When** this exploration completes, **Then** an ADR defines
   executor and organizer tiers with clear boundaries for
   responsibilities, context requirements, and model selection
   criteria.
2. **Given** the tier definitions exist, **When** reviewed against
   the constitution, **Then** they comply with Principle IV
   (Technology Agnosticism) -- no tier is locked to a specific
   provider or model.
3. **Given** the tier definitions exist, **When** a new agent role
   is proposed, **Then** it can be unambiguously classified as
   executor or organizer (or a justification exists for a hybrid).

---

### User Story 2 - Establish Role Taxonomy (Priority: P1)

As a project owner, I want a defined set of agent roles (architect,
merge master, developer, and others) so that each agent in my
virtual company has clear responsibilities and authority boundaries.

Roles are orthogonal to tiers: a role defines *what* an agent does;
a tier defines *how much context and reasoning* it needs. Some roles
naturally map to a tier (architect -> organizer, developer ->
executor), but the mapping should be explicit, not assumed.

**Why this priority**: Roles are equally foundational. Without them,
agents have no defined responsibilities, and the collaboration model
(Constitution, Architectural Constraints) cannot function.

**Independent Test**: Can be validated by producing an ADR/RFC that
lists each role, its responsibilities, its authority scope, and its
default tier assignment. The role set must be extensible per the
constitution ("New roles MUST be addable without modifying
orchestration logic").

**Acceptance Scenarios**:

1. **Given** no formal role definitions exist, **When** this
   exploration completes, **Then** an ADR or RFC defines at least
   three roles (architect, merge master, developer) with
   responsibilities, authority boundaries, and default tier
   assignments.
2. **Given** the role definitions exist, **When** a user wants to
   add a custom role (e.g., "security auditor"), **Then** the
   role system's extensibility model clearly describes how to do
   so without modifying orchestration logic.
3. **Given** role definitions exist, **When** two roles have
   overlapping authority (e.g., architect and merge master both
   influence merge decisions), **Then** the conflict resolution
   mechanism is documented.

---

### User Story 3 - Define Communication Channels (Priority: P2)

As a project owner, I want two distinct communication channels --
textual order/response and git-based codebase modification -- so
that agent interactions are traceable, auditable, and appropriate
to the type of work being done.

The **order/response channel** carries textual instructions and
results: "analyze this module," "here is my analysis." It is
synchronous or asynchronous depending on the task.

The **git channel** carries codebase modifications: commits, branch
creation, merging, tagging. It provides a full audit trail and
enables standard code review workflows.

**Why this priority**: P2 because the channel design depends on
understanding the tiers and roles first (P1). However, it is
critical for the collaboration model.

**Independent Test**: Can be validated by producing an ADR/RFC that
defines both channels, their message formats, routing rules (which
tier/role uses which channel for what), and how they interact (e.g.,
an organizer issues a text order, an executor responds via git
commit).

**Acceptance Scenarios**:

1. **Given** no communication architecture exists, **When** this
   exploration completes, **Then** an ADR or RFC defines the two
   channels with message semantics, routing rules, and ordering
   guarantees.
2. **Given** channel definitions exist, **When** an executor agent
   completes a coding task, **Then** the expected communication
   flow is documented (e.g., receives order via text channel,
   delivers result via git channel with commit reference sent
   back on text channel).
3. **Given** channel definitions exist, **When** an organizer agent
   makes a merge decision, **Then** the expected communication
   flow is documented (e.g., reviews via git channel, approves
   via text channel, merge executed via git channel).

---

### User Story 4 - Cross-Cutting: Tier/Role/Channel Interaction Model (Priority: P3)

As a project owner, I want a coherent model showing how tiers, roles,
and channels interact so that the virtual company operates as a
coordinated system, not isolated components.

**Why this priority**: P3 because it synthesizes the P1 and P2
deliverables. It cannot be done until those are stable.

**Independent Test**: Can be validated by producing a summary
document or section within an ADR that maps each role to its tier
and its primary/secondary channel usage, forming the complete
interaction matrix.

**Acceptance Scenarios**:

1. **Given** tier, role, and channel ADRs/RFCs exist, **When**
   reviewed together, **Then** an interaction matrix shows which
   roles use which channels for which operations, with no gaps or
   contradictions.
2. **Given** the interaction model exists, **When** a complete
   workflow is traced (e.g., "user requests a feature, architect
   designs, developer implements, merge master merges"), **Then**
   every step maps to a specific role, tier, and channel with no
   ambiguity.

### Edge Cases

- What happens when an executor agent encounters a decision that
  requires organizer-level context? (Escalation path needed.)
- What happens when an organizer agent is unavailable or crashes
  mid-decision? (Constitution Principle V: Distributed Resilience.)
- What happens when a git operation conflicts (e.g., two executor
  agents push conflicting changes to the same branch)?
- How are communication channel failures handled (message lost,
  git push rejected)?
- Can a single agent instance hold multiple roles simultaneously?
  If so, which tier applies?

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST define two capability grades
  (executor and organizer) as preset recommendations for model
  selection. Grades MUST NOT be enforced -- users can assign any
  model to any role.
- **FR-002**: Each capability grade MUST specify its recommended
  context scope, reasoning depth, and pertinence criteria. The
  system MUST grade models by suitability, not mandate assignments.
- **FR-003**: The system MUST define a role taxonomy with at least
  three initial roles: architect, merge master, and developer.
- **FR-004**: Each role MUST have documented responsibilities,
  authority boundaries, and a default tier assignment.
- **FR-005**: The role system MUST be extensible -- new roles can
  be added without modifying orchestration logic (per Constitution,
  Architectural Constraints).
- **FR-006**: The system MUST define two communication channels:
  a textual order/response channel and a git-based codebase
  modification channel.
- **FR-007**: The textual channel MUST support structured messages
  with sender role, recipient role, task reference, and payload.
- **FR-008**: The git channel MUST support commits, branch
  creation, merging, and tagging as first-class operations.
- **FR-009**: The system MUST define routing rules that specify
  which channel is used for which type of interaction.
  Organizer-grade agents MAY communicate peer-to-peer.
  Executor-grade agents MUST only communicate with their
  dispatching organizer (receive orders, return results) --
  no lateral executor-to-executor communication.
- **FR-010**: The system MUST define an escalation path for when
  an executor encounters a decision beyond its tier's authority.
- **FR-011**: The system MUST define conflict resolution for
  overlapping role authority and concurrent git operations.
- **FR-012**: All agent communication MUST be traceable and
  auditable (per Constitution, Security by Default).
- **FR-013**: Merges to protected branches (main, release) MUST
  require human approval. Agents operate autonomously on feature
  branches only.

### Key Entities

- **Agent Tier (Capability Grade)**: A recommended level of model
  capability (executor or organizer) associated with a role via
  presets. Grades suggest context scope and reasoning depth but
  are never mandatory -- users can assign any model to any role.
  The system grades models by pertinence, not by enforcement.
- **Role (Context Ingestion Profile)**: A named set of
  responsibilities, authority boundaries, and context ingestion
  rules assigned to an agent (e.g., architect, merge master,
  developer). A role defines what context the agent receives and
  what actions it may perform. Each role has a default capability
  grade (preset) that users can override.
- **Communication Channel**: A typed conduit for agent interaction.
  Two types: textual (order/response messages) and git-based
  (codebase operations). Each channel has its own message format,
  routing rules, and delivery guarantees.
- **Task**: A unit of work assigned to an agent via the textual
  channel. Tasks have a scope, an assignee role, and a result
  delivered via one or both channels.
- **Workflow**: A sequence of tasks across multiple roles and
  channels that accomplishes a user goal (e.g., "implement a
  feature"). Workflows are declarative and inspectable per the
  constitution.

## Clarifications

### Session 2026-02-09

- Q: Are tiers (executor/organizer) fixed per agent, per task, or configurable? → A: Tiers are capability grades expressed as presets. Roles define context ingestion profiles, not model bindings. Users configure default model-to-role mappings but can override freely. The system grades models by pertinence (suitability) but never enforces mandatory assignments.
- Q: Can organizer agents autonomously merge to main, or is human approval required? → A: Human approval required for protected branches (main, release). Agents are autonomous on feature branches.
- Q: Is agent communication strictly hierarchical or can peers communicate? → A: Organizer-grade agents (e.g., architects) can and should cooperate peer-to-peer. Executor-grade agents are strict actuators: they receive orders and return results, no lateral communication.

## Assumptions

- This is an exploratory spec. The deliverables are ADRs and/or
  RFCs, not running code.
- Tiers are capability grades expressed as presets, not mandatory
  bindings. The system suggests model-to-role mappings based on
  pertinence but the user has full override authority. Cost
  optimization is a consequence of good defaults, not enforcement.
- The initial role set (architect, merge master, developer) is a
  starting point. Additional roles (security auditor, product owner,
  designer) may be identified during exploration and documented as
  extension points.
- Git operations are assumed to follow standard git semantics
  (branches, commits, merges, tags). The spec does not prescribe
  a specific git hosting platform.
- The two-channel model does not preclude future channels (e.g.,
  artifact storage, CI/CD triggers) but those are out of scope.

## Security Considerations

- Agent-to-agent communication on the textual channel MUST be
  authenticated -- no agent can impersonate another role.
- Git operations MUST be attributable to the agent and role that
  performed them (signed commits or equivalent traceability).
- Organizer agents with merge authority represent a high-value
  target. The escalation and authority model must consider the
  blast radius of a compromised organizer. Mitigation: agents
  cannot merge to protected branches (main, release) without
  human approval.
- Audit trails for both channels must be tamper-resistant.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The exploration produces at least 2 ADRs or RFCs
  covering agent tiers, roles, and communication channels.
- **SC-002**: Each ADR/RFC passes constitution compliance review
  against all 5 core principles.
- **SC-003**: The role taxonomy is extensible: a reviewer can
  describe how to add a new role without modifying orchestration
  logic, using only the documented extension mechanism.
- **SC-004**: A complete end-to-end workflow (user requests feature
  -> architect designs -> developer implements -> merge master
  merges) can be traced through the tier/role/channel model with
  no ambiguous steps.
- **SC-005**: The cost optimization rationale is quantifiable: the
  model shows which interactions use executor-tier agents vs
  organizer-tier agents, and a rough cost comparison is possible.
