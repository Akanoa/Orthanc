# Research: Formal Verification Tooling RFCs

**Date**: 2026-02-14
**Feature**: 010-formal-verification-rfc

This document consolidates research findings for each of the 7 formal verification tools to be evaluated in the RFC series.

## Research Questions

No NEEDS CLARIFICATION items from the technical context — this is a documentation feature. Research focuses on tool evaluation data needed to write the RFCs.

## 1. TLA+ (Temporal Logic of Actions)

### Decision: Include as primary candidate

**Rationale**: Purpose-built for distributed systems by Leslie Lamport. Strongest industry adoption in exactly the domain Orthanc operates in.

### Key Findings

- **Approach**: Formal specification language using temporal logic and set-based mathematics. TLC model checker performs explicit state exploration.
- **Sweet spot**: Distributed protocol design — consensus, replication, crash recovery.
- **Learning curve**: Moderate. PlusCal DSL lowers entry barrier. Engineers productive within weeks.
- **Industry adoption** (strongest of all tools):
  - **AWS**: DynamoDB, S3, EBS, EC2, Aurora, MemoryDB (used since 2011). Engineers stated it was "more reliable and less time consuming than traditional informal proofs."
  - **MongoDB**: Replication protocol, Raft-based reconfiguration. Found and fixed critical bugs.
  - **CockroachDB**: Raft consensus modifications.
  - **Microsoft**: Used across Azure services.
- **Spec-to-code gap**: Separate specification — TLA+ cannot verify implementation code. Maintains model alongside Scala/Rust code. Manual translation.
- **Orthanc fit**: Excellent for all 5 protocols. Can model 8-state task lifecycle, fencing tokens, checkpoint recovery, human interaction workflow, escalation chains.
- **Limitation**: Explicit state exploration can hit scalability limits on very large state spaces. TLAPS (proof system) less mature than model checker.

### References

- Lamport, L. "Specifying Systems" (TLA+ textbook)
- Use of Formal Methods at Amazon Web Services (2014 paper)
- learntla.com (practical tutorial)
- TLA+ Video Course (Lamport's lectures)

---

## 2. Coq (Rocq Prover)

### Decision: Include as evaluated tool (not recommended for Orthanc)

**Rationale**: Maximum rigor but impractical without dedicated proof engineers. Relevant for completeness and comparison.

### Key Findings

- **Approach**: Interactive theorem prover based on Calculus of Inductive Constructions. Dependent types, higher-order logic, tactic-based proofs.
- **Sweet spot**: End-to-end verification from spec to executable code extraction. Safety-critical systems, compilers, cryptographic protocols.
- **Learning curve**: Very steep — months to learn, years to master. Huge vocabulary of tactics overwhelms beginners.
- **Industry adoption** (limited but prestigious):
  - **CompCert**: Certified C compiler (landmark achievement).
  - **Verdi framework**: Purpose-built for implementing and verifying distributed systems in Coq. Verdi Raft: verified Raft consensus.
  - **Four Color Theorem**: Mathematical proof.
- **Spec-to-code gap**: Can extract verified executable code (OCaml). FFI to Rust/Scala would be complex but theoretically possible.
- **Orthanc fit**: Possible via Verdi framework but impractical. Would require dedicated proof engineers. JVM/Scala side difficult to integrate.
- **Limitation**: ROI is poor unless building safety-critical infrastructure (aerospace, medical, financial settlement).

### References

- rocq-prover.org (official site, recently renamed from Coq)
- Verdi: A Framework for Implementing and Formally Verifying Distributed Systems (PLDI 2015)
- github.com/uwplse/verdi

---

## 3. Alloy

### Decision: Include as complementary tool

**Rationale**: Best for early design exploration and rapid bug-finding. Lower barrier to entry than TLA+.

### Key Findings

- **Approach**: Declarative modeling language using first-order relational logic. SAT-solver-based bounded model checking via Alloy Analyzer.
- **Sweet spot**: Rapid design exploration in early phases. Structural properties, invariants, counterexample finding.
- **Learning curve**: Low to moderate. Interactive REPL. Designed as "lightweight formal methods" for practicing engineers.
- **Industry adoption** (moderate):
  - Hundreds of projects for design analysis.
  - Found bugs in "decades-old, lauded distributed systems protocols" (Chord DHT).
  - Telephone switching network design.
  - Security mechanism analysis.
- **Spec-to-code gap**: Separate specification. No code extraction. Bug-finding tool, not correctness proof.
- **Orthanc fit**: Good for early design validation of state transitions and invariants. Not suitable as primary verification tool due to scalability issues and bounded-only checking (no liveness properties).
- **Limitation**: "Alloy was not designed to scale." Cannot model sets of sets. No liveness property verification.

### References

- alloytools.org
- Jackson, D. "Software Abstractions" (MIT Press)
- Alloy case study applications

---

## 4. Isabelle/HOL

### Decision: Include as evaluated tool (not recommended for Orthanc)

**Rationale**: Similar tier as Coq — maximum rigor, impractical for most teams. Included for comparison.

### Key Findings

- **Approach**: Interactive theorem prover based on higher-order logic. Declarative proof style (Isar structured proofs). Extensive automation.
- **Sweet spot**: Large-scale formalization projects. Mathematics formalization. Complex system verification with emphasis on declarative, readable proofs.
- **Learning curve**: Very steep — similar to Coq. Declarative style may be slightly more accessible.
- **Industry adoption** (limited but prestigious):
  - **seL4 microkernel**: One of the largest industrial proof assistant applications.
  - Strong academic presence. ETH Zurich and TU Munich work on distributed systems verification.
  - Igloo methodology for decomposing distributed system models.
- **Spec-to-code gap**: No clear extraction path to Scala/Rust. Separate formalization.
- **Orthanc fit**: Theoretically possible but impractical. No equivalent to Verdi for distributed systems. Requires specialist proof engineers.
- **Limitation**: Only justified for safety-critical applications requiring certification.

### References

- isabelle.in.tum.de
- Martin Kleppmann: "Verifying distributed systems with Isabelle/HOL" (2022)
- Comparison of Two Theorem Provers: Isabelle/HOL and Coq (arXiv)

---

## 5. P (Microsoft)

### Decision: Include as niche alternative

**Rationale**: Strong for async event-driven systems but narrower than TLA+ for general distributed protocol verification.

### Key Findings

- **Approach**: Domain-specific language for modeling async event-driven systems as communicating state machines. Systematic testing explores interleavings.
- **Sweet spot**: Testing async protocols, device drivers, microservices with complex event-driven logic.
- **Learning curve**: Moderate. State machine paradigm familiar to developers. P# integration with C# lowers barrier.
- **Industry adoption** (strong within Microsoft):
  - **Windows 8.1/Phone USB 3.0 drivers**: Found "hundreds of race conditions and Heisenbugs." 30% faster enumeration.
  - **Azure**: Multiple teams use for microservices.
  - Active Microsoft Research support.
- **Spec-to-code gap**: Generates systematic test harnesses. Not a proof system but a testing framework.
- **Orthanc fit**: Good for Rust node agent event-driven logic (Tokio async state machines), gRPC retry logic, task state machine transitions. Less comprehensive than TLA+ for protocol-level reasoning.
- **Limitation**: Limited data domain handling. Smaller community. Domain-specific to event-driven state machines.

### References

- microsoft.com/research/blog/p-programming-language-asynchrony/
- Safe Asynchronous Programming with P and P# (Microsoft Research)

---

## 6. Spin/Promela

### Decision: Include as legacy comparison

**Rationale**: Historically significant but superseded by TLA+ for modern distributed systems.

### Key Findings

- **Approach**: General-purpose model checker. Promela input language for concurrent processes with message channels. Exhaustive or approximate state exploration.
- **Sweet spot**: Communication protocol verification. Deadlock detection. Telecommunications.
- **Learning curve**: Moderate. Promela is a simple programming language. Well-documented with textbooks.
- **Industry adoption** (strong historically):
  - Bell Labs heritage. Extensive use in telecommunications and networking.
  - Academic protocol verification.
  - Less visible in modern cloud/distributed systems.
- **Spec-to-code gap**: Separate specification. No code extraction.
- **Orthanc fit**: Viable but not optimal. TLA+ is more expressive, has a more active community, and better industry momentum for cloud systems.
- **Limitation**: Older technology base. Promela less expressive than TLA+. Smaller modern community.

### References

- spinroot.com
- Holzmann, G. "The Model Checker SPIN" (IEEE 1997)

---

## 7. Dafny

### Decision: Include as secondary recommendation

**Rationale**: Unique value proposition — specification and implementation in one language, with verified code extraction. Strong industry adoption at AWS.

### Key Findings

- **Approach**: Verification-aware programming language. Specifications (preconditions, postconditions, invariants) are embedded in code. SMT solver (Z3) continuously verifies. Compiles to C#, Java, JavaScript, Go, Python.
- **Sweet spot**: Writing verified production code for critical business logic. Algorithms, libraries, safety-critical services.
- **Learning curve**: Moderate to steep. Easier than Coq/Isabelle (more automated), harder than regular programming.
- **Industry adoption** (growing):
  - **AWS**: Authorization and encryption logic deployed as production Java code.
  - **Microsoft**: Security libraries and kernels.
  - **Intel**: Hardware encryption library.
  - **ConsenSys**: Ethereum Virtual Machine verification.
  - **IronFleet**: Verified Paxos and sharded key-value store in Dafny — direct applicability to distributed coordination.
- **Spec-to-code gap**: No gap — verification is integrated with implementation. Compiles to Java (Scala interop possible) or can integrate via FFI.
- **Orthanc fit**: Excellent for critical algorithms — fencing token generation/validation, authorization policy evaluation, checkpoint consistency. IronFleet demonstrates distributed systems verification feasibility.
- **Limitation**: Integrating into existing Scala/Rust codebase requires architectural planning. SMT solver timeouts on complex proofs. Limited library ecosystem.

### References

- dafny.org
- github.com/dafny-lang/dafny
- IronFleet: Proving Practical Distributed Systems Correct (SOSP 2015)
- AWS production deployment case studies

---

## Preliminary Comparison Matrix

Based on research, here is the draft scoring that will be refined in the summary RFC:

| Dimension | TLA+ | Coq | Alloy | Isabelle | P | Spin | Dafny |
|-----------|------|-----|-------|----------|---|------|-------|
| Distributed systems fit | 5 | 4 | 3 | 3 | 4 | 3 | 4 |
| Learning curve (5=easy) | 4 | 1 | 4 | 1 | 3 | 3 | 3 |
| Industry adoption | 5 | 2 | 3 | 2 | 3 | 2 | 4 |
| Spec-code integration | 2 | 3 | 1 | 1 | 3 | 1 | 5 |
| Expressiveness | 5 | 5 | 3 | 5 | 3 | 3 | 4 |
| **Total** | **21** | **15** | **14** | **12** | **16** | **12** | **20** |

Scale: 1 (poor) to 5 (excellent). Equal weights. Final matrix in RFC-0016 will include weighted scoring with rationale.

## Preliminary Recommendation

**Primary: TLA+** — Purpose-built for distributed protocol verification. Strongest industry adoption (AWS, MongoDB, CockroachDB). Moderate learning curve. Covers all 5 Orthanc protocols.

**Secondary: Dafny** — For critical algorithm modules where verified code extraction justifies the investment (fencing token logic, authorization policy evaluation). AWS deploys Dafny-verified code in production.

**Complementary: Alloy** — For early design-phase exploration and rapid bug-finding before writing TLA+ specs.

**Not recommended: Coq, Isabelle/HOL** — Require proof engineers; impractical without academic support.

**Niche alternative: P** — Strong for async event-driven testing but narrower scope than TLA+.

**Legacy: Spin/Promela** — Superseded by TLA+ for modern cloud distributed systems.
