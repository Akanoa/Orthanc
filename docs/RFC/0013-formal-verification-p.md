# RFC-0013: Formal Verification — P

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

P is a domain-specific language from Microsoft Research designed specifically for modeling and testing asynchronous event-driven systems. Unlike general-purpose specification languages like TLA+ or proof assistants like Coq, P is narrowly focused on a particular architectural pattern: systems built from communicating state machines that exchange events with typed payloads.

The core insight behind P is that many concurrency bugs — race conditions, deadlocks, and Heisenbugs (bugs that appear and disappear unpredictably) — arise from the exponential number of possible interleavings of asynchronous events. P addresses this by providing a modeling language for these systems and a compiler that generates systematic test harnesses. These harnesses exhaustively explore all possible event orderings up to a bounded depth, finding concurrency bugs that traditional testing would miss.

P falls into the category of systematic testing or model-based testing rather than formal verification in the mathematical sense. It does not produce proofs of correctness, but it provides significantly stronger assurances than conventional testing by systematically exploring the state space of asynchronous interactions.

The P# framework extends this approach to C# codebases, allowing developers to apply the same systematic testing methodology to microservices and cloud applications.

## Verification Approach

P models systems as collections of communicating state machines. Each machine has:

- **States**: Discrete modes of operation
- **Events**: Typed messages that trigger transitions
- **Actions**: Code executed during transitions
- **Event handlers**: Logic that determines how each state responds to incoming events

The P compiler takes these models and generates test harnesses that systematically explore all possible interleavings of events. During exploration, P executes the model, checking for:

- **Race conditions**: Sequences where event ordering affects correctness
- **Deadlocks**: Configurations where machines are waiting indefinitely
- **Assertion failures**: Violations of safety properties encoded as assertions
- **Protocol violations**: Invalid event sequences or state transitions

The exploration is bounded by depth (number of events) and can use heuristics to prioritize likely-buggy interleavings. When P finds a violation, it produces a concrete trace showing the exact sequence of events that triggers the bug.

Importantly, P is not a proof system. It cannot prove that a system is correct for all possible executions. However, by systematically exploring the space rather than relying on random testing, P provides much stronger coverage of concurrent behavior. The technique is sometimes called "systematic model checking" or "controlled concurrency testing."

P's linear typing system (where each value has exactly one owner at a time, preventing accidental sharing) and unique pointers provide additional safety guarantees around memory management, preventing use-after-free bugs and data races at the language level.

## Strengths

P has several notable strengths, particularly for asynchronous event-driven systems:

**Natural fit for concurrency**: P's state machine model directly represents the structure of asynchronous systems. Developers model systems the way they already think about them — as machines exchanging messages — rather than translating to a foreign formalism.

**Automated exploration**: Once a model is written, P automatically generates test harnesses that explore interleavings. There's no need to manually write test cases for different event orderings or timing scenarios.

**Proven industrial impact**: P has shipped in production systems used by hundreds of millions of people. Microsoft used P to verify USB 3.0 drivers for Windows 8.1 and Windows Phone, finding hundreds of race conditions and Heisenbugs early in the design phase. These drivers shipped successfully without the concurrency bugs that would have been difficult or impossible to find with traditional testing.

**Performance improvements**: The P-verified USB drivers showed 30% faster enumeration times and eliminated worker starvation issues compared to previous implementations. The systematic exploration revealed not just bugs but also performance bottlenecks in the concurrent protocol.

**Cloud-native applicability**: P# extends the approach to C# microservices, with adoption across multiple Azure teams. This demonstrates that the technique scales beyond low-level driver code to distributed cloud services.

**Memory safety**: P's linear typing and unique pointers provide compile-time guarantees against memory corruption, complementing the concurrency verification.

**Executable output**: P generates executable code from models, not just specifications. This enables a workflow where models can be run, tested, and refined before implementation.

## Weaknesses

Despite its successes, P has several significant limitations:

**Limited data domain handling**: P struggles with systems where correctness depends on explicit data values over large domains. For example, verifying that a fencing token monotonically increases is difficult because P's exploration is primarily structural (event ordering) rather than symbolic (data constraints). This makes P less suitable for protocols where data values drive decision-making.

**Not suitable for complex decision-making**: Systems with uncertainty, machine learning, or complex algorithmic logic are poor fits for P's state machine model. P excels at protocol verification, not at verifying computational correctness.

**Smaller community**: Compared to TLA+ (which has Amazon's backing) or Coq (which has decades of academic development), P's community is smaller and more concentrated at Microsoft. This means fewer third-party resources, examples, and tools.

**Domain specificity**: P is laser-focused on event-driven state machines. If your system doesn't fit that pattern, P offers little value. TLA+ and Alloy are more general-purpose specification languages that can model a wider range of systems.

**Limited theoretical foundation**: P's systematic testing is pragmatic but lacks the mathematical rigor of theorem proving. You cannot produce a proof certificate that your system is correct.

**No liveness proofs**: P is primarily a safety checker. While it can detect deadlocks during exploration, it cannot prove liveness properties (e.g., "every request eventually receives a response") because such properties require reasoning over infinite executions.

**Testing, not verification**: P explores a bounded subset of the state space. If a bug requires a deeper interleaving than your exploration depth, P won't find it. This is more thorough than traditional testing but less definitive than mathematical proof.

## Learning Curve

P's learning curve is moderate, particularly for developers already familiar with asynchronous programming:

**State machines are familiar**: Most developers have encountered state machines in coursework or practice. P's model is a natural extension of this concept to communicating machines.

**Event-driven paradigm matches async code**: Developers working with async/await, message queues, or actor systems will recognize P's event-driven model. The translation from design to P model is relatively direct.

**No advanced mathematics required**: Unlike theorem provers (Coq, Isabelle) or temporal logic (TLA+), P does not require understanding of higher-order logic, induction, or LTL/CTL. The learning curve is conceptual (how to model systems as state machines) rather than mathematical.

**P# lowers the barrier**: For C# developers, P# allows applying P's techniques with minimal tooling changes. The integration with C# syntax and idioms makes adoption easier.

**Limited learning resources**: The smaller community means fewer tutorials, books, and Stack Overflow answers compared to more established tools. Developers will rely heavily on Microsoft Research papers and official documentation.

Overall, a developer with solid async programming experience could produce their first useful P model within 2-4 weeks of focused learning.

## Industry Adoption

P's adoption is concentrated but impressive in scope:

**Windows drivers**: The USB 3.0 drivers verified with P shipped in Windows 8.1 and Windows Phone, reaching hundreds of millions of devices. This represents one of the largest deployments of formally-verified code in consumer operating systems.

**Azure microservices**: Multiple teams within Microsoft Azure use P and P# to verify microservice interactions. While Microsoft has not published detailed case studies, the internal adoption suggests the approach works at cloud scale.

**Microsoft Research backing**: P is actively maintained and evolved by Microsoft Research, ensuring ongoing development and support.

**Limited adoption outside Microsoft**: Unlike TLA+, which has been adopted by Amazon, MongoDB, Elasticsearch, and others, P's usage is primarily within Microsoft. This may reflect the tool's relative youth, Microsoft's specific investment in event-driven verification, or limitations in the tool's applicability.

**Academic citations**: P has been cited in academic literature on concurrency testing and model checking, but it has not achieved the same academic mindshare as TLA+ or Alloy.

The pattern here is clear: P has proven itself in high-stakes production environments at Microsoft, but it has not yet broken out to become an industry-standard tool. For teams willing to learn from Microsoft's experience, P offers a battle-tested approach. For teams wanting to follow widespread industry practice, TLA+ has broader support.

## Applicability to Orthanc

Orthanc's architecture — distributed orchestration of AI agents with asynchronous task execution, human interaction, and failure recovery — contains significant event-driven components that could benefit from P's verification approach.

### Protocol Mapping

The following table evaluates how well P applies to Orthanc's key protocols:

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|------------------------|-------------|
| Task lifecycle (ADR-0014) | Yes | State transitions as event-driven state machine, race conditions between task updates and cancellation | Good fit — async state machine is P's core strength. Can model pending → running → completed transitions and verify no invalid transitions occur under any event ordering. |
| Fencing tokens (ADR-0014) | Partial | Token passing between communicating state machines, rejection of stale tokens | Limited data domain handling for token values. P can verify structural properties (tokens are passed, stale tokens rejected) but struggles with proving monotonic increase across arbitrary numeric ranges. |
| Checkpoint recovery (ADR-0013, ADR-0014) | Yes | Recovery event sequences, no duplicate processing of checkpointed work | Good for event ordering — P can verify that recovery events correctly reconstruct state without duplicates. Weaker on data consistency (verifying checkpointed data matches runtime state). |
| Human interaction (ADR-0020) | Yes | Async request/response patterns, timeout handling, cancellation during pending human approval | Excellent fit. Human interaction is inherently event-driven (request → pending → approved/rejected/timeout). P can explore all interleavings of user responses, timeouts, and agent state changes. |
| Escalation chains (ADR-0020) | Partial | Timer-driven escalation as state machine events, notification delivery to next level | Good for modeling escalation events. Cannot prove bounded escalation (liveness property). P can find deadlocks but not prove "every request eventually escalates to someone who responds." |

**Overall assessment**: P is a strong fit for Orthanc's event-driven protocols, particularly human interaction and task lifecycle management. The primary gap is in proving data-dependent properties (fencing token monotonicity) and liveness properties (eventual escalation).

### Specification-to-Implementation Gap

P's relationship to production code is indirect but practical:

**Separate models**: P models are written in the P language, not in Rust or Scala. This means Orthanc would maintain P specifications alongside the production codebase. The models inform design and catch concurrency bugs, but they are not the implementation.

**Generated test harnesses**: P compiles models to systematic test harnesses. These harnesses can be run during development to explore event interleavings, but they are not part of the deployed system.

**Design-time verification**: P's value comes during design and development. By modeling a protocol in P before implementing it, the team can find concurrency bugs early, when they're cheapest to fix. Once the protocol is implemented in Rust/Scala, the P model serves as documentation and a regression test for the concurrency properties.

**P# for C#/.NET**: If Orthanc's control plane were written in C# rather than Scala, P# would offer tighter integration. P# can systematically test C# code directly, reducing the gap. For Rust node agents and Scala control plane, the gap is larger.

**Protobuf/gRPC integration**: Orthanc uses Protocol Buffers for cross-language communication (ADR-0006). P models could describe the state machine behavior of gRPC interactions, but the P model would not directly generate or check protobuf definitions. Tools would need to be built to ensure the P model stays synchronized with the `.proto` definitions.

**Ongoing maintenance**: As Orthanc's protocols evolve, the P models must be updated. This is an ongoing cost, but one that pays dividends if it continues to catch concurrency bugs in design reviews rather than in production.

In summary, P provides design-time verification with a moderate specification-to-implementation gap. It's not as tight as TLA+ code generation or as close as using P# with C#, but it's practical for a Rust/Scala codebase if the team values the concurrency assurances P provides.

## Adoption Cost

The following table estimates the cost of adopting P for Orthanc:

| Dimension | Estimate |
|-----------|----------|
| Time to first useful spec | 2-4 weeks |
| Team prerequisites | Familiarity with state machines and async programming; no advanced math |
| Ongoing maintenance | Moderate — models need updating as event protocols change |
| Specialist hiring needed? | No — async/state machine concepts familiar to most developers |

**Time to first useful spec**: A developer with strong async programming experience could learn P and produce a useful model of Orthanc's task lifecycle or human interaction protocol in 2-4 weeks. This includes learning the P language, installing the tooling, and writing a model detailed enough to find real bugs.

**Team prerequisites**: P does not require advanced mathematical training. Developers need to be comfortable with state machines and asynchronous event-driven programming — skills most Orthanc contributors already have given the project's architecture.

**Ongoing maintenance**: Each time Orthanc's protocols change (new task states, modified escalation logic, etc.), the P models must be updated. This is similar to maintaining test suites, but with the added complexity of a separate language. Teams should budget roughly 10-20% additional time for maintaining P models alongside protocol implementations.

**Specialist hiring**: Unlike Coq or Isabelle (which benefit from theorem-proving specialists), P does not require hiring formal methods experts. A senior developer with strong async systems experience can learn P and become productive.

**Tooling integration**: P's tooling is primarily command-line based. Integrating P model checking into Orthanc's CI/CD pipeline (cargo test; cargo clippy) would require custom scripting but is feasible. P does not have IDE plugins comparable to mainstream languages, so model editing would be in a text editor with syntax highlighting at best.

**Community support**: Limited outside Microsoft. Expect to rely on official documentation and research papers rather than Stack Overflow or third-party tutorials.

Overall, P's adoption cost is moderate. It's more expensive than lightweight approaches (assertions, testing) but less expensive than high-ceremony proof systems (Coq, Isabelle). The cost is justified if Orthanc's concurrency bugs in event-driven protocols are a significant risk.

## References

- [P Programming Language for Asynchrony](https://www.microsoft.com/en-us/research/blog/p-programming-language-asynchrony/) — Microsoft Research blog post introducing P
- Desai, A., Gupta, V., Jackson, E., Qadeer, S., Rajamani, S., & Zufferey, D. (2013). "P: Safe Asynchronous Event-Driven Programming." *PLDI 2013*. — Original academic paper presenting P
- [P Language GitHub Repository](https://github.com/p-org/P) — Official P compiler and tools
- Deligiannis, P., McCutchen, M., Desai, A., Komuravelli, A., & Qadeer, S. (2016). "Asynchronous Programming, Analysis and Testing with State Machines." *PLDI 2016*. — P# framework paper
- [Safe Asynchronous Programming with P and P#](https://www.microsoft.com/en-us/research/project/p/) — Microsoft Research project page with case studies
- Desai, A., Garg, P., & Madhusudan, P. (2015). "Natural Proofs for Asynchronous Programs Using Almost-Synchronous Reductions." *OOPSLA 2015*. — Theoretical foundations for verifying async programs
- [Windows USB 3.0 Driver Development with P](https://www.microsoft.com/en-us/research/publication/p-safe-asynchronous-event-driven-programming/) — Case study of P's use in Windows drivers
