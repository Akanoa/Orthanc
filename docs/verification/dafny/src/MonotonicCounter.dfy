// Module:    MonotonicCounter
// Purpose:   Ad-hoc sample demonstrating Dafny verification concepts
// ADR:       Ad-hoc sample for ADR-0022 (Formal Verification Tooling)
// Relevance: Directly relevant to fencing tokens -- monotonically
//            increasing values are the core invariant of fencing token
//            validation (the first mandatory Dafny target per ADR-0022).
//
// Contracts verified (+ Main exercising all methods):
//   - constructor:  ensures value == 0
//   - Increment:    requires amount > 0
//                   ensures value == old(value) + amount
//                   ensures value > old(value)          (monotonicity)
//   - IncrementBy:  requires steps > 0
//                   ensures value == old(value) + steps
//                   loop invariant value == old(value) + i
//                   loop invariant i <= steps
//                   decreases steps - i                 (termination)

method Main()
{
  var c := new MonotonicCounter();
  print "Initial value: ", c.value, "\n";
  c.Increment(5);
  print "After Increment(5): ", c.value, "\n";
  c.IncrementBy(3);
  print "After IncrementBy(3): ", c.value, "\n";
}

class MonotonicCounter {
  var value: nat

  constructor ()
    ensures value == 0
  {
    value := 0;
  }

  method Increment(amount: nat)
    requires amount > 0
    modifies this
    ensures value == old(value) + amount
    ensures value > old(value)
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
