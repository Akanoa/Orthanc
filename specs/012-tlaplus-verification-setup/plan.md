# Implementation Plan: TLA+ Verification Setup

**Branch**: `012-tlaplus-verification-setup` | **Date**: 2026-02-14 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/012-tlaplus-verification-setup/spec.md`

## Summary

Set up the TLA+ verification toolchain for the Orthanc project: install
TLC model checker, create a sample token ring specification demonstrating
safety invariants and liveness properties (including an intentional bug
variant), establish repository conventions under `docs/verification/tlaplus/`,
and write a quickstart guide for contributors with no prior TLA+ experience.

## Technical Context

**Language/Version**: TLA+ (TLC model checker 1.8.0+, requires JVM 11+)
**Primary Dependencies**: TLC (tla2tools.jar — standalone Java archive)
**Storage**: N/A (file-based specifications, no database)
**Testing**: TLC model checker (exhaustive state space exploration)
**Target Platform**: Cross-platform (Windows, macOS, Linux — anywhere JVM runs)
**Project Type**: Documentation + specification artifacts (no compiled source code)
**Performance Goals**: TLC completes sample spec verification in <60 seconds
**Constraints**: JVM must be available; TLC runs as single-node process
**Scale/Scope**: 1 sample specification (token ring), 1 quickstart guide

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Assessment | Status |
|-----------|------------|--------|
| **I. Incremental Complexity** | This feature is a self-contained increment: install tooling + run sample spec. No dependency on unimplemented features. Delivers demonstrable value (working verification pipeline) in isolation. Real protocol verification deferred to follow-up. | PASS |
| **II. Contract-First Design** | This feature does not touch any component boundary. TLA+ specifications are documentation artifacts, not runtime code. No contracts required. | PASS (N/A) |
| **III. Security by Default** | No endpoints, no agent interactions, no secrets. TLA+ specifications are plain text files checked into version control. No new attack surface. | PASS (N/A) |
| **IV. Technology Agnosticism** | TLA+ is a binding technology choice ratified by ADR-0022. The constitution requires such decisions to be documented as explicit tech decision records — ADR-0022 fulfills this requirement. | PASS |
| **V. Distributed Resilience** | This feature does not implement distributed functionality. The token ring sample demonstrates distributed concepts in TLA+ but is not production code. | PASS (N/A) |
| **VI. Formal Verification** | This feature *establishes* the formal verification capability required by this principle. It creates the toolchain foundation and repository conventions that future protocol verification will use. | PASS |

## Project Structure

### Documentation (this feature)

```text
specs/012-tlaplus-verification-setup/
├── plan.md              # This file
├── research.md          # Phase 0: TLC toolchain research
├── quickstart.md        # Phase 1: verification quickstart checklist
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Verification Artifacts (repository root)

```text
docs/verification/
└── tlaplus/
    ├── README.md            # Conventions, file naming, how to run TLC
    ├── TokenRing.tla        # Sample spec: correct token ring protocol
    ├── TokenRing.cfg        # TLC configuration for TokenRing
    ├── TokenRingBuggy.tla   # Intentionally buggy variant
    └── TokenRingBuggy.cfg   # TLC configuration for buggy variant
```

### Quickstart Guide

```text
docs/verification/
└── QUICKSTART.md            # Toolchain install + first verification walkthrough
```

**Structure Decision**: Verification artifacts live under `docs/verification/tlaplus/`
per ADR-0022's repository layout. The quickstart guide lives at
`docs/verification/QUICKSTART.md` as the entry point for all verification
tooling (TLA+ now, Dafny later). No `src/` or `tests/` directories needed —
this feature produces only documentation and specification files.
