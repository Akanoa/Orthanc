# Implementation Plan: ADR Meta-Analysis Remediation

**Branch**: `009-adr-remediation` | **Date**: 2026-02-14 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/009-adr-remediation/spec.md`

## Summary

Resolve all cross-ADR discrepancies, ambiguities, and governance hygiene issues identified in the meta-analysis reports (`docs/meta-analyze/`). This is a pure documentation remediation: no code, no APIs, no data models -- only ADR text updates, supersession metadata, and a new pre-merge checklist.

Four critical discrepancies are resolved with confirmed directions:
1. **Uruk lifecycle**: Introduce dual-mode lifecycle (task-scoped executor + long-lived organizer) across ADR-0013/0014/0018/0021.
2. **Completion signaling**: `task_complete` tool only; ADR-0019 supersedes ADR-0015.
3. **Tag protection**: Tags on protected branches require human approval; ADR-0012 is canonical, ADR-0021 aligns.
4. **Redistribution semantics**: Fencing token rebinding on task redistribution in ADR-0020.

## Technical Context

**Language/Version**: N/A (documentation-only feature -- Markdown files)
**Primary Dependencies**: N/A
**Storage**: N/A
**Testing**: Manual review -- each ADR update verified by cross-reference inspection
**Target Platform**: N/A (documentation)
**Project Type**: Documentation remediation
**Performance Goals**: N/A
**Constraints**: All updates must preserve existing ADR numbering, heading structure, and accepted status
**Scale/Scope**: 9 ADR files modified (0012, 0013, 0014, 0015, 0018, 0019, 0020, 0021, README), 16 functional requirements

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### I. Incremental Complexity

- **Status**: PASS
- This feature is self-contained: it fixes documentation inconsistencies without depending on unimplemented features.
- Each user story (P1/P2/P3) can be delivered and verified independently.
- No premature abstraction: we are fixing existing text, not creating new frameworks.

### II. Contract-First Design

- **Status**: PASS (with note)
- This feature modifies the *documentation* of contracts (ADR descriptions of proto enums, state machines, capability models) but does not modify actual `.proto` files or code interfaces.
- The changes ensure that ADR-level contract descriptions are internally consistent, which is a prerequisite for future contract implementation.

### III. Security by Default

- **Status**: PASS
- The tag protection resolution (FR-007, FR-016) strengthens security by ensuring human approval is consistently required for protected tag operations.
- No new attack surface introduced (documentation-only).

### IV. Technology Agnosticism

- **Status**: PASS
- All changes are at the architectural decision level, technology-agnostic by nature.

### V. Distributed Resilience

- **Status**: PASS
- The Uruk lifecycle resolution (FR-001-004) and redistribution semantics fix (FR-008) improve the clarity of resilience behavior (how Uruks recover, how human interactions survive redistribution).
- No distributed system behavior is being changed, only documented consistently.

## Project Structure

### Documentation (this feature)

```text
specs/009-adr-remediation/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── spec.md              # Feature specification
├── checklists/
│   └── requirements.md  # Spec quality checklist
└── tasks.md             # Phase 2 output (from /speckit.tasks)
```

### Target Files (repository root)

```text
docs/ADR/
├── README.md                              # FR-015: add pre-merge checklist
├── 0012-communication-channels.md         # FR-016: extend validation rules for tags
├── 0013-uruk-execution-model.md           # FR-001, FR-013: dual lifecycle + fix broken link
├── 0014-task-state-and-working-memory.md  # FR-002: organizer checkpoint semantics
├── 0015-capability-model.md               # FR-005: defer completion to ADR-0019
├── 0018-node-comms.md                     # FR-003: routing for long-lived Uruks
├── 0019-uruk-ai-interaction.md            # FR-006: add Supersedes metadata
├── 0020-human-workflow-interaction.md     # FR-008, FR-011, FR-012: redistribution + WaitReason + dedup
└── 0021-agent-git-interaction.md          # FR-004, FR-007, FR-009, FR-010: lifecycle ref + tags + permissions + stateless
```

**Structure Decision**: No source code directories. All changes are to existing Markdown files under `docs/ADR/`. No new files are created except `research.md` (in specs dir) and the pre-merge checklist addition to `docs/ADR/README.md`.

## Phase 1 Design Notes

Since this is a documentation-only remediation, Phase 1 artifacts are adapted:

- **data-model.md**: Not applicable (no entities to model beyond what the spec already defines).
- **contracts/**: Not applicable (no API contracts; the ADRs *describe* contracts but this feature doesn't create new ones).
- **quickstart.md**: Replaced with a concise verification guide for reviewers.

The substantive design work is captured in `research.md` (Phase 0), which documents the exact text changes needed for each ADR, and in the task breakdown (Phase 2, via `/speckit.tasks`).

## Complexity Tracking

No constitution violations to justify. All principles pass cleanly for a documentation-only remediation.
