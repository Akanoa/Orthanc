# Verification Guide: Formal Verification Tooling ADR

**Feature**: 011-formal-verification-adr
**Date**: 2026-02-14

This guide describes how to verify that ADR-0022 has been written correctly. Since this is a documentation-only feature, verification is by inspection.

## Pre-Verification

Ensure you are on the `011-formal-verification-adr` branch and have the latest changes:

```bash
git checkout 011-formal-verification-adr
git pull origin 011-formal-verification-adr
```

## Verification Checklist

### 1. Document Existence (SC-001)

Verify the ADR file exists:

```bash
ls docs/ADR/0022-formal-verification-tooling.md
```

Expected: file exists, no errors.

### 2. ADR Format Compliance (SC-001)

Verify the ADR follows the established format:

```bash
grep '^## ' docs/ADR/0022-formal-verification-tooling.md
```

Expected headings (minimum):
- `## Context`
- `## Decision`
- `## Consequences`
- `## Alternatives Considered`
- `## Constitution Compliance`

### 3. Cross-References to Prior ADRs (SC-002)

Verify references to dependent ADRs:

```bash
grep -c 'ADR-0013\|ADR-0014\|ADR-0020' docs/ADR/0022-formal-verification-tooling.md
```

Expected: at least 3 matches (all three ADRs referenced).

### 4. Cross-References to RFC Series (SC-002)

Verify references to the RFC evaluation series:

```bash
grep -c 'RFC-0009\|RFC-0015\|RFC-0016' docs/ADR/0022-formal-verification-tooling.md
```

Expected: at least 3 matches (key RFCs referenced).

### 5. Verification Policy Table (SC-003)

- [ ] ADR contains a table mapping each protocol to its verification requirements
- [ ] Table covers all 5 protocols (task lifecycle, fencing tokens, checkpoint recovery, human interaction, escalation chains)
- [ ] Each row specifies mandatory vs. recommended for both TLA+ and Dafny

### 6. Repository Paths (SC-004)

Verify the ADR specifies artifact locations:

```bash
grep -c 'docs/verification/tlaplus\|verification/dafny' docs/ADR/0022-formal-verification-tooling.md
```

Expected: at least 2 matches (both paths mentioned).

### 7. Self-Containedness (SC-005)

- [ ] A reader can understand the decision without reading the full RFC series
- [ ] The ADR explains WHY TLA+ and Dafny were chosen (not just WHAT was chosen)
- [ ] The Context section summarizes the evaluation that led to this decision
- [ ] Alternatives Considered explains why other tools were rejected

### 8. Header Fields

Verify standard ADR header fields:

- [ ] Status field is "Accepted"
- [ ] Date field is present
- [ ] Feature field matches "011-formal-verification-adr"
- [ ] Depends on field lists ADR-0013, ADR-0014, ADR-0020

### 9. README Cross-Reference

Verify the ADR README is updated:

```bash
grep '0022' docs/ADR/README.md
```

Expected: ADR-0022 appears in the README listing.

## Success Criteria Mapping

| Criterion | How to Verify |
|-----------|---------------|
| SC-001: ADR-0022 exists and follows ADR format | Sections 1-2 |
| SC-002: References all relevant ADRs and RFCs | Sections 3-4 |
| SC-003: Verification policy table present | Section 5 |
| SC-004: Repository paths specified | Section 6 |
| SC-005: Self-contained document | Section 7 |
