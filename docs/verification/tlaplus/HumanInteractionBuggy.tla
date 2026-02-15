------------------- MODULE HumanInteractionBuggy -----------------------
\* BUGGY VARIANT -- Intentional defect for mutation testing.
\*
\* Defect: The escalation level bound check is REMOVED from both
\* EscalatePending and EscalateAcknowledged. This allows escalation
\* to advance past MAX_LEVEL - 1, violating the BoundedEscalation
\* invariant. In the correct specification, the guard
\* `req_level[r] < MAX_LEVEL - 1` prevents this.
\*
\* Expected failure: TLC reports a BoundedEscalation invariant
\* violation with a counterexample showing req_level[r] >= MAX_LEVEL.
\*
\* Purpose: Validates that the BoundedEscalation invariant is strong
\* enough to catch unbounded escalation bugs. Serves as a regression
\* gate in the CI pipeline.
\*
\* ADR(s):             ADR-0020, ADR-0022
\* -------------------------------------------------------------------

EXTENDS Naturals, FiniteSets

CONSTANTS REQUESTS,
          HUMANS,
          MAX_LEVEL,
          TASK_TOKEN

ASSUME MAX_LEVEL >= 1

VARIABLES req_state,
          req_level,
          req_token,
          req_response,
          task_token,
          next_token,
          audit_count,
          transition_count

vars == <<req_state, req_level, req_token, req_response,
          task_token, next_token, audit_count, transition_count>>

States == {"pending", "acknowledged", "escalated", "resolved", "expired"}

TerminalStates == {"resolved", "expired"}

TypeOK ==
    /\ req_state       \in [REQUESTS -> States]
    /\ req_level       \in [REQUESTS -> Nat]  \* NOTE: Nat, not 0..MAX_LEVEL-1 (unbounded)
    /\ req_token       \in [REQUESTS -> Nat]
    /\ req_response    \in [REQUESTS -> {"NONE"} \cup HUMANS]
    /\ task_token      \in Nat
    /\ next_token      \in Nat
    /\ audit_count     \in [REQUESTS -> Nat]
    /\ transition_count \in [REQUESTS -> Nat]

Init ==
    /\ req_state       = [r \in REQUESTS |-> "pending"]
    /\ req_level       = [r \in REQUESTS |-> 0]
    /\ req_token       = [r \in REQUESTS |-> TASK_TOKEN]
    /\ req_response    = [r \in REQUESTS |-> "NONE"]
    /\ task_token      = TASK_TOKEN
    /\ next_token      = TASK_TOKEN + 1
    /\ audit_count     = [r \in REQUESTS |-> 0]
    /\ transition_count = [r \in REQUESTS |-> 0]

\* --- Acknowledge (pending -> acknowledged) ---
Acknowledge(r, h) ==
    /\ req_state[r] = "pending"
    /\ req_state'       = [req_state EXCEPT ![r] = "acknowledged"]
    /\ req_response'    = [req_response EXCEPT ![r] = h]
    /\ audit_count'     = [audit_count EXCEPT ![r] = @ + 1]
    /\ transition_count' = [transition_count EXCEPT ![r] = @ + 1]
    /\ UNCHANGED <<req_level, req_token, task_token, next_token>>

\* --- Respond (acknowledged -> resolved) ---
Respond(r, h) ==
    /\ req_state[r] = "acknowledged"
    /\ req_response[r] = h
    /\ req_token[r] = task_token
    /\ req_state'       = [req_state EXCEPT ![r] = "resolved"]
    /\ audit_count'     = [audit_count EXCEPT ![r] = @ + 1]
    /\ transition_count' = [transition_count EXCEPT ![r] = @ + 1]
    /\ UNCHANGED <<req_level, req_token, req_response, task_token, next_token>>

\* --- BUGGY: EscalatePending -- level bound check REMOVED ---
\* Original guard: req_level[r] < MAX_LEVEL - 1
\* Buggy: no level guard, escalation can happen at any level
EscalatePending(r) ==
    /\ req_state[r] = "pending"
    \* /\ req_level[r] < MAX_LEVEL - 1     \* REMOVED -- this is the bug
    /\ req_state'       = [req_state EXCEPT ![r] = "pending"]
    /\ req_level'       = [req_level EXCEPT ![r] = @ + 1]
    /\ req_response'    = [req_response EXCEPT ![r] = "NONE"]
    /\ audit_count'     = [audit_count EXCEPT ![r] = @ + 1]
    /\ transition_count' = [transition_count EXCEPT ![r] = @ + 1]
    /\ UNCHANGED <<req_token, task_token, next_token>>

\* --- BUGGY: EscalateAcknowledged -- level bound check REMOVED ---
\* Original guard: req_level[r] < MAX_LEVEL - 1
\* Buggy: no level guard, escalation can happen at any level
EscalateAcknowledged(r) ==
    /\ req_state[r] = "acknowledged"
    \* /\ req_level[r] < MAX_LEVEL - 1     \* REMOVED -- this is the bug
    /\ req_state'       = [req_state EXCEPT ![r] = "pending"]
    /\ req_level'       = [req_level EXCEPT ![r] = @ + 1]
    /\ req_response'    = [req_response EXCEPT ![r] = "NONE"]
    /\ audit_count'     = [audit_count EXCEPT ![r] = @ + 1]
    /\ transition_count' = [transition_count EXCEPT ![r] = @ + 1]
    /\ UNCHANGED <<req_token, task_token, next_token>>

\* --- ExpirePending (unchanged from correct spec) ---
ExpirePending(r) ==
    /\ req_state[r] = "pending"
    /\ req_level[r] = MAX_LEVEL - 1
    /\ req_state'       = [req_state EXCEPT ![r] = "expired"]
    /\ audit_count'     = [audit_count EXCEPT ![r] = @ + 1]
    /\ transition_count' = [transition_count EXCEPT ![r] = @ + 1]
    /\ UNCHANGED <<req_level, req_token, req_response, task_token, next_token>>

\* --- ExpireAcknowledged (unchanged from correct spec) ---
ExpireAcknowledged(r) ==
    /\ req_state[r] = "acknowledged"
    /\ req_level[r] = MAX_LEVEL - 1
    /\ req_state'       = [req_state EXCEPT ![r] = "expired"]
    /\ audit_count'     = [audit_count EXCEPT ![r] = @ + 1]
    /\ transition_count' = [transition_count EXCEPT ![r] = @ + 1]
    /\ UNCHANGED <<req_level, req_token, req_response, task_token, next_token>>

\* --- Next-State Relation (no Redistribute -- not needed for this test) ---
Next ==
    \/ \E r \in REQUESTS, h \in HUMANS :
        \/ Acknowledge(r, h)
        \/ Respond(r, h)
    \/ \E r \in REQUESTS :
        \/ EscalatePending(r)
        \/ EscalateAcknowledged(r)
        \/ ExpirePending(r)
        \/ ExpireAcknowledged(r)

\* --- BoundedEscalation invariant (same as correct spec) ---
\* This SHOULD be violated by the buggy escalation actions.
BoundedEscalation ==
    \A r \in REQUESTS :
        req_level[r] < MAX_LEVEL

\* State space bound to prevent infinite escalation during model checking.
LevelBound == \A r \in REQUESTS : req_level[r] < MAX_LEVEL + 2

Spec ==
    /\ Init
    /\ [][Next]_vars

=====================================================================
