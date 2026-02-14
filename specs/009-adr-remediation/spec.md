# Feature Specification: ADR Meta-Analysis Remediation

**Feature Branch**: `009-adr-remediation`
**Created**: 2026-02-14
**Status**: Draft
**Input**: User description: "Resolve all cross-ADR discrepancies, ambiguities, and governance hygiene issues identified in the meta-analysis reports (docs/meta-analyze/)."

## Clarifications

### Session 2026-02-14

- Q: Should ADR-0012's validation rules section be extended to enforce `human_approved = true` for `tag` operations on protected branches (aligning rules with its own policy table), or should tag protection enforcement be delegated elsewhere? → A: Extend ADR-0012 validation rules to also enforce `human_approved = true` for `tag` on protected branches (align rules with table).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Resolve Core Runtime Conflicts (Priority: P1)

As the project architect, I need the Uruk lifecycle model and task completion protocol to be consistent across all ADRs so that implementers can build the runtime without encountering contradictory requirements.

**Why this priority**: These two conflicts (Uruk lifecycle and completion signaling) shape the foundational runtime behavior. Every other subsystem depends on a single coherent answer for how Uruks live and how tasks terminate.

**Independent Test**: Can be verified by reading ADR-0013, ADR-0014, ADR-0018, ADR-0019, ADR-0021 and confirming that all sections consistently describe the same lifecycle and completion semantics, with no contradictory statements remaining.

**Acceptance Scenarios**:

1. **Given** ADR-0013/0014/0018 describe task-scoped Uruks, **When** the remediation is applied, **Then** these ADRs are updated to also describe long-lived organizer Uruks (Architect, Analyst) that retain workspace and state across task assignments, while executor Uruks remain task-scoped.
2. **Given** ADR-0021 introduces long-lived organizer Uruks, **When** the remediation is applied, **Then** ADR-0021 references the updated lifecycle model in ADR-0013 rather than introducing it independently.
3. **Given** ADR-0015 allows task completion by final text response, **When** the remediation is applied, **Then** ADR-0015 is updated to defer to ADR-0019's `task_complete` tool-only completion rule, with explicit supersession metadata added to both ADRs.
4. **Given** ADR-0019 requires explicit `task_complete` tool invocation, **When** the remediation is applied, **Then** ADR-0019 contains a `Supersedes` note referencing the completion semantics in ADR-0015.

---

### User Story 2 - Resolve Security Policy Conflicts (Priority: P1)

As the project architect, I need git operation policies (branch protection, tag protection, human approval requirements) to be consistent across ADRs so that security boundaries are unambiguous for implementers.

**Why this priority**: Contradictory security policies create exploitable gaps. If one ADR says tags need human approval and another exempts them, the implemented behavior depends on which ADR the developer reads first.

**Independent Test**: Can be verified by reading ADR-0012 and ADR-0021 and confirming that tag protection policy is stated identically in both, with one canonical source and the other referencing it.

**Acceptance Scenarios**:

1. **Given** ADR-0012 states protected tags require human approval, **When** the remediation is applied, **Then** ADR-0021 is updated to align with ADR-0012: tags on protected branches require human approval.
2. **Given** ADR-0021 currently states tags are not subject to branch protection rules, **When** the remediation is applied, **Then** that statement is replaced with a reference to ADR-0012's protection policy table as the canonical source.
3. **Given** ADR-0012's validation rules only mention `merge` operations but its policy table also lists `tag` as requiring human approval on protected branches, **When** the remediation is applied, **Then** ADR-0012's validation rules section is extended to enforce `human_approved = true` for `tag` operations on protected branches, eliminating the intra-ADR inconsistency.

---

### User Story 3 - Resolve Human Interaction Redistribution Semantics (Priority: P1)

As the project architect, I need human interaction request behavior during task redistribution to be internally consistent within ADR-0020 so that the fencing model is implementable without contradictions.

**Why this priority**: This is an intra-ADR contradiction that directly impacts user experience (human approvals lost vs preserved) and audit trail integrity.

**Independent Test**: Can be verified by reading ADR-0020 and confirming that crash recovery, fencing validation, and consequence sections all describe the same redistribution behavior.

**Acceptance Scenarios**:

1. **Given** ADR-0020 states both that pending requests survive redistribution and that fencing token mismatch causes rejection, **When** the remediation is applied, **Then** ADR-0020 is updated to specify that pending interaction requests are rebound to the new fencing token upon task redistribution.
2. **Given** the rebinding approach is chosen, **When** the remediation is applied, **Then** the fencing validation section describes a rebinding step that occurs during redistribution before response delivery.
3. **Given** the rebinding approach is chosen, **When** the remediation is applied, **Then** the consequences section is updated to reflect that human responses are preserved across redistribution.

---

### User Story 4 - Resolve Ambiguities and Open Questions (Priority: P2)

As the project architect, I need the four identified ambiguities (role permissions vs git capabilities, local workspace state vs stateless recovery, WaitReason coverage, directive idempotency) to have clear, documented answers so that implementers do not need to make ad-hoc design decisions.

**Why this priority**: These are not outright contradictions but underspecified areas that will cause implementation divergence if left unresolved.

**Independent Test**: Can be verified by reading each affected ADR and confirming the ambiguous sections have been clarified with explicit statements that remove interpretive doubt.

**Acceptance Scenarios**:

1. **Given** ADR-0011 grants `create_branch` to Developers and Merge Masters while ADR-0021 describes branch creation as organizer/Architect capability, **When** the remediation is applied, **Then** ADR-0021 is updated to clarify that branch creation capability is available to any role with the `create_branch` permission (per ADR-0011), not limited to Architects.
2. **Given** ADR-0013/0014 assume stateless recovery while ADR-0021 notes uncommitted local state persists after failures, **When** the remediation is applied, **Then** ADR-0021 includes explicit guidance on how non-checkpointed local git state is handled during task reassignment (e.g., discarded as unrecoverable, consistent with the stateless recovery model).
3. **Given** ADR-0014 lists WAITING reasons and ADR-0020 defines a `WaitReason` enum with only child-task and human-interaction values, **When** the remediation is applied, **Then** ADR-0020's enum is extended or a note is added clarifying that `WAIT_REASON_UNSPECIFIED` covers AI-response waiting and any other pre-existing WAITING causes.
4. **Given** ADR-0018 treats directive replay as harmless while ADR-0020 appends intervention guidance to working memory, **When** the remediation is applied, **Then** ADR-0020 specifies that Uruks deduplicate `DIRECTIVE_HUMAN_INTERVENTION` directives by directive ID before appending to working memory.

---

### User Story 5 - Fix Document Governance and Reference Hygiene (Priority: P3)

As the project architect, I need all internal ADR references to resolve correctly and supersession metadata to be present where one ADR changes behavior defined in another, so that the ADR corpus is navigable and self-consistent.

**Why this priority**: Governance issues don't block implementation directly but degrade the ADR corpus as a reliable reference over time. Fixing them now prevents compounding confusion.

**Independent Test**: Can be verified by checking that all internal links resolve, all behavioral supersessions have explicit metadata, and a pre-merge checklist process is documented.

**Acceptance Scenarios**:

1. **Given** ADR-0013 references `0002-rust-node-agents.md` which does not exist, **When** the remediation is applied, **Then** the link is updated to `0002-primary-languages.md`.
2. **Given** no ADRs currently use `Supersedes`/`Superseded by` metadata, **When** the remediation is applied, **Then** every ADR pair where behavioral supersession occurred has explicit metadata added (at minimum: ADR-0019 supersedes ADR-0015 on completion signaling).
3. **Given** intra-ADR inconsistencies exist (ADR-0012 policy table vs validation rules, ADR-0020 redistribution sections), **When** the remediation is applied, **Then** these internal inconsistencies are resolved as part of the substantive fixes above.
4. **Given** no ADR pre-merge checklist exists, **When** the remediation is applied, **Then** the ADR README is updated with a pre-merge checklist covering: cross-reference validation, policy-table-vs-rule-text consistency, supersession declaration, and proto enum value conflict checks.

### Edge Cases

- What happens if fixing one ADR's text creates a new conflict with a third ADR not identified in the meta-analysis? Each ADR update must be cross-checked against all ADRs it references, not just the pair identified in the report.
- What happens if an ADR section targeted for update has been modified on another branch since the meta-analysis was produced? The remediation branch should be rebased on latest main before finalizing.
- What happens if adding supersession metadata to an older ADR changes its effective status? Supersession metadata should note which specific sections/rules are superseded, not the entire ADR.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: ADR-0013 MUST be updated to define two Uruk lifecycle modes: task-scoped (executor) and long-lived (organizer), with clear rules for which agent roles use which mode. The authoritative source for role-to-grade mapping is ADR-0010 (capability grades) and ADR-0011 (role taxonomy).
- **FR-002**: ADR-0014 MUST be updated to describe checkpoint and redistribution semantics for long-lived organizer Uruks. Task-specific working memory remains per-task and control-plane-persisted. "Uruk-level context" (workspace and local clone state) persists across task boundaries on the same Uruk instance but is reconstructed (not transferred) on redistribution.
- **FR-003**: ADR-0018 MUST be updated to describe routing table behavior for long-lived Uruks that receive sequential task assignments without termination between tasks.
- **FR-004**: ADR-0021 MUST reference the updated lifecycle model in ADR-0013 rather than introducing its own lifecycle definition.
- **FR-005**: ADR-0015 MUST be updated to remove or qualify the "final text response completes task" rule, deferring to ADR-0019's `task_complete` tool requirement.
- **FR-006**: ADR-0019 MUST include a `Supersedes` metadata entry referencing the completion signaling rule in ADR-0015.
- **FR-007**: ADR-0021 MUST be updated to state that tags on protected branches require human approval, consistent with ADR-0012's protection policy table.
- **FR-008**: ADR-0020 MUST be updated so that all sections (crash recovery, fencing validation, consequences) consistently describe fencing token rebinding on task redistribution.
- **FR-009**: ADR-0021 MUST clarify that `git_branch` capability is available to any role with the `create_branch` permission per ADR-0011, not limited to Architects.
- **FR-010**: ADR-0021 MUST specify that non-checkpointed local git state is discarded on task reassignment, consistent with the stateless recovery model in ADR-0013/0014.
- **FR-011**: ADR-0020 MUST clarify `WaitReason` enum coverage for pre-existing WAITING causes (AI response waiting covered by `WAIT_REASON_UNSPECIFIED` or explicit new values).
- **FR-012**: ADR-0020 MUST specify that `DIRECTIVE_HUMAN_INTERVENTION` directives are deduplicated by directive ID before appending to working memory.
- **FR-013**: ADR-0013 MUST have its broken link to `0002-rust-node-agents.md` updated to `0002-primary-languages.md`.
- **FR-014**: All ADR pairs with behavioral supersession MUST have explicit `Supersedes`/`Superseded by` metadata added to both ADRs.
- **FR-015**: The ADR README MUST be updated with a pre-merge checklist for new or modified ADRs.
- **FR-016**: ADR-0012 MUST have its validation rules section extended to enforce `human_approved = true` for `tag` operations on protected branches, aligning the rules with its own protection policy table.

### Key Entities

- **ADR (Architecture Decision Record)**: A versioned document capturing a specific architectural decision, its context, rationale, and consequences. Key attributes: number, title, status, date, supersession metadata.
- **Supersession Pair**: A relationship between two ADRs where a newer ADR changes behavioral semantics defined in an older one. Requires bidirectional metadata.
- **Pre-Merge Checklist**: A validation process applied before merging ADR changes, ensuring cross-reference integrity, policy consistency, and supersession declarations.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Zero contradictory statements remain across the ADR corpus for the four critical discrepancies (Uruk lifecycle, completion signaling, tag protection, redistribution semantics).
- **SC-002**: All internal ADR cross-references resolve to existing files (zero broken links).
- **SC-003**: 100% of behavioral supersession relationships have explicit bidirectional metadata in both the superseding and superseded ADRs.
- **SC-004**: Every ambiguity identified in the meta-analysis report 02 has an explicit resolution documented in the relevant ADR (zero open questions remaining from the report).
- **SC-005**: A pre-merge checklist exists in the ADR README with at least 4 validation items (cross-references, policy consistency, supersession declaration, proto enum conflicts).
- **SC-006**: An implementer reading any single ADR can follow references to reach a consistent, non-contradictory understanding of the system behavior it describes.

## Assumptions

- The meta-analysis reports (docs/meta-analyze/) are comprehensive and no additional critical discrepancies exist beyond those identified. However, each ADR update will be cross-checked against its direct references as a safeguard.
- ADR status remains "Accepted" for all updated ADRs; no ADR is being deprecated or rejected, only amended for consistency.
- Proto enum values referenced in ADRs are documentation-level only at this stage; no .proto files need to be modified as part of this remediation (proto changes will occur during implementation features).
- The resolution directions for all four critical discrepancies have been confirmed by the project owner: long-lived organizer Uruks (B), `task_complete` tool only (A), tags require human approval (A), fencing token rebinding on redistribution (A).
