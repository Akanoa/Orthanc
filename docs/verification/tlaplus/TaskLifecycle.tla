------------------------- MODULE TaskLifecycle --------------------------
\* Protocol:           Orthanc Task Lifecycle State Machine
\* Purpose:            Formally verify the 8-state task lifecycle defined
\*                     in ADR-0014 (Task State and Working Memory). Models
\*                     all valid transitions, fencing token write-exclusion,
\*                     liveness under fairness, and reachability of all
\*                     states.
\* ADR(s):             ADR-0014 (task state and working memory),
\*                     ADR-0022 (formal verification tooling)
\* Bounded parameters: TASKS = {t1, t2}, URUKS = {u1, u2, u3},
\*                     MAX_RETRIES = 2
\* Properties checked:
\*   INVARIANT  TypeOK             (type safety)
\*   INVARIANT  ValidStates        (all states are legal values)
\*   INVARIANT  WriteExclusion     (no forked checkpoint writes)
\*   PROPERTY   NoZombies          (terminal states are absorbing)
\*   PROPERTY   EventuallyTerminal (liveness -- every task eventually
\*                                  reaches a terminal state under
\*                                  fairness on progress actions)
\*
\* Analogy to Orthanc:
\*   Tasks are units of work assigned to Uruks (worker processes).
\*   Fencing tokens (monotonic integers) prevent split-brain writes:
\*   a stale Uruk may hold an old token, but its checkpoint writes
\*   are rejected. The checkpoint history must remain a clean temporal
\*   chain with no forks.
\*
\* Write-exclusion tracking:
\*   We track the token of the last successful checkpoint per task
\*   (last_ckpt_token). The invariant verifies this is always <=
\*   the task's current token. A stale Uruk's token would be <
\*   current, and the Checkpoint action requires token equality,
\*   so stale writes are structurally impossible. This is equivalent
\*   to proving the full checkpoint sequence is non-decreasing.
\* -------------------------------------------------------------------

EXTENDS Naturals, FiniteSets

CONSTANTS TASKS,       \* Set of task identifiers (e.g., {t1, t2})
          URUKS,       \* Set of Uruk identifiers (e.g., {u1, u2, u3})
          MAX_RETRIES  \* Maximum redistribution attempts (e.g., 2)

VARIABLES task_state,       \* TASKS -> States: current state of each task
          task_token,       \* TASKS -> Nat: current valid fencing token per task
          task_retry,       \* TASKS -> 0..MAX_RETRIES: retry count per task
          task_owner,       \* TASKS -> URUKS \cup {"NONE"}: assigned Uruk
          uruk_token,       \* URUKS -> Nat: token held by each Uruk (may be stale)
          uruk_task,        \* URUKS -> TASKS \cup {"NONE"}: task each Uruk believes it owns
          next_token,       \* Nat: global monotonic counter for token generation
          last_ckpt_token   \* TASKS -> Nat: token of the last successful checkpoint

vars == <<task_state, task_token, task_retry, task_owner,
          uruk_token, uruk_task, next_token, last_ckpt_token>>

\* ===================================================================
\* State Definitions
\* ===================================================================

States == {"pending", "assigned", "running", "waiting",
           "checkpointed", "completed", "failed", "cancelled"}

TerminalStates == {"completed", "cancelled"}

\* "failed" is conditionally terminal: terminal iff retries exhausted
\* (clarification decision A5: single state with retry count guard)
EffectivelyTerminal(t) ==
    \/ task_state[t] \in TerminalStates
    \/ (task_state[t] = "failed" /\ task_retry[t] = MAX_RETRIES)

\* ===================================================================
\* Type Invariant
\* ===================================================================

TypeOK ==
    /\ task_state       \in [TASKS -> States]
    /\ task_token       \in [TASKS -> Nat]
    /\ task_retry       \in [TASKS -> 0..MAX_RETRIES]
    /\ task_owner       \in [TASKS -> URUKS \cup {"NONE"}]
    /\ uruk_token       \in [URUKS -> Nat]
    /\ uruk_task        \in [URUKS -> TASKS \cup {"NONE"}]
    /\ next_token       \in Nat
    /\ last_ckpt_token  \in [TASKS -> Nat]

\* ===================================================================
\* Initial State
\* ===================================================================

Init ==
    /\ task_state       = [t \in TASKS |-> "pending"]
    /\ task_token       = [t \in TASKS |-> 0]
    /\ task_retry       = [t \in TASKS |-> 0]
    /\ task_owner       = [t \in TASKS |-> "NONE"]
    /\ uruk_token       = [u \in URUKS |-> 0]
    /\ uruk_task        = [u \in URUKS |-> "NONE"]
    /\ next_token       = 1
    /\ last_ckpt_token  = [t \in TASKS |-> 0]

\* ===================================================================
\* Transition Actions
\* Each action traces to a row in ADR-0014's Valid Transitions table.
\* ===================================================================

\* --- Row 1: pending -> assigned ---
\* Control plane assigns task to a node/Uruk.
\* Generates a new fencing token via next_token (models BIGSERIAL nextval).
Assign(t, u) ==
    /\ task_state[t] = "pending"
    /\ uruk_task[u] = "NONE"  \* Uruk must be free
    /\ task_state' = [task_state EXCEPT ![t] = "assigned"]
    /\ task_token' = [task_token EXCEPT ![t] = next_token]
    /\ task_owner' = [task_owner EXCEPT ![t] = u]
    /\ uruk_token' = [uruk_token EXCEPT ![u] = next_token]
    /\ uruk_task'  = [uruk_task  EXCEPT ![u] = t]
    /\ next_token' = next_token + 1
    /\ UNCHANGED <<task_retry, last_ckpt_token>>

\* --- Row 2: assigned -> running ---
\* Uruk begins execution.
Start(t, u) ==
    /\ task_state[t] = "assigned"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

\* --- Row 3: running -> waiting ---
\* Uruk suspends for async operation (AI call, child completion).
Suspend(t, u) ==
    /\ task_state[t] = "running"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "waiting"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

\* --- Row 4: running -> checkpointed ---
\* Step completes and checkpoint is persisted.
\* Fencing token validation: write succeeds only if Uruk's token
\* matches the task's current token (clarification decision A4:
\* write-exclusion, not token holding).
Checkpoint(t, u) ==
    /\ task_state[t] = "running"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ uruk_token[u] = task_token[t]  \* Fencing token must be valid
    /\ task_state'      = [task_state EXCEPT ![t] = "checkpointed"]
    /\ last_ckpt_token' = [last_ckpt_token EXCEPT ![t] = uruk_token[u]]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token>>

\* --- Row 5: running -> failed ---
\* Unrecoverable error, or step retries exhausted.
FailRunning(t) ==
    /\ task_state[t] = "running"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    \* Release the Uruk that was running this task
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

\* --- Row 6: waiting -> running ---
\* Signal received (provider response, child result, timeout).
Signal(t, u) ==
    /\ task_state[t] = "waiting"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

\* --- Row 7: waiting -> failed ---
\* Timeout expires with no signal, or dependent child permanently failed.
FailWaiting(t) ==
    /\ task_state[t] = "waiting"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

\* --- Row 8: assigned -> failed ---
\* Node crashes before Uruk starts, or Uruk spawn fails.
FailAssigned(t) ==
    /\ task_state[t] = "assigned"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

\* --- Row 9: checkpointed -> running ---
\* Uruk resumes from checkpoint to execute next step.
Resume(t, u) ==
    /\ task_state[t] = "checkpointed"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "running"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

\* --- Row 10: checkpointed -> completed ---
\* Final step checkpoint persisted; no more steps remain.
Complete(t, u) ==
    /\ task_state[t] = "checkpointed"
    /\ task_owner[t] = u
    /\ uruk_task[u] = t
    /\ task_state' = [task_state EXCEPT ![t] = "completed"]
    /\ UNCHANGED <<task_token, task_retry, task_owner,
                   uruk_token, uruk_task, next_token, last_ckpt_token>>

\* --- Row 11: checkpointed -> failed ---
\* Node fails during resume, or checkpoint is corrupted.
FailCheckpointed(t) ==
    /\ task_state[t] = "checkpointed"
    /\ task_state' = [task_state EXCEPT ![t] = "failed"]
    /\ task_owner' = [task_owner EXCEPT ![t] = "NONE"]
    /\ uruk_task' = [u \in URUKS |->
                       IF uruk_task[u] = t /\ uruk_token[u] = task_token[t]
                       THEN "NONE" ELSE uruk_task[u]]
    /\ UNCHANGED <<task_token, task_retry, uruk_token, next_token,
                   last_ckpt_token>>

\* --- Row 12: failed -> assigned ---
\* Redistribution to a new Uruk (if retry_count < max_retries).
\* Generates a new fencing token. Old Uruk retains stale token.
\* (clarification decision A5: single failed state, guard on retry_count)
Redistribute(t, u) ==
    /\ task_state[t] = "failed"
    /\ task_retry[t] < MAX_RETRIES
    /\ uruk_task[u] = "NONE"  \* New Uruk must be free
    /\ task_state' = [task_state EXCEPT ![t] = "assigned"]
    /\ task_token' = [task_token EXCEPT ![t] = next_token]
    /\ task_retry' = [task_retry EXCEPT ![t] = @ + 1]
    /\ task_owner' = [task_owner EXCEPT ![t] = u]
    /\ uruk_token' = [uruk_token EXCEPT ![u] = next_token]
    /\ uruk_task'  = [uruk_task  EXCEPT ![u] = t]
    /\ next_token' = next_token + 1
    /\ UNCHANGED <<last_ckpt_token>>

\* --- Row 13: any non-terminal -> cancelled ---
\* Organizer cancels the task.
\* (clarification decision A1: single guarded action, Option B)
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

\* ===================================================================
\* Next-State Relation
\* ===================================================================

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
    \/ \E t \in TASKS :
        \/ FailRunning(t)
        \/ FailWaiting(t)
        \/ FailAssigned(t)
        \/ FailCheckpointed(t)
        \/ Cancel(t)

\* ===================================================================
\* Safety Invariants
\* ===================================================================

\* All task states are valid values
ValidStates ==
    \A t \in TASKS : task_state[t] \in States

\* Checkpoint writes are fork-free: the last checkpoint token is always
\* <= the task's current token. Since the Checkpoint action requires
\* uruk_token[u] = task_token[t], and tokens are monotonically generated,
\* a stale Uruk (with token < current) structurally cannot checkpoint.
\* This invariant confirms no implementation path violates this property.
WriteExclusion ==
    \A t \in TASKS :
        last_ckpt_token[t] <= task_token[t]

\* ===================================================================
\* Temporal Properties
\* ===================================================================

\* Terminal states are absorbing: once completed or cancelled, stay there.
NoZombies ==
    \A t \in TASKS :
        /\ [](task_state[t] = "completed" => [](task_state[t] = "completed"))
        /\ [](task_state[t] = "cancelled" => [](task_state[t] = "cancelled"))

\* Every task eventually reaches an effectively terminal state.
EventuallyTerminal ==
    \A t \in TASKS :
        [](~EffectivelyTerminal(t) => <>EffectivelyTerminal(t))

\* ===================================================================
\* Specifications
\* ===================================================================

\* Safety-only specification (no fairness, no liveness)
SafetySpec ==
    /\ Init
    /\ [][Next]_vars

\* Full specification with fairness on progress actions.
\* Progress actions: Assign, Start, Checkpoint, Resume, Complete,
\* Signal, Redistribute.
\* Failure and cancellation are unfair (not guaranteed to occur).
\* (clarification decision A3)
\*
\* Checkpoint and Complete use strong fairness (SF) because they are
\* repeatedly enabled (in every "running"/"checkpointed" state) but not
\* continuously enabled (disabled while in "waiting"). WF would allow
\* infinite suspend/signal cycles to starve Checkpoint. SF guarantees
\* that if an action is repeatedly enabled, it eventually fires.
\*
\* All other progress actions use weak fairness (WF).
Spec ==
    /\ Init
    /\ [][Next]_vars
    /\ \A t \in TASKS, u \in URUKS :
        /\ WF_vars(Assign(t, u))
        /\ WF_vars(Start(t, u))
        /\ SF_vars(Checkpoint(t, u))
        /\ WF_vars(Resume(t, u))
        /\ SF_vars(Complete(t, u))
        /\ WF_vars(Signal(t, u))
        /\ WF_vars(Redistribute(t, u))

=====================================================================
