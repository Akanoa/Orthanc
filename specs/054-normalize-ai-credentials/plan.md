# Implementation Plan: Normalize AI Provider Credentials

**Branch**: `054-normalize-ai-credentials` | **Date**: 2026-02-22 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/054-normalize-ai-credentials/spec.md`

## Summary

Extract API credentials (API key, provider type, endpoint URL) from individual AI provider configurations into a shared "credential" entity stored in a new `project_ai_credentials` table. Provider configurations reference credentials via foreign key. This eliminates repeated API key entry and enables centralized key rotation. A Flyway migration (V021) handles backward-compatible data migration. The UI gains a credentials subsection within the AI Providers section, plus inline credential creation during provider setup.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2, BouncyCastle 1.83 (AES-256-GCM encryption)
**Storage**: PostgreSQL (new `project_ai_credentials` table, modified `project_ai_providers` table, Flyway V021)
**Testing**: sbt test (unit), Playwright (E2E)
**Target Platform**: Linux server (control plane), modern browsers (frontend)
**Project Type**: Web application (Scala backend + vanilla JS frontend)
**Performance Goals**: Standard CRUD latency (<500ms for all credential/provider operations)
**Constraints**: AES-256-GCM encryption for all API keys at rest; session-cookie authentication required for all endpoints
**Scale/Scope**: Typically 1–10 credentials and 1–20 providers per project

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained feature. Migration is backward-compatible. No dependency on unimplemented features. MVP = credential CRUD + provider linking. |
| II. Contract-First Design | PASS | API contracts defined in `contracts/ai-credentials-api.yaml` and `contracts/ai-providers-api-v2.yaml`. All endpoints will have OpenAPI annotations. |
| III. Security by Default | PASS | Credentials encrypted at rest (AES-256-GCM). API keys never in responses/logs. All endpoints authenticated. Deletion blocked when referenced. |
| IV. Technology Agnosticism | PASS | Provider adapter pattern preserved. No provider-specific types leak into credential logic. Infrastructure choice (PostgreSQL) documented. |
| V. Distributed Resilience | N/A | Control-plane-only feature, no distributed protocol changes. |
| VI. Formal Verification | N/A | De minimis: no protocol state transitions or algorithm invariants affected. Pure CRUD + data migration. |

**Post-Phase 1 re-check**: All gates remain PASS. No violations introduced during design.

## Project Structure

### Documentation (this feature)

```text
specs/054-normalize-ai-credentials/
├── plan.md              # This file
├── spec.md              # Feature specification
├── research.md          # Phase 0: research decisions
├── data-model.md        # Phase 1: entity design + migration plan
├── quickstart.md        # Phase 1: implementation guide
├── contracts/
│   ├── ai-credentials-api.yaml      # New credential endpoints
│   └── ai-providers-api-v2.yaml     # Modified provider endpoints
├── checklists/
│   └── requirements.md  # Spec quality checklist
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── src/main/
│   ├── resources/
│   │   ├── db/migration/
│   │   │   └── V021__normalize_ai_credentials.sql    # NEW: migration
│   │   └── static/js/
│   │       ├── views/nodes.js                         # MODIFY: credentials UI + provider form
│   │       └── api.js                                 # MODIFY: credential API client
│   └── scala/com/orthanc/controlplane/
│       ├── model/
│       │   ├── AiCredential.scala                     # NEW: credential models
│       │   └── AiProvider.scala                       # MODIFY: remove inline credential fields
│       ├── repository/
│       │   ├── AiCredentialRepository.scala           # NEW: credential DB operations
│       │   └── AiProviderRepository.scala             # MODIFY: JOIN with credentials
│       ├── service/
│       │   ├── AiCredentialService.scala              # NEW: credential business logic
│       │   └── AiProviderService.scala                # MODIFY: delegate to credential
│       ├── api/
│       │   ├── AiCredentialEndpoints.scala            # NEW: credential REST endpoints
│       │   └── AiProviderEndpoints.scala              # MODIFY: credential-based schemas
│       └── Main.scala                                 # MODIFY: wire credential endpoints
└── src/test/scala/com/orthanc/controlplane/
    ├── service/
    │   ├── AiCredentialServiceSpec.scala              # NEW: credential service tests
    │   └── AiProviderServiceSpec.scala                # MODIFY: credential-based tests

e2e/
├── ai-credentials.spec.ts                             # NEW: credential E2E tests
└── ai-providers.spec.ts                               # MODIFY: credential-based flow
```

**Structure Decision**: Follows the existing Orthanc control-plane layout. New credential files mirror the existing AI provider file structure (model → repository → service → endpoints). Frontend remains vanilla JS in static assets.

## Complexity Tracking

No constitution violations to justify.
