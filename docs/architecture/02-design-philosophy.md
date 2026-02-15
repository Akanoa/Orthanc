# Design Philosophy

Orthanc is a distributed orchestrator for autonomous AI agents. Users assemble "virtual companies" of agents -- each with distinct roles and capabilities -- and Orthanc coordinates their execution across a fleet of heterogeneous compute nodes. The system spans multiple programming languages (Scala on the control plane, Rust on the node agents), multiple AI providers, and multiple trust boundaries.

This document presents the six principles that govern every design decision in the project. They are not aspirational guidelines; they are engineering constraints enforced through code review, CI gates, and architectural decision records. Contributors, evaluators, and architects reviewing the project should understand these principles as the foundation on which every feature is built.

---

## 1. Incremental Complexity

**Every feature is a self-contained increment. No monolithic builds. Each increment compiles, passes tests, and is demonstrable in isolation. Premature abstraction is prohibited.**

### Why This Matters

Orthanc's scope is broad: a distributed control plane, multi-language node agents, passkey authentication, AI provider adapters, human-in-the-loop workflows, and a user-facing interface. Attempting to deliver this as a unified whole would guarantee stalls. Incremental delivery de-risks the project and produces usable artifacts at every stage. If development stops at any point, the last completed increment is a working system -- not a half-built skeleton.

### What This Means for Contributors

- Every feature specification must define its own MVP checkpoint that delivers value independently.
- A feature must not depend on unimplemented features to be testable. If a feature grows beyond a single delivery cycle, it must be split into separate specifications.
- Shared abstractions are extracted only when three or more concrete uses exist. Extracting a generic framework from a single use case is not permitted -- it adds complexity without demonstrated need.
- Scope creep within a feature is split into a follow-up specification, never absorbed into the current one.

### Example: Node Enrollment

[ADR-0017: Node Enrollment and Project Identity](../ADR/0017-node-enrollment.md) introduces the Project entity and a token-based enrollment protocol. The ADR is structured as a series of additive increments: token lifecycle, enrollment flow, multi-project resource partitioning, unenrollment, and credential rotation. Each subsection addresses a concrete requirement and is deliverable independently. Multi-project support does not block single-project enrollment; credential rotation does not block basic enrollment. The constitution compliance table in the ADR explicitly verifies that no subsection depends on future work to be functional.

---

## 2. Contract-First Design

**All component boundaries are defined as explicit contracts before implementation begins. Contracts are versioned. Contract tests are mandatory. This is critical for a distributed, multi-language system.**

### Why This Matters

Orthanc's architecture crosses language boundaries: the Scala/JVM control plane communicates with Rust node agents over gRPC, using Protobuf as the interface definition language. A contract error discovered after both sides are implemented is exponentially more expensive to fix than one caught at the design stage. In a system where the control plane and node agents are developed in different languages by potentially different contributors, the contract is the single source of truth that both sides implement against.

### What This Means for Contributors

- Every feature that touches a component boundary must include a contract definition (Protobuf schema, trait interface, or message format) in its plan phase, before implementation begins.
- Contracts are versioned. Breaking changes require a major version bump. Additive, backward-compatible changes (new fields with explicit field numbers) are the preferred evolution strategy.
- Contract tests must exist for every defined boundary and must pass before integration work begins.
- Internal module boundaries within a single service do not require formal contracts, but public APIs must be documented.

### Example: Node-to-Control-Plane Communication

[ADR-0018: Node-to-Control-Plane Communication](../ADR/0018-node-comms.md) defines the complete message dispatch pipeline between the control plane and node agents. Before any implementation, the ADR specifies two Protobuf contract files: `node_routing.proto` (a new `orthanc.node.v1` package for node-internal routing types) and backward-compatible field extensions to existing `orthanc.uruk.v1` messages. Every field number, every enum variant, and every RPC signature is defined in the contract before a line of Rust or Scala is written. The ADR explicitly rejects a full version bump to `uruk.v2`, choosing additive extensions instead -- a contract versioning decision made at design time.

---

## 3. Security by Default

**Authentication, authorization, and data protection are first-class concerns in every feature. No unauthenticated endpoints without explicit justification. Encrypted transport everywhere. Secrets never appear in logs or version control.**

### Why This Matters

Orthanc orchestrates external AI agents that consume resources, execute code, and produce artifacts on behalf of users. A compromised orchestrator is a compromised fleet. Users entrust the system with API keys for AI providers, with the authority to spawn autonomous processes, and with access to project data. Security cannot be retrofitted onto a system like this -- it must be embedded from the first increment.

### What This Means for Contributors

- No endpoint or agent interaction may be unauthenticated unless explicitly justified and documented as a public surface.
- All inter-node communication uses encrypted transport (mTLS). The private key for a node's credential never leaves the node.
- Secrets (API keys, enrollment tokens, node credentials) must never appear in logs, error messages, or version control. Log entries reference secrets only by opaque identifiers (UUIDs, certificate serial numbers).
- Every feature specification must include a "Security Considerations" section, even if the conclusion is "no new attack surface."

### Example: Enrollment Token and Credential Design

[ADR-0017: Node Enrollment and Project Identity](../ADR/0017-node-enrollment.md) demonstrates security by default at multiple levels. Enrollment tokens are 256-bit cryptographically random values; only the SHA-256 hash is stored in the database, and the raw token is shown exactly once at creation. Tokens are bearer secrets scoped exclusively to the enrollment RPC -- a compromised enrollment token cannot access running workloads. Post-enrollment, each node-project pair receives a unique X.509 client certificate for mutual TLS authentication. The ADR explicitly rejected bearer tokens for post-enrollment communication because the private key in mTLS never traverses the network, whereas a bearer token is sent with every request. Log sanitization is a dedicated section (Section 13) requiring that token secrets and private keys never appear in any log output.

---

## 4. Technology Agnosticism

**The core architecture is not coupled to a specific programming language, framework, or AI provider. Domain logic is expressed in language-agnostic terms. AI providers sit behind adapter interfaces.**

### Why This Matters

Orthanc is a multi-language system by design: the control plane runs on the JVM, node agents are written in Rust. The AI landscape shifts rapidly -- providers rise and fall, APIs change, new models appear. If the orchestration logic is coupled to a specific provider's API or a specific framework's abstractions, the system becomes brittle in exactly the dimension where flexibility matters most. Domain models and orchestration protocols must be defined in terms that survive technology changes.

### What This Means for Contributors

- Domain models and orchestration logic are defined in language-agnostic terms (Protobuf schemas, ADR-specified state machines) before implementation in any specific language.
- AI provider integrations implement a common adapter interface. No provider-specific types (OpenAI request formats, Anthropic message structures) may leak into orchestration logic.
- Infrastructure decisions (database, message broker, transport protocol) are documented as explicit architectural decisions, not implicit assumptions buried in code.
- When a binding technology decision is made, it is recorded in an ADR and referenced by all subsequent specifications.

### Example: Formal Verification Tooling

[ADR-0022: Formal Verification Tooling](../ADR/0022-formal-verification-tooling.md) makes a binding technology decision (TLA+ and Dafny) but does so through a rigorous evaluation of seven alternatives across six weighted dimensions. The ADR documents why each rejected tool was insufficient for Orthanc's needs. Critically, the verification tools integrate with the existing architecture without coupling: TLA+ specifications are pure design documents independent of any runtime, and Dafny compiles to JVM bytecode that integrates with the Scala control plane as a standard library dependency. Rust node agents are unaffected -- they delegate verified decisions to the control plane over the existing gRPC boundary. The domain logic (protocol state machines, fencing token invariants) remains expressible independently of the verification tooling.

---

## 5. Distributed Resilience

**The system tolerates node failures, agent crashes, and network partitions as normal operation. Task state is persisted for recovery. Health-check and heartbeat mechanisms detect unresponsive nodes. Core orchestrator functions operate without all nodes present.**

### Why This Matters

Orthanc is a distributed orchestrator by definition. Nodes join and leave the fleet dynamically. AI agents crash mid-task -- a provider API times out, a node loses power, a network partition isolates a segment of the fleet. These are not exceptional errors; they are the steady state of a distributed system. If the orchestrator cannot handle them gracefully, it cannot function at all.

### What This Means for Contributors

- Agent task state must be persisted (checkpointed) such that a crashed agent's work can be recovered or reassigned to another node.
- Node registration includes heartbeat mechanisms. The orchestrator detects and handles unresponsive nodes automatically, without operator intervention.
- All distributed operations must define their failure modes and recovery strategies in the feature specification. "What happens when the node crashes mid-operation?" is not an afterthought -- it is a required section.
- The system must not require all nodes to be available for core orchestrator functions (user login, project creation, status viewing) to operate. The control plane is resilient to data-plane failures.

### Example: Per-Project Heartbeat Independence

[ADR-0018: Node-to-Control-Plane Communication](../ADR/0018-node-comms.md) architects heartbeat streams with per-project independence. A node enrolled in three projects maintains three separate heartbeat streams, each on its own gRPC connection authenticated with a project-specific mTLS certificate. If a node loses connectivity to Project A but maintains connectivity to Projects B and C, only Project A detects a heartbeat timeout and transitions that enrollment to draining. Projects B and C continue operating without interruption. The ADR documents seven distinct failure modes with explicit recovery strategies: connection loss triggers reconnection with the same credential; heartbeat timeout triggers automatic decommissioning and task redistribution; credential revocation triggers draining of the affected project only. The fencing token mechanism ensures that stale assignments from a crashed node cannot corrupt a reassigned task's state.

---

## 6. Formal Verification

**Safety-critical protocols are verified with TLA+ (model checking). Correctness-critical algorithms are verified with Dafny (verification-aware programming). Verification artifacts are stored in the repository and treated as source code.**

### Why This Matters

Orthanc coordinates autonomous AI agents across distributed nodes. Bugs in coordination protocols -- task lifecycle state machines, fencing token logic, checkpoint recovery sequences, escalation chains -- can cause silent data corruption, split-brain scenarios, or unrecoverable state. Traditional testing cannot exhaustively cover the combinatorial state spaces that arise from concurrent agent execution, network partitions, and crash-recovery sequences. A unit test covers one execution path; a model checker covers all of them. For protocols where correctness is not negotiable, formal verification provides the mathematical guarantees that testing cannot.

### What This Means for Contributors

- Protocols designated as "mandatory verification" (task lifecycle, checkpoint recovery, human interaction workflow, escalation chains) must have TLA+ specifications that pass the TLC model checker before implementation begins.
- Correctness-critical algorithms (fencing token validation, checkpoint integrity, state machine transitions) targeting the JVM control plane must have Dafny proofs with verified precondition and postcondition contracts.
- Verification artifacts (TLA+ modules under `docs/verification/tlaplus/`, Dafny source files under `verification/dafny/src/`) are versioned, reviewed, and checked in CI like any other source code.
- Feature specifications that touch a verified protocol must include a "Verification Impact" section documenting whether existing proofs remain valid or require update.
- A de minimis exception applies: changes that do not alter protocol state transitions or algorithm invariants (logging changes, cosmetic refactors, documentation updates) are exempt from re-verification.

### Example: Verification Policy for Orthanc's Core Protocols

[ADR-0022: Formal Verification Tooling](../ADR/0022-formal-verification-tooling.md) establishes verification policies for five core protocols. The task lifecycle state machine (an 8-state machine with properties like "valid transitions only" and "terminal states eventually reached") requires mandatory TLA+ verification. Fencing token logic (monotonic generation, stale token rejection, no split-brain writes) requires mandatory Dafny verification, because the algorithm executes in the JVM control plane where Dafny compiles directly to Java bytecode. The ADR evaluated seven formal verification tools through a dedicated RFC series before selecting TLA+ and Dafny -- the same tools used by AWS, MongoDB, and CockroachDB to verify production distributed systems. The phased adoption strategy (TLA+ pilot on the task lifecycle protocol first, then expansion to other protocols, then a Dafny pilot) follows the incremental complexity principle: each phase delivers independently verifiable value.

---

## Related Documents

- [Architecture Overview](00-overview.md) -- high-level system structure and component relationships
- [Agent Model](01-agent-model.md) -- how agents, roles, and capabilities are defined and composed
