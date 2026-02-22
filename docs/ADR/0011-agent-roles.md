# 0011: Agent Role Taxonomy

**Status**: Accepted
**Date**: 2026-02-09

## Context

Orthanc's "virtual company" metaphor requires agents to have defined
roles -- named responsibilities that determine what an agent does,
what context it receives, and what actions it may perform.

The [Orthanc Constitution](../../.specify/memory/constitution.md)
mandates:
- **Architectural Constraints (Agent Model)**: "Each agent is a role
  definition with assigned capabilities, not a hard-coded
  implementation. New roles MUST be addable without modifying
  orchestration logic."
- **Architectural Constraints (Collaboration Model)**: "Agent
  collaboration MUST follow a defined workflow. The workflow
  definition MUST be declarative and inspectable."

Prior art from multi-agent frameworks (MetaGPT, ChatDev, CrewAI)
shows that roles work best as **composable profiles** combining
context rules, permission sets, and capability suggestions. See
[research](../../specs/002-agent-roles-communication/research.md)
section 2 for detailed analysis.

[ADR-0010](0010-agent-tiers.md) established capability grades
(executor/organizer) as preset recommendations. This ADR builds on
that by defining roles as the primary organizational unit, with each
role having a default grade.

## Decision

A **role** is a **context ingestion profile**: a named combination
of responsibilities, context rules, permissions, and a default
capability grade.

### Role Structure

```
Role = ContextProfile + PermissionSet + default CapabilityGrade
```

Where:
- **ContextProfile** defines what project context the agent receives
  (which categories to include, full vs filtered scope, dependency
  depth).
- **PermissionSet** defines what actions the agent may perform on
  each communication channel and what domain authority it holds.
- **Default CapabilityGrade** suggests the appropriate model tier
  (per [ADR-0010](0010-agent-tiers.md)), overridable by the user.

### Initial Role Taxonomy

| Role | Responsibilities | Authority | Default Grade | Peer Communication | Unique per Project |
|------|-----------------|-----------|---------------|-------------------|-------------------|
| **Analyst** | Requirement analysis, internet research, user brainstorming, scope refinement | Spawn Architects | Organizer | Yes (direct user interaction) | Yes |
| **Architect** | Design decisions, specification writing, task decomposition, code review | Approve designs, approve specs, assign tasks; spawn Designer, Merge Master, Developer | Organizer | Yes | No |
| **Designer** | UI/UX design, visual consistency, interaction flows, design specifications | Present designs to user, gather visual feedback | Executor | Yes (direct user interaction) | No |
| **Merge Master** | Branch management, PR review, merge decisions, CI/CD oversight, conflict resolution | Merge feature branches (autonomous), request human approval for protected branches | Organizer | Yes | No |
| **Developer** | Code implementation, test writing, bug fixing per assigned task | Commit to feature branches, create feature branches; does not take initiative, can request tools | Executor | No (strict actuator) | No |

### Spawn Permissions

Spawn permissions define which roles can create (spawn) instances of
other roles. This forms a directed hierarchy:

```
Analyst → Architect
Architect → Designer, Merge Master, Developer
Designer → (none)
Merge Master → (none)
Developer → (none)
```

Key constraints:
- The Analyst is **unique per project** -- Architects cannot spawn
  additional Analysts.
- Spawn permissions are seeded automatically when a project is
  created and can be modified by project owners via the API/UI.
- Spawn permissions are stored in the
  `project_agent_role_spawn_permissions` table as a join table
  (source_role_id, target_role_id) with CASCADE delete.

### Role Details

**Analyst**
- Context profile: Full project scope (constitution, ADRs, specs,
  external research results).
- Permissions: `send_order`, `send_peer_message`, `send_response`,
  `internet_search`, `spawn_architect`. Authority:
  `initiate_analysis`, `refine_scope`.
- Peer communication: Yes -- the analyst has direct interaction
  with the user to brainstorm and refine requirements.
- Unique: Yes -- there is exactly one Analyst per project. The
  Analyst is the first point of contact for any new request.

**Architect**
- Context profile: Full project scope (constitution, ADRs, specs,
  source tree structure, test results).
- Permissions: `send_order`, `send_peer_message`, `send_response`,
  `commit`, `create_branch`, `spawn_designer`,
  `spawn_merge_master`, `spawn_developer`. Authority:
  `approve_design`, `assign_task`.
- Peer communication: Yes -- architects collaborate with other
  organizer-grade roles (e.g., merge master) for design and merge
  decisions. Can request the Analyst for additional information.

**Designer**
- Context profile: UI/UX specifications, style guidelines, user
  interaction requirements, relevant mockups and design assets.
- Permissions: `send_response`, `send_peer_message`,
  `present_design`. Authority: `approve_ux_review`.
- Peer communication: Yes -- designers have direct discussions
  with the user to present designs, gather feedback, and ask for
  clarification on visual or interaction requirements.

**Merge Master**
- Context profile: Branch state, PR history, test results, CI
  status, relevant ADRs for merge criteria.
- Permissions: `send_order`, `send_peer_message`, `send_response`,
  `commit`, `create_branch`, `merge_feature`,
  `request_protected_merge`. Authority: `approve_merge`.
- Peer communication: Yes -- merge master coordinates with
  architects on merge readiness and orchestrates the integration
  workflow across parallel branches.

**Developer**
- Context profile: Filtered scope -- assigned task description,
  relevant source files, test suite for the module being modified.
- Permissions: `send_response`, `escalate`, `commit`,
  `create_branch`, `request_tools`. No authority grants.
- Peer communication: No -- developers are strict actuators. They
  receive orders from organizer-grade roles and return results.
  No lateral developer-to-developer communication. Does not take
  initiative beyond the assigned task scope. Can request tools
  (e.g., LSP server) to assist implementation.

### Multi-Role Agents

A single agent instance MAY hold multiple roles simultaneously.
When this occurs:
- The agent's context profile is the **union** of all assigned
  roles' context profiles.
- The agent's permission set is the **union** of all assigned
  roles' permission sets.
- The effective capability grade is the **highest** grade among
  the assigned roles (i.e., if any role is organizer-grade, the
  agent operates at organizer grade).
- Peer communication is allowed if **any** assigned role permits it.

This is expected to be uncommon in practice (most agents specialize)
but must be supported for small teams where one agent fills multiple
positions.

### Extensibility Mechanism

New roles are added via **configuration**, not code changes:

1. Define a new role name and description.
2. Specify its ContextProfile (which context categories to include,
   scope, depth).
3. Specify its PermissionSet (allowed text channel operations, git
   operations, authority grants).
4. Assign a default CapabilityGrade (executor or organizer).
5. Set peer_communication (true or false).

The orchestrator dispatches work based on role metadata (context
profile, permissions, grade). It does not contain hardcoded role
names. Adding a "security auditor" role, for example, requires only
defining the five attributes above -- no orchestration code changes.

**Example: Adding a Security Auditor role**

| Attribute | Value |
|-----------|-------|
| Name | `security_auditor` |
| Context | Full project scope (constitution, source, dependencies, security policies) |
| Permissions | `send_response`, `send_peer_message`, `commit` (for fix suggestions). Authority: `approve_security_review` |
| Default Grade | Organizer |
| Peer Communication | Yes |

### Authority Conflict Resolution

When two roles have overlapping authority (e.g., architect and merge
master both influence merge decisions):

1. **Explicit authority wins**: Each role's PermissionSet defines
   exactly which authorities it holds. If only the merge master has
   `approve_merge`, only the merge master can approve merges --
   regardless of the architect's opinion.
2. **Escalation to human**: If two organizer-grade roles disagree on
   a decision within their shared domain, the conflict is escalated
   to the human user for resolution.
3. **No implicit override**: Higher-grade roles do not automatically
   override lower-grade roles. Authority is explicit per
   PermissionSet, not inferred from grade.

### Escalation Path

When an executor-grade agent encounters a decision beyond its
authority:

1. The executor sends an `escalation` message on the text channel
   to its dispatching organizer.
2. The organizer resolves the escalation (may make the decision
   directly, split the task, or re-scope).
3. The executor receives updated instructions and resumes work.

Executors MUST NOT attempt to make organizer-level decisions. The
escalation mechanism is the designed safety valve.

## Consequences

**What becomes easier:**
- Clear responsibility boundaries: each agent knows exactly what
  it can and cannot do.
- Extensibility: new roles are pure configuration. The orchestrator
  never needs code changes for role additions.
- Cost optimization: role-to-grade defaults provide sensible model
  selection out of the box.
- Auditing: every action is attributable to a specific role with
  known permissions.

**What becomes harder:**
- Role design requires thought: poorly defined context profiles or
  permission sets lead to agents that are either overpowered or
  unable to complete their tasks.
- Multi-role agents add complexity: the union semantics for context
  and permissions need careful implementation.
- Conflict resolution between organizer roles may require human
  intervention, which adds latency.

**Anti-patterns to avoid:**
- **God role**: A role with full context and all permissions.
  Defeats the purpose of roles and cost optimization.
- **Hardcoded role names**: Checking `if role == "architect"` in
  orchestration logic. Use permission/authority checks instead.
- **Implicit authority**: Assuming a role can do something because
  it "makes sense" rather than because its PermissionSet grants it.

## Constitution Compliance

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Five initial roles cover the full development lifecycle. Extension mechanism avoids premature abstraction. |
| II. Contract-First Design | PASS | Roles are defined as explicit contracts (ContextProfile + PermissionSet + Grade). |
| III. Security by Default | PASS | Permissions are explicit and restrictive. Escalation path defined. Authority conflicts escalate to human. |
| IV. Technology Agnosticism | PASS | Roles describe responsibilities and context needs, not provider-specific capabilities. |
| V. Distributed Resilience | PASS | Escalation path handles executor limitations. Multi-role fallback enables flexibility in small deployments. |
