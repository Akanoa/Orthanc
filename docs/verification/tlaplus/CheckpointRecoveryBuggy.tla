--------------------- MODULE CheckpointRecoveryBuggy ---------------------
\* MUTATION TEST: Intentionally buggy checkpoint recovery protocol.
\*
\* Defect:  The fencing token guard in PersistCheckpoint has been
\*          REMOVED. This allows a stale Uruk (holding an old token
\*          after redistribution) to write checkpoints, corrupting
\*          the task's progress.
\*
\* Expected: TLC detects a NoStaleWrite violation (or other invariant
\*           violation caused by stale writes). If TLC exits 0, the
\*           mutation test has FAILED and our properties are too weak.
\*
\* ADR(s):  ADR-0013, ADR-0014, ADR-0022
\* -------------------------------------------------------------------

EXTENDS Naturals, Sequences, FiniteSets

CONSTANTS TASKS, URUKS, MAX_RETRIES, MAX_STEPS

VARIABLES task_state, task_token, task_retry, task_owner, task_step,
          uruk_token, uruk_task, uruk_step, next_token, ckpt_log

vars == <<task_state, task_token, task_retry, task_owner, task_step,
          uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

States == {"idle", "running", "checkpointed", "failed", "completed"}

CkptEntry == [step : 1..MAX_STEPS, token : Nat, valid : BOOLEAN]

LastValidStep(log) ==
    LET validEntries == {i \in 1..Len(log) : log[i].valid}
    IN IF validEntries = {} THEN 0
       ELSE LET maxIdx == CHOOSE i \in validEntries :
                             \A j \in validEntries : log[i].step >= log[j].step
            IN log[maxIdx].step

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

ExecuteStep(t, u) ==
    /\ task_state[t] = "running"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ uruk_step[u] < MAX_STEPS
    /\ uruk_step[u] = task_step[t]
    /\ uruk_step' = [uruk_step EXCEPT ![u] = @ + 1]
    /\ UNCHANGED <<task_state, task_token, task_retry, task_owner,
                   task_step, uruk_token, uruk_task, next_token, ckpt_log>>

\* !! BUGGY: Fencing token guard AND ownership check REMOVED !!
\* Original guards:
\*   uruk_token[u] = task_token[t]  (fencing token validation)
\*   task_owner[t] = u              (ownership check)
\* This models a split-brain race where a stale Uruk's checkpoint
\* write arrives at the control plane before ownership revocation
\* is processed, AND without fencing token validation to reject it.
PersistCheckpoint(t, u) ==
    /\ task_state[t] = "running"
    \* /\ task_owner[t] = u            \* <<< REMOVED: ownership check
    /\ uruk_task[u] = t
    \* /\ uruk_token[u] = task_token[t]  \* <<< REMOVED: fencing token guard
    /\ uruk_step[u] > task_step[t]
    /\ task_state' = [task_state EXCEPT ![t] = "checkpointed"]
    /\ task_step'  = [task_step  EXCEPT ![t] = uruk_step[u]]
    /\ ckpt_log'   = [ckpt_log  EXCEPT ![t] = Append(@,
                        [step  |-> uruk_step[u],
                         token |-> uruk_token[u],
                         valid |-> TRUE])]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, uruk_step, next_token>>

Resume(t, u) ==
    /\ task_state[t] = "checkpointed"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_step[t] < MAX_STEPS
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

Complete(t, u) ==
    /\ task_state[t] \in {"checkpointed", "running"}
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_step[t] = MAX_STEPS
    /\ task_state' = [task_state EXCEPT ![t] = "completed"]
    /\ UNCHANGED <<task_token, task_retry, task_owner, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

CrashRunning(t) ==
    /\ task_state[t] = "running"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ UNCHANGED <<task_token, task_retry, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

CrashCheckpointed(t) ==
    /\ task_state[t] = "checkpointed"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ UNCHANGED <<task_token, task_retry, task_step,
                   uruk_token, uruk_task, uruk_step, next_token, ckpt_log>>

Redistribute(t, u) ==
    /\ task_state[t] = "failed"
    /\ task_retry[t] < MAX_RETRIES
    /\ uruk_task[u] = "NONE"
    /\ LET lastValid == LastValidStep(ckpt_log[t])
       IN /\ task_state' = [task_state EXCEPT ![t] = "idle"]
          /\ task_step'  = [task_step  EXCEPT ![t] = lastValid]
          /\ task_retry' = [task_retry EXCEPT ![t] = @ + 1]
          /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
          /\ task_token' = [task_token EXCEPT ![t] = next_token]
          /\ next_token' = next_token + 1
    /\ UNCHANGED <<uruk_token, uruk_task, uruk_step, ckpt_log>>

\* No corruption in buggy variant -- keep model simple to isolate
\* the fencing token defect.

Next ==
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

\* --- Safety Invariants (same as correct spec) ---

ConsistentResume ==
    \A t \in TASKS :
        task_state[t] = "idle" =>
            task_step[t] = LastValidStep(ckpt_log[t])

NoStaleWrite ==
    \A t \in TASKS :
        \A i \in 1..Len(ckpt_log[t]) :
            ckpt_log[t][i].token <= task_token[t]

NoDuplicateStep ==
    \A t \in TASKS :
        \A i, j \in 1..Len(ckpt_log[t]) :
            (i /= j /\ ckpt_log[t][i].token = ckpt_log[t][j].token) =>
                ckpt_log[t][i].step /= ckpt_log[t][j].step

AtMostOneStepLoss ==
    \A t \in TASKS, u \in URUKS :
        (uruk_task[u] = t /\ uruk_token[u] = task_token[t]) =>
            uruk_step[u] <= task_step[t] + 1

\* The current owner's progress must be consistent with task_step.
\* If a task is running or checkpointed and has an owner, then
\* task_step cannot exceed what the owner has executed (uruk_step).
\* Violated when a stale Uruk writes a checkpoint that advances
\* task_step beyond the current owner's execution progress.
OwnerStepConsistency ==
    \A t \in TASKS, u \in URUKS :
        (task_owner[t] = u /\ task_state[t] \in {"running", "checkpointed"}) =>
            task_step[t] <= uruk_step[u]

SafetySpec ==
    /\ Init
    /\ [][Next]_vars

=====================================================================
