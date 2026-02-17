# Implementation Plan: Enrollment Token Creation UI

**Branch**: `030-enrollment-token-ui` | **Date**: 2026-02-17 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/030-enrollment-token-ui/spec.md`

## Summary

Add a "Create Enrollment Token" button to the project nodes page in the web UI. When clicked, the system creates a project-scoped enrollment token via the existing REST endpoint and displays the one-shot token secret along with a ready-to-use `orthanc-agent enroll` command. The button is role-gated to OWNER and ADMIN users only.

## Technical Context

**Language/Version**: JavaScript (vanilla, ES modules) for frontend; Scala 3.5+ / JVM 21 for backend (existing endpoint, no changes needed)
**Primary Dependencies**: Existing REST API (`POST /api/v1/projects/{projectId}/enrollment-tokens`), vanilla JS frontend (no framework)
**Storage**: N/A (uses existing database schema)
**Testing**: Playwright e2e tests, sbt ScalaTest (existing unit tests unaffected)
**Target Platform**: Web browser (modern, ES module support)
**Project Type**: Web application (frontend changes only, backend endpoint already exists)
**Performance Goals**: N/A (single button click, single API call)
**Constraints**: No new dependencies; follow existing vanilla JS patterns in `nodes.js`, `projects.js`, `tenants.js`
**Scale/Scope**: 1 modified JS view file, 1 modified JS API client, 1 e2e test extension

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained UI addition. Uses existing REST endpoint. No new abstractions. Compiles and tests independently. |
| II. Contract-First Design | PASS | REST endpoint already exists and is documented. No new boundary contracts needed. Existing OpenAPI annotations cover the endpoint. |
| III. Security by Default | PASS | Role-gated (OWNER/ADMIN only). Token secret never logged. One-shot display prevents secret persistence in UI state. No new attack surface beyond what the existing endpoint already exposes. |
| IV. Technology Agnosticism | PASS | Vanilla JS frontend, no framework coupling. Uses standard `fetch()` API. |
| V. Distributed Resilience | PASS | No distributed protocol changes. UI-only feature. |
| VI. Formal Verification | PASS | De minimis: no protocol state transitions or algorithm changes. |

## Project Structure

### Documentation (this feature)

```text
specs/030-enrollment-token-ui/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/resources/static/
├── js/
│   ├── api.js                    # Add createProjectEnrollmentToken()
│   └── views/
│       └── nodes.js              # Add token creation UI
└── css/
    └── app.css                   # Add token display styles (if needed)

e2e/
└── enrollment.spec.ts            # Extend with token creation via UI test
```

**Structure Decision**: Frontend-only changes within the existing static file structure. No new files needed — only modifications to existing `api.js` and `nodes.js`. The backend endpoint already exists and requires no changes.

## Complexity Tracking

No constitution violations. No complexity justification needed.
