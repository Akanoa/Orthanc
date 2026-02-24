# Implementation Plan: Wizard Node Enrollment Step

**Branch**: `061-wizard-node-enrollment` | **Date**: 2026-02-24 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/061-wizard-node-enrollment/spec.md`

## Summary

Add a "Node Enrollment" section as the first step of the project startup wizard. The section allows users to generate a project-scoped enrollment token, displays the enrollment CLI command with copy-to-clipboard, and polls for ACTIVE nodes before unlocking the Role and Provider steps. This is a frontend-only change using existing backend APIs (`POST .../enrollment-tokens`, `GET .../nodes`).

## Technical Context

**Language/Version**: Vanilla JavaScript ES2020+ (frontend), TypeScript (e2e tests)
**Primary Dependencies**: None new — uses existing `api.js` functions (`createProjectEnrollmentToken`, `listEnrolledNodes`)
**Storage**: localStorage (existing wizard state flag); PostgreSQL via existing APIs (no schema changes)
**Testing**: Playwright e2e tests (existing `startup-wizard.spec.ts`), manual browser testing
**Target Platform**: Web browser (desktop)
**Project Type**: Web application (frontend changes only — no backend modifications)
**Performance Goals**: Token generation < 3s, node detection < 10s (5s polling interval)
**Constraints**: No new backend endpoints; reuse existing enrollment token + nodes APIs
**Scale/Scope**: Single project wizard view; affects `startup-wizard.js`, `chat.js`, `startup-wizard.spec.ts`

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained frontend feature; compiles, testable, and demonstrable in isolation. No dependency on unimplemented features. |
| II. Contract-First Design | PASS | Uses existing REST endpoints only. No new boundaries or APIs introduced. No new OpenAPI documentation needed. |
| III. Security by Default | PASS | Token secret displayed once (existing API behavior). All endpoints are authenticated (existing session cookie). Enrollment command does not embed persistent secrets in URLs. |
| IV. Technology Agnosticism | PASS | Vanilla JS frontend; no framework coupling. AI provider–agnostic (enrollment is infrastructure, not provider-specific). |
| V. Distributed Resilience | PASS | Polling handles node unavailability gracefully. Wizard functions correctly regardless of node state (STALE, ACTIVE, absent). No single-node dependency for wizard functionality. |
| VI. Formal Verification | N/A | No protocol changes, no distributed coordination logic. De minimis exemption applies. |

## Project Structure

### Documentation (this feature)

```text
specs/061-wizard-node-enrollment/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output (existing API reference)
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/resources/static/js/
├── api.js                        # No changes — existing functions sufficient
└── views/
    ├── chat.js                   # Add listEnrolledNodes to readiness Promise.all
    └── startup-wizard.js         # Add enrollment section, polling, token display

e2e/
└── startup-wizard.spec.ts        # Add enrollment step tests
```

**Structure Decision**: Frontend-only changes in three existing files. No new files required. The enrollment section is added directly to `startup-wizard.js` as a new wizard step before the existing Role section.

## Implementation Design

### 1. Readiness Data Extension (`chat.js`)

Add `listEnrolledNodes(projectId)` to the existing `Promise.all` in `chat.js`:

```javascript
Promise.all([
  listAiCredentials(projectId),
  listAiProviders(projectId),
  listAgentRoles(projectId),
  listEnrolledNodes(projectId),   // NEW
]).then(([credentials, providers, roles, nodes]) => {
  renderStartupWizard(app, params, { credentials, providers, roles, nodes }, () => {
    renderChat(app, params);
  });
});
```

The `renderStartupWizard` function signature gains a `nodes` field in the `readiness` object. The catch block passes `nodes: []` alongside the other empty arrays.

### 2. Enrollment Section UI (`startup-wizard.js`)

The enrollment section is inserted as the first section in the wizard form HTML, before the Role section. Three states:

**State A — No ACTIVE nodes, no token generated yet:**
```
[Node Enrollment]
  Status: No nodes enrolled
  [Generate enrollment token]
```

**State B — Token generated, waiting for enrollment:**
```
[Node Enrollment]
  ⚠ Token secret shown once — copy it now.
  Token Secret: <code>abc123...</code>
  Enrollment Command: <code>orthanc-agent enroll ...</code> [Copy]
  Waiting for node enrollment… (polling indicator)
```

**State C — ACTIVE node detected (or pre-existing):**
```
[Node Enrollment] ✓
  <hostname> — ACTIVE
  (Role and Provider sections now visible)
```

### 3. Enrollment Command Format

Reuses the exact pattern from `nodes.js`:
```
orthanc-agent enroll --control-plane-url http://<hostname>:9090 --token <tokenSecret> --credential-dir ~/.orthanc/credentials
```

The control-plane URL is derived from `window.location.hostname` with gRPC port 9090.

### 4. Polling Logic

After token generation, start a `setInterval` polling loop:
- Interval: 5 seconds
- Calls `listEnrolledNodes(projectId)`
- Checks for any node with `status === "ACTIVE"`
- On detection: clears interval, updates UI to State C, reveals Role section
- Cleanup: interval cleared on cancel, navigation away, or successful detection

### 5. Submit Button Gate

Extend `updateSubmitButton(app)` to also check enrollment status:
```javascript
const enrollOk = !!app.querySelector("#enrollmentSection .badge-active");
btn.disabled = !(enrollOk && roleOk && providerOk);
```

### 6. STALE Node Handling

When the wizard loads with only STALE nodes (no ACTIVE):
- Display the stale nodes with a warning badge
- Show a "Generate new token" button (same as State A)
- Allow starting polling for recovery (stale nodes can transition back to ACTIVE via heartbeat)
- The enrollment step is NOT marked complete until at least one ACTIVE node exists

### 7. E2E Test Strategy

Tests cannot perform real node enrollment (requires the Rust node-agent binary). Instead:

- **Token generation test**: Verify the token generation button calls the API, the token secret is displayed, and the enrollment command contains the expected format.
- **Pre-enrolled node test**: Use the existing nodes API or pre-seed node data (if the test environment supports it) to verify the wizard pre-completes the enrollment step.
- **Submit button gate test**: Verify the submit button stays disabled when no nodes exist, even when role and provider are valid.

Note: Full enrollment flow (token → node enrollment → wizard detection) is best tested in integration/staging environments with a real node agent.
