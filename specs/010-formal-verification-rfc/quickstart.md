# Verification Guide: Formal Verification Tooling RFCs

**Feature**: 010-formal-verification-rfc
**Date**: 2026-02-14

This guide describes how to verify that the RFC documents have been written correctly. Since this is a documentation-only feature, verification is by inspection.

## Pre-Verification

Ensure you are on the `010-formal-verification-rfc` branch and have the latest changes:

```bash
git checkout 010-formal-verification-rfc
git pull origin 010-formal-verification-rfc
```

## Verification Checklist

### 1. Document Existence (SC-001)

Verify all 8 RFC files exist:

```bash
cd docs/RFC
ls -1 0009-formal-verification-tlaplus.md \
      0010-formal-verification-coq.md \
      0011-formal-verification-alloy.md \
      0012-formal-verification-isabelle.md \
      0013-formal-verification-p.md \
      0014-formal-verification-spin.md \
      0015-formal-verification-dafny.md \
      0016-formal-verification-summary.md
```

Expected: all 8 files listed, no errors.

### 2. Per-Tool RFC Completeness (SC-002)

For each tool RFC (0009-0015), verify these sections exist:

- [ ] Overview (tool description and category)
- [ ] Verification Approach (how it works)
- [ ] Strengths (bulleted list)
- [ ] Weaknesses (bulleted list)
- [ ] Learning Curve (time-to-productivity estimate)
- [ ] Industry Adoption (at least 1 real-world deployment with org name)
- [ ] Applicability to Orthanc (protocol mapping table)
- [ ] Specification-to-Implementation Gap
- [ ] Adoption Cost (table with time/prerequisites/maintenance)
- [ ] References

### 3. Consistent Section Structure (SC-002)

Verify all 7 tool RFCs use the same heading structure:

```bash
cd docs/RFC
for f in 0009-formal-verification-*.md 001[0-5]-formal-verification-*.md; do
  echo "=== $f ==="
  grep '^## ' "$f"
done
```

Expected: identical `## ` heading sets across all 7 tool RFCs.

### 4. Comparison Matrix (SC-003)

- [ ] `0016-formal-verification-summary.md` contains a comparison matrix table
- [ ] Matrix scores at least 5 dimensions
- [ ] Scoring methodology is explained before the matrix

### 5. Protocol Mapping (SC-004)

- [ ] At least 5 Orthanc protocols appear in tool RFC protocol mapping tables
- [ ] Summary RFC has a consolidated protocol-to-tool mapping section

### 6. Recommendation (SC-005)

- [ ] Summary RFC identifies a primary recommended tool
- [ ] Recommendation includes at least 3 supporting arguments
- [ ] Optional secondary/complementary recommendation present

### 7. Adoption Costs (SC-006)

- [ ] Summary RFC includes time-to-productivity ranges (weeks/months)
- [ ] Team prerequisites are described
- [ ] Specialist hiring assessment included

### 8. Self-Containedness (SC-007)

- [ ] Any single tool RFC is understandable without reading the others
- [ ] Summary RFC links to all 7 individual tool RFCs
- [ ] No jargon used without definition

### 9. Cross-Reference Integrity

Verify all internal RFC links resolve:

```bash
cd docs/RFC
for f in 00{09,10,11,12,13,14,15,16}-formal-verification-*.md; do
  grep -oP '\[.*?\]\(\K[^)]+' "$f" 2>/dev/null | while read link; do
    if [[ "$link" == *.md ]] && [[ ! -f "$link" ]]; then
      echo "BROKEN: $f -> $link"
    fi
  done
done
```

Expected: no broken links.

## Success Criteria Mapping

| Criterion | How to Verify |
|-----------|---------------|
| SC-001: All 8 documents exist | Section 1 file existence check |
| SC-002: Consistent depth across tool RFCs | Sections 2-3 completeness and structure checks |
| SC-003: Comparison matrix with 5+ dimensions | Section 4 matrix check |
| SC-004: 5+ protocols mapped to tools | Section 5 protocol mapping check |
| SC-005: Primary recommendation with 3+ arguments | Section 6 recommendation check |
| SC-006: Time-to-productivity estimates | Section 7 adoption cost check |
| SC-007: Self-contained documents | Section 8 readability check |
