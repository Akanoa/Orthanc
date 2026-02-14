# Verification Guide: ADR Meta-Analysis Remediation

**Feature**: 009-adr-remediation
**Date**: 2026-02-14

This guide describes how to verify that the ADR remediation has been applied correctly. Since this is a documentation-only feature, verification is done by inspection rather than automated tests.

## Pre-Verification

Ensure you are on the `009-adr-remediation` branch and have the latest changes:

```bash
git checkout 009-adr-remediation
git pull origin 009-adr-remediation
```

## Verification Checklist

### 1. Uruk Lifecycle Consistency (FR-001 through FR-004)

Read these files and confirm dual-mode lifecycle is described consistently:

- [ ] **ADR-0013** describes two lifecycle modes: task-scoped (executor) and long-lived (organizer)
- [ ] **ADR-0013** clarifies which roles use which mode (Architect/Analyst = organizer, Developer = executor)
- [ ] **ADR-0014** qualifies "stateless between tasks" to apply only to executor Uruks
- [ ] **ADR-0014** describes redistribution semantics for organizer Uruks
- [ ] **ADR-0018** describes routing table behavior for organizer Uruks receiving sequential assignments
- [ ] **ADR-0021** references ADR-0013 for lifecycle (no independent definition)
- [ ] No ADR contains text stating Uruks are unconditionally task-scoped

### 2. Completion Signaling Consistency (FR-005, FR-006)

- [ ] **ADR-0015** no longer states "final text response" signals completion
- [ ] **ADR-0015** Step 6 references `task_complete` tool (ADR-0019) for completion
- [ ] **ADR-0015** header includes `Superseded by (partial): ADR-0019`
- [ ] **ADR-0019** header includes `Supersedes (partial): ADR-0015`

### 3. Tag Protection Consistency (FR-007, FR-016)

- [ ] **ADR-0012** validation rules enforce `human_approved = true` for both `merge` and `tag` on protected branches
- [ ] **ADR-0021** states tags on protected branches require human approval
- [ ] **ADR-0021** does NOT state tags are exempt from branch protection

### 4. Redistribution Semantics Consistency (FR-008)

- [ ] **ADR-0020** crash recovery section mentions fencing token rebinding
- [ ] **ADR-0020** contains a fencing token rebinding subsection or paragraph
- [ ] **ADR-0020** fencing validation does not unconditionally reject on token mismatch for rebound requests
- [ ] **ADR-0020** consequences section states human responses are preserved across redistribution

### 5. Ambiguity Resolutions (FR-009 through FR-012)

- [ ] **ADR-0021** clarifies `git_branch` is available to any role with `create_branch` permission
- [ ] **ADR-0021** states uncommitted local git state is discarded on task reassignment
- [ ] **ADR-0020** WaitReason enum has a clarifying note about `WAIT_REASON_UNSPECIFIED` coverage
- [ ] **ADR-0020** intervention handling includes directive deduplication by `directive_id`

### 6. Governance and Hygiene (FR-013 through FR-015)

- [ ] **ADR-0013** link to ADR-0002 resolves to `0002-primary-languages.md` (not `0002-rust-node-agents.md`)
- [ ] **ADR-0015** and **ADR-0019** have bidirectional supersession metadata
- [ ] **ADR README** contains a pre-merge checklist with at least 4 items

### 7. Cross-Reference Integrity (SC-002)

Run a link check across all ADR files:

```bash
# From repo root, verify all internal ADR links resolve
cd docs/ADR
for f in *.md; do
  grep -oP '\[.*?\]\(\K[^)]+' "$f" | while read link; do
    if [[ "$link" == *.md ]] && [[ ! -f "$link" ]]; then
      echo "BROKEN: $f -> $link"
    fi
  done
done
```

Expected output: no broken links.

## Success Criteria Mapping

| Criterion | How to Verify |
|-----------|---------------|
| SC-001: Zero contradictions for 4 critical discrepancies | Sections 1-4 above |
| SC-002: All cross-references resolve | Section 7 link check script |
| SC-003: 100% supersession metadata | Section 6 check |
| SC-004: All ambiguities resolved | Section 5 above |
| SC-005: Pre-merge checklist in README | Section 6 check |
| SC-006: Consistent understanding from any single ADR | Full read-through of each modified ADR |
