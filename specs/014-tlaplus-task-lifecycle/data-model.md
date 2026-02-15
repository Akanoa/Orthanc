# Data Model: TLA+ Task Lifecycle Verification

**Feature**: 014-tlaplus-task-lifecycle
**Date**: 2026-02-15

## TLA+ Constants (Model Parameters)

| Constant | Type | Bound | Description |
|----------|------|-------|-------------|
| `TASKS` | Set of model values | `{t1, t2}` | Set of task identifiers |
| `URUKS` | Set of model values | `{u1, u2, u3}` | Set of Uruk (worker) identifiers |
| `MAX_RETRIES` | Nat | `2` | Maximum redistribution attempts per task |

## TLA+ Variables (State Space)

| Variable | Type | Description | Source |
|----------|------|-------------|--------|
| `task_state` | `TASKS -> States` | Current state of each task | ADR-0014 state machine |
| `task_token` | `TASKS -> Nat` | Current valid fencing token per task | ADR-0014 fencing model |
| `task_retry` | `TASKS -> 0..MAX_RETRIES` | Current retry count per task | ADR-0014 redistribution |
| `task_owner` | `TASKS -> URUKS \cup {NONE}` | Currently assigned Uruk (or NONE) | ADR-0014 assignment |
| `uruk_token` | `URUKS -> Nat` | Token held by each Uruk (may be stale) | ADR-0014 split-brain |
| `uruk_task` | `URUKS -> TASKS \cup {NONE}` | Task each Uruk believes it owns | ADR-0014 assignment |
| `next_token` | `Nat` | Global monotonic counter for token generation | ADR-0014 BIGSERIAL |
| `checkpoints` | `TASKS -> Seq(Nat)` | Sequence of tokens that successfully persisted checkpoints | Write-exclusion verification |

## State Enumeration

```
States == {"pending", "assigned", "running", "waiting",
           "checkpointed", "completed", "failed", "cancelled"}

TerminalStates == {"completed", "cancelled"}

\* "failed" is conditionally terminal: terminal iff retry_count = MAX_RETRIES
EffectivelyTerminal(t) ==
    \/ task_state[t] \in TerminalStates
    \/ (task_state[t] = "failed" /\ task_retry[t] = MAX_RETRIES)
```

## Transition Map (ADR-0014 -> TLA+ Actions)

| ADR-0014 Transition | TLA+ Action | Guard | ADR-0014 Source |
|---------------------|-------------|-------|-----------------|
| pending -> assigned | `Assign(t, u)` | `task_state[t] = "pending"` | Row 1 |
| assigned -> running | `Start(t, u)` | `task_state[t] = "assigned" /\ task_owner[t] = u` | Row 2 |
| running -> waiting | `Suspend(t, u)` | `task_state[t] = "running" /\ task_owner[t] = u` | Row 3 |
| running -> checkpointed | `Checkpoint(t, u)` | `task_state[t] = "running" /\ task_owner[t] = u /\ uruk_token[u] = task_token[t]` | Row 4 |
| running -> failed | `FailRunning(t)` | `task_state[t] = "running"` | Row 5 |
| waiting -> running | `Signal(t, u)` | `task_state[t] = "waiting" /\ task_owner[t] = u` | Row 6 |
| waiting -> failed | `FailWaiting(t)` | `task_state[t] = "waiting"` | Row 7 |
| assigned -> failed | `FailAssigned(t)` | `task_state[t] = "assigned"` | Row 8 |
| checkpointed -> running | `Resume(t, u)` | `task_state[t] = "checkpointed" /\ task_owner[t] = u` | Row 9 |
| checkpointed -> completed | `Complete(t, u)` | `task_state[t] = "checkpointed" /\ task_owner[t] = u` | Row 10 |
| checkpointed -> failed | `FailCheckpointed(t)` | `task_state[t] = "checkpointed"` | Row 11 |
| failed -> assigned | `Redistribute(t, u)` | `task_state[t] = "failed" /\ task_retry[t] < MAX_RETRIES` | Row 12 |
| any non-terminal -> cancelled | `Cancel(t)` | `task_state[t] \notin TerminalStates /\ ~EffectivelyTerminal(t)` | Row 13 |

## Fencing Token Write-Exclusion Model

```
\* A stale Uruk attempts to persist a checkpoint.
\* The write succeeds ONLY if the Uruk's token matches the task's current token.
\* If stale, the write is silently rejected (no state change).
PersistCheckpoint(t, u) ==
    /\ task_state[t] = "running"
    /\ uruk_task[u] = t
    /\ IF uruk_token[u] = task_token[t]
       THEN \* Valid token: checkpoint succeeds
            /\ task_state' = [task_state EXCEPT ![t] = "checkpointed"]
            /\ checkpoints' = [checkpoints EXCEPT ![t] = Append(@, uruk_token[u])]
       ELSE \* Stale token: write rejected, no state change
            /\ UNCHANGED <<task_state, checkpoints>>
```

## Invariants

| Invariant | Formula | Property |
|-----------|---------|----------|
| `ValidStates` | `\A t \in TASKS : task_state[t] \in States` | Type safety |
| `WriteExclusion` | `\A t \in TASKS : \A i, j \in 1..Len(checkpoints[t]) : i /= j => checkpoints[t][i] /= checkpoints[t][j] \/ (monotonically ordered)` | No forked checkpoint chains |
| `FencingUniqueness` | `\A t \in TASKS : Cardinality({u \in URUKS : uruk_token[u] = task_token[t] /\ uruk_task[u] = t /\ task_token[t] > 0}) <= 1` | At most one Uruk holds the current valid token (note: stale tokens may exist) |
| `AllReachable` | Verified via TLC state space exploration | All 8 states appear in reachable states |

## Temporal Properties

| Property | Formula | Type |
|----------|---------|------|
| `Liveness` | `\A t \in TASKS : [](~EffectivelyTerminal(t) => <>EffectivelyTerminal(t))` | Liveness (under WF on progress actions) |
| `NoZombies` | `\A t \in TASKS : [](task_state[t] \in TerminalStates => [](task_state[t] \in TerminalStates))` | Safety: terminal states are absorbing |

## Entity Relationships

```
Task (1) ----owns----> (0..1) Uruk         [task_owner]
Task (1) ----has-----> (1)    FencingToken  [task_token]
Uruk (1) ----holds---> (0..1) FencingToken  [uruk_token, may be stale]
Task (1) ----logs----> (*)    Checkpoint    [checkpoints sequence]
```
