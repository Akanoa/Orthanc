# Research: Post-Login Tenant & Project Dashboard

**Feature**: 025-tenant-project-ui
**Date**: 2026-02-17

## R1: Frontend Approach — Framework vs Vanilla JS

**Decision**: Vanilla JavaScript (no framework)

**Rationale**:
- RFC-0008 (frontend technology) is not ratified — introducing a framework now would preempt that decision
- The existing WebAuthn PoC (`index.html`) is vanilla JS and works well
- The scope is small (~5 views, ~10 API calls) — a framework would add more complexity than it removes
- User explicitly said "no need of fancy interface, we are enforcing workflow and UX"
- Plain JS can be replaced wholesale when a framework decision is made

**Alternatives considered**:
- HTMX: Attractive for simplicity but adds a dependency and server-side rendering concern
- Scala.js + Laminar (RFC-0008 proposal): Not ratified, premature
- React/Preact via CDN: Adds runtime dependency without build step; half-measure

## R2: Client-Side Routing Strategy

**Decision**: Hash-based routing (`window.location.hash`)

**Rationale**:
- No server configuration needed (no catch-all route for HTML5 history)
- Works with the existing Pekko HTTP static file serving (`getFromResource`)
- Simple to implement: `hashchange` event listener + view render functions
- Routes: `#/login`, `#/tenants`, `#/tenants/{id}/projects`
- Browser back/forward works natively

**Alternatives considered**:
- HTML5 History API (`pushState`): Requires server-side catch-all route to handle direct navigation/refresh. Would need backend changes to Main.scala.
- No routing (manual show/hide): Works but breaks browser back button and bookmarking

## R3: File Organization — Single File vs Modular

**Decision**: Modular JS files loaded from `index.html`

**Rationale**:
- The existing `index.html` is ~270 lines. Adding tenant list, project list, forms, routing, and API client would push it past 800+ lines in a single file
- Splitting into `api.js`, `router.js`, and view modules keeps each file under 150 lines
- ES modules (`<script type="module">`) allow clean imports without a build step
- Styles extracted to `css/app.css` for the same reason

**Alternatives considered**:
- Single `index.html`: Quick to start but unmaintainable past ~500 lines
- Build step (Vite/esbuild): Adds toolchain complexity for a small UI

## R4: Permission-Based UI Visibility

**Decision**: API-response-driven visibility (no client-side role checks)

**Rationale**:
- The API already enforces permissions (403 on unauthorized actions)
- The `GET /api/v1/tenants` response includes the user's role per tenant — the UI can use this to show/hide "Create Project" buttons
- No need to duplicate the permission matrix in JavaScript
- If a user's role changes between page load and action, the API returns an error which the UI displays

**Alternatives considered**:
- Client-side permission matrix: Duplicates server logic, risks drift, false sense of security
- Always show all actions, handle 403: Bad UX — users see buttons that don't work

## R5: API Response Inspection — Role Data Availability

**Decision**: The existing `GET /api/v1/tenants` returns tenant list with role. The `GET /api/v1/tenants/{id}/projects` returns projects. These provide all data needed for the UI.

**Rationale**: Verified against the existing Tapir endpoint definitions:
- `GET /api/v1/tenants` → `List[TenantWithRole]` (tenantId, name, role)
- `GET /api/v1/tenants/{id}/projects` → `List[ProjectResponse]` (projectId, name, createdAt, ownerId)
- `GET /api/v1/invitations` → `List[InvitationResponse]` (invitationId, tenantId, tenantName, role, expiresAt)
- `POST /api/v1/tenants` → creates tenant, returns `TenantResponse`
- `POST /api/v1/tenants/{id}/projects` → creates project, returns `ProjectResponse`
- `POST /api/v1/invitations/{id}/accept` → accepts invitation
- `POST /api/v1/invitations/{id}/decline` → declines invitation

No new backend endpoints needed.

## R6: E2E Testing Strategy

**Decision**: Extend existing Playwright E2E infrastructure in `e2e/`

**Rationale**:
- Playwright already set up with virtual authenticator for WebAuthn testing
- Dashboard tests follow the same pattern: register, login, then exercise tenant/project flows
- The E2E tests need a running control-plane + PostgreSQL (same as `e2e:webauthn` CI job)
- New test file `dashboard.spec.ts` covers the post-login flows

**Alternatives considered**:
- Unit tests for JS: Useful for complex logic but the UI is thin (mostly fetch + DOM) — E2E is higher value
- No tests: Violates constitution testing discipline
