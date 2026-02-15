# Quickstart: TLA+ Task Lifecycle Verification

**Feature**: 014-tlaplus-task-lifecycle
**Date**: 2026-02-15

## Implementation Order

### Phase 1: Core Specification (TaskLifecycle.tla)

1. **Module header and constants** -- Define `TASKS`, `URUKS`, `MAX_RETRIES`, state set
2. **Variables and type invariant** -- Declare all 8 variables, write `TypeOK`
3. **Init predicate** -- All tasks in `pending`, no assignments, token counter at 0
4. **Progress actions** -- `Assign`, `Start`, `Checkpoint`, `Resume`, `Complete`, `Signal`
5. **Failure actions** -- `FailAssigned`, `FailRunning`, `FailWaiting`, `FailCheckpointed`
6. **Redistribution** -- `Redistribute` with retry guard and new token generation
7. **Cancellation** -- `Cancel` with non-terminal guard
8. **Fencing token write model** -- `PersistCheckpoint` with token validation (accept/reject)
9. **Safety invariants** -- `ValidTransitions`, `WriteExclusion`, `NoZombies`
10. **Liveness property** -- `EventuallyTerminal` with progress fairness
11. **Spec definition** -- Combine Init, Next, and WF on progress actions

### Phase 2: TLC Configuration (TaskLifecycle.cfg)

12. **Config file** -- SPECIFICATION, CONSTANTS, INVARIANT, PROPERTY sections

### Phase 3: Verification Run

13. **Run TLC** -- `java -cp tla2tools.jar tlc2.TLC -config TaskLifecycle.cfg TaskLifecycle`
14. **Verify zero errors** -- All invariants hold, liveness holds, all 8 states reachable

### Phase 4: Mutation Test (TaskLifecycleBuggy.tla + .cfg)

15. **Create buggy variant** -- Copy spec, add `completed -> running` transition
16. **Run TLC on buggy variant** -- Verify TLC detects the violation with counterexample

### Phase 5: Validation

17. **Verify all success criteria** -- SC-001 through SC-006
18. **Verify file locations** -- Files at correct paths per ADR-0022

## Validation Checklist

| # | Check | Command / Method |
|---|-------|-----------------|
| 1 | TaskLifecycle.tla exists at `docs/verification/tlaplus/` | `ls docs/verification/tlaplus/TaskLifecycle.tla` |
| 2 | TaskLifecycle.cfg exists alongside | `ls docs/verification/tlaplus/TaskLifecycle.cfg` |
| 3 | TLC passes with zero errors | `cd docs/verification/tlaplus && java -cp tla2tools.jar tlc2.TLC -config TaskLifecycle.cfg TaskLifecycle` |
| 4 | All 8 states appear in TLC output | Check "distinct states found" in TLC output |
| 5 | Liveness property passes | TLC reports "No error found" for temporal properties |
| 6 | Buggy variant fails with counterexample | `cd docs/verification/tlaplus && java -cp tla2tools.jar tlc2.TLC -config TaskLifecycleBuggy.cfg TaskLifecycleBuggy` reports invariant violation |
| 7 | Each transition has ADR-0014 traceability comment | Manual review of .tla file comments |
| 8 | Bounds documented in spec header | Check TLA+ file header comment |

## Dependencies

- Java 11+ (for TLC)
- `docs/verification/tlaplus/tla2tools.jar` (already present from feature 012)
- No build system integration needed (single `java -cp` command)
