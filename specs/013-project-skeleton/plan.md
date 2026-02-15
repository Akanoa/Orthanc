# Implementation Plan: Project Skeleton

**Branch**: `013-project-skeleton` | **Date**: 2026-02-15 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/013-project-skeleton/spec.md`

## Summary

Create the foundational project documentation: a comprehensive README.md, a BSD 3-Clause LICENSE file, and a set of architecture documents in `docs/architecture/` that synthesize the project's 22 ADRs into a coherent narrative covering system architecture, agent model, and design philosophy. This feature produces documentation artifacts only — no code, no build files, no configuration.

## Technical Context

**Language/Version**: N/A (documentation-only feature — all deliverables are Markdown)
**Primary Dependencies**: None
**Storage**: N/A
**Testing**: Manual review — verify ADR cross-references, directory structure accuracy, license format
**Target Platform**: GitLab repository (rendered Markdown)
**Project Type**: Documentation
**Performance Goals**: N/A
**Constraints**: All documents must render correctly as GitLab-flavored Markdown; no broken links
**Scale/Scope**: 5 files total (1 README, 1 LICENSE, 3 architecture docs)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Applies? | Compliance | Notes |
|-----------|----------|------------|-------|
| I. Incremental Complexity | Yes | PASS | Self-contained increment: delivers readable project documentation without depending on any future implementation. Compiles (N/A), testable via review. |
| II. Contract-First Design | No | N/A | No component boundaries touched. Documentation only. |
| III. Security by Default | Marginal | PASS | No new attack surface. No endpoints, no credentials. Security considerations: architecture docs must not leak internal secrets or credential formats. |
| IV. Technology Agnosticism | Yes | PASS | Architecture docs describe ratified decisions (ADRs) without coupling to implementation. README references technology choices as decisions, not requirements. |
| V. Distributed Resilience | No | N/A | No distributed components introduced. |
| VI. Formal Verification | No | N/A | No protocols or algorithms introduced. |

**Gate result: PASS** — no violations.

## Project Structure

### Documentation (this feature)

```text
specs/013-project-skeleton/
├── plan.md              # This file
├── research.md          # Phase 0: best practices research
├── data-model.md        # Phase 1: document entity model
├── quickstart.md        # Phase 1: implementation quickstart
├── contracts/           # Phase 1: N/A (no APIs)
└── tasks.md             # Phase 2 output (via /speckit.tasks)
```

### Deliverables (repository root)

```text
README.md                          # NEW — project entry point
LICENSE                            # NEW — BSD 3-Clause license
docs/
├── architecture/                  # NEW — directory
│   ├── 00-overview.md             # NEW — system architecture overview
│   ├── 01-agent-model.md          # NEW — agent roles, capabilities, collaboration
│   └── 02-design-philosophy.md    # NEW — guiding principles narrative
├── ADR/                           # EXISTING — 22 ratified ADRs (unchanged)
├── RFC/                           # EXISTING — RFCs (unchanged)
├── meta-analyze/                  # EXISTING — meta-analysis (unchanged)
└── verification/                  # EXISTING — TLA+ setup (unchanged)
```

**Structure Decision**: Documentation-only layout. No source code directories created. All new files are Markdown placed at repository root (README, LICENSE) or under the new `docs/architecture/` directory. Existing directories are untouched.

### File Descriptions

#### README.md
Sections: Project title and tagline, vision statement, current status (design phase), key concepts (virtual company, agents, nodes, orchestrator), technology decisions summary with ADR links, repository structure map, architecture docs links, contributing guidance, license reference.

#### LICENSE
Standard BSD 3-Clause text. Copyright 2026 Noa. No modifications to the template text.

#### docs/architecture/00-overview.md
High-level system decomposition: control plane (Scala/Pekko), node agents (Rust/Tokio), communication (gRPC/Protobuf), storage (PostgreSQL), authentication (passkey/WebAuthn). Diagrams described in text (ASCII or Mermaid). References: ADR-0001 through ADR-0007, ADR-0009.

#### docs/architecture/01-agent-model.md
Agent capability grades (Executor/Organizer), role taxonomy (Architect, Merge Master, Developer, etc.), communication channels (text + git), task lifecycle (8-state machine), task trees and quotas, human-workflow interaction patterns, AI provider adapter model. References: ADR-0010 through ADR-0016, ADR-0019 through ADR-0021.

#### docs/architecture/02-design-philosophy.md
Narrative presentation of the six constitutional principles for an external audience. Each principle explained with motivation, practical implications for contributors, and examples from the project. Links to constitution (internal), relevant ADRs. References: ADR-0017, ADR-0018, ADR-0022 (for formal verification principle).

## Constitution Re-Check (Post Phase 1 Design)

| Principle | Status | Delta from Pre-Research |
|-----------|--------|------------------------|
| I. Incremental Complexity | PASS | No change. 5 self-contained files, no dependencies on unimplemented features. |
| II. Contract-First Design | N/A | No change. No component boundaries. |
| III. Security by Default | PASS | No change. Research confirmed: no secrets in docs, no credential formats exposed. Architecture docs describe security model at the design level only. |
| IV. Technology Agnosticism | PASS | No change. Docs describe ratified ADR decisions, not implementation coupling. |
| V. Distributed Resilience | N/A | No change. |
| VI. Formal Verification | N/A | No change. |

**Post-design gate: PASS** — design artifacts align with constitution.

## Complexity Tracking

No violations — table not needed.
