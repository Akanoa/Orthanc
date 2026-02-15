# Data Model: Project Skeleton

**Feature**: 013-project-skeleton
**Date**: 2026-02-15

## Overview

This feature produces documentation artifacts only. The "entities" are the documents themselves and their relationships. No database tables, no API types, no runtime data structures.

## Document Entities

### README.md

| Attribute | Description |
|-----------|-------------|
| Location | Repository root (`/README.md`) |
| Format | GitHub/GitLab-flavored Markdown |
| Audience | New visitors, potential contributors, evaluators |
| Dependencies | Links to `docs/architecture/*.md`, `docs/ADR/*.md` |
| Update trigger | New top-level directories, major status changes, new architecture docs |

### LICENSE

| Attribute | Description |
|-----------|-------------|
| Location | Repository root (`/LICENSE`) |
| Format | Plain text (SPDX BSD-3-Clause) |
| Audience | Legal reviewers, contributors, downstream users |
| Dependencies | None |
| Update trigger | Copyright holder change (unlikely), year range update |

### Architecture Documents

| Attribute | Description |
|-----------|-------------|
| Location | `docs/architecture/` |
| Format | GitLab-flavored Markdown with Mermaid diagrams |
| Audience | Technical readers (architects, senior developers) |
| Dependencies | Cross-reference `docs/ADR/` by number and title |
| Update trigger | New or superseded ADRs that affect the described architecture |

## Document Relationships

```
README.md
├── links to → docs/architecture/00-overview.md
├── links to → docs/architecture/01-agent-model.md
├── links to → docs/architecture/02-design-philosophy.md
├── links to → docs/ADR/ (index or individual ADRs)
└── references → LICENSE

docs/architecture/00-overview.md
├── cross-refs → ADR-0001 through ADR-0007, ADR-0009
└── links to → 01-agent-model.md (for deeper agent details)

docs/architecture/01-agent-model.md
├── cross-refs → ADR-0010 through ADR-0016, ADR-0019 through ADR-0021
└── links to → 00-overview.md (for system context)

docs/architecture/02-design-philosophy.md
├── cross-refs → ADR-0017, ADR-0018, ADR-0022
├── links to → 00-overview.md, 01-agent-model.md (for concrete examples)
└── draws from → .specify/memory/constitution.md (internal, not linked publicly)
```

## ADR Cross-Reference Map

| Architecture Document | Referenced ADRs |
|----------------------|-----------------|
| 00-overview.md | 0001 (Hybrid Architecture), 0002 (Languages), 0003 (IDL/gRPC), 0004 (Web Framework), 0005 (Storage), 0006 (Transport), 0007 (Auth), 0009 (AI Adapters) |
| 01-agent-model.md | 0010 (Capability Grades), 0011 (Role Taxonomy), 0012 (Communication Channels), 0013 (Execution Model), 0014 (Task State), 0015 (Capability Model), 0016 (Task Trees), 0019 (AI Interaction), 0020 (Human Workflow), 0021 (Git Interaction) |
| 02-design-philosophy.md | 0017 (Node Enrollment), 0018 (Node Communication), 0022 (Formal Verification) |

## State Transitions

Not applicable — documents are static artifacts with no runtime state.
