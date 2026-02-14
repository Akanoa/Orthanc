# RFC-0009: Formal Verification — TLA+

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

TLA+ (Temporal Logic of Actions) is a formal specification language created by Leslie Lamport specifically for designing, modeling, and verifying concurrent and distributed systems. Unlike traditional programming languages, TLA+ uses temporal logic and set-based mathematics to precisely describe system behavior over time, enabling engineers to find subtle protocol bugs before writing a single line of implementation code.

**Category**: Model checker (TLC) + specification language

TLA+ consists of two primary components:

1. **TLA+ Language**: A mathematical notation based on temporal logic and set theory for specifying system behavior
2. **TLC Model Checker**: An explicit state-space explorer that exhaustively checks specifications against safety properties (invariants) and liveness properties (temporal guarantees)

Additionally, **PlusCal** provides a more familiar algorithmic syntax that compiles to TLA+, significantly lowering the barrier to entry for engineers without formal methods backgrounds.

TLA+ is particularly well-suited for distributed systems where concurrency, fault tolerance, and protocol correctness are critical concerns—all central challenges in Orthanc's agent orchestration model.

## Verification Approach

TLA+ employs **model checking** via the TLC model checker, which performs explicit state-space exploration:

1. **State Space Construction**: TLC systematically generates all reachable system states from initial conditions, exploring every possible interleaving of concurrent actions
2. **Invariant Checking**: At each state, TLC verifies that safety properties (invariants) hold—for example, "no two agents believe they own the same task"
3. **Temporal Property Verification**: TLC checks liveness properties using temporal logic operators—for example, "every submitted task eventually reaches a terminal state"
4. **Counterexample Generation**: When TLC finds a property violation, it produces a concrete execution trace showing the exact sequence of steps leading to the error

**Two Entry Points**:

- **PlusCal**: Algorithm-like pseudocode that compiles to TLA+. Familiar syntax (variables, if/while statements, processes) makes it accessible to engineers without mathematics backgrounds
- **Raw TLA+**: Full mathematical expressiveness for complex specifications

**Bounded Model Checking**: TLC explores state spaces exhaustively up to configurable bounds (e.g., maximum queue depth, number of agents, sequence numbers). Engineers choose bounds that provide high confidence while keeping verification tractable.

**Verification Workflow**:

1. Write TLA+ specification describing protocol behavior
2. Define initial states and state transitions
3. Specify invariants (safety) and temporal properties (liveness)
4. Run TLC model checker with appropriate bounds
5. Analyze counterexamples if violations found
6. Iterate until specification passes all checks
7. Use verified specification as implementation blueprint

## Strengths

### Purpose-Built for Distributed Systems

TLA+ was designed from the ground up for the exact challenges Orthanc faces: concurrent processes, message passing, partial failures, and complex state machines. Lamport's background in distributed algorithms (Paxos, Byzantine Generals) directly informs the language's design.

### Handles Temporal Reasoning

Unlike many verification tools that only check "what is true now," TLA+ naturally expresses both:

- **Safety properties**: "Bad things never happen" (e.g., no task executed twice)
- **Liveness properties**: "Good things eventually happen" (e.g., every task eventually completes or fails)

This dual capability is essential for protocols like Orthanc's task lifecycle, where we care both that states never violate invariants AND that tasks don't get stuck forever.

### PlusCal Lowers Entry Barrier

Engineers familiar with pseudocode or imperative programming can start writing PlusCal specifications within days. The compiler handles translation to mathematical TLA+, allowing teams to gain value quickly while learning the underlying formalism incrementally.

### Fast Feedback via TLC

TLC typically finds bugs in seconds to minutes. The edit-verify cycle is rapid compared to theorem provers requiring manual proof guidance. Engineers can explore "what if" scenarios (network partitions, crashes, reorderings) interactively.

### Finds Subtle Protocol Bugs Before Implementation

Industry experience (AWS, MongoDB, Microsoft) shows TLA+ consistently uncovers edge cases that code reviews, testing, and informal reasoning miss. Finding these bugs at specification time costs far less than discovering them in production.

### Mathematical Notation Familiar to CS-Trained Engineers

Set theory, logic, and state machines are core computer science concepts. Engineers with undergraduate CS backgrounds can read TLA+ specifications without specialized training, making code reviews and knowledge transfer feasible.

## Weaknesses

### TLC Explicit State Exploration Can Hit Scalability Limits

TLC must materialize every reachable state in memory. For protocols with large state spaces (e.g., unbounded queues, many agents, complex data structures), verification may become infeasible or require aggressive abstraction. Engineers must carefully choose model bounds that balance confidence and tractability.

**Mitigation**: Use symmetry reduction, state space abstraction, and domain-specific simplifications. Verify core protocol logic with small bounds (2-3 agents, small queues), then rely on inductive reasoning that correctness holds at larger scales.

### Gap Between TLA+ Spec and Actual Implementation

TLA+ specifications are **not executable code**. Engineers write specifications, verify them with TLC, then manually translate verified designs into Rust/Scala implementations. The implementation may deviate from the spec due to:

- Coding errors during translation
- Performance optimizations that alter logic
- Features added after initial specification

There is **no automated guarantee** that code conforms to its specification.

### TLAPS (Proof System) Less Mature Than Model Checker

While TLC is production-ready and widely used, TLAPS (TLA+ Proof System) for deductive verification is less mature. Interactive theorem proving in TLA+ requires significantly more expertise and effort than model checking. Most practitioners rely solely on TLC.

### Requires Maintaining Separate Specification Alongside Code

Specifications become stale unless actively maintained when protocols change. This creates ongoing documentation burden. Teams must establish discipline to update TLA+ specs alongside Rust/Scala code changes.

### Cannot Directly Verify Implementation Code

Unlike tools that analyze actual code (Kani for Rust, Verus), TLA+ operates one level of abstraction higher. It verifies **designs**, not **implementations**. Bugs in implementation logic (off-by-one errors, null pointer dereferences, type mismatches) are outside TLA+'s scope.

## Learning Curve

**Difficulty**: Moderate

**Time to Productivity**: Engineers can write useful PlusCal specifications within **2-4 weeks** using structured learning resources.

**Learning Path**:

1. **Week 1**: Introduction to TLA+ concepts via learntla.com tutorials. Understand states, actions, invariants, and temporal properties. Read small example specifications (e.g., two-phase commit, mutex).
2. **Week 2**: Write first PlusCal specification for simple protocol (e.g., producer-consumer). Run TLC, interpret results. Practice formulating invariants.
3. **Weeks 3-4**: Specify Orthanc-relevant protocol (e.g., task fencing). Use TLC to explore failure scenarios. Learn debugging techniques for counterexamples.
4. **Ongoing**: Study Lamport's "Specifying Systems" textbook and video course for deeper understanding. Gradually transition from PlusCal to raw TLA+ for complex specifications.

**Prerequisites**:

- Basic set theory (unions, intersections, quantifiers)
- Understanding of state machines
- Willingness to think mathematically rather than algorithmically
- No advanced logic or formal methods background required

**Resources**:

- **learntla.com**: Interactive tutorials, practical examples, exercises
- **"Specifying Systems"**: Comprehensive textbook by Leslie Lamport
- **TLA+ Video Course**: Lamport's lecture series (free online)
- **Community Examples**: AWS, MongoDB, CockroachDB have published production TLA+ specs

**Team Adoption**: Pair programming TLA+ specs with one experienced member (after initial training) can accelerate team-wide learning. Entire team does not need deep expertise—2-3 specialists can write specs, while others review and understand them.

## Industry Adoption

TLA+ has proven industrial track record at organizations operating distributed systems at massive scale:

### Amazon Web Services (Since 2011)

AWS engineers use TLA+ for critical services including DynamoDB, S3, EBS, EC2, Aurora, and MemoryDB. Chris Newcombe et al. published "Use of Formal Methods at Amazon Web Services" (2014) documenting:

- TLA+ found bugs in 7 of 10 verified systems
- Bugs were subtle: edge cases in reconfiguration, failover, leader election
- Engineers stated formal methods were "more reliable and less time consuming than traditional informal proofs or code reviews"
- TLA+ became standard practice for new protocol designs at AWS

**Quote**: "We have found that TLA+ is a great tool for helping engineers design distributed algorithms and protocols. It has helped us find and fix bugs before they reached production."

### MongoDB

MongoDB uses TLA+ to verify replication protocols and Raft-based reconfiguration logic. Published specifications on GitHub include:

- Multi-version concurrency control
- Replication state machine
- Reconfiguration protocol

TLA+ found critical bugs in leader election and failover scenarios that extensive testing had missed.

### CockroachDB

CockroachDB engineers used TLA+ to verify modifications to the Raft consensus protocol for their distributed SQL database. Specifications helped validate correctness of optimizations like joint consensus.

### Microsoft Azure

Multiple Azure services employ TLA+ for protocol verification, particularly for storage replication and distributed transactions.

### Adoption Pattern

Organizations adopt TLA+ when:

1. System correctness is critical (data integrity, availability)
2. Protocols are sufficiently complex that informal reasoning is error-prone
3. Cost of production bugs is high (customer data loss, availability incidents)
4. Engineering team has capacity for 2-4 week learning investment

These conditions all apply to Orthanc.

## Applicability to Orthanc

### Protocol Mapping

The following table evaluates TLA+ applicability to Orthanc's core protocols:

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|----------------------|-------------|
| Task lifecycle (ADR-0014) | **Yes** | 8-state machine valid transitions, no unreachable states, all tasks eventually reach terminal state, no invalid state transitions | State space small (8 states × bounded tasks), fully tractable with TLC |
| Fencing tokens (ADR-0014) | **Yes** | Monotonic token generation, stale token rejection guarantees, no split-brain writes, coordination service correctly sequences tokens | Small-medium state space (bounded tasks × bounded agents), fully tractable |
| Checkpoint recovery (ADR-0013, ADR-0014) | **Yes** | At-most-one-step loss guarantee, consistent resume from checkpoint, no duplicate step execution, coordinator correctly rebuilds state | Medium state space—may need abstraction for large step counts (limit to 3-5 steps in model) |
| Human interaction (ADR-0020) | **Yes** | 5-state interaction lifecycle, fencing token rebinding on timeout, no lost responses, escalation triggered correctly, expiry handled safely | Medium state space (interaction states × task states × bounded chains) |
| Escalation chains (ADR-0020) | **Yes** | Bounded escalation levels, eventual resolution or expiry, no infinite loops, correct priority ordering, fallback to expiry path | Small state space (bounded chain depth), fully tractable |

**Assessment**: All five core Orthanc protocols are **excellent candidates** for TLA+ verification. State spaces are manageable, protocols are complex enough to benefit from formal analysis, and correctness is critical.

### Concrete Verification Scenarios

**Task Lifecycle Example**:

```tla
\* Invariant: No task in terminal state transitions again
TaskTerminalStable == 
  \A task \in Tasks : 
    (state[task] \in {"SUCCEEDED", "FAILED", "CANCELLED"}) =>
    (state'[task] = state[task])

\* Liveness: All tasks eventually reach terminal state
EventuallyTerminal ==
  \A task \in Tasks : 
    <>(state[task] \in {"SUCCEEDED", "FAILED", "CANCELLED"})
```

TLC would explore all possible interleavings of task state transitions, agent crashes, and coordinator actions, checking these properties hold in every reachable state.

**Fencing Token Example**:

```tla
\* Invariant: Accepted writes have monotonically increasing tokens
MonotonicWrites ==
  \A w1, w2 \in AcceptedWrites :
    w1.timestamp < w2.timestamp => w1.token < w2.token

\* Invariant: No two agents hold same token for same task
UniqueFencingTokens ==
  \A a1, a2 \in Agents :
    (a1 # a2 /\ a1.task = a2.task) => (a1.token # a2.token)
```

TLC would verify these invariants hold even under network partitions, coordinator restarts, and concurrent token requests.

**Human Interaction Example**:

```tla
\* Invariant: Expired interactions cannot be answered
ExpiredInteractionsRejected ==
  \A i \in Interactions :
    i.state = "EXPIRED" => 
    \A response \in Responses : response.interaction # i.id

\* Liveness: Interactions eventually resolve or expire
InteractionProgress ==
  \A i \in Interactions :
    <>(i.state \in {"RESPONDED", "EXPIRED"})
```

TLC would check that escalation chains, timeouts, and fencing token rebinding never violate these guarantees.

### Specification-to-Implementation Gap

**The Core Challenge**: TLA+ verifies **designs**, not **code**. After TLC confirms a specification is correct, engineers must manually implement the verified protocol in Rust (node agents) and Scala (control plane). This manual translation introduces risk:

1. **Translation Errors**: Implementation may misinterpret specification
2. **Optimization-Induced Bugs**: Performance improvements may alter semantics
3. **Partial Implementation**: Code may omit edge cases the spec handled
4. **Drift Over Time**: Specifications become stale as code evolves

**Mitigation Strategies**:

1. **High-Fidelity Specification**: Write TLA+ specs at implementation-level detail (explicit message passing, concrete data structures) rather than abstract models
2. **Code Review Discipline**: Use verified specifications as primary review artifact—compare implementation line-by-line against spec
3. **Conformance Testing**: Generate test cases from TLA+ counterexamples and spec-derived scenarios (though not automated)
4. **Property-Based Testing**: Translate TLA+ invariants into Rust quickcheck/proptest properties and Scala ScalaCheck properties for runtime validation
5. **Specification Updates as Code Changes**: Treat TLA+ specs as living documentation—update specs alongside code changes, re-verify with TLC
6. **Trace Validation**: Log actual system execution traces and compare against TLA+ specification behaviors (manual or semi-automated)

**Practical Reality**: Industry experience (AWS, MongoDB) shows this gap is manageable with disciplined engineering practices. The value of finding design bugs before implementation outweighs the conformance maintenance cost.

**Orthanc Strategy**:

- Verify core protocols (task lifecycle, fencing, interactions) with TLA+ before implementing
- Maintain specs in `docs/verification/tlaplus/` alongside ADRs
- Include TLA+ spec links in code comments for critical protocol sections
- Run TLC in CI to catch specification regressions (fast—seconds to minutes)
- Use property-based testing in Rust/Scala to runtime-check TLA+ invariants

**Not a Complete Verification**: This approach provides high confidence in protocol design correctness but does not guarantee implementation correctness. It complements (but does not replace) testing, code review, and type checking.

## Adoption Cost

| Dimension | Estimate |
|-----------|----------|
| **Time to first useful spec** | 2-4 weeks (one engineer with learntla.com + Lamport's course) |
| **Team prerequisites** | Basic set theory, willingness to learn temporal logic; PlusCal reduces barrier significantly |
| **Ongoing maintenance** | Moderate — specs must be updated when protocols change; TLC verification is fast (seconds-minutes) |
| **Specialist hiring needed?** | No — existing engineers can upskill via self-study resources (learntla.com, "Specifying Systems", video course) |
| **Tooling cost** | Free (TLA+ Toolbox and TLC are open source under MIT license) |
| **Integration cost** | Low — TLC can run in CI pipelines; specs are plain text files |
| **Training materials** | Excellent (learntla.com, Lamport's textbook and videos, industrial examples from AWS/MongoDB) |

**Total Estimated Effort**:

- **Initial learning**: 2-4 weeks (one engineer)
- **First protocol specification** (e.g., task lifecycle): 1-2 weeks
- **Subsequent specifications** (fencing, interactions): 3-5 days each
- **Per-protocol maintenance**: 1-2 hours when making protocol changes (amortized)

**ROI Calculation**:

- **Cost**: ~6-8 weeks total effort (learning + initial specs)
- **Benefit**: Prevent production bugs in task orchestration, data loss from fencing failures, lost human interactions
- **Break-Even**: If TLA+ prevents even one critical production incident, ROI is strongly positive

**Recommendation**: Pilot TLA+ on task lifecycle protocol (simplest, highest value). If pilot succeeds, expand to fencing and human interaction protocols. Risk is low (time investment only), upside is high (design-time bug detection).

## References

- Lamport, Leslie. **"Specifying Systems: The TLA+ Language and Tools for Hardware and Software Engineers"**. Addison-Wesley, 2002. [Full text available online](https://lamport.azurewebsites.net/tla/book.html)
- Newcombe, Chris et al. **"Use of Formal Methods at Amazon Web Services"**. 2014. [PDF](https://lamport.azurewebsites.net/tla/formal-methods-amazon.pdf)
- **learntla.com**: Interactive TLA+ learning platform with tutorials and exercises
- **TLA+ Video Course**: Leslie Lamport's lecture series. [YouTube playlist](https://lamport.azurewebsites.net/video/videos.html)
- **MongoDB Replication TLA+ Specification**: [GitHub repository](https://github.com/visualzhou/mongo-repl-tla)
- **TLA+ Examples**: [GitHub - tlaplus/examples](https://github.com/tlaplus/Examples)
- **TLA+ Toolbox**: [Download and documentation](https://lamport.azurewebsites.net/tla/toolbox.html)
- Wilcox, James R. et al. **"Verdi: A Framework for Implementing and Formally Verifying Distributed Systems"**. PLDI 2015. (Context on formal verification of distributed systems)
