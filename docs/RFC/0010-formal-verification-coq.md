# RFC-0010: Formal Verification — Coq

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

Coq (recently renamed Rocq Prover) is an interactive theorem prover based on the Calculus of Inductive Constructions, a foundational type theory that combines dependent types, higher-order logic, and inductive definitions. As a theorem prover, Coq allows users to state mathematical properties about programs and construct machine-checked proofs that those properties hold.

Unlike model checkers (which explore state spaces) or runtime verifiers (which monitor executions), Coq operates at the level of mathematical proof. Users write specifications in Coq's logic, implement algorithms as functional programs, and then prove that the implementation satisfies the specification. The proofs are checked mechanically by Coq's kernel, providing the highest possible confidence in correctness.

Coq belongs to the category of interactive theorem provers, meaning proofs are constructed through a dialogue between the user and the proof assistant. The user provides high-level proof strategies (called tactics), and Coq applies them to transform proof obligations until all goals are discharged.

## Verification Approach

Verification in Coq follows a proof-centric workflow:

1. **Specification**: Define the system's intended behavior using Coq's specification language (Gallina). This might include type definitions, state machines, invariants, and correctness properties expressed as propositions.

2. **Implementation**: Write the algorithm or protocol as a functional program in Gallina. Coq's language is a pure functional language similar to ML or Haskell.

3. **Theorem Statements**: Express correctness claims as theorems. For example: "For all executions of the Raft protocol, if a leader commits a log entry, no other leader will commit a different entry at that index."

4. **Proof Construction**: Use Coq's tactical language to build proofs interactively. Tactics transform proof goals (e.g., `induction`, `destruct`, `apply`, `rewrite`) until all subgoals are trivial or follow from axioms.

5. **Code Extraction**: Once the implementation is verified, Coq can extract executable code to OCaml (and experimentally to Haskell or Scheme). The extracted code provably satisfies the verified properties.

Coq is not limited to safety or liveness properties. Its logic is maximally expressive—users can prove arbitrary mathematical statements about their systems, including termination, algorithmic complexity bounds, cryptographic security properties, and functional correctness.

## Strengths

- **Verdi Framework**: The Verdi project provides a purpose-built framework for verifying distributed systems in Coq. It includes abstractions for network models, fault assumptions, and proof patterns specific to distributed algorithms. Verdi Raft, a fully verified implementation of the Raft consensus algorithm, demonstrates that complete end-to-end verification of realistic distributed protocols is achievable.

- **Code Extraction**: Unlike specification languages that exist separately from implementation (e.g., TLA+), Coq can extract verified executable code from its specifications. The extracted OCaml code is guaranteed to satisfy the proven properties, eliminating the specification-to-implementation gap—at least for the extracted code.

- **Maximal Expressiveness**: Coq's dependent type theory can express properties that are out of reach for model checkers or less expressive logics. Complex invariants, non-interference properties, and full functional correctness can all be stated and proven.

- **Industrial-Scale Feasibility**: The CompCert project—a formally verified C compiler—demonstrates that Coq verification can scale to large, complex systems. CompCert's correctness theorem states that the compiled assembly code behaves exactly as the C semantics prescribe, a level of assurance unmatched by traditional testing.

- **Mathematical Rigor**: Coq proofs are mechanically checked down to foundational axioms. There is no possibility of unsound reasoning or missed corner cases (within the trusted kernel).

## Weaknesses

- **Extremely Steep Learning Curve**: Coq has one of the steepest learning curves of any software tool. Becoming minimally productive requires months of study; mastering Coq can take years. The barrier includes learning dependent type theory, proof techniques, and a vast vocabulary of tactics—each with subtle behaviors and interaction patterns.

- **Overwhelming Tactical Complexity**: Coq offers hundreds of tactics. Beginners face a overwhelming vocabulary with little guidance on which tactics to use when. Proof scripts that are obvious to experts are impenetrable to novices.

- **Massive Proof Burden**: Even simple properties can require hundreds or thousands of lines of proof code. The Verdi Raft verification, while a landmark achievement, involved person-years of expert effort for a relatively small protocol. The ratio of proof code to implementation code is often 10:1 or higher.

- **Specialist Expertise Required**: As one analysis noted, Coq is "virtually never used without academic support." Effective use requires proof engineers—specialists with formal methods training who can navigate the proof burden. This expertise is rare and expensive.

- **High Upfront Investment**: Teams must invest months in training before producing any useful verification work. The ROI timeline is measured in years, which is prohibitive for most commercial projects with time-to-market pressures.

- **Proof Maintenance Cost**: Proofs are brittle. When specifications evolve—an inevitable part of software development—proof chains break. Repairs can cascade through hundreds of dependent lemmas. Maintaining a large verified codebase requires ongoing proof engineering effort.

## Learning Curve

Coq's learning curve is very steep and represents a major barrier to adoption.

**Timeline for Competence**:
- **Weeks 1-4**: Learn basic functional programming in Gallina, understand propositions and simple tactics (`intro`, `apply`, `rewrite`).
- **Months 2-3**: Practice inductive proofs, understand the Curry-Howard correspondence, begin proving simple lemmas about data structures.
- **Months 4-6**: Start tackling realistic problems; still relying heavily on examples and struggling with proof strategies.
- **Year 1+**: Gain fluency with advanced tactics, proof automation, and domain-specific proof patterns. Develop intuition for proof structure.
- **Years 2-3**: Approach mastery; able to verify non-trivial systems independently.

This timeline assumes dedicated study (textbooks, courses, exercises) and prior background in formal logic or functional programming. For teams without this foundation, the timeline extends significantly.

**Practical Implications**: For a team without existing Coq expertise, the tool is not practical for time-sensitive projects. Hiring proof engineers is difficult—the talent pool is small and concentrated in academia. The most realistic adoption path involves academic collaboration or hiring recent PhD graduates with formal verification backgrounds.

## Industry Adoption

Coq has notable successes in academia and selective industrial applications, but its adoption is narrow compared to lighter-weight tools like TLA+.

**Major Verified Systems**:
- **CompCert**: A certified optimizing C compiler. The correctness theorem guarantees that compilation preserves program semantics. This is considered one of the landmark achievements in formal verification and demonstrates that Coq can scale to industrial-grade tools.
- **Verdi and Verdi Raft**: A framework for verifying distributed systems and a fully verified Raft implementation. Verdi provides reusable abstractions for network models, fault assumptions, and proof decomposition patterns.
- **Four Color Theorem**: The famous mathematical proof was mechanized in Coq, validating the proof checker's soundness and expressiveness.
- **Cryptographic Implementations**: Some security-critical cryptographic primitives have been verified in Coq, particularly in contexts where bugs could have catastrophic consequences.

**Industry Landscape**: Outside these showcase projects, industrial adoption is limited. Most companies verifying distributed systems use TLA+ (model checking) or lightweight techniques (property-based testing, simulation). Coq verification is primarily found in:
- Research prototypes and academic publications
- Ultra-high-assurance domains (e.g., aerospace, defense, cryptography)
- Projects with long timelines and budgets that can absorb the upfront investment

For distributed systems specifically, Coq is far less common than TLA+ in industry. The proof burden and expertise requirements make it impractical for most teams.

## Applicability to Orthanc

### Protocol Mapping

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|----------------------|-------------|
| Task lifecycle (ADR-0014) | Yes (via Verdi) | Complete correctness proof of state machine transitions, invariant preservation, absence of invalid states | Proof effort disproportionate to state space size—the state machine is small enough to model-check exhaustively with TLA+ in a fraction of the time |
| Fencing tokens (ADR-0014) | Yes | Mathematical proof of monotonicity and uniqueness properties across all executions | Overkill for a small, well-understood mechanism; TLA+ model checking or even careful code review would suffice |
| Checkpoint recovery (ADR-0013, ADR-0014) | Yes (via Verdi) | End-to-end correctness of recovery protocol: every recovered agent resumes from a consistent checkpoint, no data loss | Significant proof engineering required; recovery logic is subtle but not large—unclear if investment is justified |
| Human interaction (ADR-0020) | Partial | Could prove lifecycle properties (e.g., "every escalation eventually receives a response or times out") | No existing Coq framework for human-in-the-loop patterns; would require building custom abstractions; unclear how to model human nondeterminism |
| Escalation chains (ADR-0020) | Yes | Termination proofs (escalation chains don't loop indefinitely), bounded escalation depth | Simple enough that TLA+ model checking with bounded depth would provide equivalent confidence with far less effort |

**Assessment**: Coq is technically applicable to all of Orthanc's core protocols. The Verdi framework provides a strong foundation for distributed system verification. However, applicability does not imply practicality. Orthanc's protocols are small-to-medium complexity—well within the reach of model checking. The proof burden of full Coq verification would be enormous relative to the complexity being verified.

### Specification-to-Implementation Gap

Coq's code extraction feature narrows the specification-to-implementation gap significantly—but does not eliminate it for Orthanc.

**Extraction Path**: Coq can extract verified Gallina code to OCaml. The extracted OCaml code provably satisfies the verified properties. From there, two integration challenges arise:

1. **OCaml-to-Rust FFI**: Orthanc's node agents are written in Rust. Calling extracted OCaml code from Rust requires FFI bindings, marshaling data across language boundaries, and managing OCaml's runtime. This is possible (projects like `ocaml-rs` provide bindings) but adds complexity and introduces an unverified integration layer.

2. **OCaml-to-JVM/Scala Integration**: The control plane is Scala/JVM. Integrating OCaml code with the JVM is significantly more complex than Rust. Options include:
   - Running OCaml in a separate process and communicating via gRPC (adds latency, serialization overhead, and deployment complexity)
   - Using JNI to call OCaml from the JVM (error-prone, platform-specific, and brittle)
   - Rewriting the extracted OCaml in Scala manually (reintroduces the spec-to-implementation gap)

**Practical Implications**: While Coq extraction reduces the gap compared to TLA+ (which produces no executable code), the integration cost for Orthanc is high. The verified core would be surrounded by unverified glue code. The end-to-end assurance is limited by the weakest link—the FFI layer and serialization boundaries.

**Alternative**: Verify Rust or Scala directly using tools that target those languages (e.g., Prusti for Rust, Stainless for Scala). This avoids extraction and FFI costs but sacrifices Coq's expressiveness and maturity.

## Adoption Cost

| Dimension | Estimate |
|-----------|----------|
| **Time to first useful spec** | 3-6 months (assumes hiring or training proof engineers; includes learning Coq, setting up Verdi, and proving a small protocol property) |
| **Team prerequisites** | Strong mathematical logic background, functional programming experience (ML/Haskell), willingness to invest months in learning before productivity |
| **Ongoing maintenance** | High — proofs are brittle; specification changes cascade through proof chains, requiring expert attention to repair |
| **Specialist hiring needed?** | Yes — practical Coq use requires proof engineers or academic collaboration; talent pool is small and concentrated in research institutions |

**Financial Cost**: Hiring proof engineers or contracting academic consultants is expensive. Typical PhD-level formal methods specialists command premium salaries. Alternatively, multi-month training for existing engineers incurs both direct costs (courses, textbooks) and opportunity costs (delayed feature development).

**Opportunity Cost**: The 3-6 month ramp-up delays verification insights. During this period, lighter-weight tools (TLA+, model-based testing) could already be producing value.

**Risk**: Coq adoption is a high-risk investment for Orthanc. If the team cannot sustain the expertise (e.g., proof engineer leaves), the verified codebase becomes a liability—too complex to modify without breaking proofs, yet lacking the in-house expertise to repair them.

## References

- **Rocq Prover (Coq)**: [rocq-prover.org](https://rocq-prover.org)
- **Verdi Framework**: Wilcox et al., "Verdi: A Framework for Implementing and Formally Verifying Distributed Systems," PLDI 2015. [github.com/uwplse/verdi](https://github.com/uwplse/verdi)
- **CompCert**: Verified C compiler. [compcert.org](https://compcert.org)
- **Software Foundations**: Textbook series for learning Coq (Pierce et al.). [softwarefoundations.cis.upenn.edu](https://softwarefoundations.cis.upenn.edu)
