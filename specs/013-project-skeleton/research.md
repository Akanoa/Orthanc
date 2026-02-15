# Research: Project Skeleton

**Feature**: 013-project-skeleton
**Date**: 2026-02-15

## R-001: README Structure for Design-Phase Projects

**Decision**: Use a focused README structure that emphasizes project identity, architecture narrative, and status transparency over installation/usage sections.

**Rationale**: Orthanc has no implementation code yet. A standard README with installation/usage/API sections would be misleading. Instead, the README should front-load the project vision, link to design artifacts (ADRs, specs, architecture docs), and clearly communicate the design-phase status.

**Structure chosen**:
1. Title + tagline
2. Status badge (Pre-Alpha / Design Phase)
3. Vision / what is Orthanc
4. Key concepts (virtual company, agents, nodes, orchestrator)
5. Architecture summary (brief, links to `docs/architecture/`)
6. Technology decisions (table with ADR links)
7. Repository structure (directory map)
8. Project status and roadmap
9. Contributing
10. License

**Alternatives considered**:
- Standard README with empty Installation/Usage sections — rejected: confusing for readers
- Minimal README with just a description — rejected: doesn't leverage the rich design corpus already produced

## R-002: Architecture Document Organization

**Decision**: Three architecture documents in `docs/architecture/`, numbered for reading order, using a narrative + ADR cross-reference pattern.

**Rationale**: The 22 ADRs capture individual decisions but lack a synthesizing narrative. Architecture docs bridge "what we decided" and "the coherent system design." The C4 model (Context → Container → Component) provides a proven structure for distributed systems. However, full C4 with separate files per level is overkill for a design-phase project with no code. Three documents covering system overview, agent model, and design philosophy provide the right granularity.

**Documents**:
- `00-overview.md` — System context and container-level architecture (C1+C2). Covers: control plane, node agents, communication, storage, auth.
- `01-agent-model.md` — Component-level detail for the agent subsystem (C3). Covers: roles, capabilities, task lifecycle, collaboration, human interaction.
- `02-design-philosophy.md` — Cross-cutting principles narrative. Covers: the six constitutional principles explained for external audiences.

**Alternatives considered**:
- Full C4 hierarchy with separate files per component — rejected: premature for design phase, too many near-empty documents
- Single monolithic architecture document — rejected: too long, harder to maintain, mixes abstraction levels
- Per-ADR summaries — rejected: duplicates ADRs without adding synthesis value

## R-003: Diagram Strategy

**Decision**: Use Mermaid diagrams embedded in Markdown for architectural visualizations. Prefer flowchart and sequence diagram types. Avoid Mermaid's experimental C4 syntax.

**Rationale**: Mermaid renders natively in GitLab, is version-controllable, and doesn't require external tooling. The C4 diagram type in Mermaid is still experimental (syntax may change), so we use standard flowchart syntax to represent C4-style views. This provides the visual benefits without fragile syntax dependencies.

**Alternatives considered**:
- ASCII art only — rejected: limited expressiveness for complex distributed system relationships
- External diagram tools (Lucidchart, draw.io) — rejected: binary files in repo, not version-controllable, extra tooling dependency
- Structurizr DSL — rejected: requires separate toolchain, overkill for 3 documents
- PlantUML — rejected: requires Java runtime for rendering, Mermaid has better native support in GitLab

## R-004: BSD 3-Clause License Format

**Decision**: Use the exact SPDX-compliant BSD-3-Clause text with `Copyright (c) 2026 Noa` as the copyright line. File named `LICENSE` (no extension).

**Rationale**: SPDX-compliant text ensures automated license detection (GitHub/GitLab) works correctly. Naming the file `LICENSE` (no `.md`, no `.txt`) follows the most common convention and is recognized by all major hosting platforms.

**License text source**: [SPDX BSD-3-Clause](https://spdx.org/licenses/BSD-3-Clause.html)

**Alternatives considered**:
- BSD-2-Clause — rejected: less protection against name endorsement misuse
- MIT — rejected: user explicitly requested BSD
- Apache-2.0 — rejected: user explicitly requested BSD; also heavier for a design-phase project
- `LICENSE.md` naming — rejected: some license detection tools don't recognize the `.md` extension

## R-005: Cross-Referencing Strategy

**Decision**: Architecture documents reference ADRs by number and title inline (e.g., "see [ADR-0001: Hybrid Architecture](../ADR/0001-hybrid-architecture.md)"). The README links to architecture docs and the ADR index. No duplication of ADR content in architecture docs — only synthesis and narrative.

**Rationale**: Cross-referencing prevents content drift. When an ADR is superseded, only the ADR itself needs updating; architecture docs point to it by reference. This follows the "single source of truth" principle.

**Alternatives considered**:
- Embedding ADR summaries in architecture docs — rejected: creates duplication that will drift
- Auto-generated cross-reference index — rejected: overengineered for 3 documents + 22 ADRs
