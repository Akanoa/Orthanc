# Quickstart: Foldable Project Sections

**Feature**: 053-foldable-project-sections
**Date**: 2026-02-21

## Prerequisites

- Running Orthanc control plane instance
- At least one project with some configured items (repositories, AI providers, enrolled nodes)

## Scenario 1: Collapse and Expand Sections

1. Navigate to a project detail page
2. Observe all three sections are expanded by default with chevron indicators pointing down (▾)
3. Click the "Git Repositories" section heading
4. **Expected**: Section content slides up smoothly (~200ms), chevron rotates to point right (▸)
5. Click the heading again
6. **Expected**: Section content slides back down smoothly, chevron rotates back to pointing down

## Scenario 2: Independent Section State

1. Collapse the "Git Repositories" section
2. Observe "AI Providers" and "Enrolled Nodes" remain expanded
3. Collapse "AI Providers"
4. Observe "Enrolled Nodes" remains expanded and "Git Repositories" stays collapsed

## Scenario 3: State Persistence

1. Collapse "Git Repositories" and "AI Providers", leave "Enrolled Nodes" expanded
2. Navigate to another page (e.g., back to projects list)
3. Return to the same project detail page
4. **Expected**: "Git Repositories" and "AI Providers" are still collapsed, "Enrolled Nodes" is still expanded

## Scenario 4: Page Reload Persistence

1. With some sections collapsed, reload the browser page (F5)
2. **Expected**: All sections retain their collapsed/expanded state from before the reload

## Scenario 5: Item Count in Collapsed Headers

1. Add 3 git repositories to a project
2. Collapse the "Git Repositories" section
3. **Expected**: The heading reads "Git Repositories (3)"
4. Expand the section, add a 4th repository, then collapse again
5. **Expected**: The heading now reads "Git Repositories (4)"

## Scenario 6: Form Cancellation on Collapse

1. Click "+ Add Repository" to open the add form
2. Start filling in the form fields
3. Click the "Git Repositories" section heading to collapse it
4. **Expected**: The form is hidden along with the section content, and the form state is cleared
5. Expand the section again
6. **Expected**: The form is not visible — the "+ Add Repository" button is shown instead

## Scenario 7: Empty Section Collapse

1. Navigate to a project with no AI providers configured
2. Collapse the "AI Providers" section
3. **Expected**: Section collapses showing "AI Providers (0)" in the heading
4. Expand the section
5. **Expected**: Shows the "No AI providers configured" empty state

## Scenario 8: First Visit Defaults

1. Clear browser local storage for the site
2. Navigate to a project detail page
3. **Expected**: All three sections are expanded by default

## Validation Checklist

- [ ] All three sections (Git Repositories, AI Providers, Enrolled Nodes) collapse/expand independently
- [ ] Chevron indicator rotates smoothly on toggle
- [ ] Collapse animation is smooth (not abrupt show/hide)
- [ ] State persists across page navigation (back/forward)
- [ ] State persists across page reload (F5)
- [ ] State is per-project (different projects can have different configurations)
- [ ] Item count appears in collapsed section headings
- [ ] Open add/edit forms are cancelled when section collapses
- [ ] Empty sections show (0) count and collapse normally
- [ ] First visit shows all sections expanded
- [ ] All existing functionality (add, edit, test, remove) still works when sections are expanded
