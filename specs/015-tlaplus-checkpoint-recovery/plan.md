# Implementation Plan: TLA+ Checkpoint Recovery Verification

**Branch**: `015-tlaplus-checkpoint-recovery` | **Date**: 2026-02-15 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/015-tlaplus-checkpoint-recovery/spec.md`

## Summary

Create a standalone TLA+ specification (`CheckpointRecovery.tla`) that formally verifies the checkpoint recovery protocol from ADR-0014. The spec models step-based checkpoint persistence, crash-and-redistribute recovery, split-brain stale write rejection, and corrupted checkpoint fallback. TLC model checker exhaustively verifies safety invariants (ConsistentResume, NoStaleWrite, NoDuplicateStep, FallbackConsistency) and a liveness property (AtMostOneStepLoss). A buggy mutation variant proves the properties are strong enough to catch real bugs. New CI jobs are added to `.gitlab-ci.yml`.

## Technical Context

**Language/Version**: TLA+ (TLC model checker via tla2tools.jar)
**Primary Dependencies**: Java 21+ (JDK runtime for TLC), tla2tools.jar (already in repo)
**Storage**: N/A (pure specification artifact)
**Testing**: TLC model checker (zero violations = pass)
**Target Platform**: GitLab CI (eclipse-temurin:21-jdk-alpine)
**Project Type**: Formal verification specification
**Performance Goals**: TLC completes in under 60 seconds per config
**Constraints**: Bounded model checking -- 1 task, 2 Uruks, 1 retry, MAX_STEPS = 4 (reducible to 3 if temporal checking too slow)
**Scale/Scope**: Standalone module, ~300 lines TLA+, 2-3 .cfg files, 1 buggy variant

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| # | Principle | Status | Evidence |
|---|-----------|--------|----------|
| I | Incremental Complexity | PASS | Standalone module; does not modify TaskLifecycle.tla. Delivers independently verifiable value. |
| II | Contract-First Design | PASS | TLA+ spec defines the protocol contract before implementation. No cross-boundary APIs introduced. |
| III | Security by Default | PASS | Verifies fencing token mutual exclusion (the security mechanism for checkpoint writes). No new attack surface. |
| IV | Technology Agnosticism | PASS | TLA+ is language-agnostic; spec describes protocol properties independent of Scala/Rust implementation. |
| V | Distributed Resilience | PASS | Core purpose: verify crash recovery, redistribution, and split-brain resolution are correct. |
| VI | Formal Verification | PASS | This feature IS the mandatory TLA+ verification for checkpoint recovery (ADR-0022 policy). |

## Project Structure

### Documentation (this feature)

```text
specs/015-tlaplus-checkpoint-recovery/
├── plan.md              # This file
├── research.md          # Phase 0: design decisions
├── data-model.md        # Phase 1: TLA+ variable/constant definitions
├── quickstart.md        # Phase 1: implementation order and validation checklist
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
docs/verification/tlaplus/
├── CheckpointRecovery.tla           # Main specification
├── CheckpointRecovery.cfg           # Liveness config (1t/2u/1r/4s)
├── CheckpointRecovery_safety.cfg    # Safety-only config (larger bounds if tractable)
├── CheckpointRecoveryBuggy.tla      # Mutation test variant
└── CheckpointRecoveryBuggy.cfg      # Buggy config (expected to fail)

.gitlab-ci.yml                       # Updated with new parallel TLC jobs
```

**Structure Decision**: All TLA+ files colocated under `docs/verification/tlaplus/` per ADR-0022 repository layout, consistent with existing TaskLifecycle files.
