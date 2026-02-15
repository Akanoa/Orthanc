// Module:    CheckpointRecovery
// Purpose:   Verified checkpoint recovery algorithm for crash recovery
//            in distributed task orchestration. Scans a checkpoint log
//            to find the last valid (non-corrupted) entry for resume.
// ADR:       ADR-0022 (Formal Verification Tooling) — Recommended Dafny target
// Relevance: After a node failure, the control plane must recover the
//            task from the last valid checkpoint. The LastValidStep
//            algorithm must never resume from a corrupted checkpoint
//            (CRC32 failure) and must guarantee at-most-one-step loss.
//
// Properties verified:
//   - LastValidStep:  returns 0 when no valid entries exist
//   - LastValidStep:  result belongs to a valid entry (correctness)
//   - LastValidStep:  no valid entry has a higher step (maximality)
//   - Bounded:        result <= maximum step in the log

// A checkpoint log entry with step number, fencing token, and validity flag.
// The validity flag represents whether the CRC32 checksum passed.
datatype CheckpointEntry = CheckpointEntry(step: nat, token: nat, valid: bool)

// Helper: find the maximum step among valid entries in a sequence.
// Returns 0 if no valid entries exist.
function LastValidStep(log: seq<CheckpointEntry>): nat
  // Correctness: result is 0 or belongs to a valid entry
  ensures LastValidStep(log) == 0 ||
          exists i :: 0 <= i < |log| && log[i].valid && log[i].step == LastValidStep(log)
  // Maximality: no valid entry has a higher step
  ensures forall i :: 0 <= i < |log| && log[i].valid ==> log[i].step <= LastValidStep(log)
{
  if |log| == 0 then
    0
  else
    var rest := LastValidStep(log[..|log| - 1]);
    var last := log[|log| - 1];
    if last.valid && last.step > rest then
      last.step
    else
      rest
}

// Lemma: when the log is empty, LastValidStep returns 0.
lemma EmptyLogLemma()
  ensures LastValidStep([]) == 0
{
  // Direct from the definition.
}

// Lemma: when all entries are corrupted (valid == false),
// LastValidStep returns 0.
lemma AllCorruptedLemma(log: seq<CheckpointEntry>)
  requires forall i :: 0 <= i < |log| ==> !log[i].valid
  ensures LastValidStep(log) == 0
  decreases |log|
{
  if |log| == 0 {
    // Base case: empty log
  } else {
    // Inductive step: last entry is invalid, recurse on prefix
    AllCorruptedLemma(log[..|log| - 1]);
  }
}

method Main()
{
  print "=== Checkpoint Recovery Algorithm ===\n\n";

  // Case 1: Empty log
  var emptyLog: seq<CheckpointEntry> := [];
  var r1 := LastValidStep(emptyLog);
  print "Empty log: LastValidStep = ", r1, " (expected: 0)\n";

  // Case 2: All valid entries
  var allValid := [
    CheckpointEntry(1, 100, true),
    CheckpointEntry(2, 100, true),
    CheckpointEntry(3, 100, true)
  ];
  var r2 := LastValidStep(allValid);
  print "All valid [1,2,3]: LastValidStep = ", r2, " (expected: 3)\n";

  // Case 3: Last entry corrupted
  var lastCorrupted := [
    CheckpointEntry(1, 100, true),
    CheckpointEntry(2, 100, true),
    CheckpointEntry(3, 100, false)  // corrupted
  ];
  var r3 := LastValidStep(lastCorrupted);
  print "Last corrupted [1,2,3*]: LastValidStep = ", r3, " (expected: 2)\n";

  // Case 4: All corrupted
  var allCorrupted := [
    CheckpointEntry(1, 100, false),
    CheckpointEntry(2, 100, false),
    CheckpointEntry(3, 100, false)
  ];
  var r4 := LastValidStep(allCorrupted);
  print "All corrupted [1*,2*,3*]: LastValidStep = ", r4, " (expected: 0)\n";

  // Case 5: Mixed valid and corrupted
  var mixed := [
    CheckpointEntry(1, 100, true),
    CheckpointEntry(2, 100, false),  // corrupted
    CheckpointEntry(3, 100, true),
    CheckpointEntry(4, 100, false),  // corrupted
    CheckpointEntry(5, 100, false)   // corrupted
  ];
  var r5 := LastValidStep(mixed);
  print "Mixed [1,2*,3,4*,5*]: LastValidStep = ", r5, " (expected: 3)\n";

  // Case 6: Single valid entry
  var single := [CheckpointEntry(42, 200, true)];
  var r6 := LastValidStep(single);
  print "Single valid [42]: LastValidStep = ", r6, " (expected: 42)\n";

  // Case 7: Single corrupted entry
  var singleBad := [CheckpointEntry(42, 200, false)];
  var r7 := LastValidStep(singleBad);
  print "Single corrupted [42*]: LastValidStep = ", r7, " (expected: 0)\n";
}
