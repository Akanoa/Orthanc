# Implementation Plan: Foldable Project Sections

**Branch**: `053-foldable-project-sections` | **Date**: 2026-02-21 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/053-foldable-project-sections/spec.md`

## Summary

Make the three sections on the project detail page (Git Repositories, AI Providers, Enrolled Nodes) independently collapsible with smooth CSS transitions, a rotating chevron indicator, item count badges on collapsed headings, and per-project state persistence via browser localStorage. This is a frontend-only change touching two existing files.

## Technical Context

**Language/Version**: Vanilla JavaScript (ES2020+), CSS3
**Primary Dependencies**: None — no new dependencies required
**Storage**: Browser localStorage (client-side persistence for UI state)
**Testing**: Playwright (E2E tests in `e2e/` directory), sbt test (existing unit tests — no new unit tests needed as this is pure UI)
**Target Platform**: Web browser (Chrome, Firefox, Edge, Safari)
**Project Type**: Web application — frontend modifications only
**Performance Goals**: Collapse/expand animation completes within 300ms
**Constraints**: No external icon libraries, no CSS framework, no JavaScript framework — vanilla JS/CSS only
**Scale/Scope**: 2 files modified, 0 new files, ~100 lines of JS + ~30 lines of CSS

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained frontend increment. No new files created. No new dependencies. Premature abstraction avoided — collapse logic is inline, not abstracted into a reusable component (only 3 sections exist). |
| II. Contract-First Design | N/A | No boundary changes. No new REST endpoints. No API modifications. Pure internal UI behavior. |
| III. Security by Default | PASS | No new attack surface. localStorage stores only UI preferences (section collapse state), not secrets. No authentication or authorization changes. |
| IV. Technology Agnosticism | N/A | Frontend-specific feature using vanilla JS (already the chosen tech). No provider-specific logic involved. |
| V. Distributed Resilience | N/A | Client-side only. No distributed operations. |
| VI. Formal Verification | N/A | No protocol changes. De minimis exception applies — this is a cosmetic UI refactor. |

**Gate Result**: PASS — no violations.

## Project Structure

### Documentation (this feature)

```text
specs/053-foldable-project-sections/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── quickstart.md        # Manual validation scenarios
└── checklists/
    └── requirements.md  # Spec quality checklist
```

### Source Code (files modified)

```text
control-plane/src/main/resources/static/
├── js/views/nodes.js    # Section toggle logic, localStorage persistence, item counts
└── css/app.css          # Collapse transition, chevron indicator, section-body styles
```

### Test Code

```text
e2e/
└── foldable-sections.spec.ts   # E2E tests (or added to existing test file)
```

**Structure Decision**: No new source files. All changes are modifications to existing `nodes.js` and `app.css`. E2E tests may be added to a new test file or appended to an existing one, depending on test organization conventions.

## Implementation Details

### Change 1: Section HTML Structure (nodes.js)

**What**: Wrap each section's content (form + list) in a `<div class="section-body">` element. Add `data-section` attributes to each `.section` div for identification.

**Current** (3 sections follow this pattern):
```html
<div class="section">
  <div class="section-header">
    <h2>Git Repositories</h2>
    <span id="add-repo-toggle"></span>
  </div>
  <div id="add-repo-form" class="hidden">...</div>
  <div id="repo-list">...</div>
</div>
```

**After**:
```html
<div class="section" data-section="repos">
  <div class="section-header">
    <h2><span class="section-chevron">▾</span> Git Repositories <span class="section-count"></span></h2>
    <span id="add-repo-toggle"></span>
  </div>
  <div class="section-body">
    <div id="add-repo-form" class="hidden">...</div>
    <div id="repo-list">...</div>
  </div>
</div>
```

Changes:
- Add `data-section="repos"` / `"ai"` / `"nodes"` to each `.section` div
- Add `<span class="section-chevron">▾</span>` before section title text
- Add `<span class="section-count"></span>` after section title text
- Wrap form + list in `<div class="section-body">`

### Change 2: Collapse/Expand Logic (nodes.js)

**What**: Add a `setupSectionCollapse()` function that:
1. Attaches click handlers to each `.section-header`
2. Toggles a `.collapsed` class on the parent `.section` element
3. Cancels any open form when collapsing (calls the existing cancel button click)
4. Updates the chevron (▾ ↔ ▸) and item count badge
5. Saves state to localStorage

**localStorage key**: `orthanc-sections-{projectId}` → `{ "repos": false, "ai": true, "nodes": false }` (true = collapsed)

### Change 3: State Restoration (nodes.js)

**What**: On page load (in `renderNodes()` or after `Promise.all` loads data), read localStorage and apply `.collapsed` class to sections that were previously collapsed. Update chevrons and item counts accordingly.

### Change 4: Item Count Badges (nodes.js)

**What**: After each section's data loads (in `loadRepositories()`, `loadAiProviders()`, `loadNodes()`), update the `.section-count` span with the item count. Show count only when section is collapsed, or always show it (spec says collapsed only, but always is acceptable too since it's informative).

Format: `(N)` where N is the number of items in the list.

### Change 5: CSS Transitions (app.css)

**What**: Add styles for:
- `.section-body`: `overflow: hidden; transition: max-height 0.25s ease-out;` — animates collapse
- `.section.collapsed .section-body`: `max-height: 0 !important;` — collapsed state
- `.section-chevron`: Inline element with rotation transition
- `.section.collapsed .section-chevron`: Rotated -90deg (pointing right ▸)
- `.section-header`: Add `cursor: pointer` to indicate clickability
- `.section-count`: Styled as a subtle badge (smaller font, gray color)

### Change 6: Form Cancellation on Collapse (nodes.js)

**What**: When a section is collapsed and has an open form, programmatically trigger the cancel button click to close the form and restore the "Add" button. This uses the existing cancel mechanism (cancel button clicks already handle form reset and button restoration).

## Complexity Tracking

No violations to justify — all gates pass.
