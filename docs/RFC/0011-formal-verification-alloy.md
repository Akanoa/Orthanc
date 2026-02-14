# RFC-0011: Formal Verification — Alloy

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

Alloy is a declarative modeling language and automated analysis tool created by Daniel Jackson at MIT. It enables structural and behavioral analysis of system designs using first-order relational logic combined with bounded model checking via SAT solvers.

Unlike full theorem provers, Alloy falls into the category of "lightweight formal methods." The philosophy is pragmatic: find bugs quickly during design rather than attempting exhaustive correctness proofs. The Alloy Analyzer automatically explores the state space of a model up to a user-specified bound, searching for counterexamples to assertions. This approach trades completeness for speed and usability.

Alloy models describe *what* properties a system should have, not *how* it operates. This declarative style makes models concise and easier to reason about than procedural specifications. The interactive REPL environment provides immediate feedback, making Alloy particularly well-suited for exploratory design work.

## Verification Approach

Alloy's verification strategy is fundamentally different from theorem provers like Coq or Isabelle:

1. **Bounded Model Checking**: The Alloy Analyzer explores all possible system states up to a specified scope (e.g., "check with at most 5 agents and 3 tasks"). If no counterexample is found within those bounds, the model is consistent *for that scope*.

2. **SAT Solver Backend**: Alloy translates models into boolean satisfiability (SAT) problems, leveraging state-of-the-art SAT solvers. This delegation allows Alloy to benefit from decades of research in SAT solving without reimplementing search algorithms.

3. **Counterexample-Driven**: When an assertion fails, Alloy generates a concrete counterexample showing exactly how the property was violated. These counterexamples are visualized graphically, making bugs easy to understand.

4. **Interactive Exploration**: The Alloy Analyzer includes a REPL where engineers can run commands, inspect results, and incrementally refine models. This tight feedback loop supports "what if" experimentation during design.

5. **Declarative Modeling**: Models consist of signatures (types), relations, facts (invariants), and assertions. Engineers describe desired properties; Alloy searches for violations.

This approach is bounded—Alloy cannot prove correctness for all possible system sizes. However, research shows that most bugs appear in small instances, making bounded checking highly effective for bug-finding.

## Strengths

1. **Fast Feedback Loop**: The interactive REPL environment provides near-instant analysis results for typical models. Engineers can iterate rapidly, exploring design alternatives without waiting for lengthy proof construction.

2. **Effective Bug-Finding**: Alloy has found bugs in "decades-old, lauded distributed systems protocols," including the Chord DHT (Distributed Hash Table). The bounded checking approach is particularly good at uncovering edge cases that human reviewers miss.

3. **Exploratory Design Support**: Alloy excels during the design phase when architects need to answer questions like "Can this deadlock?" or "Is this invariant actually maintained?" The tool encourages experimentation before committing to implementation.

4. **Low Barrier to Entry**: Designed explicitly as "lightweight formal methods" for practicing engineers. No advanced mathematics required—basic logic and set theory suffice.

5. **SAT Solver Advances**: Alloy benefits from continuous improvements in SAT solving technology. As SAT solvers get faster, Alloy models automatically analyze larger scopes without tool changes.

6. **Architectural Conformance**: Excellent for verifying that architectural properties hold—for example, that communication patterns never violate layering constraints or that data flows follow security boundaries.

7. **Visualization**: Counterexamples are presented graphically, making complex system states comprehensible at a glance.

## Weaknesses

1. **Scalability Limitations**: Alloy's own documentation acknowledges: "Alloy was not designed to scale." While adequate for design-time analysis, models can become slow or intractable for large scopes or complex temporal properties.

2. **Bounded Checking Only**: Alloy explores up to depth N, not exhaustively. A successful check means "no bugs found up to 5 agents"—not "no bugs exist." This lack of completeness is acceptable for bug-finding but inadequate for safety-critical correctness proofs.

3. **Expressiveness Constraints**:
   - Cannot model sets of sets or higher-order functions
   - Less expressive than TLA+ for temporal properties
   - No native support for liveness properties ("something good eventually happens")

4. **Non-Standard Notation**: Alloy uses its own syntax and operators, differing from standard mathematical conventions. This creates a learning curve even for those familiar with formal logic.

5. **Temporal Logic Limitations**: While Alloy can model sequences of states, it lacks the temporal operators (◇, □, →) that make TLA+ well-suited for reasoning about concurrent systems over time.

6. **Bug-Finding, Not Proof**: Alloy finds counterexamples; it does not produce machine-checkable correctness proofs. For systems requiring certification (e.g., avionics, medical devices), Alloy is insufficient.

7. **Specification-Implementation Gap**: Alloy models are separate from code. Any bugs found must be manually fixed in the implementation, with no guarantee that the fix matches the model.

## Learning Curve

**Low to Moderate**. Alloy is explicitly designed for practicing software engineers without formal methods backgrounds.

- **Time to first useful spec**: Most engineers can write meaningful models within 1-2 weeks.
- **Prerequisites**: Basic understanding of sets, relations, and logic. No category theory, no proof tactics, no dependent types.
- **Teaching materials**: "Software Abstractions" by Daniel Jackson is widely regarded as an excellent textbook. Alloy is taught in undergraduate software engineering courses worldwide.
- **REPL advantage**: The interactive environment provides immediate feedback, making learning experiential rather than theoretical.

Compared to theorem provers (Coq, Isabelle), Alloy is dramatically easier to learn. Compared to TLA+, Alloy is roughly comparable in difficulty but focuses more on structural properties than temporal behavior.

## Industry Adoption

Alloy has been used in hundreds of projects for design analysis and verification:

- **Chord DHT Protocol**: Alloy found bugs in the Chord distributed hash table protocol, a decades-old and well-studied algorithm.
- **Telephone Switching Networks**: Used for design analysis in telecommunications infrastructure.
- **Security Mechanisms**: Analysis of access control policies, cryptographic protocols, and authentication schemes.
- **Academic Adoption**: Taught in software engineering courses at MIT, Carnegie Mellon, and universities worldwide.

However, Alloy's industry adoption for production distributed systems is less visible than TLA+. While TLA+ has been used at Amazon, Microsoft, and MongoDB to verify critical algorithms before deployment, Alloy is more commonly seen in the design/research phase rather than as an ongoing production tool.

This difference likely reflects Alloy's positioning as a design-time tool rather than a living specification maintained alongside code. Teams use Alloy to explore designs, find bugs early, then move on—whereas TLA+ specs are sometimes maintained as reference documentation for production systems.

## Applicability to Orthanc

### Protocol Mapping

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|----------------------|-------------|
| Task lifecycle (ADR-0014) | Yes | State transition invariants (e.g., "tasks never transition from Completed to Pending"), no unreachable states | Cannot verify liveness properties (e.g., "every task eventually completes") |
| Fencing tokens (ADR-0014) | Yes | Uniqueness and monotonic ordering properties (e.g., "no two tokens have the same value"), token comparison logic | Bounded scope only—cannot prove properties for arbitrarily many tokens |
| Checkpoint recovery (ADR-0013, ADR-0014) | Partial | Structural consistency of checkpoint data (e.g., "checkpoints reference only valid tasks") | Cannot verify temporal recovery sequences (e.g., "after crash, system eventually returns to consistent state") |
| Human interaction (ADR-0020) | Partial | State machine invariants for approval workflows (e.g., "requests cannot be approved and denied simultaneously") | No temporal reasoning for escalation timeouts or eventual approval |
| Escalation chains (ADR-0020) | Partial | Structural properties (e.g., "escalation chains are bounded in depth," "no circular escalation paths") | Cannot verify liveness (e.g., "unresolved requests eventually escalate") |

**Overall Assessment**: Alloy is well-suited for verifying *safety* properties (bad things never happen) but poorly suited for *liveness* properties (good things eventually happen). For Orthanc, this means Alloy could catch bugs in state machines and data structures but would miss temporal protocol errors like deadlocks or starvation.

### Specification-to-Implementation Gap

**Significant Gap**. Alloy models are entirely separate from implementation code:

1. **No Code Generation**: Alloy does not produce executable code. Models are abstract specifications.
2. **Bug-Finding Tool**: Alloy finds counterexamples showing how properties can be violated. It does not prove correctness.
3. **Manual Translation**: Engineers must manually translate Alloy findings into code fixes. There is no automated way to ensure the fix matches the model's intent.
4. **No Runtime Validation**: Unlike refinement types or dependent types, Alloy cannot enforce model properties at runtime.

This gap is acceptable for Alloy's intended use case—early design exploration. Teams use Alloy to find bugs before implementation begins, then discard or archive the models. However, this workflow means Alloy provides no ongoing assurance that the implementation remains faithful to the specification.

For Orthanc, this implies Alloy would be most useful during initial protocol design (e.g., designing the task lifecycle state machine or fencing token algorithm). It would be less useful for long-term maintenance, where a living specification like TLA+ provides more value.

## Adoption Cost

| Dimension | Estimate |
|-----------|----------|
| Time to first useful spec | 1-2 weeks |
| Team prerequisites | Basic logic; no advanced math needed |
| Ongoing maintenance | Low — models are typically used during design phase, not maintained alongside code |
| Specialist hiring needed? | No — any engineer can learn Alloy basics quickly |

**Initial Investment**: Low. Alloy is free, open-source, and runs on all major platforms. No infrastructure setup required. Engineers can download the Alloy Analyzer and start modeling immediately.

**Training**: Minimal. The "Software Abstractions" textbook is excellent and self-contained. Most engineers can become productive within 1-2 weeks of part-time study.

**Ongoing Costs**: Very low. Alloy models are not typically maintained alongside code. Teams use Alloy during design, find bugs, fix them, and then move on. This "use and discard" workflow minimizes ongoing maintenance burden.

**Specialist Hiring**: Not necessary. Alloy is accessible to any engineer with basic logic skills. No formal methods Ph.D. required.

**Comparison to TLA+**: Alloy and TLA+ have comparable adoption costs. Both are free, both have excellent learning materials, and both require similar levels of mathematical maturity. The choice between them depends more on what properties need verification (structural vs. temporal) than on cost.

## References

- Alloy official website: [alloytools.org](https://alloytools.org)
- Jackson, Daniel. *Software Abstractions: Logic, Language, and Analysis* (2nd ed.). MIT Press, 2012.
- Alloy case studies and citations: [alloytools.org/citations](https://alloytools.org/citations)
- Zave, Pamela. "Using lightweight modeling to understand Chord." *ACM SIGCOMM Computer Communication Review* 42.2 (2012): 49-57. (Example of finding bugs in Chord with Alloy)
