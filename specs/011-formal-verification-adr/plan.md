# Implementation Plan: Formal Verification Tooling ADR

**Branch**: `011-formal-verification-adr` | **Date**: 2026-02-14 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/011-formal-verification-adr/spec.md`

## Summary

Write ADR-0022 ratifying the hybrid TLA+/Dafny formal verification tooling decision for Orthanc's distributed protocols, based on the evaluation in RFC-0009 through RFC-0016. The ADR adopts TLA+ as the primary model-checking tool for protocol design verification and Dafny as the secondary verification-aware language for critical algorithm implementation. It establishes verification policies, artifact locations, and integration architecture.

## Technical Context

**Language/Version**: N/A — documentation-only feature (Markdown ADR)
**Primary Dependencies**: None — no code produced
**Storage**: N/A
**Testing**: Manual review; checklist-based verification
**Target Platform**: `docs/ADR/` directory in the repository
**Project Type**: Documentation
**Performance Goals**: N/A
**Constraints**: Must follow established ADR format (Context, Decision, Consequences, Alternatives Considered, Constitution Compliance). Must be self-contained.
**Scale/Scope**: 1 Markdown file (`docs/ADR/0022-formal-verification-tooling.md`)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Assessment | Status |
|-----------|------------|--------|
| **I. Incremental Complexity** | The ADR is a self-contained deliverable — a single document that ratifies a tooling decision. It does not depend on unimplemented features and is demonstrable in isolation. The phased adoption strategy (TLA+ pilot first, then Dafny) aligns with incremental delivery. | PASS |
| **II. Contract-First Design** | No component boundaries crossed — this is a documentation feature. The ADR defines verification *policies* for existing contracts, not new contracts. | PASS (N/A) |
| **III. Security by Default** | No new attack surface. The ADR documents tooling decisions; no code is deployed. The verification tools themselves strengthen security by proving protocol correctness. | PASS (N/A) |
| **IV. Technology Agnosticism** | The ADR makes a binding technology decision (TLA+, Dafny). This is the *intended purpose* of an ADR — to record and ratify technology choices. Principle IV requires such decisions to be documented as "tech decision records," which is exactly what this ADR does. The decision is well-justified by the RFC evaluation series. | PASS |
| **V. Distributed Resilience** | N/A for documentation. The ADR ratifies tools that verify distributed resilience properties — it strengthens this principle. | PASS (N/A) |

No violations. No complexity tracking needed.

## Project Structure

### Documentation (this feature)

```text
specs/011-formal-verification-adr/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── quickstart.md        # Phase 1 output
├── checklists/
│   └── requirements.md  # Spec quality checklist
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Deliverable (repository root)

```text
docs/ADR/
├── 0021-agent-git-interaction.md    # Existing (latest)
├── 0022-formal-verification-tooling.md  # NEW: This feature's deliverable
└── README.md                        # Update cross-reference
```

**Structure Decision**: Single Markdown file in `docs/ADR/`. No source code directories needed. ADR numbering continues sequentially from existing ADR-0021.

## ADR Section Template

ADR-0022 follows the established format observed across the existing ADR corpus:

```markdown
# 0022: Formal Verification Tooling

**Status**: Accepted
**Date**: 2026-02-14
**Feature**: 011-formal-verification-adr
**Depends on**: ADR-0013, ADR-0014, ADR-0020

## Context

[Why formal verification is needed; reference to RFC evaluation series;
the five protocols requiring verification]

## Decision

### Tool Selection
[TLA+ as primary, Dafny as secondary, Alloy as optional complementary]

### Verification Policies
[Mandatory vs. recommended per protocol; verification update policy]

### Repository Layout
[Where TLA+ specs and Dafny modules live in the repo]

### Integration Architecture
[Dafny → Java → JVM for Scala; gRPC delegation for Rust]

## Consequences

### Positive
[Design-time bug detection, mathematical correctness guarantees, etc.]

### Negative
[Learning investment, maintenance overhead, spec-code synchronization]

### Neutral
[No impact on Rust agents, Alloy left optional, etc.]

## Alternatives Considered

[Reference to the 7 tools evaluated in RFC-0009 through RFC-0015;
why Coq/Isabelle/P/Spin were not selected]

## Constitution Compliance

[Assessment against each of the 5 principles]
```

## Protocols and Their Verification Requirements

From RFC-0016, the ADR must define verification policies for these protocols:

| Protocol | ADR(s) | TLA+ Policy | Dafny Policy |
|----------|--------|-------------|--------------|
| Task lifecycle | ADR-0014 | Mandatory | Recommended (state transitions) |
| Fencing tokens | ADR-0014 | Recommended (protocol-level) | Mandatory (algorithm) |
| Checkpoint recovery | ADR-0013, ADR-0014 | Mandatory | Recommended (consistency checks) |
| Human interaction | ADR-0020 | Mandatory | Optional |
| Escalation chains | ADR-0020 | Mandatory | Optional |

## Verification Artifact Locations

The ADR will establish these repository paths:

| Artifact | Path | Purpose |
|----------|------|---------|
| TLA+ specifications | `docs/verification/tlaplus/` | Protocol models verified by TLC |
| Dafny source modules | `verification/dafny/src/` | Verified algorithm implementations |
| Dafny compiled output | Build artifact (sbt-managed) | Java bytecode for JVM integration |

## Dependencies

The ADR depends on and references:

| Document | Relationship |
|----------|-------------|
| ADR-0013 | Defines checkpoint recovery protocol being verified |
| ADR-0014 | Defines task lifecycle and fencing tokens being verified |
| ADR-0020 | Defines human interaction and escalation protocols being verified |
| RFC-0009 | TLA+ evaluation (primary recommendation source) |
| RFC-0015 | Dafny evaluation (secondary recommendation source) |
| RFC-0016 | Summary RFC with comparison matrix and adoption strategy |
