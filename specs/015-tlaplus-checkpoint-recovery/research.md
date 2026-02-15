# Research: TLA+ Checkpoint Recovery Verification

**Feature**: 015-tlaplus-checkpoint-recovery
**Date**: 2026-02-15

## Decision 1: Standalone vs. Extension

**Decision**: Standalone module (`CheckpointRecovery.tla`).

**Rationale**: The checkpoint recovery protocol requires modeling step sequences, checkpoint logs, and corruption -- variables not present in `TaskLifecycle.tla`. Adding them to the existing spec would: (a) increase state space for all existing properties, requiring re-verification, (b) couple the two verification concerns, making maintenance harder. A standalone module reuses the same modeling patterns (fencing tokens, task states, Uruk ownership) but is independently verifiable.

**Alternatives considered**:
- Extend `TaskLifecycle.tla`: Rejected -- state space explosion from additional variables would slow existing liveness checking. Violates Principle I (incremental complexity).
- Import shared definitions via INSTANCE: Rejected -- TLA+ INSTANCE adds complexity for minimal benefit when the shared patterns are simple (fencing token generation, state enums). Copy-and-adapt is cleaner for a self-contained verification artifact.

## Decision 2: State Machine Scope

**Decision**: Model a simplified lifecycle focused on the checkpoint/recovery path: `idle -> running -> checkpointed -> running -> ... -> completed` with crash at any point and redistribute/resume. Exclude states not relevant to checkpoint recovery (waiting, cancelled).

**Rationale**: The full 8-state lifecycle is already verified in `TaskLifecycle.tla`. This spec zooms in on the checkpoint-recovery protocol: the interactions between step execution, checkpoint persistence, crash, redistribution, resume, and split-brain writes. Including waiting/cancelled would add state space without exercising any new checkpoint recovery logic.

**Alternatives considered**:
- Full 8-state machine: Rejected -- redundant with TaskLifecycle.tla, larger state space with no additional coverage of checkpoint recovery properties.
- Only crash-and-resume (no running/checkpointing): Rejected -- too abstract, misses the fencing token validation at checkpoint time.

## Decision 3: Checkpoint Log Representation

**Decision**: Per-task sequence of `(step_seq, token, valid)` tuples bounded by MAX_STEPS. The `valid` flag models integrity (CRC32 pass/fail) as a boolean.

**Rationale**: The checkpoint log must track which steps have been checkpointed, with which token, and whether each checkpoint is intact. A sequence of tuples is the natural TLA+ representation. The `valid` flag abstracts CRC32 integrity into a boolean that non-deterministic corruption can flip. Bounding by MAX_STEPS keeps the state space finite.

**Alternatives considered**:
- Single `last_ckpt_step` integer (as in TaskLifecycle.tla): Rejected -- too coarse for corruption fallback (need to find the most recent *valid* checkpoint, which requires the log).
- Unbounded sequence: Rejected -- infinite state space.
- Map from step_seq to record: Equivalent to bounded sequence for our bounds; sequence is simpler in TLA+.

## Decision 4: Stale Uruk Modeling

**Decision**: After redistribution, the stale Uruk remains active and can attempt step execution and checkpoint writes. Writes are rejected by fencing token mismatch (the Checkpoint action's guard).

**Rationale**: This is the most adversarial model, matching the real-world split-brain window before the `RevokeAssignment` RPC arrives. If safety properties hold under this model, they hold under any less adversarial model (immediate halt, delayed halt). Per clarification decision A3.

**Alternatives considered**:
- Immediate halt on redistribution: Rejected -- too optimistic, doesn't exercise the split-brain write rejection path.

## Decision 5: Corruption Modeling

**Decision**: Non-deterministic corruption action: at any time, any valid checkpoint in the log can be marked invalid. The control plane's resume-assembly action scans backwards through the log to find the most recent valid checkpoint.

**Rationale**: Modeling corruption as non-deterministic (rather than tied to specific failure modes) is standard TLA+ practice -- it covers all possible corruption scenarios without enumerating specific causes. The fallback scan is the key behavior to verify.

**Alternatives considered**:
- No corruption modeling (defer to separate spec): Rejected -- corruption fallback is explicitly in scope (US3, FR-004).
- Corruption only on the last checkpoint: Rejected -- multi-checkpoint corruption is the harder case and worth exercising with MAX_STEPS = 4.
