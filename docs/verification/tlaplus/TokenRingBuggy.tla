------------------------ MODULE TokenRingBuggy --------------------------
\* Protocol:           Token Ring (BUGGY version — intentional defect)
\* Purpose:            Demonstrates how TLC detects a safety invariant
\*                     violation. This specification contains a deliberate
\*                     bug: a node can pass the token to the next node
\*                     WITHOUT releasing it, causing two nodes to hold
\*                     the token simultaneously.
\* ADR(s):             ADR-0022 (formal verification tooling)
\* Bounded parameters: NODES = {n1, n2, n3} (3 nodes in a ring)
\* Properties checked:
\*   INVARIANT  AtMostOneTokenHolder (safety — EXPECTED TO FAIL)
\*
\* The bug:
\*   In the correct version (TokenRing.tla), passing the token is
\*   atomic: the holder releases the token and the next node receives
\*   it in a single step. In this buggy version, the holder "forgets"
\*   to release the token, so both the current holder and the next
\*   node end up holding it. TLC will find this violation and produce
\*   a counterexample trace showing the exact step where it happens.
\*
\* Learning point:
\*   This is analogous to a distributed system bug where a fencing
\*   token is duplicated instead of transferred — two agents believe
\*   they own the same task, leading to split-brain writes.
\* --------------------------------------------------------------------

EXTENDS Naturals, FiniteSets

CONSTANT NODES

VARIABLE holders

ASSUME NODES = {"n1", "n2", "n3"}

NextNode(n) ==
    CASE n = "n1" -> "n2"
      [] n = "n2" -> "n3"
      [] n = "n3" -> "n1"

\* --- Initial State ---
\* Exactly one node starts with the token
Init ==
    holders = {"n1"}

\* --- Actions ---
\* BUG: The node passes the token to the next node but does NOT
\* remove itself from the holders set. This means both the current
\* node and the next node end up holding the token.
PassTokenBuggy(n) ==
    /\ n \in holders
    /\ holders' = holders \cup {NextNode(n)}  \* BUG: should be {NextNode(n)} only

\* The next-state relation
Next ==
    \E n \in NODES : PassTokenBuggy(n)

\* --- Safety Invariant ---
\* At most one node holds the token at any time.
\* This WILL BE VIOLATED by the buggy PassTokenBuggy action.
AtMostOneTokenHolder ==
    Cardinality(holders) = 1

\* --- Specification ---
Spec ==
    /\ Init
    /\ [][Next]_holders

======================================================================
