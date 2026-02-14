# Research: TLA+ Verification Setup

**Feature**: 012-tlaplus-verification-setup
**Date**: 2026-02-14

## R1: TLC Toolchain Installation

### Decision

Use `tla2tools.jar` (standalone Java archive) as the primary TLC
distribution, with the VS Code extension as the recommended editor
integration.

### Rationale

- `tla2tools.jar` is a single file download from the
  [tlaplus/tlaplus GitHub releases](https://github.com/tlaplus/tlaplus/releases).
  It contains TLC, SANY (parser), PlusCal translator, and TLA2TeX — all
  tools in one archive.
- Requires only JVM 11+ (no native installers, no package managers).
- Command-line invocation: `java -jar tla2tools.jar <Spec>.tla` or
  `java -cp tla2tools.jar tlc2.TLC <Spec>`.
- The [VS Code extension](https://marketplace.visualstudio.com/items?itemName=alygin.vscode-tlaplus)
  (`tlaplus.vscode-ide`) provides syntax highlighting, PlusCal
  translation, and integrated TLC model checking — but it is optional.
  Contributors can use any editor + command-line TLC.

### Alternatives Considered

- **TLA+ Toolbox (Eclipse-based IDE)**: Full-featured but heavyweight.
  Overkill for a setup experiment. The Toolbox uses its own project
  format (`.toolbox/`) which adds complexity. Rejected as the primary
  recommendation; contributors may use it if they prefer.
- **Docker image**: Would simplify JVM dependency but adds Docker as a
  prerequisite. Not worth the indirection for a single JAR file.
- **Homebrew / Chocolatey packages**: Not officially maintained by the
  TLA+ project. Relying on third-party packages introduces version lag.

## R2: TLC Command-Line Usage

### Decision

Use `.cfg` configuration files alongside `.tla` specification files
for reproducible TLC invocations.

### Rationale

TLC accepts two primary modes:
1. **Config file mode**: `java -jar tla2tools.jar -config Spec.cfg Spec.tla`
   — the `.cfg` file declares SPECIFICATION, INVARIANT, and PROPERTY
   directives. This is the reproducible, documented approach.
2. **Inline mode**: Properties can be passed as CLI flags, but this
   makes invocations hard to reproduce and review.

Config file mode is preferred because:
- `.cfg` files are version-controlled alongside `.tla` files.
- Contributors can see exactly which properties are checked without
  reading CLI invocation scripts.
- The VS Code extension reads `.cfg` files natively.

### Key TLC Options

| Option | Purpose |
|--------|---------|
| `-workers auto` | Use all available CPU cores for state exploration |
| `-deadlock` | Report deadlocked states (no enabled actions) |
| `-coverage 1` | Report action coverage statistics every minute |
| `-maxSetSize N` | Override default set enumeration limit |

## R3: Token Ring Sample Specification

### Decision

Write a PlusCal token ring specification with 3 nodes, modeling:
- **Safety invariant**: At most one node holds the token at any time
  (mutual exclusion of token possession).
- **Liveness property**: Every node eventually receives the token
  (fairness / no starvation).

### Rationale

The token ring is a canonical distributed protocol that maps well to
Orthanc's domain (nodes passing responsibility):
- It demonstrates state variables, actions, invariants, and temporal
  properties — all core TLA+ concepts.
- It is small enough to verify exhaustively in seconds.
- The safety invariant ("at most one token holder") is analogous to
  Orthanc's fencing token uniqueness property.
- The liveness property ("every node eventually gets the token") is
  analogous to Orthanc's "every task eventually reaches a terminal
  state" property.

### Buggy Variant

The buggy variant will introduce a known defect: a node that can
duplicate the token when passing it (sets its own `has_token` to TRUE
and also sets the next node's `has_token` to TRUE, violating mutual
exclusion). TLC will produce a counterexample trace showing the exact
step where two nodes simultaneously hold the token.

### Alternatives Considered

- **Mutual exclusion (Peterson's algorithm)**: Classic but focuses on
  shared-memory concurrency, less relevant to distributed Orthanc.
- **Producer-consumer**: Good for bounded buffers but doesn't naturally
  demonstrate liveness properties as clearly as token ring.
- **Leader election**: More complex, harder for a first-time TLA+ user
  to understand in one session.

## R4: Repository Conventions

### Decision

TLA+ specifications live under `docs/verification/tlaplus/` with a
README documenting conventions.

### Rationale

ADR-0022 specifies this path. TLA+ specifications are design
documentation — text files verified by TLC but not part of the
production build. Storing them under `docs/` signals this intent.

### File Naming Convention

| File | Purpose |
|------|---------|
| `<Protocol>.tla` | TLA+ specification module |
| `<Protocol>.cfg` | TLC model checking configuration |
| `README.md` | Directory-level conventions and instructions |

Each `.tla` file includes a header comment block:

```
\* Protocol: <name>
\* ADR(s): <references>
\* Bounded parameters: <constants and their values>
\* Properties checked: <list of INVARIANT and PROPERTY names>
```

## R5: PlusCal vs Raw TLA+

### Decision

Use PlusCal for the sample specification. Document both PlusCal and
the generated TLA+ output for learning purposes.

### Rationale

PlusCal is an imperative-style layer that transpiles to TLA+. It is
the recommended entry point per ADR-0022's adoption strategy:
- Engineers familiar with imperative programming find PlusCal more
  approachable than raw TLA+ (which uses mathematical notation).
- The PlusCal translator is included in `tla2tools.jar`.
- The generated TLA+ code serves as a bridge for learning raw TLA+.
- The VS Code extension can run PlusCal translation automatically.

## References

- [TLA+ GitHub repository](https://github.com/tlaplus/tlaplus)
- [TLA+ VS Code extension](https://github.com/tlaplus/vscode-tlaplus)
- [TLC command-line usage](https://learntla.com/topics/cli.html)
- [TLA+ examples collection](https://github.com/tlaplus/Examples)
- [Learn TLA+](https://learntla.com)
- ADR-0022: Formal Verification Tooling
- RFC-0009: TLA+ Evaluation
- RFC-0016: Formal Verification Summary
