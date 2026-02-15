# Quickstart: Project Skeleton

**Feature**: 013-project-skeleton
**Date**: 2026-02-15

## Prerequisites

- Git (for branch operations)
- A text editor with Markdown preview (VS Code, Zed, etc.)
- Familiarity with the existing ADRs in `docs/ADR/`

## Implementation Order

### Step 1: LICENSE file (simplest, no dependencies)

Create `LICENSE` at repository root with exact BSD-3-Clause SPDX text.
- Copy from [SPDX BSD-3-Clause](https://spdx.org/licenses/BSD-3-Clause.html)
- Replace `<year>` with `2026` and `<copyright holder>` with `Noa`
- Verify: file is named `LICENSE` (no extension)

### Step 2: Architecture documents (before README, since README links to them)

Create `docs/architecture/` directory and write documents in order:

1. **`00-overview.md`** — System architecture overview
   - Read ADR-0001 through ADR-0007, ADR-0009 for source material
   - Write narrative synthesis with Mermaid diagrams
   - Include: control plane, node agents, communication, storage, auth

2. **`01-agent-model.md`** — Agent model and collaboration
   - Read ADR-0010 through ADR-0016, ADR-0019 through ADR-0021
   - Write narrative covering: roles, capabilities, task lifecycle, collaboration
   - Include: human-workflow interaction, git interaction

3. **`02-design-philosophy.md`** — Design principles
   - Read `.specify/memory/constitution.md` for the six principles
   - Read ADR-0017, ADR-0018, ADR-0022 for concrete examples
   - Write external-facing narrative (constitution is internal)

### Step 3: README.md (last, since it links to everything)

Create `README.md` at repository root.
- Reference the architecture docs created in Step 2
- List the actual repository directory structure (verify accuracy)
- Link to ADR index
- State design-phase status clearly

## Validation Checklist

After implementation, verify:

- [ ] `LICENSE` exists at root and GitLab detects it as BSD-3-Clause
- [ ] `docs/architecture/` contains exactly 3 files (00, 01, 02)
- [ ] Every architecture doc has at least one ADR cross-reference with working relative link
- [ ] `README.md` directory structure section matches actual repository layout
- [ ] All internal Markdown links resolve (no broken links)
- [ ] Mermaid diagrams render in GitLab Markdown preview

## Contracts

No API contracts for this feature. All deliverables are static Markdown documents.
