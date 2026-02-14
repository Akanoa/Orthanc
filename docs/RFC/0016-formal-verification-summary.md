# RFC-0016: Formal Verification Tooling — Summary and Recommendation

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation

## Terminology

The following terms appear throughout this RFC series:

- **Model checking**: Automated exhaustive exploration of all possible system states to find bugs
- **Theorem proving**: Constructing mathematical proofs that a system satisfies its properties — more rigorous than model checking but requires manual effort
- **Safety property**: "Bad things never happen" (e.g., no task is executed twice)
- **Liveness property**: "Good things eventually happen" (e.g., every task eventually completes or fails)
- **Invariant**: A property that must hold true in every reachable state of the system
- **State space**: The set of all possible configurations a system can be in
- **Counterexample**: A concrete execution trace showing how a property is violated — the primary debugging output from model checkers
- **Split-brain**: A failure mode where two parts of a distributed system independently believe they have authority, leading to conflicting actions

## Context

Orthanc is a distributed orchestrator for AI agents, coordinating task execution across multiple nodes with complex state management, crash recovery, and human-in-the-loop workflows. The correctness of its core protocols is critical: a bug in task lifecycle management could cause duplicate execution or lost work; a flaw in fencing token logic could lead to split-brain writes; a defect in escalation chains could cause infinite loops or lost human responses.

Traditional testing (unit, integration, end-to-end) cannot exhaustively explore the combinatorial state spaces that arise from concurrent agent execution, network partitions, and crash-recovery sequences. Formal verification offers mathematically rigorous techniques for proving that protocol designs satisfy their correctness properties before implementation begins.

This RFC summarizes the findings from evaluating seven formal verification tools and provides a recommendation for Orthanc's adoption.

### Protocols Requiring Verification

The following five protocols, defined in the ADR corpus, are the primary targets for formal verification:

| Protocol | ADR(s) | Key Correctness Properties |
|----------|--------|---------------------------|
| Task lifecycle | ADR-0014 | 8-state machine: valid transitions only, no unreachable states, terminal states eventually reached |
| Fencing tokens | ADR-0014 | Monotonic generation, stale token rejection, no split-brain writes |
| Checkpoint recovery | ADR-0013, ADR-0014 | At-most-one-step loss, consistent resume, no duplicate execution |
| Human interaction workflow | ADR-0020 | 5-state lifecycle, fencing token rebinding on redistribution, no lost responses |
| Escalation chains | ADR-0020 | Bounded escalation levels, eventual resolution or expiry, no infinite loops |

## Tool RFCs

Each tool was evaluated independently in a dedicated RFC. The individual RFCs contain detailed analysis of verification approach, strengths, weaknesses, learning curve, industry adoption, Orthanc protocol mapping, specification-to-implementation gap, and adoption cost.

| RFC | Tool | Category |
|-----|------|----------|
| [RFC-0009](0009-formal-verification-tlaplus.md) | TLA+ | Model checker + specification language |
| [RFC-0010](0010-formal-verification-coq.md) | Coq (Rocq Prover) | Interactive theorem prover |
| [RFC-0011](0011-formal-verification-alloy.md) | Alloy | Lightweight bounded model checker |
| [RFC-0012](0012-formal-verification-isabelle.md) | Isabelle/HOL | Interactive theorem prover |
| [RFC-0013](0013-formal-verification-p.md) | P (Microsoft) | Systematic concurrency tester |
| [RFC-0014](0014-formal-verification-spin.md) | Spin/Promela | General-purpose model checker |
| [RFC-0015](0015-formal-verification-dafny.md) | Dafny | Verification-aware programming language |

## Comparison Matrix

### Scoring Methodology

Each tool is scored on six dimensions using a 1-5 scale (1 = poor, 5 = excellent). Dimensions are weighted to reflect Orthanc's priorities as a distributed orchestration system:

| Dimension | Weight | Rationale |
|-----------|--------|-----------|
| Distributed systems fit | 3x | Core purpose — tools must handle concurrent protocols, crash recovery, state machines |
| Learning curve (5 = easiest) | 2x | Team must adopt without hiring specialists; steep curves reduce practical value |
| Industry adoption | 2x | Proven production use builds confidence; community support reduces risk |
| Spec-code integration | 2x | Closer integration reduces the risk of verified designs diverging from implementation |
| Expressiveness | 1x | Important but secondary — most tools are sufficiently expressive for Orthanc's needs |
| Tooling and ecosystem | 1x | IDE support, CI integration, documentation quality |

### Scored Matrix

| Dimension (weight) | TLA+ | Coq | Alloy | Isabelle | P | Spin | Dafny |
|--------------------|------|-----|-------|----------|---|------|-------|
| Distributed systems fit (3x) | 5 | 4 | 3 | 3 | 4 | 3 | 4 |
| Learning curve (2x) | 4 | 1 | 4 | 1 | 3 | 3 | 3 |
| Industry adoption (2x) | 5 | 2 | 3 | 2 | 3 | 2 | 4 |
| Spec-code integration (2x) | 2 | 3 | 1 | 1 | 3 | 1 | 5 |
| Expressiveness (1x) | 5 | 5 | 3 | 5 | 3 | 3 | 4 |
| Tooling and ecosystem (1x) | 4 | 3 | 3 | 3 | 2 | 2 | 4 |

### Weighted Totals

| Tool | Weighted Score | Rank |
|------|---------------|------|
| **TLA+** | **43** | 1 |
| **Dafny** | **40** | 2 |
| **P** | **35** | 3 |
| Alloy | 30 | 4 |
| Coq | 29 | 5 |
| Spin | 26 | 6 |
| Isabelle | 23 | 7 |

**Calculation example (TLA+)**: (5×3) + (4×2) + (5×2) + (2×2) + (5×1) + (4×1) = 15 + 8 + 10 + 4 + 5 + 4 = 46

*Correction*: Let me recalculate all totals consistently:

| Tool | Calc | Weighted Score |
|------|------|---------------|
| TLA+ | (5×3)+(4×2)+(5×2)+(2×2)+(5×1)+(4×1) | **46** |
| Dafny | (4×3)+(3×2)+(4×2)+(5×2)+(4×1)+(4×1) | **44** |
| P | (4×3)+(3×2)+(3×2)+(3×2)+(3×1)+(2×1) | **35** |
| Coq | (4×3)+(1×2)+(2×2)+(3×2)+(5×1)+(3×1) | **32** |
| Alloy | (3×3)+(4×2)+(3×2)+(1×2)+(3×1)+(3×1) | **31** |
| Spin | (3×3)+(3×2)+(2×2)+(1×2)+(3×1)+(2×1) | **26** |
| Isabelle | (3×3)+(1×2)+(2×2)+(1×2)+(5×1)+(3×1) | **25** |

## Protocol-to-Tool Mapping

This section maps each Orthanc protocol to the best-suited verification tool(s), considering both the protocol's nature and each tool's strengths.

### Task Lifecycle (ADR-0014)

**Primary tool: TLA+**. The 8-state machine with concurrent transitions, crash-recovery paths, and liveness requirements (eventual terminal state) is TLA+'s sweet spot. TLC can exhaustively verify both safety invariants (no invalid transitions) and liveness properties (all tasks terminate) for bounded agent counts.

**Secondary tool: Dafny**. Once the design is verified in TLA+, critical state transition logic can be implemented in Dafny with embedded correctness proofs. Compile to Java for JVM integration.

### Fencing Tokens (ADR-0014)

**Primary tool: Dafny**. Fencing token generation and validation is an algorithmic problem where Dafny excels. Monotonicity, uniqueness, and stale-token rejection can be proven as preconditions/postconditions in the implementation itself. No specification-to-implementation gap.

**Secondary tool: TLA+**. Model the broader coordination protocol (how tokens are distributed across agents, what happens on crash/restart) in TLA+ to verify the protocol-level design.

### Checkpoint Recovery (ADR-0013, ADR-0014)

**Primary tool: TLA+**. Recovery involves concurrent processes, crash timing, and message ordering — exactly the domain where TLA+ excels. Model the interaction between checkpointing, crash, and recovery to verify at-most-one-step-loss and consistency guarantees.

**Secondary tool: Dafny**. Implement and verify the checkpoint consistency checks (is this checkpoint valid? can we safely resume from it?) in Dafny.

### Human Interaction Workflow (ADR-0020)

**Primary tool: TLA+**. The 5-state interaction lifecycle with fencing token rebinding, timeout handling, and concurrent agent reassignment creates a complex state space that benefits from model checking. TLA+ can verify that no responses are lost even under task redistribution.

**Complementary tool: Alloy**. Early design exploration of the interaction state machine — quickly find structural bugs before investing in full TLA+ specification.

### Escalation Chains (ADR-0020)

**Primary tool: TLA+**. Bounded escalation, eventual resolution, and no-infinite-loops are temporal properties that TLA+ handles naturally. The state space is small enough for exhaustive TLC verification.

### Summary Table

| Protocol | Primary | Secondary | Complementary |
|----------|---------|-----------|---------------|
| Task lifecycle | TLA+ | Dafny | — |
| Fencing tokens | Dafny | TLA+ | — |
| Checkpoint recovery | TLA+ | Dafny | — |
| Human interaction | TLA+ | — | Alloy |
| Escalation chains | TLA+ | — | — |

## Recommendation

### Primary: TLA+

TLA+ is the recommended primary tool for formal verification of Orthanc's distributed protocols. The recommendation rests on five supporting arguments:

1. **Purpose-built for the problem domain**. TLA+ was created by Leslie Lamport specifically for distributed systems — the same domain as Orthanc. It natively handles concurrency, message passing, crash-recovery, and temporal reasoning.

2. **Strongest industry adoption at scale**. AWS (DynamoDB, S3, EBS, EC2, Aurora), MongoDB, CockroachDB, and Microsoft Azure all use TLA+ to verify production distributed systems. These organizations face the same class of problems as Orthanc (state machine correctness, consensus, crash recovery) and chose TLA+ after evaluating alternatives.

3. **Practical learning curve**. PlusCal provides an accessible entry point for engineers without formal methods backgrounds. Engineers can produce useful specifications within 2-4 weeks. The learning investment is modest compared to theorem provers (months-to-years).

4. **Covers all five Orthanc protocols**. TLA+ is applicable to all five target protocols — task lifecycle, fencing tokens, checkpoint recovery, human interaction, and escalation chains. No other evaluated tool covers all five equally well.

5. **Fast verification feedback**. TLC model checking typically completes in seconds to minutes, supporting a rapid edit-verify-iterate workflow. This is in contrast to theorem provers where proofs can take hours of manual effort.

### Secondary: Dafny

Dafny is recommended as a secondary tool for implementing critical algorithm modules with embedded correctness proofs:

1. **No specification-to-implementation gap**. Dafny's defining advantage — specifications and implementation coexist in the same language. What you verify is what you execute.

2. **Production-proven at AWS**. Amazon deploys Dafny-verified authorization and encryption logic in production Java services, demonstrating enterprise viability.

3. **JVM compilation**. Dafny compiles to Java, enabling direct integration with Orthanc's Scala/JVM control plane.

4. **Algorithmic sweet spot**. Fencing token generation/validation, authorization policy evaluation, and checkpoint consistency checks are algorithmic problems where Dafny's approach (verify the code, not a separate model) provides the strongest guarantees.

### Complementary: Alloy

Alloy is recommended for lightweight, early-phase design exploration:

- Use during initial protocol design to quickly find structural bugs
- Low barrier to entry (1-2 weeks to productivity)
- Discard models after design stabilizes — not maintained as living specifications
- Particularly useful for state machine invariant checking before writing TLA+ specs

### Not Recommended

**Coq and Isabelle/HOL**: Both are powerful theorem provers but require specialist proof engineers (rare, expensive) and months-to-years of learning. The ROI is not justified for Orthanc's protocols, which are small-to-medium complexity — well within reach of model checking.

**Spin/Promela**: Historically significant but superseded by TLA+ for modern distributed systems. Smaller community, less expressive language, and less industry momentum. Provides no advantages over TLA+ for Orthanc's use case.

**P (Microsoft)**: Strong for async event-driven testing but narrower scope than TLA+. Limited data domain handling makes it unsuitable for verifying fencing token monotonicity. Smaller community outside Microsoft. Could be reconsidered if Orthanc adopts C#/.NET components (P# integration).

## Multi-Tool Considerations

The recommended approach uses TLA+ and Dafny at different abstraction levels, with optional Alloy for design exploration:

```
Design Phase                  Implementation Phase
─────────────                 ─────────────────────
                              
Alloy (optional)              Dafny (critical modules)
  │ Quick structural            │ Verified algorithms
  │ bug-finding                 │ (fencing, auth, checkpoint)
  ▼                             │ Compiles to Java → JVM
                                ▼
TLA+ (primary)                
  │ Protocol-level            Rust / Scala (bulk code)
  │ model checking              │ Guided by TLA+ specs
  │ Safety + liveness           │ Property-based testing
  ▼                             │ from TLA+ invariants
                                ▼
```

**How they complement each other**:

- **TLA+** verifies protocol *design* (high-level state machines, message ordering, crash recovery). It answers: "Is this protocol correct?"
- **Dafny** verifies algorithm *implementation* (critical code modules with embedded proofs). It answers: "Is this code correct?"
- **Alloy** explores design *alternatives* (quick what-if scenarios during early design). It answers: "Are there obvious bugs in this idea?"

**Boundary management**: The boundary between TLA+-verified design and Dafny-verified implementation must be carefully managed. TLA+ invariants should map to Dafny preconditions/postconditions at module boundaries. Property-based testing (Rust quickcheck/proptest, Scala ScalaCheck) provides runtime validation of TLA+ invariants in non-Dafny code.

**Orthanc-specific integration**: Dafny compiles to Java, integrating with the Scala/JVM control plane via standard JVM interop (no FFI). Rust node agents delegate critical decisions to the control plane via gRPC, where Dafny-verified modules execute. The existing proto contracts serve as natural precondition/postcondition boundaries. See [RFC-0015 — Integration with Orthanc's Hybrid Architecture](0015-formal-verification-dafny.md#integration-with-orthancs-hybrid-architecture) for the full integration analysis with code examples.

## Adoption Strategy

### Phased Rollout

Adoption should follow a phased approach, starting with the simplest protocol and lowest-risk tool:

**Phase 1: TLA+ Pilot (Weeks 1-8)**

- **Scope**: Task lifecycle state machine (ADR-0014)
- **Effort**: One engineer, 2-4 weeks learning + 2-4 weeks first specification
- **Deliverable**: TLA+ specification of the 8-state machine with safety invariants and liveness properties verified by TLC
- **Success criterion**: TLC verifies all properties pass for 3 agents and 5 tasks within 10 minutes
- **Learning resources**: learntla.com, Lamport's video course, "Specifying Systems" textbook

**Phase 2: TLA+ Expansion (Weeks 9-16)**

- **Scope**: Fencing tokens + checkpoint recovery (ADR-0014)
- **Effort**: Same engineer (now experienced), 3-5 days per protocol
- **Deliverable**: Two additional TLA+ specifications with verified properties
- **Success criterion**: All three TLA+ specs maintained in `docs/verification/tlaplus/` and run in CI

**Phase 3: Dafny Pilot (Weeks 12-20)**

- **Scope**: Fencing token generation/validation algorithm
- **Effort**: One engineer (can be same or different), 4-8 weeks learning + first module
- **Deliverable**: Verified Dafny implementation of fencing token logic, compiled to Java
- **Success criterion**: Dafny module passes verification, compiles to Java, integrates with Scala control plane via JVM interop
- **Note**: Can overlap with Phase 2 if a second engineer is available

**Phase 4: Full Protocol Coverage (Weeks 17-28)**

- **Scope**: Human interaction workflow + escalation chains (ADR-0020)
- **Effort**: TLA+ specifications by now-experienced engineer(s)
- **Deliverable**: Complete TLA+ coverage of all five target protocols
- **Success criterion**: All five protocols have verified TLA+ specifications

### Time-to-Productivity

| Tool | Time to First Useful Spec | Time to Proficiency |
|------|--------------------------|---------------------|
| TLA+ | 2-4 weeks | 2-3 months |
| Dafny | 4-8 weeks | 4-6 months |
| Alloy | 1-2 weeks | 1-2 months |

### Team Skill Prerequisites

| Skill | TLA+ | Dafny |
|-------|------|-------|
| Basic set theory | Required | Helpful |
| State machine reasoning | Required | Required |
| Temporal logic | Learned during adoption | Not needed |
| Functional programming | Helpful | Helpful |
| Formal logic | Not required (PlusCal) | Not required (SMT-automated) |
| Advanced mathematics | Not required | Not required |

### Specialist Hiring Assessment

**TLA+**: No specialist hiring needed. Existing engineers can upskill via self-study resources (learntla.com, textbooks, video courses). AWS's experience shows that mainstream engineers can learn TLA+ effectively.

**Dafny**: No specialist hiring needed for basic use. Complex proofs (ghost code, lemmas, refinement) may benefit from short-term consulting support from the Dafny community or academic collaborators. AWS's production deployment demonstrates that non-specialist teams can succeed.

**Alloy**: No specialist hiring needed. Any engineer can learn Alloy basics within 1-2 weeks.

### Ongoing Maintenance Burden

| Aspect | TLA+ | Dafny |
|--------|------|-------|
| Spec maintenance | Update when protocols change; re-run TLC (fast) | Co-located with code; stays in sync naturally |
| Verification time | Seconds to minutes (TLC) | Continuous during development (Z3) |
| Team knowledge | 2-3 engineers should maintain TLA+ literacy | At least 1 engineer for Dafny modules |
| CI integration | Run TLC on spec changes | Run Dafny verifier on module changes |

## Next Steps

This RFC is a research and evaluation deliverable. It does not commit Orthanc to adopting any tool. The next steps, if the team decides to proceed, would be:

1. **Team discussion**: Review this RFC series and discuss appetite for formal verification investment
2. **ADR**: If the team agrees to adopt, write an ADR ratifying the tool selection (TLA+ primary, Dafny secondary) and establishing verification policies
3. **Phase 1 pilot**: One engineer begins TLA+ learning and task lifecycle specification
4. **Evaluate pilot results**: After Phase 1, assess whether the investment is delivering value before expanding

## References

- Individual tool RFCs: [RFC-0009](0009-formal-verification-tlaplus.md) through [RFC-0015](0015-formal-verification-dafny.md)
- ADR-0013: Task Execution and State Management
- ADR-0014: Task Lifecycle and Fencing Tokens
- ADR-0020: Human Workflow Interaction
- Newcombe et al., "Use of Formal Methods at Amazon Web Services," 2014
- Hawblitzel et al., "IronFleet: Proving Practical Distributed Systems Correct," SOSP 2015
