# Feature Specification: TLA+ Task Lifecycle Verification

**Feature Branch**: `014-tlaplus-task-lifecycle`
**Created**: 2026-02-15
**Status**: Clarified
**Input**: User description: "TLA+ task lifecycle verification"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Verify Task State Machine Safety (Priority: P1)

A protocol designer modifies the task lifecycle state machine (ADR-0014) and needs to verify that the change does not introduce invalid transitions, unreachable states, or terminal state violations. They run TLC (the TLA+ model checker) against the task lifecycle specification and receive a definitive pass/fail result covering all reachable states.

**Why this priority**: Safety properties are the primary reason for formal verification. A bug in the state machine (e.g., allowing a transition from `completed` back to `running`) could cause silent data corruption or task duplication in production. Exhaustive model checking eliminates this entire class of errors.

**Independent Test**: Can be fully tested by running TLC against the specification and verifying it reports zero violations for all safety properties. No implementation code is needed.

**Acceptance Scenarios**:

1. **Given** the TLA+ task lifecycle specification, **When** TLC model-checks all safety properties, **Then** it reports zero violations and terminates with "Model checking completed. No error found."
2. **Given** a deliberately introduced invalid transition (e.g., `completed` -> `running`), **When** TLC model-checks the mutated specification, **Then** it detects and reports the violation with a counterexample trace.
3. **Given** the specification, **When** TLC explores the state space, **Then** all 8 states (Pending, Assigned, Running, Waiting, Checkpointed, Completed, Failed, Cancelled) are reachable from the initial state.

---

### User Story 2 - Verify Task Liveness Properties (Priority: P2)

A protocol designer needs assurance that the task lifecycle does not deadlock -- that every task eventually reaches a terminal state (Completed, Failed, or Cancelled) under fairness assumptions. They run TLC with temporal properties and receive confirmation that no infinite non-terminal loops exist.

**Why this priority**: Liveness complements safety. A state machine that never violates transition rules but also never terminates is useless. Verifying liveness ensures tasks do not get stuck indefinitely in non-terminal states.

**Independent Test**: Can be fully tested by running TLC with liveness (temporal) properties enabled and verifying it reports no liveness violations.

**Acceptance Scenarios**:

1. **Given** the TLA+ specification with weak fairness on task transitions, **When** TLC checks the temporal property "every task eventually reaches a terminal state," **Then** it reports no violations.
2. **Given** a deliberately introduced deadlock (e.g., removing the `waiting` -> `failed` timeout transition), **When** TLC checks liveness, **Then** it detects and reports the liveness violation with a counterexample showing the stuck task.

---

### User Story 3 - Verify Fencing Token Safety (Priority: P2)

A protocol designer needs to verify that the fencing token mechanism prevents split-brain writes: at most one Uruk can successfully commit checkpoints for a given task at any point in time. The TLA+ specification models concurrent Uruks competing to write checkpoints and verifies that stale tokens are always rejected.

**Why this priority**: Split-brain writes are the most dangerous failure mode in the task lifecycle. If two Uruks both believe they own a task and both successfully write checkpoints, the task's state becomes corrupted and unrecoverable. This property must hold under all interleavings of concurrent operations.

**Independent Test**: Can be fully tested by running TLC on a model with multiple concurrent Uruks assigned to the same task (via redistribution) and verifying the mutual exclusion invariant holds across all reachable states.

**Acceptance Scenarios**:

1. **Given** a model with 3 Uruks and a task that is redistributed, **When** TLC checks the invariant "at most one Uruk can successfully persist a checkpoint per task," **Then** it reports no violations across all interleavings -- including the split-brain window where a stale Uruk still holds an old token.
2. **Given** the model, **When** a stale Uruk attempts to persist a checkpoint with an old fencing token, **Then** the write is rejected in every reachable state where the token has been superseded, preserving the checkpoint history as a clean temporal chain with no forks.

---

### User Story 4 - Use Verification as a Merge Gate (Priority: P3)

A contributor submits a merge request that modifies the task lifecycle protocol. The TLA+ specification must be updated in the same MR and TLC must pass before merge, per ADR-0022's mandatory verification policy.

**Why this priority**: Verification only provides value if it stays in sync with the protocol it models. Making TLC a merge gate ensures the specification is never stale.

**Independent Test**: Can be fully tested by verifying that the TLA+ specification and its TLC configuration file exist at the documented repository paths, and that TLC can be invoked with a single command that exits with code 0 on success.

**Acceptance Scenarios**:

1. **Given** the TLA+ specification at the documented repository path, **When** a contributor runs the verification command, **Then** TLC executes and terminates with exit code 0.
2. **Given** a modification to the task state machine that is not reflected in the TLA+ spec, **When** TLC runs against the stale specification, **Then** it either passes (if the change is de minimis) or the contributor is directed to update the spec.

### Edge Cases

- What if the state space is too large for exhaustive model checking? The specification must use bounded model checking with documented bounds (e.g., "verified for up to N concurrent tasks and M Uruks") and the bounds must be justified as sufficient to cover the combinatorial interactions of interest.
- What if a valid transition is missing from the TLA+ spec but exists in the ADR? The specification must be traceable to ADR-0014's transition table so that completeness can be reviewed.
- What happens when the ADR is amended? Per ADR-0022, the TLA+ specification must be updated in the same merge request as the ADR amendment, and TLC must pass.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The repository MUST contain a TLA+ specification that models the 8-state task lifecycle defined in ADR-0014, including all valid transitions, the initial state (Pending), and the three terminal states (Completed, Failed, Cancelled).
- **FR-002**: The TLA+ specification MUST verify that only valid transitions can occur (no transition exists between states that ADR-0014 does not define).
- **FR-003**: The TLA+ specification MUST verify that all 8 states are reachable from the initial state.
- **FR-004**: The TLA+ specification MUST verify that every non-cancelled task eventually reaches a terminal state under weak fairness on progress actions only (liveness). Progress actions are: `assigned->running`, `running->checkpointed`, `checkpointed->running`, `checkpointed->completed`, `waiting->running`. Failure and cancellation transitions are unfair (not guaranteed to occur).
- **FR-005**: The TLA+ specification MUST model the fencing token mechanism and verify that at most one Uruk can successfully persist a checkpoint for a given task at any point in time (write-exclusion mutual exclusion). The invariant applies to successful writes, not token holding -- during a split-brain window, a stale Uruk may hold an old token but its checkpoint writes MUST be rejected. This ensures the checkpoint history remains a clean temporal chain (no forks).
- **FR-006**: The TLA+ specification MUST model task redistribution (the `failed` -> `assigned` transition, guarded by retry_count < max_retries) and verify that the new fencing token supersedes the old one. The `failed` state is modeled as a single state with conditional terminality: when retry_count = max_retries, no outgoing transitions are enabled and `failed` is effectively terminal.
- **FR-007**: The TLA+ specification MUST model the cancellation transition from any non-terminal state to `cancelled`.
- **FR-008**: The TLA+ specification MUST include a TLC model configuration file that defines the state space bounds (number of concurrent tasks, number of Uruks, max retries) and can be run with a single command.
- **FR-009**: The TLA+ specification MUST be stored at `docs/verification/tlaplus/TaskLifecycle.tla` per ADR-0022's repository layout.
- **FR-010**: The TLC configuration file MUST be stored alongside the specification at `docs/verification/tlaplus/TaskLifecycle.cfg`.
- **FR-011**: The specification MUST include comments tracing each transition to its source in ADR-0014 for maintainability.
- **FR-012**: The verification MUST pass TLC with zero errors before being considered complete.

### Key Entities

- **Task**: The unit of work being modeled. Has a state (one of 8), a fencing token, a retry count, and a max retries limit.
- **Uruk**: The worker process assigned to execute a task. Holds a fencing token that may become stale upon redistribution.
- **Fencing Token**: A strictly monotonic identifier generated on each task assignment. Used to prevent split-brain writes.
- **State**: One of 8 values in the task lifecycle: Pending, Assigned, Running, Waiting, Checkpointed, Completed, Failed, Cancelled.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: TLC reports zero safety violations across the complete reachable state space for the task lifecycle model.
- **SC-002**: TLC reports zero liveness violations (no deadlocks, no infinite non-terminal loops) under weak fairness.
- **SC-003**: TLC confirms all 8 states are reachable from the initial state (Pending).
- **SC-004**: The fencing token write-exclusion invariant (at most one Uruk can successfully persist a checkpoint per task) holds across all reachable states in a model with 3 concurrent Uruks, including split-brain interleavings.
- **SC-005**: The TLA+ specification and TLC configuration can be verified with a single command that exits with code 0 on success and non-zero on failure.
- **SC-006**: A deliberately introduced invalid transition (mutation test) is detected by TLC within the same verification run.

## Security Considerations

This feature introduces no new attack surface. All deliverables are TLA+ specification files (design documentation) with no executable production code, endpoints, or credential handling. The fencing token model describes security-relevant behavior (split-brain prevention) but does not implement it.

## Verification Impact

This feature *creates* the first verified TLA+ specification for the task lifecycle protocol. No existing proofs are affected. Future amendments to ADR-0014's state machine transitions MUST update this specification per ADR-0022's verification update policy.

## Assumptions

- The task lifecycle state machine is exactly as defined in ADR-0014: 8 states, 12 named transitions plus cancellation modeled as a single guarded action (`state \notin {completed, failed, cancelled}`), 3 terminal states. Cancellation uses a single TLA+ action with guard `task_state[t] \notin {"completed", "cancelled"} /\ ~EffectivelyTerminal(t)` (Option B) rather than 5 explicit per-state transitions, per standard TLA+ idiom.
- TLC (the TLA+ model checker) is available via `docs/verification/tlaplus/tla2tools.jar` as set up in feature 012-tlaplus-verification-setup.
- Bounded model checking is acceptable. Initial bounds: **2 tasks, 3 Uruks, 2 max retries**. Justification: 2 tasks verify independence; 3 Uruks cover mutual exclusion with redistribution and split-brain (original + 2 reassignees); 2 retries exercise the `failed -> assigned` loop and terminal `failed`. These bounds can be increased in follow-up verification if needed.
- The fencing token model uses a simplified abstraction (monotonically increasing integers) rather than modeling the full PostgreSQL BIGSERIAL implementation.
- Working memory (append-only entries, CRC32 checksums) is out of scope for this specification. It may be added in a follow-up feature.
- Checkpoint recovery (the `checkpointed` -> `running` resume path after crash) is modeled in terms of state transitions but the full recovery protocol (reassembly of checkpoint state) is a separate verification target per ADR-0022.
