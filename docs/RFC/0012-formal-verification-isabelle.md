# RFC-0012: Formal Verification — Isabelle/HOL

**Status**: Proposed  
**Date**: 2026-02-14  
**Series**: Formal Verification Tooling Evaluation  
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

Isabelle is an interactive theorem prover based on higher-order logic (HOL) — a logic that can reason about functions, predicates, and sets as first-class values, not just individual data elements — originally developed at TU Munich and the University of Cambridge. Unlike model checkers that explore finite state spaces or lightweight verification tools that check specific properties, Isabelle allows you to write mathematical proofs about your system's behavior and have a machine verify their correctness.

The key innovation of Isabelle compared to other theorem provers is its declarative proof style through the Isar structured proof language. Instead of writing imperative proof scripts (as in Coq), you write proofs that read more like mathematical text, with explicit intermediate steps and justifications. This makes proofs more maintainable and easier to review.

Isabelle provides extensive automation through tactics and the "sledgehammer" tool, which calls external automated theorem provers (ATPs — solvers that can automatically prove or disprove logical statements) to discharge proof obligations. It comes with a large library of mathematical theories and has proven itself capable of industrial-scale verification through projects like the seL4 microkernel.

**Category**: Interactive theorem prover

## Verification Approach

Isabelle uses higher-order logic (HOL) as its foundation, meaning you can reason about functions as first-class values, quantify over predicates, and express complex mathematical properties. You model your system as mathematical objects (functions, relations, state machines) and prove theorems about their behavior.

The typical workflow:
1. **Model**: Define your system's state, transitions, and properties in HOL
2. **Specify**: State theorems expressing desired properties (safety, liveness, etc.)
3. **Prove**: Write structured Isar proofs with automated assistance
4. **Refine**: Use refinement theory to connect abstract models to more concrete implementations

The Isar proof language allows you to write proofs that mirror human mathematical reasoning:

```isabelle
theorem my_protocol_safe:
  assumes "initial_state s"
  shows "∀t. reachable s t ⟶ safe_property t"
proof -
  have "invariant holds initially" using assms by simp
  moreover have "invariant preserved by steps"
    proof (induction rule: step.induct)
      case (step1 s' t')
      then show ?case by (auto simp: safe_property_def)
    qed
  ultimately show ?thesis by (rule invariant_implies_safety)
qed
```

Automation comes from:
- **Sledgehammer**: Calls external ATPs (automated theorem provers) to find proofs automatically
- **Simplification**: Powerful rewrite engines that reduce complex expressions
- **Classical reasoners**: Automated tactics for propositional and first-order logic
- **Refinement frameworks**: Libraries for stepwise development from abstract to concrete

## Strengths

1. **Readable proofs**: The Isar declarative style produces proofs that can be reviewed and understood by someone other than the original author. This is crucial for long-term maintenance and collaboration.

2. **Strong automation**: Isabelle's sledgehammer and automated tactics significantly reduce the manual proof burden compared to purely tactical provers like early Coq. Many routine steps can be discharged automatically.

3. **Distributed systems research foundation**: Dedicated work at ETH Zurich and TU Munich on distributed systems verification. The "Igloo" methodology provides patterns for decomposing distributed system models into manageable components.

4. **Industrial-scale proven**: The seL4 microkernel verification is one of the largest industrial applications of any proof assistant. It demonstrates that Isabelle can handle real-world systems with hundreds of thousands of lines of code.

5. **Refinement support**: Built-in theories for stepwise refinement allow you to start with an abstract, obviously-correct model and systematically refine it to something closer to an actual implementation while maintaining correctness.

6. **Mature ecosystem**: Extensive theory libraries covering mathematics, data structures, algorithms, and domain-specific areas. Strong tooling including IDE support (Isabelle/jEdit).

7. **Academic validation**: Martin Kleppmann's work on verifying distributed systems with Isabelle/HOL provides concrete examples of applying it to consensus protocols and CRDTs.

## Weaknesses

1. **No distributed primitives**: Unlike TLA+ which has built-in temporal logic and concurrency operators, Isabelle requires you to manually model all distributed computing concepts (messages, asynchrony, failures, etc.). There's no standard library for "a distributed system."

2. **Steep learning curve**: Despite the more readable proof style, Isabelle still requires months to learn basic proficiency and years to master. The complexity of HOL and the need to understand both the logic and the automation makes it accessible only to specialists.

3. **Specialist requirement**: Practical use requires hiring proof engineers with advanced training in mathematical logic and formal methods, or establishing academic collaborations. This is not a tool that typical software engineers can pick up.

4. **No turnkey distributed framework**: Unlike Coq's Verdi framework (which provides verified building blocks for distributed systems), Isabelle has no equivalent ready-made framework. Every project must build its modeling approach from scratch.

5. **Smaller distributed systems community**: While Isabelle has a strong theorem-proving community overall, the specific community working on distributed systems is smaller than TLA+'s or even Coq/Verdi's.

6. **Complex language**: HOL itself is a rich and complex logic. Understanding type classes, locales, and the interaction between different automation tools requires deep expertise.

## Learning Curve

**Very steep** — comparable to Coq, though some users find the declarative Isar style more intuitive than procedural tactics.

- **Months to learn**: Expect 3-6 months of dedicated study to write basic proofs and understand the modeling approach
- **Years to master**: Production use requires deep expertise that takes years to develop
- **Specialist tool**: Only used by specialists with formal methods training; very rarely adopted directly by industry teams without academic support

The declarative proof style may lower the *maintenance* burden compared to tactical provers (proofs are more readable), but it doesn't significantly reduce the initial learning investment.

## Industry Adoption

Isabelle has notable industry impact but primarily through academic-industry partnerships rather than direct adoption by engineering teams:

- **seL4 microkernel**: One of the largest and most successful industrial applications of any proof assistant. The project provided complete functional correctness proof of a microkernel used in safety-critical and security-critical systems. This demonstrates Isabelle's capability at scale.

- **Academic research**: Strong presence in theorem-proving research and increasingly in distributed systems verification through Martin Kleppmann's work (CRDTs, Byzantine consensus) and the ETH Zurich Igloo methodology.

- **Less visible in distributed systems industry**: While TLA+ has visible adoption at Amazon, Microsoft, and MongoDB for distributed systems design, Isabelle is primarily used in academic contexts or specialized industrial partnerships (like seL4).

The gap between proof capability and industry adoption reflects the specialist expertise required and the lack of clear integration with modern development workflows.

## Applicability to Orthanc

### Protocol Mapping

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|----------------------|-------------|
| Task lifecycle (ADR-0014) | Yes | Complete functional correctness proof of state machine, including all transitions and invariants | Requires substantial proof engineering effort; may take weeks to formalize properly |
| Fencing tokens (ADR-0014) | Yes | Mathematical proof of monotonicity and uniqueness properties across all possible executions | Overkill for a relatively small state space; model checking would be faster |
| Checkpoint recovery (ADR-0013, ADR-0014) | Yes | End-to-end proof that recovery restores correct state under all failure scenarios | No ready-made framework for distributed systems modeling (unlike Verdi); must build from scratch |
| Human interaction (ADR-0020) | Partial | Can verify lifecycle state properties through manual modeling of interaction states | Must manually model workflow concepts; no domain-specific abstractions |
| Escalation chains (ADR-0020) | Yes | Proof of termination and bounded escalation depth | Simple enough that model checking (TLA+) or even property testing would suffice |

**Key insight**: Isabelle *can* verify all of Orthanc's protocols, but requires building the distributed systems modeling framework from first principles. Every concept (task distribution, agent communication, human escalation) must be encoded in HOL manually.

### Specification-to-Implementation Gap

Isabelle has **no clear extraction path** to Scala or Rust:

- Code extraction exists for functional languages (ML, Haskell) but integrating with JVM/Pekko or Rust/Tokio ecosystems is non-trivial
- In practice, you maintain separate artifacts: mathematical formalization in Isabelle and implementation in Scala/Rust
- No tooling to check that the implementation corresponds to the verified model
- Proofs provide assurance about the *design* but not about the *code*

This is a fundamental limitation compared to Alloy (which generates test cases) or TLA+ (which can be used as executable specifications). With Isabelle, the verified artifact remains separate from the running system.

**Workflow**: You would prove correctness of the abstract protocol design in Isabelle, then manually implement it in Scala/Rust following the same structure, relying on code review and testing to ensure fidelity.

## Adoption Cost

| Dimension | Estimate |
|-----------|----------|
| **Time to first useful spec** | 3-6 months |
| **Team prerequisites** | Strong mathematical logic background, functional programming experience, willingness to invest months in learning |
| **Ongoing maintenance** | High — proofs must track specification changes; automation helps but expertise is still required; proof breakage is common |
| **Specialist hiring needed?** | Yes — practical use requires hiring proof engineers or establishing academic collaboration (e.g., with universities working on distributed systems verification) |

**Upfront cost**: Hiring or training a proof engineer, setting up the development environment, and building initial model infrastructure could take 6-12 months before producing useful verification results.

**Ongoing cost**: Every protocol change requires updating the formal model and repairing broken proofs. While automation helps, this is still a specialist task. Expect 20-40% overhead on protocol development time.

**ROI**: Only justified for safety-critical or security-critical protocols where mathematical certainty is worth the investment. Not justified for most of Orthanc's features.

## References

- [Isabelle official website](https://isabelle.in.tum.de/)
- Martin Kleppmann: ["Verifying distributed systems with Isabelle/HOL"](https://martin.kleppmann.com/2022/10/12/verifying-distributed-systems-isabelle.html) (2022)
- [seL4 microkernel project](https://sel4.systems/)
- Tobias Nipkow et al.: "A Comparison of Two Theorem Provers: Isabelle/HOL and Coq" (arXiv:1808.09701)
- ETH Zurich Igloo methodology for distributed systems verification
