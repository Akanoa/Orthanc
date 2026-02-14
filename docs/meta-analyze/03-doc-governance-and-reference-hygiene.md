# ADR Governance and Reference Hygiene

## 1. Broken Internal ADR Link

### Evidence

- ADR-0013 links to a non-existent file:
  - `docs/ADR/0013-uruk-execution-model.md:11` references `0002-rust-node-agents.md`.
- Existing ADR-0002 file is:
  - `docs/ADR/0002-primary-languages.md`

### Suggested Fix

Update the ADR-0013 link target to `0002-primary-languages.md`.

---

## 2. Supersession Metadata Not Used Where Behavior Changed

### Evidence

- ADR template calls out supersession fields:
  - `docs/ADR/README.md:15`-`docs/ADR/README.md:16`
- Later ADRs introduce behavioral changes that appear to override earlier semantics (for example completion signaling and git operation policies), but no explicit `Supersedes`/`Superseded by` metadata is present.

### Suggested Fix

When a newer ADR changes runtime semantics of an earlier ADR, add explicit supersession metadata and a short “delta” subsection in both ADRs to remove interpretation risk.

---

## 3. Internal Consistency Check Recommendation

### Observation

Several inconsistencies are cross-ADR, but some are intra-ADR (for example policy table vs validation rule in ADR-0012, and redistribution handling in ADR-0020).

### Suggested Process

Add an ADR pre-merge checklist with at least:
1. Cross-reference validation (all internal links resolve).
2. Policy table vs rule text consistency checks.
3. Explicit supersession declaration when changing prior behavior.
4. Contract delta section listing proto enum/value impacts.
