---------------------- MODULE TaskLifecycleBuggy ------------------------
\* Protocol:           Orthanc Task Lifecycle State Machine
\*                     (BUGGY version -- intentional defect)
\* Purpose:            Demonstrates how TLC detects a safety invariant
\*                     violation. This specification contains a deliberate
\*                     bug: a completed task can transition back to
\*                     running, violating the terminal state invariant.
\* ADR(s):             ADR-0014 (task state and working memory),
\*                     ADR-0022 (formal verification tooling)
\* Bounded parameters: TASKS = {t1}, URUKS = {u1, u2},
\*                     MAX_RETRIES = 1
\* Properties checked:
\*   PROPERTY   NoZombies (terminal states absorbing -- EXPECTED TO FAIL)
\*
\* The bug:
\*   In the correct version (TaskLifecycle.tla), completed is a terminal
\*   state with no outgoing transitions. In this buggy version, a
\*   completed task can "reanimate" back to running. TLC will find this
\*   violation and produce a counterexample trace showing the exact
\*   step where it happens.
\*
\* Learning point:
\*   This is analogous to a production bug where a completed task is
\*   accidentally reassigned or restarted, causing duplicate execution
\*   and corrupted results.
\* -------------------------------------------------------------------

EXTENDS Naturals, FiniteSets

CONSTANTS TASKS,       \* Set of task identifiers
          URUKS,       \* Set of Uruk identifiers
          MAX_RETRIES  \* Maximum redistribution attempts

VARIABLES task_state,
          task_token,
          task_retry,
          task_owner,
          uruk_token,
          uruk_task,
          next_token,
          last_ckpt_token

vars == <<task_state, task_token, task_retry, task_owner,
          uruk_token, uruk_task, next_token, last_ckpt_token>>

States == {"pending", "assigned", "running", "waiting",
           "checkpointed", "completed", "failed", "cancelled"}

TerminalStates == {"completed", "cancelled"}

EffectivelyTerminal(t) ==
    \/ task_state[t] \in TerminalStates
    \/ (task_state[t] = "failed" /\ task_retry[t] = MAX_RETRIES)

TypeOK ==
    /\ task_state       \in [TASKS -> States]
    /\ task_token       \in [TASKS -> Nat]
    /\ task_retry       \in [TASKS -> 0..MAX_RETRIES]
    /\ task_owner       \in [TASKS -> URUKS \cup {"NONE"}]
    /\ uruk_token       \in [URUKS -> Nat]
    /\ uruk_task        \in [URUKS -> TASKS \cup {"NONE"}]
    /\ next_token       \in Nat
    /\ last_ckpt_token  \in [TASKS -> Nat]

Init ==
    /\ task_state       = [t \in TASKS |-> "pending"]
    /\ task_token       = [t \in TASKS |-> 0]
    /\ task_retry       = [t \in TASKS |-> 0]
    /\ task_owner       = [t \in TASKS |-> "NONE"]
    /\ uruk_token       = [u \in URUKS |-> 0]
    /\ uruk_task        = [u \in URUKS |-> "NONE"]
    /\ next_token       = 1
    /\ last_ckpt_token  = [t \in TASKS |-> 0]

\* === All correct transitions (same as TaskLifecycle.tla) ===

Assign(t, u) ==
    /\ task_state[t] = "pending"
    /\ uruk_task[u] = "NONE"
    /\ task_state' = [task_state EXCEPT ![t] = "assigned"]
    /\ task_token' = [task_token EXCEPT ![t] = next_token]
    /\ task_owner' = [task_owner EXCEPT ![t] = u]
    /\ uruk_token' = [uruk_token EXCEPT ![u] = next_token]
    /\ uruk_task'  = [uruk_task  EXCEPT ![u] = t]
    /\ next_token' = next_token + 1
    /\ UNCHANGED <<task_retry, last_ckpt_token>>

Start(t, u) ==
    /\ task_state[t] = "assigned"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

Suspend(t, u) ==
    /\ task_state[t] = "running"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "waiting"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

Checkpoint(t, u) ==
    /\ task_state[t] = "running"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ uruk_token[u] = task_token[t]
    /\ task_state'      = [task_state EXCEPT ![t] = "checkpointed"]
    /\ last_ckpt_token' = [last_ckpt_token EXCEPT ![t] = uruk_token[u]]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token>>

FailRunning(t) ==
    /\ task_state[t] = "running"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

Signal(t, u) ==
    /\ task_state[t] = "waiting"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

FailWaiting(t) ==
    /\ task_state[t] = "waiting"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

FailAssigned(t) ==
    /\ task_state[t] = "assigned"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

Resume(t, u) ==
    /\ task_state[t] = "checkpointed"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

Complete(t, u) ==
    /\ task_state[t] = "checkpointed"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "completed"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

FailCheckpointed(t) ==
    /\ task_state[t] = "checkpointed"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

Redistribute(t, u) ==
    /\ task_state[t] = "failed"
    /\ task_retry[t] < MAX_RETRIES
    /\ uruk_task[u] = "NONE"
    /\ task_state' = [task_state EXCEPT ![t] = "assigned"]
    /\ task_token' = [task_token EXCEPT ![t] = next_token]
    /\ task_retry' = [task_retry EXCEPT ![t] = @ + 1]
    /\ task_owner' = [task_owner EXCEPT ![t] = u]
    /\ uruk_token' = [uruk_token EXCEPT ![u] = next_token]
    /\ uruk_task'  = [uruk_task  EXCEPT ![u] = t]
    /\ next_token' = next_token + 1
    /\ UNCHANGED <<last_ckpt_token>>

Cancel(t) ==
    /\ task_state[t] \notin {"completed", "cancelled"}
    /\ ~(task_state[t] = "failed" /\ task_retry[t] = MAX_RETRIES)
    /\ task_state' = [task_state EXCEPT ![t] = "cancelled"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

\* === BUG: completed -> running ===
\* This transition should NEVER exist. A completed task has delivered
\* its final output and must not be restarted. This is analogous to
\* a production bug where a completed task is accidentally reassigned.
ReanimateCompleted(t, u) ==
    /\ task_state[t] = "completed"      \* BUG: completed is terminal!
    /\ uruk_task[u] = "NONE"
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ task_owner' = [task_owner EXCEPT ![t] = u]
    /\ uruk_task'  = [uruk_task  EXCEPT ![u] = t]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

\* === Next-State Relation (includes the bug) ===

Next ==
    \/ \E t \in TASKS, u \in URUKS :
        \/ Assign(t, u)
        \/ Start(t, u)
        \/ Suspend(t, u)
        \/ Checkpoint(t, u)
        \/ Signal(t, u)
        \/ Resume(t, u)
        \/ Complete(t, u)
        \/ Redistribute(t, u)
        \/ ReanimateCompleted(t, u)  \* BUG: this line adds the defect
    \/ \E t \in TASKS :
        \/ FailRunning(t)
        \/ FailWaiting(t)
        \/ FailAssigned(t)
        \/ FailCheckpointed(t)
        \/ Cancel(t)

\* === Properties (same as correct version) ===

ValidStates ==
    \A t \in TASKS : task_state[t] \in States

WriteExclusion ==
    \A t \in TASKS :
        last_ckpt_token[t] <= task_token[t]

NoZombies ==
    \A t \in TASKS :
        /\ [](task_state[t] = "completed" => [](task_state[t] = "completed"))
        /\ [](task_state[t] = "cancelled" => [](task_state[t] = "cancelled"))

Spec ==
    /\ Init
    /\ [][Next]_vars

=====================================================================
