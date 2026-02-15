// Module:    FencingToken
// Purpose:   Verified fencing token generator and validator for split-brain
//            write prevention in distributed task orchestration.
// ADR:       ADR-0022 (Formal Verification Tooling) — MANDATORY Dafny target
// Relevance: Fencing tokens are the core mechanism preventing split-brain
//            writes. Every PersistCheckpoint call includes the token, and
//            the control plane validates it against the task's current token
//            before committing. A stale Uruk (one whose token has been
//            superseded by redistribution) cannot corrupt state.
//
// Properties verified:
//   - Generate():      strict monotonicity (result > old counter)
//   - Generate():      global monotonicity (result > all previous tokens)
//   - ValidateWrite():  accepts iff candidate == current (WriteExclusion)
//   - WriteExclusion:  stale token (< current) always rejected

// Pure function: validates a write by comparing candidate token against
// the task's current token. Returns true iff the candidate matches exactly.
function ValidateWrite(candidateToken: nat, currentToken: nat): bool
{
  candidateToken == currentToken
}

// Lemma: WriteExclusion — a stale token always fails validation.
// This is the core safety property from ADR-0014.
lemma WriteExclusionLemma(candidateToken: nat, currentToken: nat)
  requires candidateToken < currentToken
  ensures !ValidateWrite(candidateToken, currentToken)
{
  // Follows directly from the definition of ValidateWrite.
}

class FencingTokenGenerator {
  var counter: nat
  ghost var history: seq<nat>

  // Class invariant: history tracks all generated tokens in order,
  // and counter equals the last generated token (or 0 if none).
  ghost predicate Valid()
    reads this
  {
    (|history| == 0 ==> counter == 0) &&
    (|history| > 0 ==> counter == history[|history| - 1]) &&
    (forall i, j :: 0 <= i < j < |history| ==> history[i] < history[j])
  }

  constructor ()
    ensures counter == 0
    ensures history == []
    ensures Valid()
  {
    counter := 0;
    history := [];
  }

  method Generate() returns (token: nat)
    requires Valid()
    modifies this
    ensures token > old(counter)
    ensures counter == token
    ensures history == old(history) + [token]
    ensures Valid()
    // Global monotonicity: new token exceeds ALL previously generated tokens
    ensures forall i :: 0 <= i < |old(history)| ==> token > old(history)[i]
  {
    counter := counter + 1;
    token := counter;
    history := history + [token];
  }
}

method Main()
{
  var gen := new FencingTokenGenerator();

  // Generate three tokens and show monotonicity
  var t1 := gen.Generate();
  print "Token 1: ", t1, "\n";

  var t2 := gen.Generate();
  print "Token 2: ", t2, "\n";

  var t3 := gen.Generate();
  print "Token 3: ", t3, "\n";

  // Validate: current token matches → write accepted
  var currentToken := t3;
  var accepted := ValidateWrite(t3, currentToken);
  print "ValidateWrite(", t3, ", ", currentToken, ") = ", accepted, " (expected: true)\n";

  // Validate: stale token → write rejected
  var rejected := ValidateWrite(t1, currentToken);
  print "ValidateWrite(", t1, ", ", currentToken, ") = ", rejected, " (expected: false)\n";

  // Validate: another stale token → write rejected
  var rejected2 := ValidateWrite(t2, currentToken);
  print "ValidateWrite(", t2, ", ", currentToken, ") = ", rejected2, " (expected: false)\n";
}
