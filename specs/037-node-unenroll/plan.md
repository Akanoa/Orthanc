# Implementation Plan: Node Unenroll from Project

**Branch**: `037-node-unenroll` | **Date**: 2026-02-19 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/037-node-unenroll/spec.md`

## Summary

Add a REST endpoint (`DELETE /api/v1/projects/{projectId}/nodes/{nodeId}`) and a UI action (unenroll button + confirmation dialog) to allow project operators (OWNER/ADMIN) to unenroll a node from a project. The backend unenroll logic already exists in `EnrollmentService.unenrollNode`; this feature exposes it through the REST API and the vanilla JS frontend.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane REST endpoint); vanilla JavaScript (frontend UI)
**Primary Dependencies**: Pekko HTTP + Tapir (REST endpoint definition), existing `EnrollmentService`, `AuthorizationService`, `SessionManager`
**Storage**: PostgreSQL (existing `node_registrations` table — no schema changes needed)
**Testing**: ScalaTest + Pekko TestKit (unit tests for endpoint logic); manual browser testing for UI
**Target Platform**: JVM server (Linux/Windows) + browser (vanilla JS SPA)
**Project Type**: Web application (Scala backend + vanilla JS frontend in `src/main/resources/static/`)
**Performance Goals**: Unenroll action completes in <10s end-to-end (SC-001); single REST call, no batch
**Constraints**: Must reuse existing `EnrollmentService.unenrollNode` — no service-layer changes. Must follow existing Tapir endpoint pattern (see `EnrollmentEndpoints.scala`). Must follow existing vanilla JS SPA pattern (see `views/nodes.js`, `api.js`).
**Scale/Scope**: 1 file modified (backend: EnrollmentEndpoints.scala), 2 files modified (frontend: api.js, nodes.js), 1 file modified (CSS: style.css), 1 new file (test: EnrollmentEndpointsSpec.scala). Small feature building on existing infrastructure.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### I. Incremental Complexity — PASS

- Feature is self-contained: adds REST endpoint + UI action delegating to existing service.
- No dependency on unimplemented features.
- MVP checkpoint: operator can unenroll a node from the UI (delivers user value independently).
- No premature abstractions — reuses existing `EnrollmentService`, `AuthorizationService`, and Tapir patterns.

### II. Contract-First Design — PASS

- REST contract (`DELETE /api/v1/projects/{projectId}/nodes/{nodeId}`) defined in spec FR-001.
- Endpoint will have full OpenAPI documentation (summary, description, request/response schemas, error responses, security requirements) per constitution v1.2.0 rule.
- No new cross-language boundary — node-agent changes not needed.
- Contract tests: endpoint unit tests will verify request/response shapes.

### III. Security by Default — PASS

- Endpoint requires authenticated session (session cookie) — reuses `AuthEndpointSecurity.securedEndpoint`.
- RBAC: requires `Permission.ManageNodes` (OWNER or ADMIN) — reuses `AuthorizationService.authorize`.
- No new secrets introduced.
- Security Considerations section in spec confirms no new attack surface.

### IV. Technology Agnosticism — PASS

- Domain logic remains in `EnrollmentService` (technology-independent).
- REST endpoint is a thin adapter delegating to the service.
- UI follows existing vanilla JS pattern — no new framework introduced.

### V. Distributed Resilience — PASS

- Unenroll triggers `DIRECTIVE_UNENROLL_PROJECT` via next heartbeat — node-agent handles gracefully.
- If control plane crashes after DB update but before heartbeat delivery, the directive will be delivered on the next heartbeat (already DRAINING in DB).
- Concurrent unenroll of same node returns a descriptive error (idempotent-safe).

### VI. Formal Verification — PASS (de minimis)

- No new protocol state transitions — the ACTIVE/STALE → DRAINING transition already exists in the state machine.
- No changes to heartbeat protocol, fencing tokens, or checkpoint recovery.
- De minimis exception applies: this feature adds a REST/UI adapter, not new distributed protocol logic.

**Gate result: ALL PASS — proceed to Phase 0.**

## Project Structure

### Documentation (this feature)

```text
specs/037-node-unenroll/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output (OpenAPI fragment)
└── tasks.md             # Phase 2 output (/speckit.tasks command)
```

### Source Code (repository root)

```text
control-plane/src/main/scala/com/orthanc/controlplane/
├── api/
│   └── EnrollmentEndpoints.scala   # MODIFY — add unenroll REST endpoint
├── Main.scala                       # MODIFY — wire new endpoint (if separate class) or no change (if added to EnrollmentEndpoints)
└── ...

control-plane/src/main/resources/static/js/
├── api.js                           # MODIFY — add unenrollNode() API call
└── views/
    └── nodes.js                     # MODIFY — add unenroll button, confirmation dialog, feedback

control-plane/src/test/scala/com/orthanc/controlplane/
└── api/
    └── EnrollmentEndpointsSpec.scala  # NEW or MODIFY — unit tests for unenroll endpoint
```

**Structure Decision**: Extend the existing `EnrollmentEndpoints` class with the unenroll REST endpoint (follows the existing pattern where enrollment-related endpoints are grouped). No new endpoint class needed — avoids adding a new wiring point in `Main.scala` for a single endpoint.

## Constitution Re-Check (Post-Design)

All six principles re-evaluated after Phase 1 design:

| Principle | Pre-Design | Post-Design | Notes |
|-----------|-----------|-------------|-------|
| I. Incremental Complexity | PASS | PASS | No new abstractions; reuses existing patterns |
| II. Contract-First Design | PASS | PASS | OpenAPI contract in `contracts/unenroll-node.yaml` |
| III. Security by Default | PASS | PASS | Session cookie + ManageNodes RBAC |
| IV. Technology Agnosticism | PASS | PASS | Thin REST adapter over domain service |
| V. Distributed Resilience | PASS | PASS | Heartbeat directive delivery handles crash recovery |
| VI. Formal Verification | PASS (de minimis) | PASS (de minimis) | No new protocol transitions |

**Post-design gate: ALL PASS.**

## Complexity Tracking

> No constitution violations — table not needed.
