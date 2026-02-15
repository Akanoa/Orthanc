// Module:    MonotonicCounterBuggy
// Purpose:   Intentionally buggy variant of MonotonicCounter for mutation
//            testing. Demonstrates that the Dafny verifier catches contract
//            violations caused by weakened preconditions.
// ADR:       Ad-hoc sample for ADR-0022 (Formal Verification Tooling)
//
// Intentional bug:
//   The Increment method's precondition is weakened from
//     requires amount > 0     (correct -- strict positivity)
//   to
//     requires amount >= 0    (buggy -- allows zero)
//
//   The postcondition `ensures value > old(value)` (strict monotonicity)
//   is kept unchanged. When amount == 0, value == old(value), which
//   violates strict monotonicity.
//
// Expected verifier output:
//   "a postcondition could not be proved on this return path"
//   for `ensures value > old(value)`
//   Exit code: 4 (verification error)

class MonotonicCounterBuggy {
  var value: nat

  constructor ()
    ensures value == 0
  {
    value := 0;
  }

  // BUG: precondition allows amount == 0, but postcondition
  // claims strict monotonicity (value > old(value)).
  method Increment(amount: nat)
    requires amount >= 0  // <-- BUG: should be amount > 0
    modifies this
    ensures value == old(value) + amount
    ensures value > old(value)  // unprovable when amount == 0
  {
    value := value + amount;
  }

  method IncrementBy(steps: nat)
    requires steps > 0
    modifies this
    ensures value == old(value) + steps
  {
    var i: nat := 0;
    while i < steps
      invariant value == old(value) + i
      invariant i <= steps
      decreases steps - i
    {
      value := value + 1;
      i := i + 1;
    }
  }
}
