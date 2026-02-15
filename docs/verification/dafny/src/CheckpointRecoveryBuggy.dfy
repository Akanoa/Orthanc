// Module:    CheckpointRecoveryBuggy
// Purpose:   Mutation test — LastValidStep ignores the validity flag,
//            returning the maximum step regardless of corruption status.
// ADR:       ADR-0022 (Formal Verification Tooling)
// Expected:  Dafny verifier MUST detect the contract violation (exit != 0).
//
// Mutation:  LastValidStep does NOT check entry.valid before considering
//            the step, but the postcondition still requires the result
//            to belong to a valid entry. Z3 detects the contradiction
//            when a corrupted entry has the highest step.

datatype CheckpointEntry = CheckpointEntry(step: nat, token: nat, valid: bool)

// BUG: ignores the validity flag — returns max step regardless of corruption.
// Postcondition still requires result belongs to a valid entry.
function LastValidStep(log: seq<CheckpointEntry>): nat
  ensures LastValidStep(log) == 0 ||
          exists i :: 0 <= i < |log| && log[i].valid && log[i].step == LastValidStep(log)
  ensures forall i :: 0 <= i < |log| && log[i].valid ==> log[i].step <= LastValidStep(log)
{
  if |log| == 0 then
    0
  else
    var rest := LastValidStep(log[..|log| - 1]);
    var last := log[|log| - 1];
    // BUG: should check `last.valid &&` before comparing step
    if last.step > rest then
      last.step
    else
      rest
}

method Main()
{
  print "=== CheckpointRecoveryBuggy ===\n";
  var log := [
    CheckpointEntry(1, 100, true),
    CheckpointEntry(2, 100, false)  // corrupted but has highest step
  ];
  var r := LastValidStep(log);
  print "LastValidStep([1, 2*]) = ", r, " (BUG: should be 1, not 2)\n";
}
