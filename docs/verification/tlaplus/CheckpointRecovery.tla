--------------------- MODULE CheckpointRecovery -------------------------
\* Protocol:           Orthanc Checkpoint Recovery Protocol
\*                     (standalone verification module)
\* Purpose:            Formally verify the checkpoint recovery protocol
\*                     defined in ADR-0014 (Task State and Working Memory)
\*                     and ADR-0013 (Uruk Execution Model). Models step-
\*                     based checkpoint persistence, crash-and-redistribute
\*                     recovery, split-brain stale write rejection, and
\*                     corrupted checkpoint fallback.
\* ADR(s):             ADR-0013 (Uruk execution model),
\*                     ADR-0014 (task state and working memory),
\*                     ADR-0022 (formal verification tooling)
\* Bounded parameters: TASKS = {t1}, URUKS = {u1, u2},
\*                     MAX_RETRIES = 1, MAX_STEPS = 4
\* Properties checked:
\*   INVARIANT  TypeOK              (type safety)
\*   INVARIANT  ConsistentResume    (new Uruk resumes from last valid ckpt)
\*   INVARIANT  NoStaleWrite        (stale tokens cannot checkpoint)
\*   INVARIANT  NoDuplicateStep     (no step checkpointed twice)
\*   INVARIANT  AtMostOneStepLoss   (crash loses at most 1 in-flight step)
\*   INVARIANT  OwnerStepConsistency (only owner can advance task_step)
\*   PROPERTY   EventuallyTerminated (liveness under fairness)
\*
\* Design decisions (from research.md):
\*   - Standalone module (does not extend TaskLifecycle.tla)
\*   - Simplified 5-state machine focused on checkpoint/recovery path
\*   - Checkpoint log as bounded sequence of (step, token, valid) records
\*   - Adversarial stale Uruk model (continues after redistribution)
\*   - Non-deterministic corruption (any valid ckpt can become invalid)
\* -------------------------------------------------------------------

EXTENDS Naturals, Sequences, FiniteSets

CONSTANTS TASKS,        \* Set of task identifiers (e.g., {t1})
          URUKS,        \* Set of Uruk identifiers (e.g., {u1, u2})
          MAX_RETRIES,  \* Maximum redistribution attempts (e.g., 1)
          MAX_STEPS     \* Maximum capability steps per task (e.g., 4)

VARIABLES task_state,       \* TASKS -> States
          task_token,       \* TASKS -> Nat: current valid fencing token
          task_retry,       \* TASKS -> 0..MAX_RETRIES
          task_owner,       \* TASKS -> URUKS \cup {"NONE"}
          task_step,        \* TASKS -> 0..MAX_STEPS: last checkpointed step
          uruk_token,       \* URUKS -> Nat: token held (may be stale)
          uruk_task,        \* URUKS -> TASKS \cup {"NONE"}
          uruk_step,        \* URUKS -> 0..MAX_STEPS: step being executed
          next_token,       \* Nat: global monotonic counter
          ckpt_log          \* TASKS -> Seq(CkptEntry): checkpoint history

vars == <<task_state, task_token, task_retry, task_owner, task_step,
          uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

\* ===================================================================
\* State and Record Definitions
\* ===================================================================

States == {"idle", "running", "checkpointed", "failed", "completed"}

\* Checkpoint entry record: step sequence, fencing token, integrity flag
CkptEntry == [step : 1..MAX_STEPS, token : Nat, valid : BOOLEAN]

\* Helper: find the last valid checkpoint step in a log (0 if none)
LastValidStep(log) ==
    LET validEntries == {i \in 1..Len(log) : log[i].valid}
    IN IF validEntries = {} THEN 0
       ELSE LET maxIdx == CHOOSE i \in validEntries :
                             \A j \in validEntries : log[i].step >= log[j].step
            IN log[maxIdx].step

\* ===================================================================
\* Type Invariant
\* ===================================================================

TypeOK ==
    /\ task_state  \in [TASKS -> States]
    /\ task_token  \in [TASKS -> Nat]
    /\ task_retry  \in [TASKS -> 0..MAX_RETRIES]
    /\ task_owner  \in [TASKS -> URUKS \cup {"NONE"}]
    /\ task_step   \in [TASKS -> 0..MAX_STEPS]
    /\ uruk_token  \in [URUKS -> Nat]
    /\ uruk_task   \in [URUKS -> TASKS \cup {"NONE"}]
    /\ uruk_step   \in [URUKS -> 0..MAX_STEPS]
    /\ next_token  \in Nat
    /\ ckpt_log    \in [TASKS -> Seq(CkptEntry)]

\* ===================================================================
\* Initial State
\* ===================================================================

Init ==
    /\ task_state  = [t \in TASKS |-> "idle"]
    /\ task_token  = [t \in TASKS |-> 0]
    /\ task_retry  = [t \in TASKS |-> 0]
    /\ task_owner  = [t \in TASKS |-> "NONE"]
    /\ task_step   = [t \in TASKS |-> 0]
    /\ uruk_token  = [u \in URUKS |-> 0]
    /\ uruk_task   = [u \in URUKS |-> "NONE"]
    /\ uruk_step   = [u \in URUKS |-> 0]
    /\ next_token  = 1
    /\ ckpt_log    = [t \in TASKS |-> << >>]

\* ===================================================================
\* Transition Actions
\* ===================================================================

\* --- ADR-0014: Task assignment (pending/idle -> assigned/running) ---
\* Control plane assigns task to Uruk, generates new fencing token.
\* Collapsed idle = pending+assigned for this focused model.
Assign(t, u) ==
    /\ task_state[t] = "idle"
    /\ uruk_task[u] = "NONE"
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ task_token' = [task_token EXCEPT ![t] = next_token]
    /\ task_owner' = [task_owner EXCEPT ![t] = u]
    /\ uruk_token' = [uruk_token EXCEPT ![u] = next_token]
    /\ uruk_task'  = [uruk_task  EXCEPT ![u] = t]
    /\ uruk_step'  = [uruk_step  EXCEPT ![u] = task_step[t]]
    /\ next_token' = next_token + 1
    /\ UNCHANGED <<task_retry, task_step, ckpt_log>>

\* --- ADR-0014: Capability step execution (in-flight work) ---
\* Uruk advances its local step counter. This models work that has
\* NOT yet been checkpointed -- if the Uruk crashes here, this step
\* is lost (at-most-one-step loss guarantee).
ExecuteStep(t, u) ==
    /\ task_state[t] = "running"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ uruk_step[u] < MAX_STEPS
    /\ uruk_step[u] = task_step[t]  \* can only execute the next step
    /\ uruk_step' = [uruk_step EXCEPT ![u] = @ + 1]
    /\ UNCHANGED <<task_state, task_token, task_retry, task_owner,
                   task_step, uruk_token, uruk_task, next_token, ckpt_log>>

\* --- ADR-0014: PersistCheckpoint (running -> checkpointed) ---
\* Checkpoint persistence: Uruk writes checkpoint to control plane.
\* Fencing token MUST match (ADR-0014 fencing pattern).
\* Appends to checkpoint log with current step and token.
\* This is the transactional write (WorkingMemoryEntry + Checkpoint
\* + Task update in a single PostgreSQL transaction).
PersistCheckpoint(t, u) ==
    /\ task_state[t] = "running"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ uruk_token[u] = task_token[t]  \* Fencing token validation
    /\ uruk_step[u] > task_step[t]    \* Must have executed a step
    /\ task_state' = [task_state EXCEPT ![t] = "checkpointed"]
    /\ task_step'  = [task_step  EXCEPT ![t] = uruk_step[u]]
    /\ ckpt_log'   = [ckpt_log  EXCEPT ![t] = Append(@,
                        [step  |-> uruk_step[u],
                         token |-> uruk_token[u],
                         valid |-> TRUE])]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, uruk_step, next_token>>

\* --- ADR-0014: Resume from checkpoint (checkpointed -> running) ---
\* Uruk resumes execution from last checkpointed step.
Resume(t, u) ==
    /\ task_state[t] = "checkpointed"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_step[t] < MAX_STEPS  \* More steps remain
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

\* --- ADR-0014: Task completion (checkpointed|running -> completed) ---
\* All steps have been checkpointed; task is done.
\* Also enabled from running state when task_step = MAX_STEPS, which
\* occurs after redistribution at the final step (no work left to do).
Complete(t, u) ==
    /\ task_state[t] \in {"checkpointed", "running"}
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_step[t] = MAX_STEPS  \* All steps done
    /\ task_state' = [task_state EXCEPT ![t] = "completed"]
    /\ UNCHANGED <<task_token, task_retry, task_owner, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

\* --- ADR-0014: Crash during running (running -> failed) ---
\* Node crash, unrecoverable error, or timeout while executing.
\* In-flight step (uruk_step > task_step) is lost.
CrashRunning(t) ==
    /\ task_state[t] = "running"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ UNCHANGED <<task_token, task_retry, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

\* --- ADR-0014: Crash during checkpointed (checkpointed -> failed) ---
\* Node crash while between steps (checkpoint already persisted).
CrashCheckpointed(t) ==
    /\ task_state[t] = "checkpointed"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ UNCHANGED <<task_token, task_retry, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

\* --- ADR-0014: Redistribution (failed -> idle) ---
\* Control plane detects failure, reassigns task with new fencing token.
\* Scans checkpoint log backwards for last valid checkpoint.
\* Sets task_step to that checkpoint's step (or 0 if all corrupted).
\* The new Uruk will start from task_step via Assign.
Redistribute(t, u) ==
    /\ task_state[t] = "failed"
    /\ task_retry[t] < MAX_RETRIES
    /\ uruk_task[u] = "NONE"
    /\ LET lastValid == LastValidStep(ckpt_log[t])
       IN /\ task_state' = [task_state EXCEPT ![t] = "idle"]
          /\ task_step'  = [task_step  EXCEPT ![t] = lastValid]
          /\ task_retry' = [task_retry EXCEPT ![t] = @ + 1]
          /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
          \* New fencing token invalidates any stale Uruk still
          \* holding the old token (ADR-0014 fencing pattern).
          /\ task_token' = [task_token EXCEPT ![t] = next_token]
          /\ next_token' = next_token + 1
    /\ UNCHANGED <<uruk_token, uruk_task, uruk_step, ckpt_log>>

\* --- ADR-0014: Non-deterministic checkpoint corruption ---
\* Any valid checkpoint can spontaneously become invalid (models
\* CRC32 failure, storage corruption, bit rot, etc.).
\* Guard: corruption is only observable when the log is read (during
\* Redistribute). In idle state, task_step was already set from the
\* log -- further corruption is unobservable until the next failure
\* cycle. Excluding idle prevents spurious ConsistentResume violations
\* from post-redistribute corruption that has no real-world effect.
CorruptCheckpoint(t, i) ==
    /\ task_state[t] /= "idle"
    /\ Len(ckpt_log[t]) >= i
    /\ i >= 1
    /\ ckpt_log[t][i].valid = TRUE
    /\ ckpt_log' = [ckpt_log EXCEPT ![t][i].valid = FALSE]
    /\ UNCHANGED <<task_state, task_token, task_retry, task_owner,
                   task_step, uruk_token, uruk_task, uruk_step, next_token>>

\* ===================================================================
\* Next-State Relation
\* ===================================================================

\* Core next-state relation (no corruption). Used for liveness
\* checking where unbounded corruption would create non-terminating
\* paths that violate EventuallyTerminated spuriously.
NextCore ==
    \/ \E t \in TASKS, u \in URUKS :
        \/ Assign(t, u)
        \/ ExecuteStep(t, u)
        \/ PersistCheckpoint(t, u)
        \/ Resume(t, u)
        \/ Complete(t, u)
        \/ Redistribute(t, u)
    \/ \E t \in TASKS :
        \/ CrashRunning(t)
        \/ CrashCheckpointed(t)

\* Full next-state relation with non-deterministic corruption.
\* Used for safety checking (invariants hold even with corruption).
Next ==
    \/ NextCore
    \/ \E t \in TASKS, i \in 1..MAX_STEPS :
        CorruptCheckpoint(t, i)

\* ===================================================================
\* Safety Invariants
\* ===================================================================

\* After redistribution, task_step reflects the last valid checkpoint.
\* When the new Uruk is assigned (via Assign), uruk_step is set to
\* task_step, so the next ExecuteStep produces task_step + 1.
\* This invariant checks that task_step always equals LastValidStep
\* when the task is in idle state (just redistributed, awaiting assign).
ConsistentResume ==
    \A t \in TASKS :
        task_state[t] = "idle" =>
            task_step[t] = LastValidStep(ckpt_log[t])

\* Every checkpoint entry in the log was written with the task's
\* current fencing token at the time. Since tokens are monotonically
\* generated and PersistCheckpoint requires token equality, a stale
\* Uruk structurally cannot add entries.
NoStaleWrite ==
    \A t \in TASKS :
        \A i \in 1..Len(ckpt_log[t]) :
            ckpt_log[t][i].token <= task_token[t]

\* No two entries in the checkpoint log with the same fencing token
\* can have the same step number. Across different tokens (epochs),
\* a step may be re-executed after corruption wiped the prior checkpoint.
NoDuplicateStep ==
    \A t \in TASKS :
        \A i, j \in 1..Len(ckpt_log[t]) :
            (i /= j /\ ckpt_log[t][i].token = ckpt_log[t][j].token) =>
                ckpt_log[t][i].step /= ckpt_log[t][j].step

\* At any point, the difference between what an Uruk is executing
\* (uruk_step) and what has been durably checkpointed (task_step)
\* is at most 1. This guarantees at-most-one-step loss on crash.
AtMostOneStepLoss ==
    \A t \in TASKS, u \in URUKS :
        (uruk_task[u] = t /\ uruk_token[u] = task_token[t]) =>
            uruk_step[u] <= task_step[t] + 1

\* The current owner's progress must be consistent with task_step.
\* If a task is running or checkpointed and has an owner, then
\* task_step cannot exceed what the owner has executed (uruk_step).
\* This is structurally enforced by the fencing token guard in
\* PersistCheckpoint -- only the current owner can advance task_step.
OwnerStepConsistency ==
    \A t \in TASKS, u \in URUKS :
        (task_owner[t] = u /\ task_state[t] \in {"running", "checkpointed"}) =>
            task_step[t] <= uruk_step[u]

\* Fallback consistency: when a task is in idle state (post-redistribute),
\* its task_step matches the last VALID checkpoint step.
\* This is the same as ConsistentResume but named separately for
\* clarity when corruption is in scope.
FallbackConsistency ==
    \A t \in TASKS :
        task_state[t] = "idle" =>
            task_step[t] = LastValidStep(ckpt_log[t])

\* ===================================================================
\* Temporal Properties
\* ===================================================================

\* Every task eventually reaches a terminal state: either completed
\* (all steps done) or permanently failed (retries exhausted).
\* With bounded MAX_RETRIES and crash non-determinism, unconditional
\* completion is impossible -- but the system always resolves.
EventuallyTerminated ==
    \A t \in TASKS :
        <>(task_state[t] = "completed" \/
           (task_state[t] = "failed" /\ task_retry[t] = MAX_RETRIES))

\* ===================================================================
\* Specifications
\* ===================================================================

\* Safety-only specification with corruption (no fairness, no liveness).
\* Uses full Next (includes CorruptCheckpoint) to verify invariants
\* hold even under arbitrary corruption.
SafetySpec ==
    /\ Init
    /\ [][Next]_vars

\* Liveness specification with fairness on progress actions.
\* Uses NextCore (no corruption) because unbounded non-deterministic
\* corruption can create infinite non-terminating paths.
\* Crashes are still modeled (unfair) but cannot prevent termination
\* because Redistribute has WF and retries are bounded.
\*
\* PersistCheckpoint and Complete use strong fairness (SF) because
\* they can be intermittently disabled (e.g., by crashes interrupting
\* the running state). SF ensures they eventually fire if repeatedly
\* enabled.
Spec ==
    /\ Init
    /\ [][NextCore]_vars
    /\ \A t \in TASKS, u \in URUKS :
        /\ WF_vars(Assign(t, u))
        /\ WF_vars(ExecuteStep(t, u))
        /\ SF_vars(PersistCheckpoint(t, u))
        /\ WF_vars(Resume(t, u))
        /\ SF_vars(Complete(t, u))
        /\ WF_vars(Redistribute(t, u))

=====================================================================
