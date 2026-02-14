# Research: Formal Verification Tooling ADR

**Date**: 2026-02-14
**Feature**: 011-formal-verification-adr

This document consolidates research needed to write ADR-0022.

## Research Questions

No NEEDS CLARIFICATION items from the technical context — this is a documentation feature. Research focuses on existing ADR conventions and the RFC evaluation findings.

## 1. ADR Format Conventions

### Decision: Follow existing ADR format

**Rationale**: All existing ADRs (0001-0021) follow a consistent structure.

### Key Findings

The established ADR format includes:

- **Header**: `# NNNN: Title`, Status, Date, Feature, Depends on
- **Context**: Problem statement and motivation
- **Decision**: The chosen approach, subdivided into subsections as needed
- **Consequences**: Positive, Negative, and Neutral impacts
- **Alternatives Considered**: What was evaluated and why it was rejected
- **Constitution Compliance**: Assessment against the 5 constitutional principles

Recent ADRs (0020, 0021) include subsections within Decision for complex decisions. ADR-0022 will follow this pattern.

## 2. RFC Evaluation Summary

### Decision: Adopt TLA+ (primary) + Dafny (secondary)

**Rationale**: RFC-0016 weighted comparison matrix scored TLA+ at 46 and Dafny at 44 (out of 55 maximum), well ahead of other tools. The two tools complement each other at different abstraction levels.

### Scoring (from RFC-0016)

| Tool | Weighted Score | Rank |
|------|---------------|------|
| TLA+ | 46 | 1 |
| Dafny | 44 | 2 |
| P | 35 | 3 |
| Coq | 32 | 4 |
| Alloy | 31 | 5 |
| Spin | 26 | 6 |
| Isabelle | 25 | 7 |

### Complementary Roles

- **TLA+**: Protocol design verification — state machines, message ordering, crash recovery, temporal properties (safety + liveness)
- **Dafny**: Algorithm implementation verification — embedded proofs in code, no spec-to-implementation gap, compiles to Java

### Alternatives Rejected

- **Coq, Isabelle/HOL**: Require specialist proof engineers; months-to-years learning curve; impractical without academic support
- **Spin/Promela**: Superseded by TLA+ for modern distributed systems; smaller community
- **P (Microsoft)**: Narrower scope than TLA+; limited data domain handling; smaller community outside Microsoft
- **Alloy**: Left as optional complementary tool, not mandated — useful for design exploration but lacks temporal logic for liveness properties

## 3. Verification Policy Precedents

### Decision: Define mandatory vs. recommended policies per protocol

**Rationale**: Not all protocols need the same level of verification rigor. Critical protocols (task lifecycle, checkpoint recovery) with complex state spaces should have mandatory TLA+ specs. Simpler algorithms (fencing token generation) benefit more from Dafny's integrated verification.

### Policy Framework

From RFC-0016 Section "Protocol-to-Tool Mapping":

- **Mandatory TLA+**: Protocols with complex concurrent state (task lifecycle, checkpoint recovery, human interaction, escalation chains)
- **Mandatory Dafny**: Critical algorithms where correctness is provable at the code level (fencing token generation/validation)
- **Recommended**: Cases where the tool adds value but is not required for safety

### Verification Update Discipline

When a protocol ADR is amended:
1. The corresponding TLA+ spec must be updated before the amendment merges
2. TLC must verify all properties still pass
3. If the amendment touches Dafny-verified logic, the Dafny module must re-verify

## 4. Integration Architecture Findings

### Decision: Document Dafny → Java → JVM path in ADR

**Rationale**: RFC-0015 Section "Integration with Orthanc's Hybrid Architecture" established the integration path. The ADR ratifies this as an architectural decision.

### Key Points

- Dafny compiles to Java bytecode → standard JVM interop with Scala control plane
- Rust node agents delegate critical decisions to control plane via gRPC (no FFI)
- Proto contracts serve as natural precondition/postcondition boundaries
- Dafny → C → Rust FFI explicitly not recommended (creates unverified boundary)

## 5. Repository Layout Research

### Decision: Establish dedicated verification directories

**Rationale**: Verification artifacts need a clear home. TLA+ specs are documentation-like (text files, versioned). Dafny modules are compiled source (need build integration).

### Proposed Layout

```text
docs/verification/tlaplus/     # TLA+ specs (documentation, run by TLC)
├── task-lifecycle.tla
├── fencing-tokens.tla
├── checkpoint-recovery.tla
├── human-interaction.tla
└── escalation-chains.tla

verification/dafny/            # Dafny source (compiled to Java by sbt)
├── src/
│   ├── FencingToken.dfy
│   └── ...
└── build/                     # Generated Java output (gitignored)
```

TLA+ specs live under `docs/` because they are design documentation verified by TLC. Dafny modules live at project root (`verification/`) because they produce compiled artifacts.
