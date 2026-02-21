# Implementation Plan: Gemini AI Provider

**Branch**: `052-gemini-provider` | **Date**: 2026-02-21 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/052-gemini-provider/spec.md`

## Summary

Add Google Gemini (Google AI) as a fifth provider type in the AI provider system. This extends the existing provider adapter pattern (feature 050/051) with a `"gemini"` case: cloud provider with fixed endpoint URL, `x-goog-api-key` header authentication, and Gemini-specific response parsing (`{ "models": [{ "name": "models/..." }] }` instead of the OpenAI-compatible `{ "data": [{ "id": "..." }] }`). The frontend hides the URL field for Gemini (same as Anthropic/OpenAI). Zero schema changes.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), vanilla JavaScript (frontend)
**Primary Dependencies**: Existing from feature 050/051 — Pekko HTTP 1.1.0, Tapir 1.11.11, Circe, ScalikeJDBC, java.net.http.HttpClient (connectivity tests)
**Storage**: PostgreSQL — no schema changes (existing `project_ai_providers` table, `provider_type` TEXT column)
**Testing**: ScalaTest (unit), Playwright (e2e)
**Target Platform**: Linux server (control plane), modern browsers (frontend)
**Project Type**: Web application (backend + frontend in same project)
**Performance Goals**: Connectivity test < 10s (inherited from feature 050)
**Constraints**: API keys encrypted (AES-256-GCM), never in logs/responses
**Scale/Scope**: 1 new provider type, ~2 files modified in backend, ~1 file modified in frontend, ~2 test files updated

## Constitution Check

| Principle | Status | Evidence |
|-----------|--------|----------|
| I. Incremental Complexity | PASS | Extends existing provider adapter pattern with one new branch. No new infrastructure. Independently testable. |
| II. Contract-First Design | PASS | No new API endpoints — extends existing connectivity test/model listing behavior. OpenAPI annotations already cover the endpoints. |
| III. Security by Default | PASS | API keys encrypted at rest (inherited). `x-goog-api-key` header never logged. Security Considerations section in spec. |
| IV. Technology Agnosticism | PASS | Provider adapter pattern — no provider-specific types leak into domain model. `provider_type` is a plain string. |
| V. Distributed Resilience | PASS | No new distributed protocol. Control-plane-only feature. |
| VI. Formal Verification | PASS (exempt) | De minimis — no protocol or algorithm changes. |

## Project Structure

### Documentation (this feature)

```text
specs/052-gemini-provider/
├── plan.md
├── research.md
├── quickstart.md
└── tasks.md
```

### Source Code (modifications only — no new files)

```text
control-plane/src/main/scala/com/orthanc/controlplane/
├── service/
│   └── AiProviderService.scala              # Modify: add "gemini" case + Gemini response parsing

control-plane/src/main/resources/static/js/views/
└── nodes.js                                  # Modify: add Gemini to config, dropdown, cloud URLs

control-plane/src/test/scala/com/orthanc/controlplane/service/
└── AiProviderServiceSpec.scala              # Modify: add Gemini unit tests

e2e/
└── ai-providers.spec.ts                     # Modify: add Gemini e2e tests
```

**Structure Decision**: No new files needed. This follows the exact same pattern as feature 051. The `"gemini"` case is added to the `providerType match` in `queryProviderModels()`. The key difference from other providers is response parsing — Gemini uses `{ "models": [{ "name": "models/..." }] }` instead of `{ "data": [{ "id": "..." }] }`.

## Implementation Details

### Backend: AiProviderService.scala

**Change 1 — Provider dispatch** (in `queryProviderModels`, line ~92):

Add a `"gemini"` case before the wildcard:

```scala
case "gemini" =>
  val url = s"$baseUrl/v1beta/models"
  val headers = decryptedKey.map(k => List("x-goog-api-key" -> k)).getOrElse(Nil)
  (url, headers)
```

**Change 2 — Auth failure handling** (line ~123-124):

The existing code checks `401 || 403` for auth failures. Gemini returns HTTP 400 for invalid API keys. Add 400 to the auth failure check:

```scala
if response.statusCode() == 200 then
  // ... (parsing below)
else if response.statusCode() == 400 || response.statusCode() == 401 || response.statusCode() == 403 then
  (false, s"Authentication failed (HTTP ${response.statusCode()})", Nil)
```

**Change 3 — Response parsing** (line ~116-121):

The current parsing assumes `{ "data": [{ "id": "..." }] }` for all providers. Add Gemini-specific parsing:

```scala
if response.statusCode() == 200 then
  val json = parseJson(response.body()).toOption
  val models = providerType match
    case "gemini" =>
      // Gemini returns { "models": [{ "name": "models/gemini-2.0-flash", ... }] }
      json.flatMap(_.hcursor.downField("models").as[List[Json]].toOption)
        .map(_.flatMap(_.hcursor.downField("name").as[String].toOption)
          .map(_.stripPrefix("models/")))
        .getOrElse(Nil)
    case _ =>
      // OpenAI-compatible: { "data": [{ "id": "model-name", ... }] }
      json.flatMap(_.hcursor.downField("data").as[List[Json]].toOption)
        .map(_.flatMap(_.hcursor.downField("id").as[String].toOption))
        .getOrElse(Nil)
  (true, s"Connected successfully. ${models.size} model(s) available.", models)
```

### Frontend: nodes.js

**Change 1 — Provider config** (add to `AI_PROVIDER_CONFIG` object):

```javascript
gemini: {
  showUrl: false,
  urlPlaceholder: "",
  defaultUrl: "https://generativelanguage.googleapis.com",
  keyLabel: "API Key",
  keyPlaceholder: "AIzaSy...",
  keyRequired: true
},
```

**Change 2 — Provider dropdown** (add `<option>`):

```html
<option value="gemini">Gemini</option>
```

**Change 3 — Cloud URLs list** (in `applyProviderFormConfig`):

Add `"https://generativelanguage.googleapis.com"` to the `cloudUrls` array so switching away from Gemini clears the stale auto-filled URL.

### Unit Tests: AiProviderServiceSpec.scala

Add a test section for Gemini:
- Add a Gemini provider with auto-filled URL
- Verify connectivity test parses Gemini response format (strip `models/` prefix)
- Verify auth failure handling
- Verify API key not leaked in error messages

### E2E Tests: ai-providers.spec.ts

Add Gemini-specific tests:
- Add Gemini provider with label and API key → verify `provider_type: "gemini"`, `has_api_key: true`
- Frontend: verify URL field hidden when Gemini selected
- Frontend: verify Gemini card does not show URL row

## Gemini API Reference

| Aspect | Value |
|--------|-------|
| Base URL | `https://generativelanguage.googleapis.com` |
| Models endpoint | `GET /v1beta/models` |
| Auth header | `x-goog-api-key: {key}` |
| Response format | `{ "models": [{ "name": "models/...", "displayName": "..." }] }` |
| Model ID extraction | `name` field, strip `models/` prefix |
| Error on invalid key | HTTP 400 or 403 |
