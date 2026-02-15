# Research: TLA+ Task Lifecycle Verification

**Feature**: 014-tlaplus-task-lifecycle
**Date**: 2026-02-15

## R-001: TLA+ State Machine Modeling Pattern

**Decision**: Model each task as a record in a function `tasks : TASKS -> [state, fencing_token, retry_count, assigned_uruk]`. Each Uruk is an element of the `URUKS` constant set. Transitions are TLA+ actions with guards on the current state.

**Rationale**: This is the standard TLA+ pattern for modeling multiple concurrent instances of a protocol. Using a function from task IDs to records allows TLC to explore interleavings across tasks and Uruks. The TokenRing sample uses a simpler single-variable approach, but the task lifecycle requires per-task state (state, token, retries) and per-Uruk state (held token, active task).

**Alternatives considered**:
- Single task variable (too simple -- can't model multi-task independence or Uruk contention)
- Separate variables per field (e.g., `task_state`, `task_token` as independent functions) -- workable but harder to maintain atomicity of state transitions. Records are cleaner.

## R-002: Fencing Token Representation

**Decision**: Model fencing tokens as a monotonically increasing `Nat` counter. A global `next_token` variable tracks the next token to issue. On each assignment, `next_token` is incremented and the new value assigned to the task. Each Uruk holds a local copy of the token it received at assignment time.

**Rationale**: This abstracts PostgreSQL `BIGSERIAL nextval()` to its essential property: strict monotonicity. The write-exclusion invariant checks that a checkpoint write succeeds only if the Uruk's held token equals the task's current token. Stale tokens (lower than current) are rejected.

**Alternatives considered**:
- Model tokens as opaque identifiers with a partial order -- unnecessarily complex, monotonic Nat is simpler and equivalent.
- Skip token modeling entirely and just track "current owner" -- loses the ability to model the split-brain window where a stale Uruk attempts a write.

## R-003: Split-Brain Window Modeling

**Decision**: Model the split-brain scenario explicitly. When a task is redistributed (`failed -> assigned`), the old Uruk retains its stale token in a `uruk_token` function. A `PersistCheckpoint` action is enabled for any Uruk that believes it owns a task, but the action's effect depends on token validation: if the token matches, the checkpoint is recorded; if stale, the write is rejected (no state change to the checkpoint log).

**Rationale**: This is the core safety property. The model must allow the stale Uruk to *attempt* a write so that TLC can verify the fencing mechanism rejects it in all interleavings. If we simply prevent the stale Uruk from acting, we'd be assuming correctness rather than proving it.

**Alternatives considered**:
- Model `RevokeAssignment` as an instantaneous action that removes the old Uruk's token before it can act -- this hides the interesting race condition. The real system has a window where revocation hasn't reached the old Uruk.

## R-004: Liveness Specification Pattern

**Decision**: Use weak fairness (`WF_vars(Action)`) on progress actions only. The liveness property is expressed as a temporal formula: `\A t \in TASKS : [](task_state[t] \notin {"completed", "cancelled"} => <>(task_state[t] \in {"completed", "failed_terminal", "cancelled"}))` where `failed_terminal` means `state = "failed" /\ retry_count = max_retries`.

**Rationale**: Progress actions (assign, start, checkpoint, resume, complete, signal) represent the system making forward progress. Failure and cancellation are environmental events that may or may not occur. Weak fairness on progress actions means: "if the system *can* make progress, it eventually *will*." This is the standard liveness assumption for protocol verification.

**Alternatives considered**:
- Strong fairness -- too strong, would require actions to fire even if only intermittently enabled.
- No fairness -- liveness is trivially violated (stuttering), useless.
- Fairness on all actions including failure -- forces every task to fail, contradicting the property we want to prove.

## R-005: Mutation Test Design

**Decision**: The buggy variant (`TaskLifecycleBuggy.tla`) introduces a single invalid transition: `completed -> running`. This is the most dangerous class of bug (a terminal state becoming non-terminal) and is easy to understand. The buggy spec is a copy of the correct spec with one additional action enabled.

**Rationale**: Following the TokenRingBuggy pattern, the mutation test should introduce exactly one defect that TLC can detect with a clear counterexample trace. `completed -> running` violates the terminal state invariant and is the most intuitive "this should never happen" scenario. TLC will produce a trace showing the exact sequence of states leading to the violation.

**Alternatives considered**:
- Remove a valid transition (e.g., delete `waiting -> running`) -- this would cause a liveness violation, not a safety violation. Harder to interpret the counterexample.
- Add a duplicate fencing token (two Uruks get the same token) -- more complex to introduce and would test the fencing invariant rather than the state machine. Could be a second mutation test in a follow-up.
