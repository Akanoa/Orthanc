# Quickstart: Normalize AI Provider Credentials

**Feature**: 054-normalize-ai-credentials
**Date**: 2026-02-22

## What This Feature Does

Extracts API credentials (API key, provider type, endpoint URL) from individual AI provider configurations into a shared "credential" entity. Multiple provider configurations can reference the same credential, eliminating repeated API key entry and enabling one-touch key rotation.

## Key Files to Modify

### Backend (Scala — control-plane)

| File | Action | Purpose |
|------|--------|---------|
| `db/migration/V021__normalize_ai_credentials.sql` | CREATE | Migration: new table, data migration, column changes |
| `model/AiCredential.scala` | CREATE | Credential entity, request/response models |
| `model/AiProvider.scala` | MODIFY | Remove provider_type/endpoint_url/api_key fields, add credential_id |
| `repository/AiCredentialRepository.scala` | CREATE | CRUD operations for credentials table |
| `repository/AiProviderRepository.scala` | MODIFY | Update SQL to JOIN with credentials, remove old columns |
| `service/AiCredentialService.scala` | CREATE | Credential business logic (validation, encryption, deletion checks) |
| `service/AiProviderService.scala` | MODIFY | Delegate credential fields to credential service, update connectivity logic |
| `api/AiCredentialEndpoints.scala` | CREATE | REST endpoints for credential CRUD |
| `api/AiProviderEndpoints.scala` | MODIFY | Update request/response schemas |
| `Main.scala` | MODIFY | Wire new credential endpoints into server |

### Frontend (JavaScript — static assets)

| File | Action | Purpose |
|------|--------|---------|
| `static/js/views/nodes.js` | MODIFY | Add credentials subsection UI, update provider form |
| `static/js/api.js` | MODIFY | Add credential API client functions |

### Tests

| File | Action | Purpose |
|------|--------|---------|
| `e2e/ai-providers.spec.ts` | MODIFY | Update all AI provider tests to use credential flow |
| `e2e/ai-credentials.spec.ts` | CREATE | E2E tests for credential CRUD |
| `AiCredentialServiceSpec.scala` | CREATE | Unit tests for credential service |
| `AiCredentialEndpointsSpec.scala` | CREATE | Unit tests for credential endpoints |
| `AiProviderServiceSpec.scala` | MODIFY | Update tests for credential-based provider flow |

## Build & Test Commands

```bash
# Compile backend (from control-plane/)
sbt compile

# Run all backend tests
sbt test

# Run E2E tests (requires Docker + running control-plane)
cd e2e && npx playwright test ai-providers.spec.ts ai-credentials.spec.ts
```

## API Quick Reference

### Credential Endpoints (new)

```
POST   /api/v1/projects/{pid}/ai-credentials          → 201 AiCredentialResponse
GET    /api/v1/projects/{pid}/ai-credentials          → 200 [AiCredentialResponse]
PUT    /api/v1/projects/{pid}/ai-credentials/{cid}    → 200 AiCredentialResponse
DELETE /api/v1/projects/{pid}/ai-credentials/{cid}    → 204 (blocked if referenced)
```

### Provider Endpoints (modified)

```
POST   /api/v1/projects/{pid}/ai-providers            → 201 (now takes credential_id)
GET    /api/v1/projects/{pid}/ai-providers            → 200 (includes credential metadata)
PUT    /api/v1/projects/{pid}/ai-providers/{id}       → 200 (credential_id changeable)
DELETE /api/v1/projects/{pid}/ai-providers/{id}       → 204 (unchanged)
POST   /api/v1/projects/{pid}/ai-providers/{id}/test-connection  → 200 (uses credential's key)
POST   /api/v1/projects/{pid}/ai-providers/{id}/models           → 200 (uses credential's key)
```

## Implementation Order

1. **Migration** (V021) — Creates credentials table, migrates data, modifies providers table
2. **Credential backend** — Model, repository, service, endpoints (full CRUD)
3. **Provider backend refactor** — Update model/repo/service/endpoints to use credential_id
4. **Frontend credentials UI** — Credentials subsection in AI Providers section
5. **Frontend provider form refactor** — Credential dropdown with inline creation
6. **E2E tests** — Update existing + add new credential tests
