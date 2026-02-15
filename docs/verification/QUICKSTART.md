# Formal Verification Quickstart

This guide walks you through installing the TLA+ verification toolchain
and running your first model check. No prior TLA+ experience required.

**Time estimate**: Under 2 hours to complete all steps.

## Prerequisites

You need Java 11 or higher installed on your workstation.

```bash
java --version
# Expected: java 11.x.x or higher
```

If Java is not installed, download it from
[adoptium.net](https://adoptium.net/) (recommended) or
[oracle.com](https://www.oracle.com/java/technologies/downloads/).

## Step 1: Download TLC

TLC is the TLA+ model checker. It ships as a single JAR file.

**Quick method** — run the provided script from the repository root:

```bash
# Bash (Linux, macOS, Git Bash on Windows)
./docs/verification/download-tla2tools.sh

# PowerShell (Windows)
.\docs\verification\download-tla2tools.ps1
```

The script downloads `tla2tools.jar`, places it in
`docs/verification/tlaplus/`, and verifies TLC runs. The JAR is
gitignored — each contributor downloads their own copy.

**Manual method** — if you prefer:

1. Go to the [TLA+ releases page](https://github.com/tlaplus/tlaplus/releases)
2. Download `tla2tools.jar` from the latest release
3. Place it in the `docs/verification/tlaplus/` directory
4. Verify: `java -cp docs/verification/tlaplus/tla2tools.jar tlc2.TLC -h`

## Step 2: Install VS Code Extension (Optional)

The TLA+ VS Code extension provides syntax highlighting, PlusCal
translation, and integrated model checking.

1. Open VS Code
2. Go to Extensions (Ctrl+Shift+X)
3. Search for "TLA+" by TLA+ Foundation
4. Click Install

The extension automatically detects `.tla` and `.cfg` files.

## Step 3: Run the Correct Specification

The sample specification models a **token ring protocol** — three
nodes arranged in a ring, passing a token between them. Only one
node can hold the token at any time.

```bash
cd docs/verification/tlaplus/
java -cp tla2tools.jar tlc2.TLC -config TokenRing.cfg -workers auto TokenRing
```

### Expected Output (Pass)

```
Starting...
Computing initial states...
Finished computing initial states: 1 distinct state generated
Checking temporal properties for the complete state space with 3
  total distinct states
Model checking completed. No error has been found.
3 distinct states found
Finished in 01s
```

**What this means**: TLC explored all 3 possible states of the token
ring and verified that:

- **Safety invariant** (`AtMostOneTokenHolder`): At most one node
  holds the token in every reachable state.
- **Liveness property** (`EventuallyAllHold`): Every node eventually
  receives the token (no starvation).

## Step 4: Run the Buggy Specification

The buggy variant has an intentional defect: when a node passes the
token, it "forgets" to release it, so both the sender and receiver
end up holding the token simultaneously.

```bash
java -cp tla2tools.jar tlc2.TLC -config TokenRingBuggy.cfg -workers auto TokenRingBuggy
```

### Expected Output (Counterexample)

```
Starting...
Computing initial states...
Error: Invariant AtMostOneTokenHolder is violated.
Error: The behavior up to this point is:
State 1: <Initial predicate>
holders = {"n1"}

State 2: <PassTokenBuggy line 50, col 5 to line 51, col 44>
holders = {"n1", "n2"}

Finished in 00s
```

### How to Read the Counterexample

TLC produces a **trace** — a sequence of states showing exactly how
the bug manifests:

1. **State 1** (initial): Only node `n1` holds the token.
   `holders = {"n1"}` — this is correct.

2. **State 2** (after `PassTokenBuggy`): Both `n1` and `n2` hold
   the token. `holders = {"n1", "n2"}` — this violates the invariant
   `AtMostOneTokenHolder` (which requires exactly 1 holder).

The bug is on line 50-51 of `TokenRingBuggy.tla`: the action adds
the next node to the holders set (`holders \cup {NextNode(n)}`)
without removing the current holder.

**Fix**: Replace `holders \cup {NextNode(n)}` with `{NextNode(n)}`
to atomically transfer the token instead of duplicating it. This is
exactly what `TokenRing.tla` does correctly (using a single-value
variable instead of a set).

## Step 5: Understanding the Token Ring

The token ring protocol is a classic distributed systems example:

```
    n1 ──token──> n2
    ^              |
    |              v
    n3 <──────────┘
```

- **3 nodes** arranged in a ring: n1 -> n2 -> n3 -> n1
- **1 token** circulates around the ring
- Each node can only pass the token to the next node
- **Safety**: At most one node holds the token (mutual exclusion)
- **Liveness**: Every node eventually gets the token (no starvation)

### Analogy to Orthanc

| Token Ring | Orthanc |
|------------|---------|
| At most one token holder | At most one fencing token owner (no split-brain) |
| Every node eventually holds token | Every task eventually reaches terminal state |
| Token duplication bug | Two agents believing they own the same task |

## Step 6: What's Next?

Now that you've verified your first TLA+ specification, here are
the next steps:

1. **Read the specifications**: Open `TokenRing.tla` and
   `TokenRingBuggy.tla` to understand the TLA+ syntax. The header
   comments explain each section.

2. **Experiment**: Try modifying `TokenRing.tla` — add a 4th node,
   change the initial token holder, or introduce your own bug.

3. **Learn more**:
   - [learntla.com](https://learntla.com) — Interactive tutorial
   - [Lamport's TLA+ Video Course](https://lamport.azurewebsites.net/video/videos.html) — By the creator of TLA+
   - [Specifying Systems](https://lamport.azurewebsites.net/tla/book.html) — The definitive textbook
   - [TLA+ Examples](https://github.com/tlaplus/Examples) — Community examples

4. **Orthanc protocol verification**: The next step is to model
   Orthanc's task lifecycle state machine (ADR-0014) in TLA+. See
   ADR-0022 for the verification policies and target protocols.

---

# Dafny Verification

Dafny is a verification-aware programming language. It uses the Z3 SMT
solver to prove that code satisfies its contracts (`requires`/`ensures`)
at compile time. Verified Dafny code compiles to Java (or other targets)
with mathematical guarantees that the contracts hold for all inputs.

**Time estimate**: Under 2 hours to complete all steps.

## Prerequisites

- **For verification only**: No additional prerequisites beyond Dafny
  itself. The Z3 solver is bundled with the Dafny release.
- **For Java compilation**: Java 21+ is required (`java --version`).
  This is the same JVM already needed for TLC above.

## Step 1: Download Dafny

**Quick method** -- run the provided script from the repository root:

```bash
# Bash (Linux, macOS, Git Bash on Windows)
./docs/verification/download-dafny.sh

# PowerShell (Windows)
.\docs\verification\download-dafny.ps1
```

The script downloads Dafny 4.11.0, extracts it to
`docs/verification/dafny/dafny/`, and verifies `dafny --version` works.
Add the extracted directory to your PATH:

```bash
export PATH="$(pwd)/docs/verification/dafny/dafny:$PATH"
```

**Manual method**:

1. Go to the [Dafny releases page](https://github.com/dafny-lang/dafny/releases/tag/v4.11.0)
2. Download the archive for your platform (e.g., `dafny-4.11.0-x64-ubuntu-22.04.zip`)
3. Extract to `docs/verification/dafny/dafny/`
4. Verify: `dafny --version` (should output `4.11.0`)

**Docker alternative** (no local installation):

```bash
# Windows users: prefix with MSYS_NO_PATHCONV=1
docker run --rm -v "$(pwd)/docs/verification/dafny/src:/work" \
  xtrm0/dafny:4.11.0 dafny verify /work/MonotonicCounter.dfy
```

## Step 2: Verify the Correct Module

The sample module implements a **monotonic counter** -- a counter
that can only increase, never decrease. This is directly relevant to
fencing tokens in Orthanc (monotonically increasing values that prevent
split-brain scenarios).

```bash
dafny verify docs/verification/dafny/src/MonotonicCounter.dfy
```

### Expected Output (Pass)

```
Dafny program verifier finished with 5 verified, 0 errors
```

**What this means**: The Z3 solver proved that all contracts hold for
every possible input:

- `constructor()`: The counter starts at zero (`ensures value == 0`)
- `Increment(amount)`: Adding a positive amount produces a strictly
  larger value (`ensures value > old(value)`)
- `IncrementBy(steps)`: Incrementing by N steps via a loop produces
  the same result as adding N directly, and the loop terminates

### Key Dafny Concepts in This Module

| Concept | Keyword | Purpose |
|---------|---------|---------|
| Precondition | `requires` | What must be true before a method runs |
| Postcondition | `ensures` | What the method guarantees after it runs |
| Loop invariant | `invariant` | What remains true on every loop iteration |
| Termination | `decreases` | Proves the loop eventually finishes |

## Step 3: Verify the Buggy Variant

The buggy variant has an intentional defect: the `Increment` method's
precondition is weakened from `amount > 0` to `amount >= 0`, but the
postcondition still claims `value > old(value)` (strict monotonicity).
When `amount == 0`, the value stays the same, violating strict
monotonicity.

```bash
dafny verify docs/verification/dafny/src/MonotonicCounterBuggy.dfy
```

### Expected Output (Contract Violation)

```
MonotonicCounterBuggy.dfy(38,2): Error: a postcondition could not be proved on this return path
MonotonicCounterBuggy.dfy(37,18): Related location: this is the postcondition that could not be proved

Dafny program verifier finished with 4 verified, 1 error
```

**How to read the error**: The verifier found that the postcondition
`ensures value > old(value)` on line 37 cannot be proved because the
precondition `requires amount >= 0` allows `amount == 0`, which makes
`value == old(value)` (not strictly greater). The fix is to restore
`requires amount > 0`.

## Step 4: Translate to Java and Compile

Dafny code can be translated to Java source and then compiled to
bytecode. This is a two-step process because the Dafny verifier does
not include a JDK.

### Translate to Java source

```bash
dafny translate java docs/verification/dafny/src/MonotonicCounter.dfy \
  --output:out/MonotonicCounter
```

This produces `out/MonotonicCounter-java/` containing generated `.java`
files and a `DafnyRuntime.jar` reference.

### Compile with javac

```bash
# Find DafnyRuntime.jar in your Dafny installation
DAFNY_RUNTIME="docs/verification/dafny/dafny/DafnyRuntime.jar"

cd out/MonotonicCounter-java/
javac -cp "$DAFNY_RUNTIME" *.java _System/*.java
```

The generated `.class` files can be used as a standard JVM library.

## Step 5: What's Next?

1. **Read the source**: Open `MonotonicCounter.dfy` to see the full
   contract annotations and loop invariant.

2. **Experiment**: Try changing a contract -- weaken a precondition or
   strengthen a postcondition -- and see how the verifier responds.

3. **Learn more**:
   - [dafny.org](https://dafny.org) -- Official documentation
   - [Dafny Reference Manual](https://dafny.org/dafny/DafnyRef/DafnyRef)
   - [rise4fun Dafny tutorial](https://rise4fun.com/Dafny/tutorial/Guide)

4. **Orthanc algorithm verification**: See the verified modules below
   for fencing tokens, task lifecycle, and checkpoint recovery.

---

## Verified Modules

The following Dafny modules verify critical Orthanc algorithms as
mandated or recommended by ADR-0022.

### Fencing Token Validation (Mandatory per ADR-0022)

Proves monotonic token generation and the WriteExclusion invariant:
a stale token can never produce a successful write.

```bash
# Verify correct module
dafny verify docs/verification/dafny/src/FencingToken.dfy

# Verify buggy variant detects weakened guard
dafny verify docs/verification/dafny/src/FencingTokenBuggy.dfy
# Expected: 1 error (postcondition violation)

# Compile and run
dafny translate java docs/verification/dafny/src/FencingToken.dfy \
  --output:out/FencingToken
cd out/FencingToken-java/
javac -cp "$DAFNY_RUNTIME" *.java _System/*.java
java -cp ".:$DAFNY_RUNTIME" FencingToken
```

Expected output:
```
Token 1: 1
Token 2: 2
Token 3: 3
ValidateWrite(3, 3) = true (expected: true)
ValidateWrite(1, 3) = false (expected: false)
ValidateWrite(2, 3) = false (expected: false)
```

### Task Lifecycle State Machine (Recommended per ADR-0022)

Proves that only the 13 legal transitions from ADR-0014 are accepted,
terminal states are absorbing, and redistribution requires retries
remaining.

```bash
# Verify correct module
dafny verify docs/verification/dafny/src/TaskLifecycle.dfy

# Verify buggy variant detects missing retry guard
dafny verify docs/verification/dafny/src/TaskLifecycleBuggy.dfy
# Expected: 1 error (postcondition violation)

# Compile and run
dafny translate java docs/verification/dafny/src/TaskLifecycle.dfy \
  --output:out/TaskLifecycle
cd out/TaskLifecycle-java/
javac -cp "$DAFNY_RUNTIME" *.java _System/*.java
java -cp ".:$DAFNY_RUNTIME" TaskLifecycle
```

### Checkpoint Recovery Algorithm (Recommended per ADR-0022)

Proves that LastValidStep correctly finds the highest step among valid
(non-corrupted) entries, falls back to 0 when all entries are corrupted,
and never returns a corrupted entry.

```bash
# Verify correct module
dafny verify docs/verification/dafny/src/CheckpointRecovery.dfy

# Verify buggy variant detects ignored validity flag
dafny verify docs/verification/dafny/src/CheckpointRecoveryBuggy.dfy
# Expected: 1 error (postcondition violation)

# Compile and run
dafny translate java docs/verification/dafny/src/CheckpointRecovery.dfy \
  --output:out/CheckpointRecovery
cd out/CheckpointRecovery-java/
javac -cp "$DAFNY_RUNTIME" *.java _System/*.java
java -cp ".:$DAFNY_RUNTIME" CheckpointRecovery
```

Expected output:
```
Empty log: LastValidStep = 0 (expected: 0)
All valid [1,2,3]: LastValidStep = 3 (expected: 3)
Last corrupted [1,2,3*]: LastValidStep = 2 (expected: 2)
All corrupted [1*,2*,3*]: LastValidStep = 0 (expected: 0)
Mixed [1,2*,3,4*,5*]: LastValidStep = 3 (expected: 3)
Single valid [42]: LastValidStep = 42 (expected: 42)
Single corrupted [42*]: LastValidStep = 0 (expected: 0)
```

## Dafny Troubleshooting

### Z3 solver times out

If verification hangs or reports a timeout, the Z3 solver cannot find a
proof. Common fixes:

- **Add ghost code**: Helper lemmas that break complex proofs into
  smaller steps the solver can handle.
- **Add `assert` statements**: Intermediate assertions guide the solver
  through the proof.
- **Restructure the proof**: Split large methods into smaller ones with
  their own contracts.
- **Add `{:vcs_split_on_every_assert}` attribute**: Forces the solver
  to check assertions independently.

### Dafny verifier works but Java compilation fails

This should not happen by design -- Dafny's type system is sound, so
verified code always produces valid Java source. If compilation fails:

- Ensure `DafnyRuntime.jar` is on the classpath
- Ensure Java 21+ is installed
- Check that the `dafny translate java` step completed without errors

### Version mismatch

The Dafny version is pinned to 4.11.0. To upgrade:

1. Update the version in `docs/verification/download-dafny.sh` and
   `docs/verification/download-dafny.ps1`
2. Update the Docker image tag in `.gitlab-ci.yml`
3. Re-run verification on all modules to confirm compatibility
4. Commit all changes together

### Windows: Docker path mangling

On Windows with Git Bash / MSYS, Docker volume mount paths like `/work`
get rewritten. Prefix Docker commands with:

```bash
MSYS_NO_PATHCONV=1 docker run --rm -v "$(pwd)/docs/verification/dafny/src:/work" ...
```

---

## Troubleshooting

### TLC reports "OutOfMemoryError"

TLC explores states in memory. For large state spaces, increase the
JVM heap:

```bash
java -Xmx4g -cp tla2tools.jar tlc2.TLC -config Spec.cfg Spec
```

Or reduce the model's bounded parameters (e.g., fewer nodes).

### TLC reports "Parse Error"

- Ensure the module name in the file matches the filename
  (e.g., `MODULE TokenRing` in `TokenRing.tla`)
- Check for unbalanced comment delimiters (`\*` for line comments,
  `(* ... *)` for block comments)
- Module header must use exactly the right number of dashes:
  `---- MODULE Name ----`

### TLC hangs or takes very long

The state space may be too large. Use bounded model checking:
- Reduce constant values (fewer nodes, smaller sets)
- Add state constraints in the `.cfg` file
- Use `-workers auto` for multi-core parallelism
