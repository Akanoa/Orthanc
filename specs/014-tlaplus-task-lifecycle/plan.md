# Implementation Plan: TLA+ Task Lifecycle Verification

**Branch**: `014-tlaplus-task-lifecycle` | **Date**: 2026-02-15 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/014-tlaplus-task-lifecycle/spec.md`

## Summary

Create a TLA+ specification that formally verifies the 8-state task lifecycle defined in ADR-0014. The specification models all valid transitions, fencing token write-exclusion, liveness under weak fairness on progress actions, and reachability of all states. TLC model checking with bounds of 2 tasks, 3 Uruks, and 2 max retries provides exhaustive verification. A mutation test confirms TLC detects deliberately introduced invalid transitions.

## Technical Context

**Language/Version**: TLA+ (TLC model checker via tla2tools.jar, Java 11+)
**Primary Dependencies**: tla2tools.jar (already at `docs/verification/tlaplus/tla2tools.jar` per feature 012)
**Storage**: N/A (specification files only, no runtime storage)
**Testing**: TLC model checker (`java -jar tla2tools.jar`) -- zero errors = pass
**Target Platform**: Any platform with Java 11+ (developer workstations, CI)
**Project Type**: Documentation/verification artifacts (no production code)
**Performance Goals**: TLC completes exhaustive model checking within 60 seconds on a modern workstation
**Constraints**: State space must be tractable with bounds (2 tasks, 3 Uruks, 2 max retries)
**Scale/Scope**: Single TLA+ module + config file + mutation test variant

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained verification artifact. No dependencies on unimplemented features. The TLA+ spec can be run independently via a single TLC command. |
| II. Contract-First Design | PASS | This feature *verifies* contracts already defined in ADR-0014's proto definitions. The TLA+ spec models the state machine contract, not implementation code. |
| III. Security by Default | PASS | No new attack surface. Fencing token write-exclusion is modeled and verified (security-relevant behavior). Security Considerations section included in spec. |
| IV. Technology Agnosticism | PASS | TLA+ is a language-agnostic mathematical specification. The model describes protocol behavior independent of Scala/Rust implementation. |
| V. Distributed Resilience | PASS | This feature verifies the core distributed resilience mechanism (task lifecycle + fencing tokens + redistribution). |
| VI. Formal Verification | PASS | This feature *implements* Principle VI for the task lifecycle protocol. TLA+ specification with TLC model checking per ADR-0022 mandatory policy. |

**Gate result**: ALL PASS. No violations to justify.

## Project Structure

### Documentation (this feature)

```text
specs/014-tlaplus-task-lifecycle/
├── spec.md              # Feature specification (Clarified)
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
└── checklists/
    └── requirements.md  # Quality checklist
```

### Deliverables (repository root)

```text
docs/verification/tlaplus/
├── tla2tools.jar            # TLC model checker (already exists)
├── TokenRing.tla            # Existing sample (unchanged)
├── TokenRing.cfg            # Existing sample (unchanged)
├── TokenRingBuggy.tla       # Existing sample (unchanged)
├── TokenRingBuggy.cfg       # Existing sample (unchanged)
├── TaskLifecycle.tla        # NEW: Task lifecycle TLA+ specification
├── TaskLifecycle.cfg        # NEW: TLC configuration (bounds: 2 tasks, 3 Uruks, 2 retries)
├── TaskLifecycleBuggy.tla   # NEW: Mutation test variant (invalid transition)
└── TaskLifecycleBuggy.cfg   # NEW: TLC config for mutation test
```

**Structure Decision**: All TLA+ files go in the existing `docs/verification/tlaplus/` directory per ADR-0022's repository layout. The buggy variant follows the pattern established by the TokenRing sample (correct + buggy pair for mutation testing).

## Complexity Tracking

No violations to justify. All constitution principles pass.
