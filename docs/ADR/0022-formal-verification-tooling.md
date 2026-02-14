# 0022: Formal Verification Tooling

**Status**: Accepted
**Date**: 2026-02-14
**Feature**: 011-formal-verification-adr
**Depends on**: ADR-0013 (Uruk Execution Model), ADR-0014 (Task State and Working Memory), ADR-0020 (Human-Workflow Interaction)

## Context

Orthanc is a distributed orchestrator coordinating AI agent execution across multiple nodes. Its core protocols involve complex concurrent state machines, crash recovery sequences, fencing token coordination, and human-in-the-loop workflows. The correctness of these protocols is critical: a bug in task lifecycle management could cause duplicate execution or lost work; a flaw in fencing token logic could lead to split-brain writes where two agents independently believe they own the same task; a defect in escalation chains could cause infinite loops or lost human responses.

Traditional testing (unit, integration, end-to-end) cannot exhaustively explore the combinatorial state spaces that arise from concurrent agent execution, network partitions, and crash-recovery sequences. Formal verification offers mathematically rigorous techniques for proving that protocol designs satisfy their correctness properties.

### Evaluation Process

Seven formal verification tools were evaluated in a dedicated RFC series:

| RFC | Tool | Category |
|-----|------|----------|
| RFC-0009 | TLA+ | Model checker + specification language |
| RFC-0010 | Coq (Rocq Prover) | Interactive theorem prover |
| RFC-0011 | Alloy | Lightweight bounded model checker |
| RFC-0012 | Isabelle/HOL | Interactive theorem prover |
| RFC-0013 | P (Microsoft) | Systematic concurrency tester |
| RFC-0014 | Spin/Promela | General-purpose model checker |
| RFC-0015 | Dafny | Verification-aware programming language |

RFC-0016 consolidated the evaluation into a weighted comparison matrix (6 dimensions, weighted by Orthanc's priorities) and provided the recommendation that this ADR ratifies.

### Protocols Requiring Verification

Five protocols defined in the ADR corpus are the primary targets for formal verification:

| Protocol | ADR(s) | Key Correctness Properties |
|----------|--------|---------------------------|
| Task lifecycle | ADR-0014 | 8-state machine: valid transitions only, no unreachable states, terminal states eventually reached |
| Fencing tokens | ADR-0014 | Monotonic generation, stale token rejection, no split-brain writes |
| Checkpoint recovery | ADR-0013, ADR-0014 | At-most-one-step loss, consistent resume, no duplicate execution |
| Human interaction workflow | ADR-0020 | 5-state lifecycle, fencing token rebinding on redistribution, no lost responses |
| Escalation chains | ADR-0020 | Bounded escalation levels, eventual resolution or expiry, no infinite loops |

## Decision

### Tool Selection

**Primary: TLA+** — TLA+ is adopted as the primary formal verification tool for Orthanc's distributed protocol designs. The decision rests on five arguments:

1. **Purpose-built for distributed systems.** TLA+ was created by Leslie Lamport specifically for concurrent and distributed systems. It natively handles concurrency, message passing, crash-recovery, and temporal reasoning — the exact challenges Orthanc faces.

2. **Strongest industry adoption at scale.** AWS (DynamoDB, S3, EBS, EC2, Aurora), MongoDB, CockroachDB, and Microsoft Azure all use TLA+ to verify production distributed systems. These organizations face the same class of problems as Orthanc and chose TLA+ after evaluating alternatives.

3. **Practical learning curve.** PlusCal provides an accessible entry point for engineers without formal methods backgrounds. Engineers can produce useful specifications within 2-4 weeks. No specialist hiring is required.

4. **Covers all five target protocols.** TLA+ is applicable to all five protocols — task lifecycle, fencing tokens, checkpoint recovery, human interaction, and escalation chains. No other evaluated tool covers all five equally well.

5. **Fast verification feedback.** TLC model checking typically completes in seconds to minutes, supporting a rapid edit-verify-iterate workflow.

**Secondary: Dafny** — Dafny is adopted as the secondary tool for implementing critical algorithm modules with embedded correctness proofs:

1. **No specification-to-implementation gap.** Specifications and implementation coexist in the same language. What you verify is what you execute.

2. **Production-proven at AWS.** Amazon deploys Dafny-verified authorization and encryption logic in production Java services.

3. **JVM compilation.** Dafny compiles to Java, enabling direct integration with Orthanc's Scala/JVM control plane via standard JVM interop.

4. **Algorithmic sweet spot.** Fencing token generation/validation, checkpoint consistency checks, and state machine transition logic are algorithmic problems where Dafny's approach provides the strongest guarantees.

**Optional complementary: Alloy** — Teams may use Alloy for lightweight, early-phase design exploration at their discretion. Alloy is not mandated by this ADR. It is useful for quick structural bug-finding before writing TLA+ specifications but lacks temporal logic for liveness properties.

### Verification Policies

Each protocol is assigned a verification policy for both TLA+ (protocol design) and Dafny (algorithm implementation):

| Protocol | ADR(s) | TLA+ | Dafny |
|----------|--------|------|-------|
| Task lifecycle | ADR-0014 | **Mandatory** | Recommended |
| Fencing tokens | ADR-0014 | Recommended | **Mandatory** |
| Checkpoint recovery | ADR-0013, ADR-0014 | **Mandatory** | Recommended |
| Human interaction workflow | ADR-0020 | **Mandatory** | Optional |
| Escalation chains | ADR-0020 | **Mandatory** | Optional |

**Mandatory** means verification artifacts must exist and pass before changes to that protocol can merge. **Recommended** means verification is expected for non-trivial changes but is not a merge gate. **Optional** means teams may use it at their discretion.

**De minimis exception**: Changes that do not alter protocol semantics (e.g., renaming an enum variant, updating documentation, adjusting log messages) do not require updating verification artifacts. The contributor must note in their merge request why the change is de minimis.

### Repository Layout

Verification artifacts are stored at these repository paths:

| Artifact | Path | Purpose |
|----------|------|---------|
| TLA+ specifications | `docs/verification/tlaplus/` | Protocol models verified by TLC model checker |
| Dafny source modules | `verification/dafny/src/` | Verified algorithm implementations compiled to Java |
| Dafny compiled output | Build artifact (sbt-managed) | Java bytecode for JVM integration (gitignored) |

TLA+ specifications live under `docs/` because they are design documentation — text files verified by TLC but not part of the production build. Dafny modules live at the project root (`verification/`) because they produce compiled artifacts that are consumed by the Scala control plane.

### Verification Update Policy

When a protocol ADR (ADR-0013, ADR-0014, or ADR-0020) is amended:

1. **TLA+ update**: If the amendment changes protocol semantics for a protocol with a mandatory TLA+ policy, the corresponding TLA+ specification must be updated in the same merge request. TLC must verify all properties pass before merge.

2. **Dafny update**: If the amendment changes algorithm logic for a module with a mandatory Dafny policy, the Dafny module must re-verify in the same merge request.

3. **CI integration**: TLC and the Dafny verifier should be integrated into CI pipelines to run on changes to verification artifact directories. TLC verification runs in seconds to minutes; Dafny verification runs continuously during development.

4. **State space management**: If TLC encounters state space explosion on a protocol extension, the specification should use bounded model checking with documented bounds (e.g., "verified for up to 3 agents and 5 tasks"). The bounds and rationale must be recorded in the TLA+ specification file.

5. **Solver timeouts**: If the Dafny Z3 solver times out on a complex proof, engineers should add ghost code, lemmas, or restructure the proof. If a timeout cannot be resolved, the module must document the unverified portion and add compensating property-based tests.

### Integration Architecture

**Scala/JVM control plane (zero-friction)**:

Dafny compiles natively to Java bytecode. Verified modules integrate with the Scala control plane as standard JVM library calls — no FFI, no serialization overhead, no verification gap at the boundary:

```
Dafny source (.dfy)  →  Dafny compiler  →  Java .class files  →  Scala calls directly
```

A Dafny compilation step is added to the sbt build chain. The generated Java code becomes a regular library dependency. The Dafny runtime JAR is added as a managed dependency. Proto contracts (ADR-0003) serve as natural precondition/postcondition boundaries — proto field constraints map to Dafny `requires` clauses, and response guarantees map to `ensures` clauses.

**Rust node agents (gRPC delegation)**:

Dafny has no Rust compilation backend. Rust node agents delegate critical decisions to the control plane via gRPC, where Dafny-verified modules execute:

```
Rust agent  →  gRPC call  →  Scala control plane  →  Dafny-verified Java module
```

This leverages the existing gRPC boundary (ADR-0006, ADR-0018) and requires no new integration points. The Dafny → C → Rust FFI path is explicitly rejected — it introduces `unsafe` Rust code at the boundary, defeating the purpose of verification.

**Hybrid verification for Rust-side protocols**:

Rust-side protocol logic (message dispatch, retry handling) is verified at the design level using TLA+ and validated at runtime using property-based testing (quickcheck/proptest). TLA+ invariants are translated into Rust property-based test properties for runtime validation.

## Consequences

### Positive

- **Design-time bug detection.** TLA+ finds subtle protocol bugs (race conditions, deadlocks, liveness violations) before any implementation code is written. Industry experience (AWS, MongoDB) shows TLA+ consistently uncovers edge cases that code reviews and testing miss.

- **Mathematical correctness for critical algorithms.** Dafny-verified fencing token logic and state machine transitions carry mathematical proof of correctness — not just test coverage but exhaustive proof that postconditions hold for all inputs satisfying preconditions.

- **CI-integrated verification.** TLC runs in seconds to minutes, enabling automated verification on every merge request that touches protocol specifications. Verification becomes a routine part of the development workflow, not a special event.

- **Accessible to existing team.** Both TLA+ (via PlusCal) and Dafny require moderate learning investment (weeks, not months). No specialist hiring is needed for basic use. AWS's experience demonstrates that mainstream engineers can adopt these tools successfully.

- **Strengthens distributed resilience.** Formal verification directly supports Constitution Principle V by proving that protocols tolerate node failures, agent crashes, and network partitions — the exact scenarios that are hardest to test conventionally.

### Negative

- **Learning investment.** TLA+ requires 2-4 weeks of learning per engineer; Dafny requires 4-8 weeks. During this period, engineers are learning rather than producing verification artifacts.

- **Maintenance overhead for TLA+ specs.** TLA+ specifications are separate from implementation code and must be manually kept in sync when protocols change. This creates ongoing documentation burden. Specifications become stale unless the verification update policy is enforced.

- **Dafny language constraints.** Critical algorithm modules must be written in Dafny rather than directly in Scala. This means engineers work in a less familiar language with a smaller ecosystem for those specific modules.

- **Z3 solver limitations.** Complex Dafny proofs can trigger Z3 solver timeouts, requiring manual intervention (ghost code, lemmas, proof restructuring). This demands verification expertise that may need consulting support initially.

### Neutral

- **No impact on Rust node agents.** Rust agents remain unaffected — they continue to be implemented in Rust with Tokio. Verified logic executes on the control plane; agents access it via existing gRPC calls.

- **Alloy left optional.** Teams may use Alloy for early design exploration, but it is not mandated. This avoids imposing tool proliferation while preserving optionality.

- **No impact on existing code.** This ADR establishes policies for new and modified protocols. Existing implementations are not required to retroactively produce verification artifacts.

## Alternatives Considered

Seven tools were evaluated in the RFC series (RFC-0009 through RFC-0015). The following were not selected:

**Coq (RFC-0010)** and **Isabelle/HOL (RFC-0012)**: Both are powerful interactive theorem provers capable of producing machine-checked correctness proofs. However, they require specialist proof engineers (rare, expensive talent concentrated in academia) and months-to-years of learning before productivity. The proof burden (often 10:1 proof-to-code ratio) is disproportionate for Orthanc's small-to-medium complexity protocols, which are well within reach of model checking.

**Spin/Promela (RFC-0014)**: Historically significant model checker (ACM Software System Award 2001) but superseded by TLA+ for modern distributed systems. Smaller community, less expressive language (imperative C-like syntax vs. TLA+'s mathematical notation), and less industry momentum. Provides no advantages over TLA+ for Orthanc's use case.

**P (RFC-0013)**: Strong for async event-driven testing within Microsoft (used for Windows USB 3.0 drivers). However, it has limited data domain handling (unsuitable for verifying fencing token monotonicity), a smaller community outside Microsoft, and narrower scope than TLA+. Could be reconsidered if Orthanc adopts C#/.NET components.

**Alloy as primary tool (RFC-0011)**: Alloy excels at structural bug-finding during early design but cannot verify liveness properties ("good things eventually happen"). It uses bounded checking only and its own documentation states "Alloy was not designed to scale." Retained as an optional complementary tool rather than primary.

## Constitution Compliance

| Principle | Assessment | Status |
|-----------|------------|--------|
| **I. Incremental Complexity** | The ADR is a self-contained deliverable. The phased adoption strategy (TLA+ pilot on task lifecycle first, then expand to other protocols, then Dafny pilot) ensures each step delivers independently verifiable value. No single phase depends on future phases to be useful. | PASS |
| **II. Contract-First Design** | The ADR defines verification policies for existing contracts (proto definitions, ADR-specified protocols). Dafny `requires`/`ensures` clauses naturally map to proto contract boundaries. Verification strengthens contract-first design by proving contract properties hold. | PASS |
| **III. Security by Default** | Formal verification strengthens security by proving that protocols handle all failure modes correctly. Fencing token monotonicity proofs prevent split-brain attacks. No new attack surface is introduced. | PASS |
| **IV. Technology Agnosticism** | This ADR makes a binding technology decision (TLA+, Dafny). The constitution requires such decisions to be documented as explicit "tech decision records." The decision is justified by the RFC evaluation series (7 tools compared on 6 weighted dimensions). Domain logic remains expressible independently of verification tooling. | PASS |
| **V. Distributed Resilience** | Formal verification directly supports this principle. TLA+ proves that protocols tolerate node failures, agent crashes, and network partitions. Dafny proves that critical algorithms maintain correctness invariants. This ADR establishes the discipline to verify resilience properties before deployment. | PASS |
