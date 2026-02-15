# Quickstart: TLA+ Checkpoint Recovery Verification

**Feature**: 015-tlaplus-checkpoint-recovery
**Date**: 2026-02-15

## Implementation Order

### Phase 1: Core Specification (CheckpointRecovery.tla)

1. **Module header and constants** -- Define `TASKS`, `URUKS`, `MAX_RETRIES`, `MAX_STEPS`, state set, checkpoint entry record
2. **Variables and type invariant** -- Declare all 10 variables, write `TypeOK`
3. **Init predicate** -- All tasks `idle`, empty checkpoint logs, token counter at 1
4. **Assignment action** -- `Assign(t, u)`: idle -> running with new fencing token
5. **Step execution action** -- `ExecuteStep(t, u)`: advance uruk_step (in-flight work, no checkpoint)
6. **Checkpoint persistence action** -- `PersistCheckpoint(t, u)`: running -> checkpointed with fencing token guard, append to ckpt_log
7. **Resume and complete actions** -- `Resume(t, u)`: checkpointed -> running; `Complete(t, u)`: checkpointed -> completed
8. **Crash actions** -- `CrashRunning(t)`, `CrashCheckpointed(t)`: transition to failed, release Uruk
9. **Redistribute action** -- `Redistribute(t, u)`: failed -> idle with new token, scan ckpt_log for last valid checkpoint, set task_step accordingly
10. **Stale checkpoint attempt** -- Model stale Uruk attempting write (rejected by fencing token guard)
11. **Corruption action** -- `CorruptCheckpoint(t, i)`: non-deterministically invalidate a checkpoint entry
12. **Safety invariants** -- ConsistentResume, NoStaleWrite, NoDuplicateStep, FallbackConsistency
13. **Liveness property** -- EventuallyCompleted with fairness on progress actions
14. **Spec definitions** -- SafetySpec (no fairness), Spec (with WF/SF)

### Phase 2: TLC Configuration

15. **Liveness config** -- `CheckpointRecovery.cfg` with SPECIFICATION Spec (1t/2u/1r/4s)
16. **Safety config** -- `CheckpointRecovery_safety.cfg` with SPECIFICATION SafetySpec (larger bounds if tractable)

### Phase 3: Verification Run

17. **Run TLC liveness** -- Verify zero violations, note state count
18. **Run TLC safety** -- Verify zero violations at larger bounds
19. **Tune bounds** -- Reduce MAX_STEPS to 3 if temporal checking exceeds 60 seconds

### Phase 4: Mutation Test

20. **Create buggy variant** -- `CheckpointRecoveryBuggy.tla`: remove fencing token guard from PersistCheckpoint (allows stale writes)
21. **Create buggy config** -- `CheckpointRecoveryBuggy.cfg`
22. **Run TLC on buggy variant** -- Verify violation detected with counterexample

### Phase 5: CI Integration

23. **Update `.gitlab-ci.yml`** -- Add parallel jobs for CheckpointRecovery (liveness, safety, buggy)

### Phase 6: Validation

24. **Verify file locations** -- All files under `docs/verification/tlaplus/`
25. **Verify ADR traceability** -- Every action has ADR-0014 comment
26. **Run validation checklist** -- All items pass

## Validation Checklist

| # | Check | Command / Method |
|---|-------|-----------------|
| 1 | CheckpointRecovery.tla exists at `docs/verification/tlaplus/` | `ls docs/verification/tlaplus/CheckpointRecovery.tla` |
| 2 | CheckpointRecovery.cfg exists alongside | `ls docs/verification/tlaplus/CheckpointRecovery.cfg` |
| 3 | TLC passes with zero errors | `cd docs/verification/tlaplus && java -XX:+UseParallelGC -cp tla2tools.jar tlc2.TLC -deadlock -config CheckpointRecovery.cfg CheckpointRecovery` |
| 4 | ConsistentResume invariant holds | TLC reports no invariant violations |
| 5 | NoStaleWrite invariant holds | TLC reports no invariant violations |
| 6 | NoDuplicateStep invariant holds | TLC reports no invariant violations |
| 7 | FallbackConsistency invariant holds | TLC reports no invariant violations |
| 8 | Liveness property passes | TLC reports "No error found" for temporal properties |
| 9 | Buggy variant fails with counterexample | TLC reports violation on CheckpointRecoveryBuggy |
| 10 | Each transition has ADR-0014 traceability comment | Manual review of .tla file |
| 11 | CI pipeline jobs pass | GitLab pipeline green |

## Dependencies

- Java 21+ (for TLC)
- `docs/verification/tlaplus/tla2tools.jar` (already present)
- `.gitlab-ci.yml` (already exists with TaskLifecycle jobs)
