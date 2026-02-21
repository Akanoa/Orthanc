# Tasks: Foldable Project Sections

**Input**: Design documents from `/specs/053-foldable-project-sections/`
**Prerequisites**: plan.md, spec.md, research.md, quickstart.md

**Tests**: Included — constitution mandates automated tests for every feature.

**Organization**: Tasks grouped by user story. This is a small feature (2 files modified, 0 new files) so phases are lightweight.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: No Setup Required

No project initialization needed. This feature modifies existing files only. No new dependencies, no database migrations, no new project structure.

---

## Phase 2: Foundational — CSS Styles

**Purpose**: Add all CSS styles needed for section collapse transitions, chevron indicator, and section-body wrapper. This touches a different file (`app.css`) from the JS tasks and can run in parallel with Phase 3.

- [x] T001 [P] Add collapsible section CSS styles in `control-plane/src/main/resources/static/css/app.css` — (a) add `.section-header { cursor: pointer; }` for clickability; (b) add `.section-chevron` styles: inline-block, transition `transform 0.25s ease`, margin-right 6px; (c) add `.section.collapsed .section-chevron { transform: rotate(-90deg); }`; (d) add `.section-body { overflow: hidden; transition: max-height 0.25s ease-out; }` for smooth collapse animation; (e) add `.section.collapsed .section-body { max-height: 0 !important; }` for collapsed state; (f) add `.section-count` styles: smaller font-size (0.85em), color #888, font-weight normal, margin-left 4px

**Checkpoint**: CSS is ready for JS integration. No visual change yet (JS hasn't added the classes).

---

## Phase 3: User Story 1 — Collapse and Expand Project Sections (Priority: P1) MVP

**Goal**: Users can click section headings to collapse/expand them with a smooth animation and chevron indicator. Collapsing a section with an open form cancels the form.

**Independent Test**: Click section headings, verify sections collapse/expand with chevron rotation and smooth animation. Open a form, collapse the section, verify the form is cancelled.

### Implementation for User Story 1

- [x] T002 [US1] Restructure section HTML in `control-plane/src/main/resources/static/js/views/nodes.js` — (a) add `data-section="repos"` attribute to the Git Repositories `.section` div; (b) add `data-section="ai"` to the AI Providers `.section` div; (c) add `data-section="nodes"` to the Enrolled Nodes `.section` div; (d) in each section's `<h2>`, prepend `<span class="section-chevron">▾</span>` and append `<span class="section-count"></span>`; (e) wrap each section's content (form + list divs) in a `<div class="section-body">` wrapper
- [x] T003 [US1] Add `setupSectionCollapse()` function in `control-plane/src/main/resources/static/js/views/nodes.js` — (a) query all `.section-header` elements; (b) attach click handler that toggles `.collapsed` class on the parent `.section`; (c) update chevron text content (▾ when expanded, ▸ when collapsed); (d) when collapsing, find any visible cancel button inside the section (e.g., `#cancelRepoBtn`, `#cancelAiBtn`) and click it programmatically to cancel open forms; (e) set `section-body` max-height dynamically: on expand, set to `scrollHeight + "px"`, on collapse, set to `0`; (f) call `setupSectionCollapse()` after the `Promise.all` that loads all section data in the `renderNodes()` function

**Checkpoint**: Sections collapse/expand with smooth animation and chevron indicator. Open forms are cancelled on collapse. All existing functionality works.

---

## Phase 4: User Story 2 — Persist Section Collapse State (Priority: P2)

**Goal**: Section collapse state persists across page navigations and reloads via browser localStorage, keyed per project.

**Independent Test**: Collapse a section, navigate away, return to the same project — section remains collapsed. Reload the page — section remains collapsed. Visit a new project — all sections expanded by default.

### Implementation for User Story 2

- [x] T004 [US2] Add localStorage persistence to `setupSectionCollapse()` in `control-plane/src/main/resources/static/js/views/nodes.js` — (a) add a `saveSectionState(projectId)` helper that reads `.collapsed` class from all `[data-section]` elements and writes JSON `{ "repos": bool, "ai": bool, "nodes": bool }` to `localStorage` key `orthanc-sections-{projectId}`; (b) add a `restoreSectionState(projectId)` helper that reads the localStorage key and applies `.collapsed` class + chevron text + max-height 0 to previously collapsed sections; (c) call `saveSectionState()` inside the toggle click handler after class toggle; (d) call `restoreSectionState()` after `setupSectionCollapse()` in `renderNodes()`, using the projectId from the route; (e) wrap localStorage calls in try/catch to gracefully handle browsers without localStorage support

**Checkpoint**: Collapse state persists across navigations and reloads. Different projects have independent collapse states. First visit defaults to all expanded.

---

## Phase 5: User Story 3 — Section Item Count in Collapsed State (Priority: P3)

**Goal**: Collapsed section headings show the number of items in parentheses (e.g., "Git Repositories (3)").

**Independent Test**: Add items to a section, collapse it, verify the count appears. Add more items, verify count updates.

### Implementation for User Story 3

- [x] T005 [US3] Add item count updates in `control-plane/src/main/resources/static/js/views/nodes.js` — (a) add an `updateSectionCount(sectionKey, count)` helper that finds the `[data-section="{sectionKey}"] .section-count` element and sets its text to `(${count})`; (b) call `updateSectionCount("repos", repos.length)` at the end of `loadRepositories()` after rendering the list; (c) call `updateSectionCount("ai", providers.length)` at the end of `loadAiProviders()` after rendering the list; (d) call `updateSectionCount("nodes", nodes.length)` at the end of `loadNodes()` after rendering the list; (e) also update the count after add/delete operations that modify the list

**Checkpoint**: Item counts appear in section headings. Counts update dynamically when items are added or removed.

---

## Phase 6: Tests

**Purpose**: E2E tests for collapse/expand, persistence, and item count.

- [x] T006 [P] [US1] Add E2E test in `e2e/foldable-sections.spec.ts` — test section collapse/expand: navigate to project detail page, verify all 3 sections expanded by default, click "Git Repositories" section header, verify section body is hidden and chevron changes, click again, verify section body is visible and chevron reverts. Also test that collapsing one section does not affect others.
- [x] T007 [P] [US2] Add E2E test in `e2e/foldable-sections.spec.ts` — test persistence: collapse a section, navigate away to projects list, navigate back to same project, verify the section is still collapsed. Also test page reload persistence.
- [x] T008 [P] [US3] Add E2E test in `e2e/foldable-sections.spec.ts` — test item count: add a git repository to a project, verify section count shows "(1)" in the heading, add another, verify count shows "(2)".
- [x] T009 [P] [US1] Add E2E test in `e2e/foldable-sections.spec.ts` — test form cancellation: open the "Add Repository" form, click the section header to collapse, verify the form is hidden when section is expanded again and the "Add" button is restored.

---

## Phase 7: Polish & Cross-Cutting Concerns

- [ ] T010 Run `quickstart.md` validation (manual — verify all 8 scenarios pass)
- [x] T011 Verify all existing E2E and unit tests still pass after changes — run existing test suites

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1**: Skipped (no setup needed)
- **Phase 2 (CSS)**: Can start immediately — different file from JS tasks
- **Phase 3 (US1)**: Can start immediately — parallel with Phase 2 (different file)
- **Phase 4 (US2)**: Depends on Phase 3 (needs toggle logic from T003)
- **Phase 5 (US3)**: Depends on Phase 3 (needs HTML structure from T002)
- **Phase 6 (Tests)**: Depends on Phases 3-5 (needs all functionality in place)
- **Phase 7 (Polish)**: Depends on all previous phases

### Parallel Opportunities

CSS (T001) and JS structural changes (T002) are in different files and can run in parallel:

```
Parallel group A (CSS):     T001
Parallel group B (JS):      T002 → T003 → T004 → T005
                               ↓
                 Tests: T006, T007, T008, T009 (all parallel)
                               ↓
                 Polish: T010, T011
```

### Within Each Story

- T002 and T003 are sequential (T003 depends on HTML structure from T002)
- T004 depends on T003 (adds persistence to existing toggle logic)
- T005 depends on T002 (needs `.section-count` spans from HTML restructure)
- All test tasks (T006-T009) are parallel (they test different scenarios)

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete T001 (CSS) + T002 + T003 (HTML + toggle logic)
2. **STOP and VALIDATE**: Sections collapse/expand with animation and chevron
3. This is a useful increment even without persistence or item counts

### Incremental Delivery

1. T001 + T002 + T003 → Collapse/expand works (MVP!)
2. T004 → State persists across navigations
3. T005 → Item counts in collapsed headings
4. T006-T009 → Tests pass
5. T010-T011 → Full validation complete

### Fastest Path (Single Developer)

Since CSS and JS touch different files:
1. Do T001 (CSS) and T002 (JS HTML) in parallel
2. Do T003 (toggle logic)
3. Do T004 (persistence)
4. Do T005 (item counts)
5. Do T006+T007+T008+T009 in parallel (tests)
6. Do T010+T011 (polish)

---

## Notes

- Total tasks: **11**
- Tasks per user story: US1=2 implementation + 2 tests, US2=1 implementation + 1 test, US3=1 implementation + 1 test
- Parallel opportunities: CSS/JS fully parallel. All 4 test tasks parallel.
- Zero new source files — all modifications to existing files
- Zero backend changes — pure frontend
- Zero database migrations
- The key technical consideration is T003 (max-height animation) — `max-height` must be set dynamically to `scrollHeight` for smooth expansion since CSS transitions don't work with `max-height: auto`
