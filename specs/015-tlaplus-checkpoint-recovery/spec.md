# Feature Specification: TLA+ Checkpoint Recovery Verification

**Feature Branch**: `015-tlaplus-checkpoint-recovery`
**Created**: 2026-02-15
**Status**: Clarified
**Input**: User description: "Implement TLA+ Checkpoint recovery verification"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Verify Consistent Resume After Crash (Priority: P1)

A contributor modifying the checkpoint recovery protocol (ADR-0014) needs confidence that a task which crashes mid-execution and is redistributed to a new Uruk will resume from a consistent checkpoint. The TLA+ specification models the full recovery flow: crash detection, redistribution with new fencing token, checkpoint state delivery, and resumed execution. The TLC model checker exhaustively verifies that every interleaving of crash and recovery preserves at-most-one-step loss and produces no duplicate execution of completed steps.

**Why this priority**: This is the core safety property of checkpoint recovery. Without it, redistributed tasks can produce corrupted or duplicated results.

**Independent Test**: Run `java -cp tla2tools.jar tlc2.TLC -deadlock -config CheckpointRecovery.cfg CheckpointRecovery` -- TLC reports zero violations for the ConsistentResume invariant.

**Acceptance Scenarios**:

1. **Given** an Uruk crashes after checkpointing step N, **When** the task is redistributed to a new Uruk, **Then** the new Uruk's first step is N+1 (no re-execution of step N).
2. **Given** an Uruk crashes during step N (before checkpointing), **When** the task is redistributed, **Then** the new Uruk resumes from step N (at-most-one-step loss).
3. **Given** two concurrent redistribution attempts for the same task, **When** both new Uruks attempt to checkpoint, **Then** at most one succeeds (fencing token mutual exclusion).

---

### User Story 2 - Verify Stale Uruk Write Rejection (Priority: P1)

A contributor needs assurance that a stale Uruk (one whose fencing token has been superseded by redistribution) cannot corrupt checkpoint state. The specification models the split-brain scenario where a partitioned Uruk continues executing after its task has been reassigned, and verifies that all checkpoint writes from the stale Uruk are rejected.

**Why this priority**: Split-brain write corruption is the most dangerous failure mode in a distributed checkpoint system. This is co-priority P1 with consistent resume.

**Independent Test**: TLC reports zero violations for the NoStaleWrite invariant across all interleavings including partition-heal scenarios.

**Acceptance Scenarios**:

1. **Given** a task has been redistributed with a new fencing token, **When** the old Uruk attempts to persist a checkpoint, **Then** the write is rejected (token mismatch).
2. **Given** a network partition heals and both old and new Uruks are active, **When** both attempt concurrent checkpoints, **Then** only the Uruk with the current token succeeds.

---

### User Story 3 - Verify Checkpoint Integrity Fallback (Priority: P2)

A contributor needs verification that the corrupted checkpoint fallback protocol is safe: when the last checkpoint fails integrity validation during recovery assembly, the system falls back to the previous valid checkpoint without data loss or inconsistency.

**Why this priority**: Corruption is rarer than crashes but the fallback must be formally correct to avoid cascading failures.

**Independent Test**: TLC reports zero violations for the FallbackConsistency invariant when the model includes a non-deterministic corruption action.

**Acceptance Scenarios**:

1. **Given** the last checkpoint is corrupted, **When** the control plane assembles resume state, **Then** it delivers the previous valid checkpoint and the step sequence is consistent.
2. **Given** multiple consecutive checkpoints are corrupted, **When** the control plane falls back, **Then** it finds the most recent valid checkpoint (or reports unrecoverable if none exists).

---

### User Story 4 - Mutation Test for Recovery Bugs (Priority: P3)

A contributor needs a buggy variant of the specification that demonstrates TLC's ability to detect a recovery protocol violation. This serves as a regression gate: if TLC passes the buggy variant, the properties are too weak.

**Why this priority**: Validates that the verification properties are strong enough to catch real bugs.

**Independent Test**: Run TLC on the buggy variant -- it must exit with a non-zero code and produce a counterexample trace.

**Acceptance Scenarios**:

1. **Given** a buggy spec that allows a stale Uruk to checkpoint after redistribution, **When** TLC runs, **Then** it reports a NoStaleWrite violation with a counterexample showing the stale write.

---

### Edge Cases

- What happens when a task crashes immediately after assignment (before any step executes)? Recovery should resume from step 0 with no checkpoint state.
- What happens when the only available Uruk for redistribution is the same Uruk that crashed? It gets a new fencing token; its old token is permanently invalidated.
- What happens when a task reaches max retries with all checkpoints corrupted? It enters the terminal failed state with no further redistribution.
- What happens when redistribution occurs during the checkpointed state (between steps)? No in-progress work is lost; the new Uruk resumes from the last checkpoint.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The specification MUST model step-based checkpoint persistence with monotonically increasing step sequence numbers (one checkpoint per completed capability step).
- **FR-002**: The specification MUST model the full redistribution recovery flow: crash detection, new fencing token generation, checkpoint state assembly, and resumed execution from the last valid step.
- **FR-003**: The specification MUST model split-brain scenarios where a stale Uruk continues executing steps and attempts checkpoint writes after its token has been superseded (adversarial model -- no immediate halt on redistribution).
- **FR-004**: The specification MUST model checkpoint integrity validation with fallback to the previous valid checkpoint when corruption is detected.
- **FR-005**: The specification MUST verify a ConsistentResume property: after redistribution, the new Uruk's first step equals the last successfully checkpointed step plus one.
- **FR-006**: The specification MUST verify a NoStaleWrite invariant: no checkpoint write succeeds with a fencing token that does not match the task's current token.
- **FR-007**: The specification MUST verify a NoDuplicateStep invariant: no step sequence number is checkpointed more than once for the same task (no re-execution of completed steps).
- **FR-008**: The specification MUST verify an AtMostOneStepLoss property: the difference between the last checkpointed step and the step the Uruk was executing at crash time is at most 1.
- **FR-009**: The specification MUST include a buggy variant with an intentional defect (stale write allowed) and verify that TLC detects the violation.
- **FR-010**: The specification MUST be runnable as a single command with exit code 0 for the correct variant and non-zero for the buggy variant.
- **FR-011**: Every transition action in the specification MUST include a traceability comment referencing the corresponding ADR-0014 protocol step.
- **FR-012**: The specification MUST integrate into the existing CI pipeline (`.gitlab-ci.yml`) as additional parallel TLC jobs.

### Key Entities

- **Task**: A unit of work with a state, fencing token, step sequence counter, and checkpoint log.
- **Uruk**: A worker process that executes task steps and persists checkpoints. Holds a fencing token that may become stale after redistribution.
- **Checkpoint**: A durable record of a completed step, identified by task ID, step sequence, and fencing token. Subject to integrity validation.
- **Fencing Token**: A monotonically increasing integer generated on each (re)assignment. The authority credential for all checkpoint writes.
- **Step Sequence**: A per-task monotonically increasing counter tracking which capability step has been completed and checkpointed.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: TLC reports zero violations for all safety invariants (ConsistentResume, NoStaleWrite, NoDuplicateStep) across the full state space at verification bounds.
- **SC-002**: TLC reports zero violations for the AtMostOneStepLoss property under fairness.
- **SC-003**: TLC reports zero violations for the FallbackConsistency invariant when checkpoint corruption is modeled.
- **SC-004**: The buggy variant produces a counterexample trace showing a stale checkpoint write (TLC exit code non-zero).
- **SC-005**: The correct specification is runnable via a single command (`java -cp tla2tools.jar tlc2.TLC -deadlock -config CheckpointRecovery.cfg CheckpointRecovery`) that exits with code 0.
- **SC-006**: CI pipeline jobs for CheckpointRecovery pass in the GitLab pipeline alongside existing TaskLifecycle jobs.

## Clarifications

### Session 2026-02-15

- Q: Should the specification be a standalone TLA+ module or extend TaskLifecycle.tla? → A: Standalone module (`CheckpointRecovery.tla`) with its own state machine focused on checkpoint/recovery. Avoids bloating the already-verified TaskLifecycle spec.
- Q: What bound for MAX_STEPS (capability steps per task)? → A: MAX_STEPS = 4 (exercises full recovery cycle and corruption fallback with 3 checkpoints; reducible if state space proves too large).
- Q: After redistribution, does the stale Uruk continue executing or halt immediately? → A: Stale Uruk continues executing steps and attempts checkpoint writes (rejected by fencing token). Most adversarial model -- covers the split-brain window before revocation arrives.

## Assumptions

- The task lifecycle state machine (8 states, 13 transitions) is already verified in `TaskLifecycle.tla` (feature 014). This specification focuses on the checkpoint recovery protocol that operates within and extends that state machine.
- TLC is available via `docs/verification/tlaplus/tla2tools.jar` and the CI pipeline (`.gitlab-ci.yml`) already exists with TLA+ verification jobs.
- Bounded model checking is acceptable. Bounds: 1 task, 2 Uruks, 1 retry, MAX_STEPS = 4. The step bound may be reduced to 3 if state space proves too large for temporal checking. A separate safety-only config at larger bounds (2 tasks, 3 Uruks) may be added if tractable.
- The fencing token model uses simplified monotonically increasing integers (same abstraction as TaskLifecycle.tla).
- Checkpoint corruption is modeled as a non-deterministic action (any checkpoint can spontaneously become invalid) rather than modeling the specific CRC32 mechanism.
- Working memory entries are out of scope -- only the checkpoint record (step sequence + fencing token + validity) is modeled.
- The specification is a standalone module (`CheckpointRecovery.tla`) with its own state machine. It does not extend or import from `TaskLifecycle.tla`, but reuses the same modeling patterns (fencing tokens, task states).
