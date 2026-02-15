# Quickstart Validation: Dafny Critical Verification Modules

**Feature**: 018-dafny-critical-verification
**Date**: 2026-02-15

## Prerequisites

- Dafny 4.11.0 installed (or Docker: `xtrm0/dafny:4.11.0`)
- JDK 21+ for Java compilation/execution
- Feature 017 (Dafny toolchain setup) merged

## 1. Verify FencingToken Module (P1 — Mandatory)

```bash
# Local (Dafny on PATH)
dafny verify docs/verification/dafny/src/FencingToken.dfy

# Docker (Windows — use MSYS_NO_PATHCONV=1)
MSYS_NO_PATHCONV=1 docker run --rm \
  -v "$(pwd)/docs/verification/dafny/src:/work" -w /work \
  xtrm0/dafny:4.11.0 dafny verify FencingToken.dfy
```

**Expected**: `Dafny program verifier finished with N verified, 0 errors` (exit 0)

## 2. Verify FencingToken Buggy Variant

```bash
dafny verify docs/verification/dafny/src/FencingTokenBuggy.dfy
```

**Expected**: Verification error about postcondition violation (exit 4)

## 3. Verify TaskLifecycle Module (P2 — Recommended)

```bash
dafny verify docs/verification/dafny/src/TaskLifecycle.dfy
```

**Expected**: `Dafny program verifier finished with N verified, 0 errors` (exit 0)

## 4. Verify TaskLifecycle Buggy Variant

```bash
dafny verify docs/verification/dafny/src/TaskLifecycleBuggy.dfy
```

**Expected**: Verification error about postcondition violation (exit 4)

## 5. Verify CheckpointRecovery Module (P3 — Recommended)

```bash
dafny verify docs/verification/dafny/src/CheckpointRecovery.dfy
```

**Expected**: `Dafny program verifier finished with N verified, 0 errors` (exit 0)

## 6. Verify CheckpointRecovery Buggy Variant

```bash
dafny verify docs/verification/dafny/src/CheckpointRecoveryBuggy.dfy
```

**Expected**: Verification error about postcondition violation (exit 4)

## 7. Compile and Run All Modules

For each non-buggy module (FencingToken, TaskLifecycle, CheckpointRecovery):

```bash
MODULE=FencingToken
dafny translate java "docs/verification/dafny/src/${MODULE}.dfy" --output:"/tmp/${MODULE}"
cd "/tmp/${MODULE}-java"
javac -cp /path/to/DafnyRuntime.jar *.java _System/*.java
java -cp ".:/path/to/DafnyRuntime.jar" "$MODULE"
```

**Expected**: Each module prints output demonstrating correct behavior (token generation, state transitions, checkpoint scanning).

## 8. CI Pipeline Verification

After pushing, verify these CI jobs pass:

- `dafny:verify` — verifies all non-buggy modules (wildcard glob)
- `dafny:verify-buggy` — verifies all buggy variants detect violations (loop)
- `dafny:compile-java` — translates, compiles, and runs all non-buggy modules

## 9. Cross-Reference Check

- [ ] FencingToken contracts match ADR-0014 fencing token model
- [ ] TaskLifecycle transitions match ADR-0014 valid transitions table (13 rows)
- [ ] CheckpointRecovery invariants match TLA+ CheckpointRecovery.tla properties
- [ ] Buggy variants each target the core safety invariant of their module
- [ ] All modules have Main methods with printed output
- [ ] CI `dafny:verify-buggy` job generalized to loop over all *Buggy*.dfy files

## Troubleshooting

- **Z3 timeout**: If verification takes >30s on complex proofs, add helper lemmas or restructure assertions. See R3 in research.md.
- **Java compilation failure**: Ensure `DafnyRuntime.jar` is on the classpath. In CI, use `$(dirname "$(which dafny)")/DafnyRuntime.jar`.
- **`function method` deprecation warning**: In Dafny 4.x, use `function` (compiled by default) instead of `function method`. See R6 in research.md.
