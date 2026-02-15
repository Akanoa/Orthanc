# Research: Dafny Toolchain Setup

**Feature**: 017-dafny-toolchain-setup
**Date**: 2026-02-15

## R1: Dafny Toolchain Distribution

### Decision

Use the community Docker image `xtrm0/dafny:4.11.0` for CI verification
jobs. For local development, contributors download the Dafny release
archive from GitHub.

### Rationale

- **Version**: Dafny 4.11.0 (latest stable at time of research).
- **Docker image**: No official `dafnylang/dafny` image exists on Docker
  Hub. The community image `xtrm0/dafny:4.11.0` bundles the Dafny
  verifier, compiler, and Z3 SMT solver. Confirmed working via direct
  testing.
- **Local install**: Dafny releases are available as platform-specific
  archives from [github.com/dafny-lang/dafny/releases](https://github.com/dafny-lang/dafny/releases).
  Each archive contains the `dafny` binary, `DafnyServer`, and the
  bundled Z3 solver. No separate Z3 installation required.
- **JVM dependency**: The Dafny verifier does NOT require Java. Java is
  only needed for compiling Dafny to Java bytecode (a separate step).

### Alternatives Considered

- **Official Docker image**: Does not exist. `dafnylang/dafny` is not
  published on Docker Hub.
- **Build from source**: Requires .NET SDK, much heavier. Rejected for
  contributor convenience.
- **dotnet tool install**: Dafny can be installed as a .NET global tool
  (`dotnet tool install --global dafny`), but this requires .NET SDK
  as a prerequisite. Rejected because contributors already have JVM
  (for TLC) but may not have .NET.

## R2: Dafny CLI Commands

### Decision

Use `dafny verify` for verification and `dafny translate java` for
Java source generation. Compilation to bytecode uses a separate JDK
image.

### Key Commands (verified via Docker testing)

| Command | Purpose | Exit Code |
|---------|---------|-----------|
| `dafny --version` | Print version | 0 |
| `dafny verify <file>.dfy` | Verify contracts with Z3 | 0 = pass, 4 = verification error |
| `dafny translate java <file>.dfy --output:<dir>` | Generate Java source | 0 = success |
| `dafny build --target:java <file>.dfy` | Verify + compile to .class | Requires JDK (fails in Dafny image) |

### Verification Output

Successful verification:
```
Dafny program verifier finished with 6 verified, 0 errors
```

Failed verification (contract violation):
```
MonotonicCounterBuggy.dfy(18,24): Error: a postcondition could not be proved on this return path
MonotonicCounterBuggy.dfy(17,14): Related location: this is the postcondition that could not be proved
Dafny program verifier finished with 5 verified, 1 error
```

### Translation Output

`dafny translate java` produces a `<output>-java/` directory containing:
- Generated `.java` files (one per Dafny class/module)
- A `.dtr` metadata file
- Runtime support classes from `dafny.jar` (Dafny runtime library)

The generated Java files import `dafny.*` types and require the Dafny
runtime JAR on the classpath for compilation and execution.

## R3: Two-Image CI Strategy

### Decision

Use two specialized Docker images in CI:
1. **Dafny image** (`xtrm0/dafny:4.11.0`): For `dafny verify` jobs.
2. **JDK image** (`eclipse-temurin:21-jdk-alpine`): For Java compilation
   of translated Dafny output.

### Rationale

- The Dafny Docker image bundles Z3 and the verifier but has NO JDK
  installed. `dafny build --target:java` fails with a missing `javac`
  error.
- The JDK image (`eclipse-temurin:21-jdk-alpine`) is already used by
  TLC jobs. Reusing it for Java compilation keeps the image set minimal.
- Verification and compilation are independent concerns: verification
  proves correctness, compilation produces artifacts. Running them in
  separate images with separate jobs provides clear pipeline semantics.

### Confirmed via Testing

```
$ docker run --rm xtrm0/dafny:4.11.0 dafny build --target:java /work/MonotonicCounter.dfy
Error: Java compiler (javac) not found
```

This confirms the two-image strategy is necessary, not just a design
preference.

## R4: Monotonic Counter Sample Module

### Decision

Implement a `MonotonicCounter` class in Dafny demonstrating core
verification features: `requires`/`ensures` contracts, loop invariants,
and `decreases` termination measures.

### Sample Module Design

```dafny
class MonotonicCounter {
  var value: nat

  constructor()
    ensures value == 0

  method Increment(amount: nat)
    requires amount > 0
    modifies this
    ensures value == old(value) + amount
    ensures value > old(value)  // monotonicity

  method IncrementBy(steps: nat)
    requires steps > 0
    modifies this
    ensures value == old(value) + steps
    // Uses loop with invariant and decreases clause
}
```

### Verified Results

- **Correct module**: 6 verified, 0 errors (exit code 0)
- **Buggy variant** (weakened precondition `amount >= 0` instead of
  `amount > 0`, but postcondition still claims `value > old(value)`):
  5 verified, 1 error (exit code 4). Verifier reports: "a postcondition
  could not be proved" for `ensures value > old(value)`.

### Why Monotonic Counter

- Directly relevant to fencing tokens (first mandatory Dafny target per
  ADR-0022): fencing tokens are monotonically increasing values.
- Demonstrates all four core Dafny concepts (`requires`, `ensures`,
  `invariant`, `decreases`) in a minimal module.
- Small enough for fast verification (<1 second) but non-trivial enough
  to show meaningful contract checking.

## R5: Windows/MSYS Path Considerations

### Finding

Docker commands on Windows with Git Bash / MSYS require
`MSYS_NO_PATHCONV=1` to prevent path mangling. Without it, Docker
volume mount paths like `/work` get rewritten to
`C:/Program Files/Git/work`.

### Impact

Download scripts and documentation must note this requirement for
Windows users. CI runs on Linux runners and is unaffected.

## R6: Dafny Version Pinning

### Decision

Pin Dafny to version 4.11.0 in the download script and CI
configuration. Document the upgrade procedure.

### Rationale

- Dafny verification results may change between versions (Z3 solver
  updates, new verification strategies).
- Pinning ensures reproducible verification across contributor
  workstations and CI.
- The TLA+ setup uses a similar pattern (downloading a specific
  `tla2tools.jar` release).

## References

- [Dafny GitHub releases](https://github.com/dafny-lang/dafny/releases)
- [Dafny documentation](https://dafny.org)
- [Dafny CLI reference](https://dafny.org/dafny/DafnyRef/DafnyRef#sec-dafny-commands)
- [Docker Hub: xtrm0/dafny](https://hub.docker.com/r/xtrm0/dafny)
- ADR-0022: Formal Verification Tooling
