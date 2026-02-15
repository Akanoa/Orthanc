# Research: Dafny Critical Verification Modules

**Feature**: 018-dafny-critical-verification
**Date**: 2026-02-15

## R1: Dafny Language Patterns for State Machines

**Decision**: Use `datatype` with simple constructors for enum-like states, `match` expressions for transition tables, and `function method` for compiled pure validators.

**Rationale**: Dafny's `datatype` provides exhaustive pattern matching (compiler enforces all variants covered). Discriminator predicates (e.g., `state.Completed?`) are auto-generated. `function method` compiles to Java while remaining usable in specifications — ideal for validators.

**Key syntax**:
- `datatype TaskState = Pending | Assigned | Running | ...` — enum variants
- `match state { case Pending => ... }` — exhaustive matching
- `function method IsTerminal(s: TaskState): bool` — compiled + specification
- `ghost function` — specification-only (not compiled)

**Alternatives considered**: Using integer-encoded states (rejected — loses type safety and exhaustiveness checking).

## R2: Ghost Variables for Monotonicity Proofs

**Decision**: Use `ghost var history: seq<nat>` to track all previously generated tokens. The `Generate()` method updates the ghost history, and postconditions reference it to prove global monotonicity.

**Rationale**: Without ghost state, we can only prove local monotonicity (new > old). Ghost history enables `forall i :: 0 <= i < |old(history)| ==> token > old(history)[i]` — proving new token exceeds ALL previous tokens, not just the immediately preceding one.

**Key pattern**:
```
ghost var history: seq<nat>
method Generate() returns (token: nat)
  ensures forall i :: 0 <= i < |old(history)| ==> token > old(history)[i]
  ensures history == old(history) + [token]
```

**Alternatives considered**: Tracking only `max_generated` ghost variable (simpler but proves less — doesn't prove strict ordering of the full sequence).

## R3: Sequence Scanning for LastValidStep

**Decision**: Implement `LastValidStep` as a recursive `function method` that scans a `seq<CheckpointEntry>` and returns the maximum step number among entries where `valid == true`. Returns 0 for empty sequences or when all entries are corrupted.

**Rationale**: Recursive function methods are both executable and usable in specifications. Z3 can reason about recursive definitions. A loop-based `method` alternative would require explicit loop invariants but is also viable.

**Key contracts**:
- `ensures result == 0 || exists i :: 0 <= i < |log| && log[i].valid && log[i].step == result` (result is from a valid entry)
- `ensures forall i :: 0 <= i < |log| && log[i].valid ==> log[i].step <= result` (maximality)

**Alternatives considered**: Loop-based method with invariants (viable but more verbose; recursive function method is idiomatic Dafny for pure scanning).

## R4: CI Pipeline Extension Strategy

**Decision**: The existing `dafny:verify` and `dafny:compile-java` jobs already use wildcard globs (`"$DAFNY_DIR"/*.dfy`) and skip `*Buggy*` files. They will automatically pick up the 3 new modules with zero CI changes.

The `dafny:verify-buggy` job is currently hardcoded to `MonotonicCounterBuggy.dfy`. This must be generalized to a loop over all `*Buggy*.dfy` files with the inverted exit code pattern.

**Change required**: Replace the hardcoded single-file invocation with:
```yaml
for f in "$DAFNY_DIR"/*Buggy*.dfy; do
  if dafny verify "$f"; then
    echo "ERROR: expected violation in $(basename $f)"
    exit 1
  else
    echo "OK: violation detected in $(basename $f)"
  fi
done
```

**Alternatives considered**: Separate CI jobs per buggy file (rejected — unnecessary proliferation; the loop pattern is used by the TLC buggy jobs and proven reliable).

## R5: Buggy Variant Mutation Strategies

**Decision**: Each buggy variant uses a targeted mutation that weakens a precondition or guard while preserving a strict postcondition, creating a contradiction that Z3 detects.

| Module | Mutation | Effect |
|--------|----------|--------|
| FencingTokenBuggy.dfy | `ValidateWrite` accepts `candidate <= current` instead of `candidate == current` | Allows stale tokens; postcondition "only current token accepted" fails |
| TaskLifecycleBuggy.dfy | Remove retry guard from redistribute (allow `retry_count == max_retries`) | Postcondition "terminal states are absorbing" fails |
| CheckpointRecoveryBuggy.dfy | `LastValidStep` ignores validity flag (returns max step regardless) | Postcondition "result is from a valid entry" fails |

**Rationale**: Each mutation targets the core invariant of its module — the most safety-critical property. This follows the pattern established in MonotonicCounterBuggy.dfy (weakened precondition + strict postcondition).

## R6: Dafny `function method` vs `function` (Dafny 4.x)

**Decision**: In Dafny 4.x, `function` is compiled by default (equivalent to old `function method`). Use `ghost function` for specification-only functions. Use `function` for all compiled pure computations.

**Rationale**: Dafny 4.x changed the default — `function` now compiles. The old `function method` syntax still works but is deprecated. For consistency with Dafny 4.11.0, use `function` for compiled, `ghost function` for ghost.

**Note**: MonotonicCounter.dfy (feature 017) doesn't use any functions — only `method`. The new modules will introduce `function` and `ghost function` patterns.
