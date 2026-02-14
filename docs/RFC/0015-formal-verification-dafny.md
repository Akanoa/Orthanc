# RFC-0015: Formal Verification — Dafny

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

Dafny is a verification-aware programming language developed by Microsoft Research. Unlike traditional formal methods tools that operate on separate specifications, Dafny integrates specifications directly into the code itself through preconditions, postconditions, and invariants. As you write code, Dafny's verifier continuously checks that your implementation satisfies these specifications using the Z3 SMT solver (Satisfiability Modulo Theories — a solver that can reason about integers, arrays, and other data types, not just boolean true/false) behind the scenes.

The unique aspect of Dafny is that it's both a specification language and an implementation language. Once your code is verified, Dafny compiles it to production targets including C#, Java, JavaScript, Go, and Python. This positions Dafny in a unique category: **verification-aware programming language** rather than a pure specification tool.

## Verification Approach

Dafny embeds specifications directly in code using `requires` (preconditions), `ensures` (postconditions), and `invariant` clauses. As you write your implementation, Dafny's verifier generates verification conditions and sends them to the Z3 SMT solver. Verification errors appear in real-time through IDE integration, providing immediate feedback as you type.

The workflow looks like this:

1. Write a method signature with `requires` and `ensures` clauses
2. Implement the method body
3. Dafny verifies the implementation satisfies the specification automatically
4. If verification fails, add loop invariants, assertions, or ghost code to help the verifier
5. Once verified, compile to your target production language

Dafny supports **ghost code** — variables and functions that exist only for verification purposes and are erased during compilation. This allows you to express proof obligations without affecting runtime behavior.

The **IronFleet methodology** (developed at Microsoft Research) demonstrates how Dafny can combine TLA-style refinement proofs with Hoare-logic imperative verification. IronFleet successfully verified both Paxos consensus and a sharded key-value store, proving that the implementation refines a high-level distributed systems specification.

## Strengths

**No specification-to-implementation gap**: Dafny's defining advantage is that specifications and implementation live in the same language and file. There is no translation step, no separate model to keep in sync, and no risk of the spec diverging from the code. What you verify is exactly what you execute (after compilation).

**Real-time verification**: IDE integration provides immediate feedback as you type. Verification isn't a separate batch process — it's part of your development workflow. This tight feedback loop dramatically accelerates learning and debugging.

**Multi-language compilation**: Verified Dafny code compiles to C#, Java, Go, Python, and JavaScript. For Orthanc, this means verified modules can compile to Java for direct Scala interop via the JVM, or to other languages for FFI integration with Rust.

**Proven at scale**: Dafny has real production deployments, not just academic papers:
- **AWS**: Authorization and encryption logic verified in Dafny, compiled to Java, and deployed in production AWS services
- **Microsoft**: Security libraries, kernels, and distributed systems research
- **Intel**: Hardware encryption library development
- **ConsenSys**: Ethereum Virtual Machine verification

**IronFleet**: The verified Paxos consensus and sharded key-value store demonstrate that Dafny can handle distributed coordination protocols directly relevant to Orthanc. IronFleet proves both safety and liveness properties, combining refinement-based reasoning with imperative verification.

**More automated than proof assistants**: Unlike Coq or Isabelle, Dafny leverages SMT solvers to automate many proof obligations. You don't need to manually construct every proof step — the solver handles routine reasoning automatically.

**LLM-assisted verification research**: Active research on "vericoding" — using large language models to assist proof synthesis. This could further reduce the learning curve in the future.

## Weaknesses

**Learning curve**: Dafny requires learning specification techniques, invariant reasoning, and proof strategies. While easier than Coq/Isabelle, it's still significantly harder than regular programming. Engineers must internalize the "correct by construction" paradigm.

**SMT solver timeouts**: Complex proofs can cause Z3 timeouts. When this happens, you must manually intervene by adding ghost code, lemmas, or restructuring the proof. This requires understanding how the verifier works and debugging why the solver is stuck.

**Verification performance**: Generating verification conditions for large programs can be slow. Re-verification on every edit is powerful but can become sluggish as codebases grow.

**Language limitations**: Dafny as a programming language is less feature-rich than Scala or Rust. Some idioms and abstractions available in mainstream languages aren't available or are awkward to express in Dafny.

**Compiled code overhead**: The code Dafny generates may have performance overhead compared to hand-written, optimized code. For critical hot paths, this could be a concern.

**Limited ecosystem**: Dafny's library ecosystem is small compared to mainstream languages. You'll write more code from scratch rather than composing existing libraries.

**Target-specific limitations**: Not all Dafny language features compile to all target languages. You may encounter restrictions when targeting specific backends.

**Integration complexity**: While Dafny can compile to Java for JVM interop, integrating with Rust requires FFI, which adds complexity and potential verification gaps at the boundary.

## Learning Curve

**Moderate to steep**. Dafny is easier than proof assistants like Coq or Isabelle because the SMT solver automates much of the reasoning — you don't need to learn tactical proof languages. However, it's harder than regular programming because you must learn:

- **Preconditions and postconditions**: How to specify method contracts
- **Loop invariants**: The key technique for verifying iterative code
- **Invariant reasoning**: Understanding what properties must hold throughout execution
- **Proof strategies**: When the solver gets stuck, knowing how to add assertions, lemmas, or ghost code to guide it

The mental shift to "correct by construction" thinking is significant. Instead of writing code and hoping it works, you specify what "correct" means first, then implement to meet that specification.

**Good educational resources** exist: K. Rustan M. Leino's textbook "Program Proofs" (MIT Press, 2023) provides a thorough introduction. The official Dafny guide at dafny.org also offers tutorials.

Expect 4-8 weeks for an engineer with strong programming skills to write their first useful verified module. Proficiency with complex proofs (ghost code, lemmas) may require consulting support or specialist hiring initially.

## Industry Adoption

Dafny has moved beyond academic research into production use:

**AWS**: Amazon Web Services uses Dafny to verify authorization and encryption logic. The verified code compiles to Java and runs in production AWS services. This demonstrates that Dafny can meet enterprise reliability and performance requirements.

**Microsoft**: Microsoft Research developed Dafny and uses it for security-critical libraries, kernel development, and distributed systems research. IronFleet (verified Paxos and sharded key-value store) represents a landmark achievement in verified distributed systems.

**Intel**: Intel has used Dafny for hardware encryption library development, where correctness is critical and bugs are costly.

**ConsenSys**: Verification of the Ethereum Virtual Machine using Dafny shows applicability to blockchain and smart contract verification.

**Active community**: Dafny has an active development community, with a workshop at POPL 2026 and ongoing research into improving usability and automation.

The combination of academic rigor and real production deployments makes Dafny a credible choice for critical infrastructure, not just an experimental tool.

## Applicability to Orthanc

### Protocol Mapping

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|----------------------|-------------|
| Task lifecycle (ADR-0014) | Yes | Verified implementation of state machine with pre/post conditions on every transition | Full correctness proof, not just model checking |
| Fencing tokens (ADR-0014) | Yes | Verified token generation/validation algorithm with monotonicity proof | Excellent fit — algorithmic verification is Dafny's sweet spot |
| Checkpoint recovery (ADR-0013, ADR-0014) | Yes | Verified recovery logic with consistency invariants | IronFleet demonstrates feasibility for similar protocols |
| Human interaction (ADR-0020) | Yes | Verified interaction lifecycle with fencing token rebinding correctness | Can prove rebinding preserves response validity |
| Escalation chains (ADR-0020) | Yes | Verified escalation with termination proof (bounded levels) | Can prove both safety and liveness |

**Task lifecycle state machine**: Dafny excels at verifying state machines. Each state transition would have preconditions (current state, required inputs) and postconditions (new state, outputs). The verifier proves that no invalid transitions are possible and that state invariants hold throughout.

**Fencing token monotonicity**: Proving that fencing tokens are strictly monotonic is exactly the kind of algorithmic property Dafny handles beautifully. The implementation and proof live together — no separate model needed.

**Checkpoint recovery**: IronFleet proved that Dafny can verify distributed system recovery protocols. The checkpoint recovery logic could be verified to maintain consistency invariants across failures and restarts.

**Human interaction lifecycle**: The interaction state machine with fencing token rebinding could be verified to ensure that responses remain valid even when agents are reassigned. This involves proving that the rebinding operation preserves correctness properties.

**Escalation chains**: Dafny can verify both safety (escalation never violates policies) and liveness (escalation eventually terminates due to bounded levels). This requires proving termination, which Dafny supports through decreasing metrics.

### Specification-to-Implementation Gap

**There is no gap** — this is Dafny's unique value proposition.

In TLA+/Alloy/SPIN workflows, you model the protocol in one language, find bugs, fix the model, then manually implement in production code, hoping the implementation matches the spec. The spec and code are separate artifacts that can drift apart.

In Dafny, the specification (requires/ensures/invariants) and implementation are in the same file, written in the same language. The verifier mathematically proves that the implementation satisfies the specification. When you compile the Dafny code to Java or other targets, you're compiling verified code — not translating a separate model.

**Integration with Orthanc's hybrid architecture**:

- **Scala side**: Dafny compiles to Java, which runs on the JVM. Verified Dafny modules can be called from Scala code with normal JVM interop.
- **Rust side**: Dafny doesn't compile to Rust. Integration requires FFI boundaries, which introduces verification gaps. For critical Rust-side logic, you'd need to either:
  - Keep the verified logic on the Scala/JVM side and call it via gRPC
  - Use FFI and accept that the boundary isn't verified
  - Verify the Rust side separately (e.g., with TLA+ modeling or other tools)

**IronFleet's example**: The IronFleet project demonstrated end-to-end verification from TLA-style high-level specification down to verified imperative implementation. This shows that Dafny can bridge the abstraction gap for distributed systems.

**The tradeoff**: Critical modules must be written in Dafny rather than directly in Scala or Rust. This means:
- Engineers must learn Dafny
- Critical algorithms live in a separate language
- Integration points require careful attention

However, for the most critical protocols — fencing tokens, state machine transitions, recovery logic — this tradeoff may be worthwhile to achieve mathematical correctness guarantees.

## Adoption Cost

| Dimension | Estimate |
|-----------|----------|
| Time to first useful spec | 4-8 weeks |
| Team prerequisites | Strong programming skills; understanding of formal logic helpful but not required; willingness to learn specification techniques |
| Ongoing maintenance | Moderate — specs and code are co-located, so they stay in sync naturally; but SMT timeouts may need debugging |
| Specialist hiring needed? | No for basic use — existing engineers can upskill. Yes for complex proofs (ghost code, lemmas) — may need consulting support initially |

**Initial investment**: Expect 4-8 weeks for an engineer to go from zero Dafny knowledge to writing their first verified module. The "Program Proofs" textbook and official tutorials provide a structured learning path.

**Team prerequisites**: Engineers need strong programming skills and logical reasoning ability. Prior formal methods experience is helpful but not required — Dafny is more accessible than proof assistants. The key requirement is a willingness to learn a new paradigm.

**Ongoing maintenance**: Because specs and code are co-located in the same file, they naturally stay in sync. When you modify the code, Dafny immediately tells you if the spec still holds. This is a major advantage over separate spec artifacts that can drift.

However, maintaining complex proofs requires understanding. When the SMT solver times out or fails to verify, you need to debug why and add appropriate lemmas or ghost code. This is where specialist knowledge may be needed.

**Specialist hiring**: For basic use (simple state machines, algorithmic properties), existing engineers can upskill. For complex distributed protocols with intricate proofs, you may need:
- Short-term consulting support to bootstrap the team's verification expertise
- Or hire an engineer with formal verification background

AWS's production use suggests that teams can learn Dafny successfully — it's not limited to academic specialists.

## Integration with Orthanc's Hybrid Architecture

Orthanc's Scala/JVM control plane + Rust node agents architecture (ADR-0002) creates two distinct integration paths for Dafny-verified modules. The existing gRPC boundary (ADR-0006) and proto contracts (ADR-0003) serve as natural precondition/postcondition interfaces.

### Scala/JVM Control Plane (Zero-Friction)

Dafny compiles natively to Java bytecode. Verified modules integrate with Scala as standard JVM library calls — no FFI, no serialization, no verification gap at the boundary:

```
Dafny source (.dfy)
    │
    ▼
Dafny compiler (dafny build --target:java)
    │
    ▼
Java .class files (with Dafny runtime dependency)
    │
    ▼
Scala code calls verified Java methods directly
    (standard JVM interop, no unsafe boundaries)
```

**Build integration**: Add a Dafny compilation step to the sbt build chain. The generated Java code becomes a regular library dependency. The Dafny runtime JAR (~200KB) is added as a managed dependency.

**Candidate modules for verified implementation on the Scala side**:

| Module | ADR | What Dafny Proves |
|--------|-----|-------------------|
| Fencing token generation/validation | ADR-0014 | Monotonic generation, stale token rejection, uniqueness per task |
| Task state machine transitions | ADR-0014 | No invalid transitions, terminal state stability, all states reachable |
| Interaction lifecycle | ADR-0020 | Fencing token rebinding preserves response validity, no lost responses |
| Escalation chain logic | ADR-0020 | Bounded depth, termination guarantee, no infinite loops |
| Checkpoint consistency checks | ADR-0013 | Valid checkpoint predicate, safe resume conditions |

**Code flow at runtime**:

```
Proto message arrives via Pekko gRPC
    │
    ▼
ScalaPB deserializes to Scala case class
    │
    ▼
Scala adapter calls Dafny-verified Java method
    (preconditions enforced by Dafny requires clauses)
    │
    ▼
Verified method returns result
    (postconditions guaranteed by Dafny ensures clauses)
    │
    ▼
Scala code proceeds with state update, database write, etc.
```

This is the same approach AWS uses: Dafny → Java → production JVM services.

### Rust Node Agents (Three Options)

Dafny has no Rust compilation backend. Three integration paths exist, in order of recommendation:

**Option A: Keep verified logic on the control plane (recommended)**

Orthanc's architecture already routes critical decisions through the control plane via gRPC. Fencing token validation, state transitions, and escalation logic are control-plane responsibilities. Rust node agents are executors — they receive assigned tasks, run steps, and report results. The critical algorithms live where Dafny naturally fits:

```
Rust node agent
    │  gRPC call (tonic + prost)
    ▼
Scala control plane
    │  JVM method call
    ▼
Dafny-verified Java module
    │  verified result
    ▼
Response flows back via gRPC
```

This leverages the existing proto contracts as verification boundaries. No new integration points needed.

**Option B: Hybrid verification (TLA+ for Rust, Dafny for Scala)**

Use Dafny for Scala-side algorithm verification and TLA+ separately for Rust-side protocol design. TLA+ models verify the protocol design that Rust implements (message ordering, crash recovery, retry logic). Dafny verifies the critical code on the JVM side. Property-based testing (Rust quickcheck/proptest) provides runtime validation of TLA+ invariants in the Rust code.

**Option C: Dafny → C → Rust FFI (not recommended)**

Dafny can compile to C, which could theoretically be wrapped in Rust FFI bindings. However:
- The FFI boundary introduces `unsafe` Rust code — an unverified gap
- The Dafny C runtime must be linked and managed
- Build complexity increases significantly (Dafny + C compiler + bindgen)
- Defeats the "no specification-to-implementation gap" value proposition

This option should only be considered if a critical algorithm must run in the Rust process for latency reasons and cannot be delegated via gRPC.

### Proto Contracts as Verification Boundaries

Orthanc's `.proto` files already serve as versioned contracts (ADR-0003, Principle II). These map naturally to Dafny's verification model:

- **Proto field constraints** → Dafny `requires` preconditions (e.g., `requires token > 0`)
- **Proto response guarantees** → Dafny `ensures` postconditions (e.g., `ensures result.valid <==> token == stored_token`)
- **Proto enum values** → Dafny datatype constructors for exhaustive state matching

This means the verification boundary aligns with the existing architectural boundary — no new abstraction layers needed.

### Practical Example: Verified Fencing Token Validation

```dafny
// fencing_token.dfy — compiles to Java, called from Scala control plane

datatype ValidationResult = Accept | Reject(reason: string)

method ValidateFencingToken(
    incomingToken: nat,
    currentToken: nat,
    taskId: string)
    returns (result: ValidationResult)
    requires currentToken > 0      // tokens start at 1 (ADR-0014)
    requires |taskId| > 0          // task ID is non-empty
    ensures result.Accept? <==> incomingToken == currentToken
    ensures result.Reject? <==> incomingToken != currentToken
{
    if incomingToken == currentToken {
        result := Accept;
    } else {
        result := Reject("stale fencing token: expected "
            + currentToken.ToString()
            + ", got " + incomingToken.ToString());
    }
}

method GenerateNextToken(currentToken: nat)
    returns (nextToken: nat)
    requires currentToken > 0
    ensures nextToken > currentToken   // monotonic increase
    ensures nextToken == currentToken + 1
{
    nextToken := currentToken + 1;
}
```

The Dafny compiler proves these postconditions hold for all possible inputs satisfying the preconditions. The generated Java code is then called from the Scala control plane with zero translation risk.

## References

- **Official site**: [dafny.org](https://dafny.org)
- **GitHub repository**: [github.com/dafny-lang/dafny](https://github.com/dafny-lang/dafny)
- **IronFleet paper**: Hawblitzel et al., "IronFleet: Proving Practical Distributed Systems Correct," SOSP 2015
- **Textbook**: Leino, K.R.M., *Program Proofs*, MIT Press, 2023
- **Tutorial**: "Getting Started with Dafny: A Guide" at [dafny.org/latest/OnlineTutorial/guide](https://dafny.org/latest/OnlineTutorial/guide)
- **AWS case studies**: Production deployment of Dafny-verified authorization and encryption logic
- **POPL 2026 workshop**: Ongoing academic and industry engagement

---

**Positioning note**: Dafny represents the strongest secondary recommendation in this evaluation series. While TLA+ is better suited for protocol-level design verification and exploring the state space, Dafny's unique "no-gap" value proposition makes it the best choice for implementing and verifying critical algorithm modules. The ability to write specification and implementation in a single language, verify correctness mathematically, and compile to production code eliminates the translation risk inherent in other approaches.

For Orthanc, a hybrid strategy is viable: use TLA+ for high-level protocol design and model checking, then use Dafny to implement and verify the most critical modules (fencing tokens, state machines, recovery logic) with mathematical correctness guarantees.
