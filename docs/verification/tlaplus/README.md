# TLA+ Verification Specifications

This directory contains TLA+ specifications verified by the TLC model
checker. These are design-time verification artifacts — they prove
properties about protocol designs before implementation begins.

**ADR**: [ADR-0022 — Formal Verification Tooling](../../ADR/0022-formal-verification-tooling.md)
**Quickstart**: [QUICKSTART.md](../QUICKSTART.md)

## Directory Contents

| File | Purpose |
|------|---------|
| `TokenRing.tla` | Sample spec: correct token ring protocol (learning example) |
| `TokenRing.cfg` | TLC configuration for TokenRing |
| `TokenRingBuggy.tla` | Intentionally buggy variant (demonstrates counterexample) |
| `TokenRingBuggy.cfg` | TLC configuration for TokenRingBuggy |

## File Naming Conventions

- `<Protocol>.tla` — TLA+ specification module
- `<Protocol>.cfg` — TLC model checking configuration
- One `.cfg` per `.tla` for reproducible verification

## Header Comment Format

Every `.tla` file MUST include this header block:

```
\* Protocol:           <name>
\* Purpose:            <brief description>
\* ADR(s):             <references to ADRs this spec verifies>
\* Bounded parameters: <model constants and their values>
\* Properties checked:
\*   INVARIANT  <name> (<safety/liveness>)
\*   PROPERTY   <name> (<description>)
```

## Running TLC

Prerequisites: Java 11+ and `tla2tools.jar` (see [QUICKSTART.md](../QUICKSTART.md)).

```bash
# Verify a specification
java -cp tla2tools.jar tlc2.TLC -config <Spec>.cfg <Spec>

# With parallel workers (recommended)
java -cp tla2tools.jar tlc2.TLC -config <Spec>.cfg -workers auto <Spec>
```

## Adding New Specifications

1. Create `<Protocol>.tla` with the header comment block above
2. Create `<Protocol>.cfg` with SPECIFICATION, INVARIANT, and/or PROPERTY directives
3. Run TLC locally to verify all properties pass
4. Update this README's directory contents table
5. Commit both `.tla` and `.cfg` files
