# Research: Project Startup Wizard

**Feature**: 060-project-startup-wizard
**Date**: 2026-02-23

## R-001: Where does the CTA card appear in the page hierarchy?

**Decision**: The CTA card appears on the main project page route (`#/tenants/:tenantId/projects/:projectId`), which is currently the chat view (`chat.js`). The chat view conditionally renders either the CTA/wizard or the chat interface based on whether the project has been "started."

**Rationale**: When a user clicks a project from the project list, they land on the chat route. If the project has no setup, showing the chat interface with an empty agent dropdown is confusing. The CTA card replaces the chat until the user completes onboarding.

**Alternatives considered**:
- CTA on the settings page (`/settings` route): Rejected because users wouldn't naturally navigate to settings first, and the spec says "above collapsible sections" which was written before the single-form clarification.
- Separate wizard route: Rejected — adds routing complexity for a one-time flow.

## R-002: How to detect "project readiness" for the wizard?

**Decision**: Call three existing API endpoints on page load: `listAiCredentials(projectId)`, `listAiProviders(projectId)`, `listAgentRoles(projectId)`. The project is "ready" when all three return non-empty arrays. Additionally, a localStorage flag (`orthanc-started-${projectId}`) tracks whether the user has completed the wizard, so subsequent visits skip the readiness check entirely.

**Rationale**: These endpoints already exist and return the exact data needed. The localStorage flag avoids redundant API calls on every project visit after first setup.

**Alternatives considered**:
- Backend "project started" endpoint: Better long-term but deferred — spec explicitly says CTA state is frontend-only for now.
- Check only providers (not credentials separately): Rejected because a provider with deleted credentials would fail.

## R-003: Form submission order when creating multiple entities

**Decision**: Sequential creation in dependency order: (1) credential → (2) AI provider (needs credential ID) → (3) agent role (if created inline as part of provider setup). Each step waits for the previous to succeed before proceeding. On any failure, stop and show the error inline.

**Rationale**: The provider API requires a credential ID, so credential must be created first. Role can technically be created in parallel with the provider, but sequential is simpler and the latency difference is negligible for a one-time flow.

**Alternatives considered**:
- Parallel creation: Rejected — provider depends on credential ID.
- Transactional rollback on partial failure: Over-engineering — partial state (credential created, provider failed) is a valid state the user can retry from.

## R-004: How to structure the wizard view module

**Decision**: Create a new `startup-wizard.js` module that exports a `renderStartupWizard(app, params, onComplete)` function. `chat.js` imports it and calls it conditionally. When the wizard completes, `onComplete` is called and `chat.js` re-renders the chat interface.

**Rationale**: Keeps the wizard logic isolated from chat logic. The chat module remains the page "owner" and delegates to the wizard when needed.

**Alternatives considered**:
- Inline wizard logic in `chat.js`: Rejected — chat.js is already 305 lines, adding 300+ lines of form logic would be unwieldy.
- New route for wizard: Rejected — the wizard is part of the project page experience, not a separate destination.

## R-005: How to expose mock state for e2e tests

**Decision**: Add `window.__orthanc_test` namespace with functions `resetStartupState(projectId)` and `setStartupComplete(projectId)` that manipulate the localStorage CTA flag. E2e tests call these via `page.evaluate()`. Entity state (credentials, providers, roles) is managed via real API calls in tests.

**Rationale**: The chat mock layer already uses a similar in-memory pattern. For the startup wizard, since entity creation uses real APIs, only the CTA visibility flag needs test manipulation.

**Alternatives considered**:
- Mock all APIs: Rejected — spec explicitly says entity creation uses real backend.
- No test helpers: Rejected — tests need to control initial state reliably.

## R-006: E2E test structure and helpers

**Decision**: Create `e2e/startup-wizard.spec.ts` following the same patterns as `chat.spec.ts` and `ai-providers.spec.ts`. Reuse the `setupAndRegister`, `cleanup`, `getSessionCookie`, `createTenantViaApi`, `createProjectViaApi`, `createCredentialViaApi`, `createRoleViaApi` helper functions (duplicated per file as is the existing convention). Add `createProviderViaApi` helper for setup scenarios.

**Rationale**: Consistent with existing e2e test patterns. Each test file is self-contained with its own helpers (no shared helper module exists yet).

**Alternatives considered**:
- Shared test helper module: Better long-term but would change existing patterns — out of scope for this feature.
