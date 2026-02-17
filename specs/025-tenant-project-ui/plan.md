# Implementation Plan: Post-Login Tenant & Project Dashboard

**Branch**: `025-tenant-project-ui` | **Date**: 2026-02-17 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/025-tenant-project-ui/spec.md`

## Summary

Build a post-login dashboard in plain HTML/CSS/JavaScript (extending the existing `index.html`) that lets users manage tenants and projects. After WebAuthn login, users see their tenant list with pending invitations, can create tenants, accept/decline invitations, navigate into a tenant to view/create projects. Two minor backend changes are needed: add `role` to the tenant list response and `tenantName` to the invitation response to avoid N+1 API calls.

## Technical Context

**Language/Version**: HTML5 + CSS3 + Vanilla JavaScript (ES2020+, no transpilation)
**Primary Dependencies**: None (no framework — plain browser APIs + existing REST API)
**Storage**: N/A (all state in the existing PostgreSQL via API; UI is stateless)
**Testing**: Playwright E2E tests (extending existing `e2e/` infrastructure)
**Target Platform**: Modern browsers (Chrome, Firefox, Safari, Edge — same as WebAuthn PoC)
**Project Type**: Web — single HTML file with inline CSS/JS (extending existing PoC pattern)
**Performance Goals**: Sub-second view transitions (all API calls < 1s on local network)
**Constraints**: No build step, no npm dependencies for the frontend, no framework (RFC-0008 unratified)
**Scale/Scope**: Single HTML file, ~5 views (login, tenant list, project list, create tenant form, create project form), ~10 API integrations

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained UI increment. Builds on existing WebAuthn PoC + REST API. Two minor response extensions (additive, non-breaking). |
| II. Contract-First Design | PASS | Uses existing API contracts (Tapir/OpenAPI). Two response types extended with additive fields (non-breaking). Contract documented in `contracts/ui-api-contract.md`. |
| III. Security by Default | PASS | Auth via existing httpOnly session cookie. No new attack surface — all permissions enforced server-side. No secrets in UI. |
| IV. Technology Agnosticism | PASS | Plain HTML/JS has zero framework lock-in. Can be replaced wholesale when RFC-0008 ratifies a framework. |
| V. Distributed Resilience | N/A | UI is a stateless client. Node failures don't affect the dashboard (core orchestrator ops: login, project creation, status viewing remain available per constitution). |
| VI. Formal Verification | N/A | No distributed protocols or safety-critical algorithms introduced. De minimis exemption applies. |

## Project Structure

### Documentation (this feature)

```text
specs/025-tenant-project-ui/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output (UI-to-API contract mapping)
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/resources/static/
├── index.html           # Extended with dashboard views (login + tenant list + project list)
├── css/
│   └── app.css          # Extracted styles (shared across views)
└── js/
    ├── webauthn.js       # Extracted WebAuthn registration/authentication logic
    ├── api.js            # API client (fetch wrappers for all REST endpoints)
    ├── router.js         # Simple hash-based view router
    └── views/
        ├── login.js      # Login view (register/signin buttons)
        ├── tenants.js    # Tenant list + pending invitations + create tenant
        └── projects.js   # Project list + create project within tenant

e2e/
└── tests/
    └── dashboard.spec.ts # Playwright E2E tests for dashboard flows
```

**Structure Decision**: Split the monolithic `index.html` into modular JS files under `static/js/` for maintainability, while keeping the single `index.html` entry point. The existing WebAuthn logic moves to `webauthn.js` unchanged. A simple hash-based router (`#/tenants`, `#/tenants/{id}/projects`) manages view transitions without a framework.

## Post-Design Constitution Re-Check

| Principle | Status | Delta from Pre-Research |
|-----------|--------|------------------------|
| I. Incremental Complexity | PASS | No change. Backend changes are additive (new fields on existing responses). |
| II. Contract-First Design | PASS | Contract documented in `contracts/ui-api-contract.md`. Two response types extended — additive, non-breaking. |
| III. Security by Default | PASS | No change. No new attack surface. All auth/authz server-side. |
| IV. Technology Agnosticism | PASS | No change. Plain JS, no framework lock-in. |
| V. Distributed Resilience | N/A | No change. |
| VI. Formal Verification | N/A | No change. |

## Generated Artifacts

| Artifact | Path | Description |
|----------|------|-------------|
| Research | [research.md](research.md) | 6 decisions: vanilla JS, hash routing, modular files, API-driven permissions, response extensions, E2E testing |
| Data Model | [data-model.md](data-model.md) | Entity definitions, two response extensions (TenantResponse.role, InvitationResponse.tenantName), UI state model |
| Contract | [contracts/ui-api-contract.md](contracts/ui-api-contract.md) | 9 API endpoints consumed by dashboard, error handling contract, backend changes summary |
| Quickstart | [quickstart.md](quickstart.md) | 7 manual verification steps + E2E test command |
