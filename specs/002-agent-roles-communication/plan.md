# Implementation Plan: Agent Roles & Communication Architecture

**Branch**: `002-agent-roles-communication` | **Date**: 2026-02-09 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/002-agent-roles-communication/spec.md`

## Summary

Exploratory feature producing ADRs and/or RFCs that define the
Orthanc agent model: capability grades (executor/organizer), role
taxonomy (architect, merge master, developer), and two communication
channels (textual order/response + git-based codebase modification).

No code is produced. The deliverables are ratified design documents
in `docs/ADR/` and `docs/RFC/`.

## Technical Context

**Deliverable type**: ADRs and RFCs (design documents, not code)
**Language/Version**: N/A (no code produced)
**Primary Dependencies**: N/A
**Storage**: N/A
**Testing**: Constitution compliance review against all 5 principles
**Target Platform**: N/A
**Project Type**: Exploratory research leading to architecture decisions
**Performance Goals**: N/A
**Constraints**: All decisions must comply with the Orthanc Constitution v1.0.0
**Scale/Scope**: 2-4 ADRs/RFCs covering agent tiers, roles, communication channels, and interaction model

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | This spec is self-contained: delivers ADRs/RFCs that are usable without future work. No code dependencies. |
| II. Contract-First Design | PASS | This spec *defines* contracts (agent-to-agent communication, channel message formats). Contract definitions are the primary deliverable. |
| III. Security by Default | PASS | Spec includes Security Considerations section. Protected branch human-gate documented. Agent authentication and audit trail requirements captured. |
| IV. Technology Agnosticism | PASS | Tiers are capability grades, not model bindings. Roles are context ingestion profiles, not provider-specific. No technology coupling. |
| V. Distributed Resilience | PASS | Edge cases cover agent crashes, channel failures, git conflicts. Escalation path required by FR-010. |

**Gate result**: PASS -- no violations. Proceeding to Phase 0.

## Project Structure

### Documentation (this feature)

```text
specs/002-agent-roles-communication/
├── plan.md              # This file
├── research.md          # Phase 0: prior art, patterns, alternatives
├── data-model.md        # Phase 1: entity model for tiers/roles/channels
├── quickstart.md        # Phase 1: how to read and use the ADRs
├── contracts/           # Phase 1: channel message format schemas
└── tasks.md             # Phase 2 output (via /speckit.tasks)
```

### Deliverables (repository root)

```text
docs/
├── ADR/
│   ├── 0010-agent-tiers.md              # Capability grades (executor/organizer)
│   ├── 0011-agent-roles.md              # Role taxonomy and extensibility
│   └── 0012-communication-channels.md   # Two-channel model + routing rules
└── RFC/
    └── (if any decision is deemed premature, downgrade to RFC here)
```

**Structure Decision**: No source code directories. Deliverables are
markdown documents placed in the existing `docs/ADR/` and `docs/RFC/`
directories established in feature 001.

## Complexity Tracking

No constitution violations to justify. All gates pass cleanly.
