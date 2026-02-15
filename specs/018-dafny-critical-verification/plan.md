# Implementation Plan: Dafny Critical Verification Modules

**Branch**: `018-dafny-critical-verification` | **Date**: 2026-02-15 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/018-dafny-critical-verification/spec.md`

## Summary

Implement three Dafny verification modules covering the critical algorithms mandated or recommended by ADR-0022: fencing token validation (mandatory), task lifecycle state machine (recommended), and checkpoint recovery (recommended). Each module includes a buggy mutation variant, a Main method for runtime demonstration, and CI integration. Modules are pure algorithmic — no data storage, no APIs, no UI.

## Technical Context

**Language/Version**: Dafny 4.11.0 (compiles to Java 21 bytecode)
**Primary Dependencies**: Z3 SMT solver (bundled with Dafny), DafnyRuntime.jar (bundled)
**Storage**: N/A — pure algorithmic modules, no persistence
**Testing**: `dafny verify` (exit 0 = pass, exit 4 = error), `javac` + `java` for compilation/execution
**Target Platform**: JVM 21 (control plane integration per ADR-0022)
**Project Type**: Single — verification modules under `docs/verification/dafny/src/`
**Performance Goals**: N/A — verification modules; Z3 solver should complete within default timeout (no manual lemmas expected for these algorithms)
**Constraints**: Each module must be self-contained (no cross-module imports); must follow established patterns from feature 017
**Scale/Scope**: 3 correct modules + 3 buggy variants = 6 `.dfy` files, plus CI job additions

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Assessment | Status |
|-----------|------------|--------|
| **I. Incremental Complexity** | Each module is independently verifiable, compilable, and executable. No module depends on another. The feature delivers 3 self-contained increments following the established pattern from feature 017 (MonotonicCounter). | PASS |
| **II. Contract-First Design** | Dafny `requires`/`ensures` contracts ARE the contracts — specification and implementation coexist. No cross-boundary integration in this feature (JVM integration deferred to future sbt build chain feature). | PASS |
| **III. Security by Default** | Fencing token validation is security-critical (prevents split-brain writes). The Dafny proof mathematically eliminates this vulnerability class. Security Considerations section present in spec. | PASS |
| **IV. Technology Agnosticism** | Dafny is a binding technology choice ratified by ADR-0022. The domain logic (token validation, state transitions, log scanning) is expressed in language-agnostic terms within the Dafny contracts. | PASS |
| **V. Distributed Resilience** | These modules directly support distributed resilience: fencing tokens prevent split-brain, checkpoint recovery enables crash recovery, task lifecycle enforces valid state transitions. | PASS |
| **VI. Formal Verification** | This feature IS the formal verification implementation mandated by Principle VI. Fencing token module satisfies the mandatory Dafny policy; task lifecycle and checkpoint recovery satisfy recommended policies. | PASS |

## Project Structure

### Documentation (this feature)

```text
specs/018-dafny-critical-verification/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (via /speckit.tasks)
```

### Source Code (repository root)

```text
docs/verification/dafny/src/
├── MonotonicCounter.dfy          # (existing — feature 017)
├── MonotonicCounterBuggy.dfy     # (existing — feature 017)
├── FencingToken.dfy              # NEW — P1 mandatory
├── FencingTokenBuggy.dfy         # NEW — mutation variant
├── TaskLifecycle.dfy             # NEW — P2 recommended
├── TaskLifecycleBuggy.dfy        # NEW — mutation variant
├── CheckpointRecovery.dfy        # NEW — P3 recommended
└── CheckpointRecoveryBuggy.dfy   # NEW — mutation variant
```

### CI Pipeline (`.gitlab-ci.yml`)

Extends existing Dafny CI jobs. No new job templates needed — the existing `.dafny-verify-base`, `.dafny-verify-base` (buggy), and `.dafny-compile-base` templates already handle all patterns:

- `dafny:verify` — already loops over all non-buggy `.dfy` files (wildcard glob)
- `dafny:verify-buggy` — needs extension to cover 3 additional buggy files (currently hardcoded to MonotonicCounterBuggy.dfy only)
- `dafny:compile-java` — already loops over all non-buggy `.dfy` files (wildcard glob)

**Structure Decision**: All modules go under `docs/verification/dafny/src/` following the established convention from feature 017. This is consistent with ADR-0022's repository layout (verification artifacts as design documentation, not production source). Future JVM integration (moving to `verification/dafny/src/` at project root) is a separate feature.

## Module Design

### FencingToken.dfy (P1 — Mandatory per ADR-0022)

**Concepts modeled**:
- `FencingTokenGenerator` class: wraps a `nat` counter, `Generate()` returns next token with proven monotonicity
- `ValidateWrite` function method: accepts candidate token + current token, returns bool — `true` iff candidate == current
- `WriteExclusion` proof: demonstrates that a stale token (< current) always fails validation

**Key contracts (from ADR-0014)**:
- `Generate()` ensures `result > old(counter)` (strict monotonicity)
- `Generate()` ensures `result > all previously generated tokens` (global monotonicity via ghost history)
- `ValidateWrite(candidate, current)` ensures `result == true <==> candidate == current`

**Buggy variant**: Weaken `ValidateWrite` to accept `candidate <= current` (allows stale tokens) while keeping postcondition that rejects stale writes → Dafny detects contradiction.

### TaskLifecycle.dfy (P2 — Recommended per ADR-0022)

**Concepts modeled**:
- `TaskState` datatype: 8 variants matching ADR-0014
- `Transition` datatype: 13 named transitions matching ADR-0014 rows
- `IsLegalTransition(from, to, transition)` function: returns bool based on the 13 legal pairs
- `IsTerminal(state)` function: true for completed, cancelled, failed-with-max-retries
- `ApplyTransition` method: validates and applies a transition with retry count guard for redistribute

**Key contracts (from ADR-0014)**:
- `ApplyTransition` requires `!IsTerminal(current_state)` (no transitions from terminal states)
- `ApplyTransition` ensures new state matches the transition's target
- Redistribute requires `retry_count < max_retries`
- Cancel is valid from any non-terminal state (ADR-0014 row 13)

**Buggy variant**: Remove the retry guard from redistribute — allow redistribution even when `retry_count == max_retries` while keeping postcondition that terminal states are absorbing → Dafny detects contradiction.

### CheckpointRecovery.dfy (P3 — Recommended per ADR-0022)

**Concepts modeled**:
- `CheckpointEntry` datatype: step (nat), token (nat), valid (bool)
- `LastValidStep(log)` function method: scans sequence, returns highest step among valid entries (0 if none)
- `AtMostOneStepLoss` proof: demonstrates gap between execution step and last valid checkpoint is <= 1
- `NoStaleWrite` proof: checkpoint token always <= current task token

**Key contracts (from TLA+ CheckpointRecovery.tla)**:
- `LastValidStep` ensures result == 0 when no valid entries exist
- `LastValidStep` ensures result <= max step in log (bounded)
- `LastValidStep` ensures the returned step belongs to a valid entry (correctness)
- `LastValidStep` ensures no valid entry has a higher step (maximality)

**Buggy variant**: Remove the validity check from `LastValidStep` — return highest step regardless of corruption flag while keeping postcondition that result is from a valid entry → Dafny detects contradiction.
