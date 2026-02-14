# RFC-0014: Formal Verification — Spin/Promela

**Status**: Proposed  
**Date**: 2026-02-14  
**Series**: Formal Verification Tooling Evaluation  
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

Spin is a general-purpose model checker for verifying concurrent software models, developed at Bell Labs starting in 1980 by Gerard Holzmann. It uses Promela (Process Meta Language) as its input language for specifying systems with concurrent processes that communicate via message channels.

Spin belongs to the **model checker** category of formal verification tools. Unlike theorem provers that require manual proof construction, model checkers like Spin automatically explore the state space of a system to verify properties or find counterexamples.

Spin has a distinguished history: it won the ACM Software System Award in 2001 and has been extensively used in telecommunications protocol verification over its 40+ year lifetime. However, its role in modern distributed systems verification has been largely superseded by tools like TLA+.

## Verification Approach

Promela models define systems as collections of concurrent processes that communicate through message channels. These channels can operate in two modes:

- **Synchronous rendezvous**: Sender blocks until receiver is ready (zero-buffer channel)
- **Asynchronous buffered**: Messages queue up to a specified capacity

Spin performs verification through state space exploration, which can operate in two modes:

1. **Random simulation**: Quick exploratory testing that executes random paths through the state space
2. **Exhaustive verification**: Complete coverage of all reachable states (subject to resource limits)

Spin automatically checks for common concurrency bugs:

- **Deadlocks**: All processes blocked waiting for each other
- **Unspecified receptions**: Messages sent but never received
- **Unexecutable code**: Code that can never be reached
- **Non-progress cycles**: Infinite loops that prevent the system from making forward progress

Beyond automatic checks, Spin supports explicit verification of:

- **System invariants**: Properties that must hold in all states (via assertions)
- **LTL properties**: Linear Temporal Logic formulas expressing liveness and safety properties over execution traces

The verification algorithm is "on-the-fly," meaning Spin explores states as needed rather than building the entire state space upfront. This enables better memory efficiency but doesn't eliminate the fundamental state space explosion problem.

## Strengths

- **Mature, battle-tested tool**: 40+ years of development at Bell Labs, with extensive real-world usage in telecommunications
- **Efficient verification algorithm**: On-the-fly state exploration reduces memory requirements compared to naive approaches
- **Automatic bug detection**: Deadlocks, unspecified receptions, and unexecutable code are checked without manual specification
- **Flexible communication models**: Supports both synchronous and asynchronous message passing
- **Quick feedback loop**: Random simulation mode enables rapid prototyping and testing of models before exhaustive verification
- **Temporal logic support**: LTL formulas enable verification of liveness properties (e.g., "every request eventually receives a response")
- **Professional documentation**: Extensive textbooks, academic papers, and teaching materials available
- **Industry recognition**: ACM Software System Award validates its impact on software engineering practice

## Weaknesses

- **Older technology base**: Pre-dates modern distributed systems patterns (eventual consistency, CRDT, etc.) and shows its age in language design
- **State space explosion**: Like all model checkers, Spin struggles with large state spaces; abstractions are often necessary
- **Less expressive modeling language**: Promela is essentially a C-like imperative language; lacks the mathematical elegance of TLA+'s set-based operations and higher-order logic
- **Declining community momentum**: While still used in academia, Spin has less industry visibility than TLA+ for modern cloud/distributed systems work
- **No code extraction**: Promela models are separate specifications; Spin generates C code for the verifier itself, not for the system being verified
- **Limited data abstractions**: Primitive data types (integers, booleans, arrays) compared to TLA+'s rich set theory
- **Smaller active ecosystem**: Fewer modern tools, IDE integrations, and community resources compared to TLA+
- **Less suitable for algorithm verification**: Better suited for protocol verification than complex distributed algorithms

## Learning Curve

**Moderate**. Promela is designed as a "simple programming language" with a gradual learning path:

1. **Sequential programs**: Start with basic control flow, variables, and expressions (familiar to any programmer)
2. **Concurrency**: Add process creation and interleaving
3. **Communication**: Introduce message channels
4. **Verification**: Learn assertion placement and LTL formulas

The language syntax resembles C, making it accessible to systems programmers. Holzmann's textbook "The SPIN Model Checker: Primer and Reference Manual" provides comprehensive documentation with incremental examples.

Compared to TLA+, Promela requires less mathematical sophistication upfront. However, effective use still demands understanding of:

- Concurrent system behavior and interleaving semantics
- State space explosion and abstraction techniques
- Temporal logic for liveness properties

Engineers with concurrent programming experience can become productive in **2-4 weeks** for simple protocol verification tasks.

## Industry Adoption

Spin has strong historical adoption but less visibility in modern distributed systems:

- **Bell Labs**: Original development for telecommunications protocol verification (switching systems, signaling protocols)
- **Telecommunications industry**: Extensive use for verifying communication protocols and networking stack implementations
- **NASA JPL**: Inspired the Pathfinder model checker for Java programs
- **Academia**: Widely taught in formal methods and distributed systems courses worldwide
- **Standards bodies**: Used in protocol specification and verification work

However, for modern cloud/distributed systems:

- **Less visible** than TLA+ in recent industry case studies (AWS, Azure, etc. predominantly use TLA+)
- **Fewer public success stories** from distributed database or consensus protocol verification in the last decade
- **Smaller active community** compared to TLA+ or Alloy for new distributed systems work

Spin remains relevant in domains where message-passing protocols dominate (embedded systems, hardware/software co-design, certain networking applications), but has been largely superseded by TLA+ for high-level distributed systems design.

## Applicability to Orthanc

### Protocol Mapping

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|----------------------|-------------|
| Task lifecycle (ADR-0014) | Yes | State transitions (pending → running → completed/failed), deadlock freedom, valid terminal states | Promela can model this but less naturally than TLA+; state predicates are more verbose |
| Fencing tokens (ADR-0014) | Partial | Token passing via message channels, monotonic ordering | Limited integer arithmetic compared to TLA+; modeling token comparison is awkward |
| Checkpoint recovery (ADR-0013, ADR-0014) | Partial | Message-passing recovery sequences, crash-recovery cycles | Modeling checkpoint semantics (snapshots, replay) is cumbersome in Promela's imperative style |
| Human interaction (ADR-0020) | Yes | Interaction lifecycle as concurrent process with message channels, request/response patterns | Good fit for Spin's message-passing paradigm; can verify no lost requests |
| Escalation chains (ADR-0020) | Partial | Non-progress cycle detection for infinite escalation loops | LTL can express bounded escalation ("within N steps") but less naturally than TLA+'s temporal operators |

**Overall assessment**: Spin is applicable to Orthanc's protocol verification needs, particularly for message-passing aspects (human interaction requests, task state transitions). However, the imperative modeling style makes it less natural for expressing data invariants (checkpoint consistency, fencing token ordering) compared to TLA+'s declarative approach.

### Specification-to-Implementation Gap

**Separate specification** — Promela models exist alongside production code with no formal connection:

- **No code extraction**: Spin generates C code for the verifier itself (state exploration engine), not for the system being verified
- **Manual translation**: Engineers must manually translate Promela models to Rust (node agents) or Scala (control plane)
- **Synchronization burden**: Protocol changes must be reflected in both the Promela spec and production code independently
- **Validation gap**: No automatic check that the implementation conforms to the verified model

This is the same gap as TLA+ but without TLA+'s rich ecosystem of PlusCal-to-implementation patterns and community guidance. The imperative style of Promela might feel closer to production code, but this is a false comfort — the abstraction gap remains.

## Adoption Cost

| Dimension | Estimate |
|-----------|----------|
| **Time to first useful spec** | 2-4 weeks (model simple task lifecycle with deadlock checks) |
| **Team prerequisites** | Basic concurrent programming concepts; Promela syntax is straightforward for C/Rust programmers |
| **Ongoing maintenance** | Moderate — models need updating when protocols change; no tool support for refactoring |
| **Specialist hiring needed?** | No — any engineer can learn Promela; extensive teaching materials and textbooks available |

**Comparison to TLA+**: Spin has a gentler initial learning curve (imperative vs. mathematical notation) but **less long-term payoff** due to:

- Weaker abstraction mechanisms (harder to model complex data invariants)
- Smaller community and fewer modern examples
- Less industry momentum for distributed systems use cases

For a team already comfortable with concurrent programming, the incremental cost to adopt Spin is **lower** than TLA+ initially, but the **ceiling** for what can be effectively verified is also lower.

## References

- [spinroot.com](http://spinroot.com) — Official Spin website with downloads, documentation, and examples
- Holzmann, G. J. (2003). *The SPIN Model Checker: Primer and Reference Manual*. Addison-Wesley Professional. ISBN: 0-321-22862-6
- Holzmann, G. J. (1997). "The Model Checker SPIN." *IEEE Transactions on Software Engineering*, 23(5):279-295. DOI: [10.1109/32.588521](https://doi.org/10.1109/32.588521)
- ACM Software System Award (2001): [ACM Awards Page](https://awards.acm.org/software-system)
- Visser, W., Havelund, K., Brat, G., Park, S., & Lerda, F. (2003). "Model Checking Programs." *Automated Software Engineering*, 10(2):203-232. (Describes Pathfinder/JPF, inspired by Spin)
