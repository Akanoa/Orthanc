<!--
  Sync Impact Report
  ==================
  Version change: N/A (initial) → 1.0.0
  Modified principles: N/A (first ratification)
  Added sections:
    - Core Principles (5): Incremental Complexity, Contract-First Design,
      Security by Default, Technology Agnosticism, Distributed Resilience
    - Architectural Constraints
    - Development Workflow
    - Governance
  Removed sections: N/A
  Templates requiring updates:
    - .specify/templates/plan-template.md ✅ no changes needed (generic)
    - .specify/templates/spec-template.md ✅ no changes needed (generic)
    - .specify/templates/tasks-template.md ✅ no changes needed (generic)
    - .specify/templates/checklist-template.md ✅ no changes needed (generic)
    - .specify/templates/agent-file-template.md ✅ no changes needed (generic)
  Follow-up TODOs: None
-->

# Orthanc Constitution

## Core Principles

### I. Incremental Complexity

Every feature MUST be deliverable as a self-contained increment that
moves the project closer to MVP without requiring future work to be
functional. Each increment MUST compile, pass all tests, and be
demonstrable in isolation.

Rationale: Orthanc is a large-scope distributed system (orchestrator,
multi-agent collaboration, UI, passkey auth). Building it monolithically
guarantees stalls. Incremental delivery de-risks the project and
produces usable artifacts at every stage.

Rules:
- No feature spec may depend on unimplemented features to be testable.
- Each spec MUST define its own MVP checkpoint that delivers user value.
- Scope creep within a feature MUST be split into a follow-up spec, not
  absorbed into the current one.
- Premature abstraction is prohibited: extract shared code only when
  three or more concrete uses exist.

### II. Contract-First Design

All boundaries between components (node-to-orchestrator, agent-to-node,
UI-to-backend, inter-agent) MUST be defined as explicit contracts
(API schemas, message formats, trait/interface definitions) before
implementation begins.

Rationale: A distributed multi-agent system lives or dies by the
clarity of its interfaces. Changing a contract after two sides are
implemented is exponentially more expensive than getting it right
upfront.

Rules:
- Every feature touching a boundary MUST include a contract definition
  in its plan phase.
- Contracts MUST be versioned; breaking changes require a MAJOR version
  bump on the contract.
- Contract tests MUST exist for every defined boundary and MUST pass
  before integration work begins.
- Internal module boundaries within a single service do not require
  formal contracts, but public APIs MUST be documented.

### III. Security by Default

Authentication, authorization, and data protection MUST be first-class
concerns in every feature, not afterthoughts. Passkey-based user
identity is the canonical authentication mechanism.

Rationale: Orthanc orchestrates external AI agents that consume
resources and produce artifacts on behalf of users. A compromised
orchestrator is a compromised fleet. Security MUST be embedded from
the first increment.

Rules:
- No endpoint or agent interaction may be unauthenticated unless
  explicitly justified and documented as a public surface.
- Secrets (API keys for LLM providers, node credentials) MUST never
  appear in logs, error messages, or version control.
- All inter-node communication MUST use encrypted transport (TLS or
  equivalent).
- Each feature spec MUST include a "Security Considerations" review
  even if the conclusion is "no new attack surface."

### IV. Technology Agnosticism

The core architecture MUST NOT be coupled to a specific programming
language, framework, or AI provider. Domain logic MUST be expressible
independently of infrastructure choices.

Rationale: The technology stack is intentionally undecided (Rust, Scala,
or other). The project MUST remain portable until a binding decision is
made, and even after, provider-specific code (OpenAI, Anthropic, Ollama)
MUST be behind adapters.

Rules:
- Domain models and orchestration logic MUST be defined in
  language-agnostic terms (specs, contracts) before implementation.
- AI provider integrations MUST implement a common adapter interface;
  no provider-specific types may leak into orchestration logic.
- Infrastructure decisions (database, message broker, transport) MUST
  be documented as explicit choices in the plan, not implicit
  assumptions.
- When the technology is selected, a single "tech decision record" MUST
  be written and referenced by all subsequent specs.

### V. Distributed Resilience

The system MUST be designed to tolerate node failures, agent crashes,
and network partitions gracefully. No single node failure may cause
data loss or render the orchestrator inoperable.

Rationale: Orthanc is a distributed orchestrator by definition. Nodes
join and leave. Agents crash mid-task. The system MUST handle this as
normal operation, not as an exceptional error.

Rules:
- Agent task state MUST be persisted such that a crashed agent's work
  can be recovered or reassigned.
- Node registration MUST include health-check and heartbeat mechanisms;
  the orchestrator MUST detect and handle unresponsive nodes.
- All distributed operations MUST define their failure modes and
  recovery strategies in the feature spec.
- The system MUST NOT require all nodes to be available for core
  orchestrator functionality (user login, project creation, status
  viewing) to operate.

## Architectural Constraints

- **Agent Model**: Each agent (architect, product, designer, security
  assessor, developer) is a role definition with assigned capabilities,
  not a hard-coded implementation. New roles MUST be addable without
  modifying orchestration logic.
- **Node Model**: A node is a registered compute endpoint running zero
  or more AGC instances. The orchestrator MUST NOT assume node
  homogeneity (different nodes may support different providers).
- **Collaboration Model**: Agent collaboration on a user project MUST
  follow a defined workflow (prompted by the user). The workflow
  definition MUST be declarative and inspectable, not buried in
  imperative code.
- **UI**: The user interface MUST prioritize clarity of the "virtual
  company" metaphor. Users MUST be able to understand which agents
  are active, what roles they hold, and what they are working on at
  a glance.
- **Identity**: Users are identified exclusively via passkey. No
  password-based authentication is permitted.

## Development Workflow

- **Spec-first**: Every non-trivial change begins with a feature spec
  (`/speckit.specify`), followed by a plan (`/speckit.plan`), then
  tasks (`/speckit.tasks`).
- **Incremental delivery**: Features are scoped to deliver a working
  increment. If a feature cannot be completed in a single spec cycle,
  it MUST be split.
- **Testing discipline**: Tests accompany implementation. Contract
  tests are mandatory for all cross-boundary interactions. Unit tests
  are expected for non-trivial logic. Integration tests are required
  when a feature spans multiple components.
- **Code review**: All changes MUST be reviewed before merging to main.
  Reviews MUST verify compliance with this constitution.
- **Commit hygiene**: Commits MUST be atomic and descriptive. One
  logical change per commit. Squash-merge is acceptable for feature
  branches.

## Governance

This constitution is the highest-authority document for the Orthanc
project. All specs, plans, and implementations MUST comply with the
principles defined here.

Amendment procedure:
1. Propose the change with rationale in a dedicated spec or discussion.
2. Document the impact on existing specs and implementations.
3. Update the constitution with a version bump following semver:
   - MAJOR: Principle removal, redefinition, or backward-incompatible
     governance change.
   - MINOR: New principle, new section, or materially expanded guidance.
   - PATCH: Clarifications, wording fixes, non-semantic refinements.
4. Propagate changes to dependent templates and active specs.

Compliance:
- Every PR review MUST include a constitution compliance check.
- Complexity beyond what a principle permits MUST be justified in the
  plan's "Complexity Tracking" table.

**Version**: 1.0.0 | **Ratified**: 2026-02-09 | **Last Amended**: 2026-02-09
