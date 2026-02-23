# Implementation Plan: Project Startup Wizard

**Branch**: `060-project-startup-wizard` | **Date**: 2026-02-23 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/060-project-startup-wizard/spec.md`

## Summary

Guided onboarding flow for new projects: a CTA card on the main project page that expands into a single inline form with progressive disclosure. The form detects what's missing (credentials, AI provider, roles) and shows only the fields needed. Entity creation uses existing backend APIs. Once complete, the CTA disappears permanently (localStorage flag) and the chat interface loads. Includes full Playwright e2e test suite covering all 4 user stories + edge cases.

## Technical Context

**Language/Version**: Vanilla JavaScript ES2020+ (frontend), TypeScript (e2e tests)
**Primary Dependencies**: None new — uses existing marked 17.x, DOMPurify 3.x; Playwright 1.x (e2e)
**Storage**: localStorage (CTA visibility state); PostgreSQL via existing API (entity persistence)
**Testing**: Playwright (e2e tests) — no frontend unit test framework exists in the project
**Target Platform**: Web browser (Chromium-tested via Playwright)
**Project Type**: Web application (Scala 3.5+ backend + vanilla JS frontend)
**Performance Goals**: CTA-to-chat in <10s for happy path (SC-001), <2min for cold start (SC-002)
**Constraints**: Pure frontend feature — no backend changes. Entity creation via existing API endpoints. CTA state tracked client-side only.
**Scale/Scope**: 1 new JS module (~300 lines), 1 modified JS file (chat.js), CSS additions, 1 new e2e test file (~400 lines)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | **PASS** | Self-contained frontend feature. MVP = happy path (US1). Each user story is independently testable. No unimplemented dependency. |
| II. Contract-First Design | **PASS** | No new API contracts — uses existing endpoints exclusively. No new boundary introduced. OpenAPI rule N/A (no new REST endpoints). |
| III. Security by Default | **PASS** | No new endpoints. Existing auth applies to all API calls. localStorage CTA flag is non-sensitive data (boolean per project). No secrets in client-side state. |
| IV. Technology Agnosticism | **PASS** | Frontend-only change. AI provider adapter pattern preserved — form supports all 5 provider types via existing `AI_PROVIDER_CONFIG`. |
| V. Distributed Resilience | **N/A** | No distributed protocol changes. De minimis exemption applies. |
| VI. Formal Verification | **N/A** | No protocol changes. De minimis exemption applies. |

**Post-Phase 1 re-check**: All gates still pass. No new contracts, no new boundaries, no security surface changes.

## Project Structure

### Documentation (this feature)

```text
specs/060-project-startup-wizard/
├── plan.md              # This file
├── spec.md              # Feature specification
├── research.md          # Phase 0 research output
├── data-model.md        # Phase 1 data model (client-side state only)
├── quickstart.md        # Phase 1 quickstart guide
├── contracts/           # Phase 1 — no new contracts (README only)
│   └── README.md
├── checklists/
│   └── requirements.md  # Spec quality checklist
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/resources/static/
├── js/
│   ├── views/
│   │   ├── chat.js                # MODIFY — add readiness check + conditional wizard render
│   │   └── startup-wizard.js      # NEW — wizard CTA card + inline form module
│   └── api.js                     # UNCHANGED — existing endpoints used as-is
└── css/
    └── app.css                    # MODIFY — add CTA card + wizard form styles

e2e/
└── startup-wizard.spec.ts         # NEW — Playwright e2e tests (all 4 stories + edge cases)
```

**Structure Decision**: Follows existing vanilla JS module pattern. New wizard logic goes in its own view module (`startup-wizard.js`) to keep `chat.js` focused on chat concerns. The wizard module exports a single `renderStartupWizard()` function called conditionally by `chat.js`.

## Design

### Architecture: Conditional Rendering in chat.js

The main project route (`#/tenants/:tenantId/projects/:projectId`) renders `chat.js`. The current `renderChat()` function is modified to:

1. Check localStorage for `orthanc-started-${projectId}`
2. If flag exists → render chat directly (current behavior, unchanged)
3. If flag missing → call APIs to assess project readiness:
   - `listAiCredentials(projectId)`
   - `listAiProviders(projectId)`
   - `listAgentRoles(projectId)`
4. Pass results to `renderStartupWizard(app, params, readinessData, onComplete)`
5. `onComplete` callback sets localStorage flag and re-calls `renderChat()`

### startup-wizard.js Module Design

**Exports**: `renderStartupWizard(app, params, readiness, onComplete)`

**Parameters**:
- `app`: DOM container element
- `params`: `{ tenantId, projectId }` from router
- `readiness`: `{ credentials: [], providers: [], roles: [] }` — API results
- `onComplete`: `() => void` — called when wizard finishes, triggers chat render

**Readiness → Form Mode Logic**:

| credentials | providers | roles | Form mode |
|-------------|-----------|-------|-----------|
| any | ≥1 linked (all roles covered) | ≥1 | **Ready** — role selector dropdown + "Start chatting" button |
| any | ≥1 linked (some roles unlinked) | ≥1 | **Setup** — provider config for unlinked roles (pre-checked) + credential dropdown + role selector for chat target |
| ≥1 | 0 | ≥1 | **Setup** — credential dropdown + provider config + role checkboxes |
| ≥1 | 0 | 0 | **Setup** — credential dropdown + provider config + role name input ("Analyst") |
| 0 | 0 | ≥1 | **Setup** — inline credential fields + provider config + role checkboxes |
| 0 | 0 | 0 | **Setup** — inline credential fields + provider config + role name input ("Analyst") |
| ≥1 | ≥1 linked | 0 | **Setup** — role name input only ("Analyst") + "Start chatting" |

**Form Sections (progressive disclosure)**:

1. **Credential section** (hidden if credentials exist):
   - Provider type dropdown (Anthropic, OpenAI, Gemini, Ollama, Azure OpenAI)
   - Label input
   - API key input (required/optional per provider type via `AI_PROVIDER_CONFIG`)
   - Endpoint URL input (shown only for Ollama, Azure OpenAI)

2. **Provider section** (hidden if provider exists):
   - Credential dropdown (populated from existing credentials)
   - If no credentials: section 1 is shown and credential dropdown is hidden (credential will be created during submit)
   - Model input: when an existing credential is selected, a dropdown is populated via `fetchAiCredentialModels()`. When in cold start mode (no credential exists yet), a free-text input is shown instead (user types the model name manually, e.g., "claude-sonnet-4-5-20250514")
   - Label input

3. **Role section**:
   - If roles exist: checkboxes (for provider association) + role selector dropdown (for chat target)
   - If no roles: text input pre-filled with "Analyst"

4. **Submit**: "Start chatting" button

**Submission Flow** (sequential, dependency order):
1. If credential fields visible → `addAiCredential()` → capture credential ID
2. If role name input visible → `addAgentRole()` → capture role ID
3. If provider fields visible → `addAiProvider()` with credential ID + role IDs (existing + newly created) → capture provider ID
4. Set `localStorage.setItem("orthanc-started-${projectId}", "true")`
5. Call `onComplete()` → chat.js re-renders with chat interface

Note: role is created before provider so the provider can include the role ID at creation time, avoiding an extra `updateAiProvider()` call.

**Error Handling**:
- Each API call wrapped in try/catch
- On error: show inline error message below the failing section
- User can fix and retry — form data in other sections preserved
- Submit button re-enabled after error

### CSS Additions

**CTA Card** (`.startup-cta`):
- Centered card with border, padding, and subtle background
- Headline: "Start your project"
- Description text explaining what the wizard does
- "Start the project" button (primary style)
- On click: card transforms into the inline form

**Wizard Form** (`.startup-form`):
- Uses existing `.repo-form` grid pattern for field layout
- Sections separated by subtle dividers
- Error elements per section (`.startup-error`)
- Submit button at bottom (`.primary` style)
- Cancel link to collapse back to CTA card

### E2E Test Plan

**File**: `e2e/startup-wizard.spec.ts`

**Test helpers** (duplicated per existing convention):
- `setupAndRegister(page)` — WebAuthn virtual authenticator
- `cleanup(cdpSession, authenticatorId)`
- `getSessionCookie(page)`
- `createTenantViaApi(request, cookie, name)`
- `createProjectViaApi(request, cookie, tenantId, name)`
- `createCredentialViaApi(request, cookie, projectId, data)`
- `createRoleViaApi(request, cookie, projectId, label, context)`
- `createProviderViaApi(request, cookie, projectId, data)` — **new helper**

**Test helper for CTA state**:
- `resetStartupState(page, projectId)` → `page.evaluate(id => localStorage.removeItem("orthanc-started-" + id), projectId)`

**Test scenarios**:

1. **US1 — Happy path**: Create project + seed credentials, provider, role via API → navigate to project → CTA visible → click "Start the project" → form shows role selector → select role → click "Start chatting" → chat visible → CTA gone on reload
2. **US2 — No provider**: Create project + seed credential + role via API → navigate → CTA → form shows provider config (credential dropdown populated) → fill provider → submit → chat visible
3. **US3 — No roles**: Create project + seed credential + provider via API → navigate → CTA → form shows role name input pre-filled "Analyst" → submit → chat visible
4. **US4 — Cold start**: Create empty project → navigate → CTA → form shows all fields → fill credential → type model name in free-text input → fill role name → submit → chat visible
5. **Edge: Cancel form**: Click CTA → form appears → click cancel → CTA card shown again
6. **Edge: Re-enter after cancel**: Cancel → click CTA again → form shows (data reset)
7. **Edge: Form validation error**: Submit with missing required field → error shown → fix → submit succeeds
8. **Edge: Analyst pre-selection**: Create project + seed credentials, provider, roles (including "Analyst") → CTA → "Analyst" pre-selected in role dropdown

### Test Helper Exposure

In `startup-wizard.js`, at module load:
```javascript
if (typeof window !== "undefined") {
  window.__orthanc_test = window.__orthanc_test || {};
  window.__orthanc_test.resetStartupState = (projectId) =>
    localStorage.removeItem(`orthanc-started-${projectId}`);
  window.__orthanc_test.setStartupComplete = (projectId) =>
    localStorage.setItem(`orthanc-started-${projectId}`, "true");
}
```

## Complexity Tracking

No constitution violations to justify. All gates pass cleanly.
