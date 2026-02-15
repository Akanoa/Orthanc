# Data Model: TLA+ Checkpoint Recovery Verification

**Feature**: 015-tlaplus-checkpoint-recovery
**Date**: 2026-02-15

## TLA+ Constants

| Constant | Type | Description | Bounds |
|----------|------|-------------|--------|
| `TASKS` | Set of identifiers | Task identifiers | `{t1}` (liveness), `{t1, t2}` (safety if tractable) |
| `URUKS` | Set of identifiers | Uruk worker identifiers | `{u1, u2}` |
| `MAX_RETRIES` | Nat | Maximum redistribution attempts | `1` |
| `MAX_STEPS` | Nat | Maximum capability steps per task | `4` (reducible to 3) |

## TLA+ Variables

### Task Variables

| Variable | Type | Description |
|----------|------|-------------|
| `task_state` | `[TASKS -> States]` | Current state: `"idle"`, `"running"`, `"checkpointed"`, `"failed"`, `"completed"` |
| `task_token` | `[TASKS -> Nat]` | Current valid fencing token per task |
| `task_retry` | `[TASKS -> 0..MAX_RETRIES]` | Redistribution retry count |
| `task_owner` | `[TASKS -> URUKS \cup {"NONE"}]` | Currently assigned Uruk |
| `task_step` | `[TASKS -> 0..MAX_STEPS]` | Last successfully checkpointed step sequence |

### Uruk Variables

| Variable | Type | Description |
|----------|------|-------------|
| `uruk_token` | `[URUKS -> Nat]` | Fencing token held by each Uruk (may be stale) |
| `uruk_task` | `[URUKS -> TASKS \cup {"NONE"}]` | Task each Uruk believes it owns |
| `uruk_step` | `[URUKS -> 0..MAX_STEPS]` | Step the Uruk is currently executing (0 = not started) |

### Global Variables

| Variable | Type | Description |
|----------|------|-------------|
| `next_token` | `Nat` | Global monotonic counter for token generation |
| `ckpt_log` | `[TASKS -> Seq(CkptEntry)]` | Per-task checkpoint log (bounded by MAX_STEPS) |

### Checkpoint Entry Record

| Field | Type | Description |
|-------|------|-------------|
| `step` | `1..MAX_STEPS` | Step sequence number |
| `token` | `Nat` | Fencing token at time of checkpoint |
| `valid` | `BOOLEAN` | Integrity status (TRUE = intact, FALSE = corrupted) |

## State Definitions

```
States == {"idle", "running", "checkpointed", "failed", "completed"}
```

Simplified from the full 8-state TaskLifecycle. Excluded states:
- `pending` / `assigned`: collapsed into `idle` (assignment is modeled as a single Assign action)
- `waiting`: not relevant to checkpoint recovery
- `cancelled`: not relevant to checkpoint recovery

## Transition Map

| # | From | To | Action | Key Guard |
|---|------|----|--------|-----------|
| 1 | idle | running | `Assign(t, u)` | `uruk_task[u] = "NONE"` |
| 2 | running | running | `ExecuteStep(t, u)` | `uruk_step[u] < MAX_STEPS`, owner match |
| 3 | running | checkpointed | `PersistCheckpoint(t, u)` | `uruk_token[u] = task_token[t]`, step executed |
| 4 | checkpointed | running | `Resume(t, u)` | Owner match, `task_step[t] < MAX_STEPS` |
| 5 | checkpointed | completed | `Complete(t, u)` | Owner match, `task_step[t] = MAX_STEPS` |
| 6 | running | failed | `CrashRunning(t)` | Unconditional (models any crash) |
| 7 | checkpointed | failed | `CrashCheckpointed(t)` | Unconditional |
| 8 | failed | idle | `Redistribute(t, u)` | `task_retry[t] < MAX_RETRIES`, new token |
| 9 | * | * | `CorruptCheckpoint(t, i)` | `ckpt_log[t][i].valid = TRUE` |
| 10 | failed | failed | `StaleCheckpoint(t, u)` | `uruk_token[u] /= task_token[t]` (rejected, no state change) |

### Notable design choices

- **ExecuteStep** advances `uruk_step[u]` but does NOT persist a checkpoint. This models the in-flight work window.
- **PersistCheckpoint** appends to `ckpt_log[t]`, advances `task_step[t]`, and transitions to `checkpointed`. This is the atomic transactional write (ADR-0014).
- **StaleCheckpoint** models the stale Uruk attempting a write -- the fencing token guard rejects it. This is a no-op transition that exists to prove the guard works.
- **CorruptCheckpoint** non-deterministically marks a valid checkpoint as corrupted. Always enabled when valid checkpoints exist.
- **Redistribute** assembles resume state by scanning `ckpt_log` backwards for the most recent valid entry and setting `task_step` accordingly.

## Invariants and Properties

| Name | Type | Formula (informal) |
|------|------|---------------------|
| `TypeOK` | Invariant | All variables within declared types |
| `ConsistentResume` | Invariant | After redistribute, `uruk_step[new_u]` starts at `task_step[t] + 1` (or 1 if no valid checkpoint) |
| `NoStaleWrite` | Invariant | Every entry in `ckpt_log[t]` has `token = task_token[t]` at time of write |
| `NoDuplicateStep` | Invariant | All step sequences in `ckpt_log[t]` are unique |
| `FallbackConsistency` | Invariant | After redistribute with corruption, `task_step[t]` equals the step of the most recent valid checkpoint (or 0 if none) |
| `EventuallyCompleted` | Temporal | Under fairness, every task eventually reaches `completed` |
