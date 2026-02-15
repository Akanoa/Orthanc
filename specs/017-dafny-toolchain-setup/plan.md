# Implementation Plan: Dafny Toolchain Setup

**Branch**: `017-dafny-toolchain-setup` | **Date**: 2026-02-15 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/017-dafny-toolchain-setup/spec.md`

## Summary

Set up the Dafny verification toolchain for the Orthanc project: create a
monotonic counter sample module with `requires`/`ensures` contracts, loop
invariants, and `decreases` termination measures; establish repository
conventions under `docs/verification/dafny/src/`; provide a download
script for contributors; and add CI jobs for verification (Dafny image),
buggy variant detection (inverted exit code), and Java compilation (JDK
image). Follows the same patterns established by feature 012 (TLA+ setup).

## Technical Context

**Language/Version**: Dafny 4.11.0 (verification-aware programming language)
**Primary Dependencies**: Z3 SMT solver (bundled with Dafny), JDK 21 (for Java compilation only)
**Storage**: N/A (file-based verification artifacts, no database)
**Testing**: Dafny verifier (Z3-backed contract checking), TLC-style buggy variant mutation test
**Target Platform**: Cross-platform (Windows, macOS, Linux); CI on Linux (Docker)
**Project Type**: Documentation + verification artifacts (no compiled production source code)
**Performance Goals**: Dafny verification completes sample module in <60 seconds
**Constraints**: Two Docker images required (Dafny image lacks JDK; JDK image lacks Dafny)
**Scale/Scope**: 1 sample module (monotonic counter), 1 buggy variant, 3 CI jobs, 1 download script

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Assessment | Status |
|-----------|------------|--------|
| **I. Incremental Complexity** | Self-contained increment: install toolchain + verify sample module. No dependency on unimplemented features. Delivers working Dafny verification pipeline in isolation. Real algorithm verification (fencing tokens) deferred to follow-up. | PASS |
| **II. Contract-First Design** | This feature does not touch any component boundary. Dafny modules are verification artifacts, not runtime code. No inter-component contracts required. | PASS (N/A) |
| **III. Security by Default** | No endpoints, no agent interactions, no secrets. Dafny modules are plain text files checked into version control. No new attack surface. | PASS (N/A) |
| **IV. Technology Agnosticism** | Dafny is a binding technology choice ratified by ADR-0022 for algorithmic verification. The constitution requires such decisions to be documented as explicit tech decision records -- ADR-0022 fulfills this requirement. | PASS |
| **V. Distributed Resilience** | This feature does not implement distributed functionality. The monotonic counter sample demonstrates algorithmic verification concepts but is not production code. | PASS (N/A) |
| **VI. Formal Verification** | This feature *establishes* the Dafny verification capability required by this principle. It creates the toolchain foundation and repository conventions that future algorithmic verification will use. Complements the TLA+ setup (feature 012) for protocol-level verification. | PASS |

## Project Structure

### Documentation (this feature)

```text
specs/017-dafny-toolchain-setup/
├── plan.md              # This file
├── research.md          # Phase 0: Dafny toolchain research
├── quickstart.md        # Phase 1: verification quickstart checklist
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Verification Artifacts (repository root)

```text
docs/verification/
└── dafny/
    └── src/
        ├── MonotonicCounter.dfy       # Sample module: correct monotonic counter
        └── MonotonicCounterBuggy.dfy  # Intentionally buggy variant
```

### Download Script

```text
docs/verification/
├── download-dafny.sh      # Downloads Dafny release archive (bash)
└── download-dafny.ps1     # Downloads Dafny release archive (PowerShell)
```

### CI Pipeline (additions to existing .gitlab-ci.yml)

```text
.gitlab-ci.yml
├── .dafny-verify-base     # Hidden template: Dafny image (xtrm0/dafny:4.11.0)
├── .dafny-compile-base    # Hidden template: JDK image (eclipse-temurin:21-jdk-alpine)
├── dafny:verify            # Verify all .dfy modules under src/
├── dafny:verify-buggy      # Inverted exit code: verifier must detect contract violation
└── dafny:compile-java      # Translate to Java + compile with javac
```

**Structure Decision**: Verification artifacts live under `docs/verification/dafny/src/`
per ADR-0022's repository layout (analogous to `docs/verification/tlaplus/` for TLA+).
No `tests/` or production `src/` directories needed -- this feature produces only
verification artifacts and CI configuration. Download scripts live at `docs/verification/`
(same level as existing `download-tla2tools.sh` and `download-tla2tools.ps1`).
