# Implementation Plan: OpenAPI Endpoint

**Branch**: `024-openapi-endpoint` | **Date**: 2026-02-17 | **Spec**: [spec.md](./spec.md)
**Input**: Feature specification from `/specs/024-openapi-endpoint/spec.md`

## Summary

Expose a complete, accurate OpenAPI 3.x specification document from the Orthanc control-plane API. The existing `tapir-swagger-ui-bundle` already generates an embedded Swagger UI with a basic OpenAPI document, but it lacks security scheme declarations, endpoint descriptions, and standalone download URLs. This plan upgrades the OpenAPI output to production quality: proper `securityIn` annotations on all authenticated endpoints, `.description()` on every endpoint, CORS on the doc endpoints, and dedicated JSON/YAML download routes alongside the existing Swagger UI.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21
**Primary Dependencies**: Tapir 1.11.11 (`tapir-pekko-http-server`, `tapir-json-circe`, `tapir-swagger-ui-bundle`), Pekko HTTP, Circe
**Storage**: N/A (no persistence changes — the OpenAPI doc is generated at runtime from endpoint definitions)
**Testing**: sbt test (ScalaTest), manual validation with openapi-generator-cli
**Target Platform**: JVM server (Linux in CI, Windows locally)
**Project Type**: Web (Scala control-plane backend)
**Performance Goals**: OpenAPI document served in <200ms; no impact on existing endpoint latency
**Constraints**: Must not break existing Swagger UI; must not change runtime auth behavior; CORS only on doc endpoints
**Scale/Scope**: 38 existing endpoints across 11 source files; no new database tables or migrations

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained feature: improves existing OpenAPI output without new dependencies or services. No scope creep — client generation validation is a test, not a new feature. |
| II. Contract-First Design | PASS | This feature *improves* contract documentation. The OpenAPI document itself is the contract artifact. No new cross-boundary interfaces are introduced. |
| III. Security by Default | PASS | The OpenAPI document endpoint is explicitly public (FR-009, justified: it's documentation). No secrets exposed. Auth annotations are *added* to endpoints, improving security documentation. Session cookie auth remains unchanged at runtime. |
| IV. Technology Agnosticism | PASS | Uses Tapir's built-in OpenAPI generation — no vendor-specific tooling. The output is standard OpenAPI 3.x, consumable by any language's code generator. |
| V. Distributed Resilience | N/A | No distributed state changes. The OpenAPI doc is stateless and generated from in-memory endpoint definitions. |
| VI. Formal Verification | N/A | No protocol or algorithm changes. De minimis exception applies — this is a documentation/metadata enhancement. |
| Testing discipline | PASS | Plan includes unit tests for endpoint annotations, integration test for OpenAPI document validity, and contract test via code generator. |

## Project Structure

### Documentation (this feature)

```text
specs/024-openapi-endpoint/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── build.sbt                                          # Add pekko-http-cors dependency
└── src/
    ├── main/scala/com/orthanc/controlplane/
    │   ├── api/
    │   │   ├── ApiRoutes.scala                        # CORS directive, SwaggerInterpreter customisation
    │   │   ├── auth/
    │   │   │   └── AuthEndpointSecurity.scala         # NEW: shared securityIn cookie definition
    │   │   ├── endpoints/
    │   │   │   ├── HealthEndpoint.scala                # Add .description() (already has it)
    │   │   │   ├── VersionEndpoint.scala               # Already has .description()
    │   │   │   ├── WebAuthnEndpoints.scala             # Add .description() to all 4 endpoints
    │   │   │   ├── SessionEndpoints.scala              # Migrate to securityIn, add .description()
    │   │   │   ├── AccountEndpoints.scala              # Migrate to securityIn, add .description()
    │   │   │   ├── TenantEndpoints.scala               # Migrate to securityIn, add .description()
    │   │   │   ├── InvitationEndpoints.scala           # Migrate to securityIn, add .description()
    │   │   │   ├── MembershipEndpoints.scala           # Migrate to securityIn, add .description()
    │   │   │   ├── ProjectEndpoints.scala              # Migrate to securityIn, add .description()
    │   │   │   ├── EnrollmentEndpoints.scala           # Migrate to securityIn, add .description()
    │   │   │   └── AuditEndpoints.scala                # Migrate to securityIn, add .description()
    │   │   └── OpenApiEndpoints.scala                  # NEW: dedicated /openapi.json + /openapi.yaml
    │   └── Main.scala                                  # Wire new endpoints + CORS
    └── test/scala/com/orthanc/controlplane/
        └── api/
            └── OpenApiSpec.scala                       # NEW: validate generated OpenAPI doc
```

**Structure Decision**: All changes are within the existing `control-plane/` project. No new subprojects, modules, or services. The only new source files are `AuthEndpointSecurity.scala` (shared security input definition), `OpenApiEndpoints.scala` (raw doc download routes), and `OpenApiSpec.scala` (tests).

## Complexity Tracking

No constitution violations. No complexity justification needed.
