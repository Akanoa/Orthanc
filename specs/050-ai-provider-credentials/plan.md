# Implementation Plan: AI Provider Credentials

**Branch**: `050-ai-provider-credentials` | **Date**: 2026-02-21 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/050-ai-provider-credentials/spec.md`

## Summary

Add CRUD management of AI provider configurations (starting with Ollama) to projects, following the established git repository credentials pattern. Includes backend API endpoints, encrypted credential storage, connectivity testing with model listing, and a frontend UI within the project detail view.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2, BouncyCastle 1.83 (AES-256-GCM encryption), sttp (HTTP client for provider connectivity tests)
**Storage**: PostgreSQL (new `project_ai_providers` table, Flyway V020)
**Testing**: ScalaTest + Playwright (e2e), cargo test (node-agent — no changes expected)
**Target Platform**: Linux server (control plane), modern browsers (frontend)
**Project Type**: Web application (backend + frontend in same project)
**Performance Goals**: CRUD operations < 200ms, connectivity test < 10s (spec SC-003)
**Constraints**: API keys encrypted at rest (AES-256-GCM), never in logs or responses
**Scale/Scope**: ~10 providers per project typical, 100s of projects

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Evidence |
|-----------|--------|----------|
| I. Incremental Complexity | PASS | Self-contained feature: DB + API + UI. No dependency on unimplemented features. MVP = Ollama CRUD + test. |
| II. Contract-First Design | PASS | API contracts defined in `contracts/` before implementation. OpenAPI annotations on all endpoints. |
| III. Security by Default | PASS | API keys encrypted at rest (AES-256-GCM). Never in logs/responses. Auth required on all endpoints. Security Considerations section in spec. |
| IV. Technology Agnosticism | PASS | Provider type is a string field — no hard-coded provider logic in domain model. Connectivity test behind provider-specific adapter. |
| V. Distributed Resilience | PASS | No new distributed protocol. Control-plane-only feature. Connectivity test is best-effort with timeout. |
| VI. Formal Verification | PASS (exempt) | No new distributed protocol or safety-critical algorithm. De minimis exception applies. |

## Project Structure

### Documentation (this feature)

```text
specs/050-ai-provider-credentials/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   └── ai-provider-api.md
└── tasks.md
```

### Source Code (repository root)

```text
control-plane/src/main/
├── resources/
│   ├── db/migration/
│   │   └── V020__project_ai_providers.sql          # New table
│   └── static/js/
│       ├── api.js                                   # Add AI provider API functions
│       └── views/
│           └── nodes.js                             # Add AI provider section to project detail
├── scala/com/orthanc/controlplane/
│   ├── model/
│   │   └── AiProvider.scala                         # Entity, request/response models
│   ├── repository/
│   │   └── AiProviderRepository.scala               # DB access layer
│   ├── service/
│   │   └── AiProviderService.scala                  # Business logic + encryption + connectivity
│   └── api/
│       └── AiProviderEndpoints.scala                # Tapir endpoint definitions

control-plane/src/test/scala/com/orthanc/controlplane/
├── service/
│   └── AiProviderServiceSpec.scala                  # Unit tests
├── api/
│   └── AiProviderEndpointsSpec.scala                # API tests
└── repository/
    └── AiProviderRepositorySpec.scala               # DB tests

e2e/
└── ai-providers.spec.ts                             # Playwright e2e tests
```

**Structure Decision**: Follows the existing `ProjectRepository*` pattern exactly — model, repository, service, endpoints layers. Frontend code is in the existing `static/js/` directory (no separate frontend project). The AI provider section is added to the project detail view (`nodes.js`), consistent with how git repositories are rendered there.
