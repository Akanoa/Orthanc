// Module:    FencingTokenBuggy
// Purpose:   Mutation test — weakened ValidateWrite accepts stale tokens
//            while postcondition still claims only current token is accepted.
// ADR:       ADR-0022 (Formal Verification Tooling)
// Expected:  Dafny verifier MUST detect the contract violation (exit != 0).
//
// Mutation:  ValidateWrite accepts candidate <= current (allows stale tokens)
//            but WriteExclusionLemma still requires stale tokens be rejected.
//            Z3 detects the contradiction.

// BUG: accepts candidate <= current instead of candidate == current
// This allows stale tokens through, violating write exclusion.
function ValidateWrite(candidateToken: nat, currentToken: nat): bool
{
  candidateToken <= currentToken  // BUG: should be ==
}

// This lemma becomes unprovable with the buggy ValidateWrite:
// a stale token (candidate < current) now passes validation,
// contradicting the ensures clause.
lemma WriteExclusionLemma(candidateToken: nat, currentToken: nat)
  requires candidateToken < currentToken
  ensures !ValidateWrite(candidateToken, currentToken)  // unprovable: ValidateWrite returns true
{
  // Z3 will report: postcondition could not be proved
}

class FencingTokenGenerator {
  var counter: nat
  ghost var history: seq<nat>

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
  var t1 := gen.Generate();
  print "Token 1: ", t1, "\n";
  var t2 := gen.Generate();
  print "Token 2: ", t2, "\n";

  var currentToken := t2;
  // BUG: this would incorrectly return true (stale token accepted)
  var result := ValidateWrite(t1, currentToken);
  print "ValidateWrite(", t1, ", ", currentToken, ") = ", result, " (BUG: should be false)\n";
}
