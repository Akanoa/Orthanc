--------------------------- MODULE TokenRing ----------------------------
\* Protocol:           Token Ring (correct version)
\* Purpose:            Sample TLA+ specification demonstrating a simple
\*                     distributed token-passing protocol with safety and
\*                     liveness properties. This is a learning example,
\*                     not an Orthanc production protocol.
\* ADR(s):             ADR-0022 (formal verification tooling)
\* Bounded parameters: NODES = {n1, n2, n3} (3 nodes in a ring)
\* Properties checked:
\*   INVARIANT  AtMostOneTokenHolder (safety)
\*   PROPERTY   EventuallyAllHold   (liveness — every node eventually
\*                                    holds the token)
\*
\* How it works:
\*   Nodes are arranged in a ring. Exactly one node holds the token at
\*   any time. A node holding the token can pass it to the next node in
\*   the ring. The protocol ensures mutual exclusion (at most one holder)
\*   and fairness (every node eventually gets a turn).
\*
\* Analogy to Orthanc:
\*   The safety invariant (at most one token holder) is analogous to
\*   fencing token uniqueness. The liveness property (every node
\*   eventually holds the token) is analogous to every task eventually
\*   reaching a terminal state.
\* --------------------------------------------------------------------

EXTENDS Naturals, FiniteSets

CONSTANT NODES

VARIABLE token_holder

\* Define the ring ordering: each node has a successor
\* We use a function that maps each node to its next node in the ring.
\* For a set {n1, n2, n3}, the ring is n1 -> n2 -> n3 -> n1.
ASSUME NODES = {"n1", "n2", "n3"}

NextNode(n) ==
    CASE n = "n1" -> "n2"
      [] n = "n2" -> "n3"
      [] n = "n3" -> "n1"

\* --- Initial State ---
\* Exactly one node starts with the token (n1 by convention)
Init ==
    token_holder = "n1"

\* --- Actions ---
\* A node holding the token passes it to the next node in the ring
PassToken(n) ==
    /\ token_holder = n
    /\ token_holder' = NextNode(n)

\* The next-state relation: any node holding the token may pass it
Next ==
    \E n \in NODES : PassToken(n)

\* --- Safety Invariant ---
\* At most one node holds the token at any time.
\* Since token_holder is a single value (not a set), this is
\* structurally guaranteed, but we state it explicitly as a
\* demonstration of how to write TLA+ invariants.
AtMostOneTokenHolder ==
    token_holder \in NODES

\* --- Liveness Property ---
\* Every node eventually holds the token.
\* This requires fairness: without fairness, the system could just
\* stop (stuttering). We use weak fairness on each PassToken action.
EventuallyAllHold ==
    \A n \in NODES : []<>(token_holder = n)

\* --- Specification ---
\* The complete specification combines Init, Next, and fairness.
\* WF_vars(action) means "weak fairness": if the action is
\* continuously enabled, it must eventually be taken.
Spec ==
    /\ Init
    /\ [][Next]_token_holder
    /\ \A n \in NODES : WF_token_holder(PassToken(n))

======================================================================
