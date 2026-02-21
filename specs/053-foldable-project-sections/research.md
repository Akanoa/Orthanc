# Research: Foldable Project Sections

**Feature**: 053-foldable-project-sections
**Date**: 2026-02-21

## Decision 1: Collapse/Expand Mechanism

**Decision**: Use CSS `max-height` transition on a `.section-body` wrapper, toggled by adding/removing a `.collapsed` class on the `.section` element.

**Rationale**: The project uses vanilla JavaScript (no framework). CSS transitions on `max-height` are the simplest way to achieve smooth collapse/expand animation without a framework. The `display: none` approach (used by the existing `.hidden` class) cannot be animated. Using `max-height` with `overflow: hidden` allows a smooth slide-up/down effect.

**Alternatives considered**:
- `display: none` toggle (existing `.hidden` pattern): No animation possible, would feel abrupt. Rejected per FR-008.
- JavaScript `requestAnimationFrame` animation: Over-engineered for a simple collapse. Unnecessary complexity.
- `<details>/<summary>` HTML elements: Native browser accordion, but styling is inconsistent across browsers and doesn't match the existing `.section-header` flexbox pattern.

## Decision 2: Visual Indicator

**Decision**: Use an inline `<span class="section-chevron">` element in the section heading with a Unicode chevron character (`▾` expanded, `▸` collapsed). The chevron rotates via CSS `transform: rotate(-90deg)` transition when toggling the `.collapsed` class. JavaScript updates the text content on toggle.

**Rationale**: No external icon library or SVG assets needed. The existing codebase uses no icon library. An inline span is more practical than a CSS `::before` pseudo-element because JavaScript needs to toggle the chevron text content directly. The rotation transition (90deg) provides a smooth visual cue.

**Alternatives considered**:
- SVG chevron icons: Would require adding SVG markup or an icon file. Over-engineered for this use case.
- Font Awesome or similar icon library: Adding a dependency for one icon violates the project's minimal approach.
- `+`/`-` text indicators: Functional but visually less polished than a rotating chevron.

## Decision 3: Persistence Strategy

**Decision**: Use `localStorage` with a key per project: `orthanc-sections-{projectId}`. Store a JSON object mapping section names to their collapsed state: `{ "repos": false, "ai": true, "nodes": false }` (true = collapsed).

**Rationale**: `localStorage` is synchronous, persists across sessions, and requires no server-side changes. Per-project keys ensure different projects can have different collapse configurations (per spec assumption). JSON serialization allows storing all three section states in a single key.

**Alternatives considered**:
- `sessionStorage`: Does not persist across browser tabs or sessions. Rejected per FR-005.
- Server-side storage (database): Massive over-engineering for a UI preference. Would require new API endpoints, database migration, and backend changes. Rejected.
- Cookie storage: Limited to 4KB, sent with every request (unnecessary overhead), and less ergonomic than localStorage.

## Decision 4: Section Identification

**Decision**: Add `data-section` attributes to each `.section` div (`data-section="repos"`, `data-section="ai"`, `data-section="nodes"`) for reliable JavaScript targeting and localStorage key mapping.

**Rationale**: The current sections have no unique identifiers — they are anonymous `<div class="section">` elements. Adding `data-section` attributes is cleaner than relying on DOM position (nth-child) which is fragile, or on heading text content which could change.

**Alternatives considered**:
- `id` attributes on sections: Would work but `data-*` attributes are semantically more appropriate for non-unique behavioral metadata.
- CSS `:nth-of-type` selectors: Fragile — breaks if section order changes or a new section is added.
- Matching by `<h2>` text content: Fragile, locale-sensitive, breaks on text changes.
