# Implementation Plan: Project Enrolled Nodes Display

**Branch**: `028-project-enrolled-nodes` | **Date**: 2026-02-17 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/028-project-enrolled-nodes/spec.md`

## Summary

Add a project detail page to the web UI that displays all node agents enrolled to a project. This requires a new REST endpoint (`GET /api/v1/projects/{project_id}/nodes`) backed by the existing `EnrollmentService.listEnrolledNodes` method, a new JavaScript view for the project detail page, and wiring a new route (`#/tenants/:tenantId/projects/:projectId`) in the frontend router.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), JavaScript ES modules (frontend)
**Primary Dependencies**: Pekko HTTP + Tapir (REST API), vanilla JS + hash router (frontend)
**Storage**: PostgreSQL via ScalikeJDBC (existing `node_registrations` table)
**Testing**: ScalaTest + Pekko HTTP testkit (unit), Playwright (e2e)
**Target Platform**: Web browser (Chromium-based for e2e testing)
**Project Type**: Web application (backend + frontend in same deployable)
**Performance Goals**: Node list renders within 2 seconds for up to 50+ nodes
**Constraints**: No frontend framework; follow existing vanilla JS patterns
**Scale/Scope**: Single new REST endpoint, single new frontend view, route addition

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained feature: one endpoint + one view. No dependency on unimplemented features. |
| II. Contract-First Design | PASS | REST endpoint defined with OpenAPI annotations (Tapir). Contract in `contracts/` below. |
| III. Security by Default | PASS | Endpoint requires session auth + ViewNodes tenant membership. No new attack surface. |
| IV. Technology Agnosticism | PASS | Uses established stack (Scala/Tapir backend, vanilla JS frontend). No new dependencies. |
| V. Distributed Resilience | PASS | Read-only endpoint. Core orchestrator functions unaffected by node listing. |
| VI. Formal Verification | PASS (exempt) | De minimis: no protocol state transitions or algorithm invariants affected. |

## Project Structure

### Documentation (this feature)

```text
specs/028-project-enrolled-nodes/
├── spec.md
├── plan.md              # This file
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   └── enrolled-nodes-api.yaml
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/scala/com/orthanc/controlplane/
├── api/
│   └── EnrollmentEndpoints.scala        # ADD: GET /api/v1/projects/{id}/nodes endpoint
├── service/
│   └── EnrollmentService.scala          # EXISTING: listEnrolledNodes (reused as-is)
├── repository/
│   └── NodeRegistrationRepository.scala # EXISTING: listByProjectId (reused as-is)
└── Main.scala                           # No change needed (enrollmentEndpoints already wired)

control-plane/src/main/resources/static/
├── index.html                           # MODIFY: add route + import for nodes view
├── js/
│   ├── api.js                           # ADD: listEnrolledNodes(projectId) function
│   └── views/
│       ├── projects.js                  # MODIFY: make project cards clickable
│       └── nodes.js                     # NEW: project detail view with enrolled nodes
└── css/
    └── app.css                          # MODIFY: add badge styles for node statuses

control-plane/src/test/scala/.../api/
└── OpenApiSpec.scala                    # EXISTING: auto-validates new endpoint in OpenAPI

e2e/
└── enrollment.spec.ts                   # MODIFY: extend to verify node appears in UI after enrollment
```

## Security Considerations

No new attack surface. The `GET /api/v1/projects/{project_id}/nodes` endpoint reuses the same authorization pattern as existing project endpoints: session authentication via cookie, followed by tenant membership check with `ViewNodes` permission. The endpoint is read-only and returns only metadata (no secrets, credentials, or sensitive information).
