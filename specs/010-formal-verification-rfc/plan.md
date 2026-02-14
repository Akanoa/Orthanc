# Implementation Plan: Formal Verification Tooling RFCs

**Branch**: `010-formal-verification-rfc` | **Date**: 2026-02-14 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/010-formal-verification-rfc/spec.md`

## Summary

Create 8 RFC documents evaluating formal verification tools for proving correctness of Orthanc's distributed protocols. Seven individual tool RFCs (TLA+, Coq, Alloy, Isabelle/HOL, P, Spin/Promela, Dafny) use a consistent section structure for side-by-side comparison. One summary RFC aggregates findings into a scored comparison matrix and provides a clear primary recommendation. All RFCs are research/evaluation deliverables; a separate ADR would ratify any adoption decision.

## Technical Context

**Language/Version**: N/A — documentation-only feature (Markdown RFCs)
**Primary Dependencies**: None — no code produced
**Storage**: N/A
**Testing**: Manual review; checklist-based verification
**Target Platform**: `docs/RFC/` directory in the repository
**Project Type**: Documentation
**Performance Goals**: N/A
**Constraints**: Each RFC must be self-contained and readable independently; consistent section structure across all 7 tool RFCs
**Scale/Scope**: 8 Markdown files (7 tool RFCs + 1 summary RFC) in `docs/RFC/`, numbered 0009-0016

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Assessment | Status |
|-----------|------------|--------|
| **I. Incremental Complexity** | Each tool RFC is a self-contained deliverable. The summary RFC depends on the tool RFCs but can be written in parallel. Each RFC delivers value independently (a reader can evaluate any single tool without the others). | PASS |
| **II. Contract-First Design** | No component boundaries crossed — this is a documentation feature. No contracts needed. | PASS (N/A) |
| **III. Security by Default** | No new attack surface. The RFCs evaluate tools; no code is deployed. Security consideration: N/A for documentation. | PASS (N/A) |
| **IV. Technology Agnosticism** | The RFCs evaluate tools without committing to any. The summary recommends but does not bind — a separate ADR would ratify the decision. Fully agnostic. | PASS |
| **V. Distributed Resilience** | N/A for documentation. The RFCs evaluate tools that would verify distributed resilience properties, but do not themselves introduce distributed components. | PASS (N/A) |

No violations. No complexity tracking needed.

## Project Structure

### Documentation (this feature)

```text
specs/010-formal-verification-rfc/
├── plan.md              # This file
├── research.md          # Phase 0 output: research findings
├── quickstart.md        # Phase 1 output: verification guide
├── checklists/
│   └── requirements.md  # Spec quality checklist
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Deliverables (repository root)

```text
docs/RFC/
├── 0008-frontend.md                           # Existing
├── 0009-formal-verification-tlaplus.md        # NEW: TLA+ evaluation
├── 0010-formal-verification-coq.md            # NEW: Coq evaluation
├── 0011-formal-verification-alloy.md          # NEW: Alloy evaluation
├── 0012-formal-verification-isabelle.md       # NEW: Isabelle/HOL evaluation
├── 0013-formal-verification-p.md              # NEW: P (Microsoft) evaluation
├── 0014-formal-verification-spin.md           # NEW: Spin/Promela evaluation
├── 0015-formal-verification-dafny.md          # NEW: Dafny evaluation
└── 0016-formal-verification-summary.md        # NEW: Comparison + recommendation
```

**Structure Decision**: All deliverables are Markdown files in `docs/RFC/`. No source code directories needed. RFC numbering continues sequentially from existing RFC-0008.

### Per-Tool RFC Section Template

Each tool RFC (0009-0015) follows this identical structure:

```markdown
# RFC-NNNN: Formal Verification — [Tool Name]

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation
**Summary RFC**: [RFC-0016](0016-formal-verification-summary.md)

## Overview

[Tool name, creator, year, one-paragraph description of what it is
and what category it falls into (model checker / theorem prover /
verification-aware language)]

## Verification Approach

[How the tool works: input language, verification method (explicit
state exploration, SAT/SMT solving, interactive proof, etc.),
output artifacts (counterexamples, proofs, verified code)]

## Strengths

[Bulleted list of strengths, especially for distributed systems]

## Weaknesses

[Bulleted list of weaknesses and limitations]

## Learning Curve

[Time-to-productivity estimate, prerequisites, recommended resources]

## Industry Adoption

[Real-world deployments with organization names, systems verified,
and outcomes. At least one concrete example required.]

## Applicability to Orthanc

### Protocol Mapping

[For each of the 5 Orthanc protocols, assess applicability:]

| Protocol | Applicable? | What Would Be Verified | Limitations |
|----------|-------------|----------------------|-------------|
| Task lifecycle (ADR-0014) | ... | ... | ... |
| Fencing tokens (ADR-0014) | ... | ... | ... |
| Checkpoint recovery (ADR-0014) | ... | ... | ... |
| Human interaction (ADR-0020) | ... | ... | ... |
| Escalation chains (ADR-0020) | ... | ... | ... |

### Specification-to-Implementation Gap

[How the tool's output relates to production Scala/Rust code.
Is there code extraction? Manual translation? Conformance testing?]

## Adoption Cost

| Dimension | Estimate |
|-----------|----------|
| Time to first useful spec | [weeks/months] |
| Team prerequisites | [skills needed] |
| Ongoing maintenance | [effort to keep specs in sync with code] |
| Specialist hiring needed? | [yes/no + explanation] |

## References

[Links to official documentation, tutorials, key papers]
```

### Summary RFC Structure

```markdown
# RFC-0016: Formal Verification Tooling — Summary and Recommendation

**Status**: Proposed
**Date**: 2026-02-14
**Series**: Formal Verification Tooling Evaluation

## Context

[Why Orthanc needs formal verification; link to ADRs defining
the protocols that need verification]

## Tool RFCs

[Links to all 7 individual tool RFCs]

## Comparison Matrix

[Scored matrix with methodology explanation]

## Protocol-to-Tool Mapping

[Which tools are best for which Orthanc protocols]

## Recommendation

[Primary recommendation with 3+ supporting arguments;
optional secondary/complementary tool]

## Adoption Strategy

[Time-to-productivity, team requirements, phased rollout plan]

## Multi-Tool Considerations

[If applicable: which tools complement each other]

## Next Steps

[What would adoption look like: separate ADR, pilot project, etc.]
```

## Orthanc Protocols to Verify

The following 5 protocols are the primary targets for formal verification, drawn from the ADR corpus:

| Protocol | ADR(s) | Key Properties | State Space Estimate |
|----------|--------|----------------|---------------------|
| **Task lifecycle** | ADR-0014 | 8-state machine, valid transitions only, no unreachable states, terminal states reached | Small (8 states x transitions) |
| **Fencing tokens** | ADR-0014 | Monotonic generation, stale token rejection, no split-brain writes | Small-medium |
| **Checkpoint recovery** | ADR-0013, ADR-0014 | At-most-one-step loss, consistent resume from checkpoint, no duplicate execution | Medium (depends on step count bound) |
| **Human interaction workflow** | ADR-0020 | 5-state lifecycle, fencing token rebinding on redistribution, no lost responses, escalation terminates | Medium (interaction x task states) |
| **Escalation chains** | ADR-0020 | Bounded escalation levels, eventual resolution or expiry, no infinite loops | Small |
