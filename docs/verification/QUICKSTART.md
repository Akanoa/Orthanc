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
