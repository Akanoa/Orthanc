# Implementation Plan: AI Provider Adapters (Anthropic, OpenAI, Azure OpenAI)

**Branch**: `051-anthropic-openai-providers` | **Date**: 2026-02-21 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/051-anthropic-openai-providers/spec.md`

## Summary

Extend the AI provider system (feature 050) with three new provider types (Anthropic, OpenAI, Azure OpenAI) and a provider adapter pattern. Each adapter implements provider-specific authentication headers, model listing endpoint paths, and response parsing. The frontend form adapts based on provider type (hide/show URL field, adjust labels). Ollama is migrated from `/api/tags` to `/v1/models`. Zero schema changes.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript (frontend)
**Primary Dependencies**: Existing from feature 050 — Pekko HTTP 1.1.0, Tapir 1.11.11, Circe, ScalikeJDBC, java.net.http.HttpClient (connectivity tests)
**Storage**: PostgreSQL — no schema changes (existing `project_ai_providers` table, `provider_type` TEXT column)
**Testing**: ScalaTest (unit), Playwright (e2e)
**Target Platform**: Linux server (control plane), modern browsers (frontend)
**Project Type**: Web application (backend + frontend in same project)
**Performance Goals**: Connectivity test < 10s (inherited from feature 050)
**Constraints**: API keys encrypted (AES-256-GCM), never in logs/responses
**Scale/Scope**: 4 provider types, ~3 files modified in backend, ~1 file modified in frontend

## Constitution Check

| Principle | Status | Evidence |
|-----------|--------|----------|
| I. Incremental Complexity | PASS | Extends feature 050 with new provider branches. No new infrastructure. Each provider type independently testable. |
| II. Contract-First Design | PASS | No new API endpoints — extends existing connectivity test/model listing behavior per provider type. OpenAPI annotations already cover the endpoints. |
| III. Security by Default | PASS | API keys encrypted at rest (inherited). Provider-specific auth headers never logged. Security Considerations section in spec. |
| IV. Technology Agnosticism | PASS | Provider adapter pattern — no provider-specific types leak into domain model. `provider_type` is a plain string. |
| V. Distributed Resilience | PASS | No new distributed protocol. Control-plane-only feature. |
| VI. Formal Verification | PASS (exempt) | De minimis — no protocol or algorithm changes. |

## Project Structure

### Documentation (this feature)

```text
specs/051-anthropic-openai-providers/
├── plan.md
├── research.md
├── quickstart.md
└── tasks.md
```

### Source Code (modifications only — no new files)

```text
control-plane/src/main/scala/com/orthanc/controlplane/
├── service/
│   └── AiProviderService.scala              # Modify: provider adapter pattern in queryProviderModels()
└── (no other backend files need changes)

control-plane/src/main/resources/static/js/views/
└── nodes.js                                  # Modify: adaptive form, provider type dropdown, URL visibility

control-plane/src/test/scala/com/orthanc/controlplane/service/
└── AiProviderServiceSpec.scala              # Modify: add tests for new provider types

e2e/
└── ai-providers.spec.ts                     # Modify: add tests for new provider types
```

**Structure Decision**: No new files needed. This feature modifies the existing `AiProviderService.queryProviderModels()` method to dispatch based on provider type, and the frontend form in `nodes.js` to adapt per provider. The adapter pattern is implemented as a `match` on `providerType` string — no separate adapter classes needed for this scope (4 branches in one method).
