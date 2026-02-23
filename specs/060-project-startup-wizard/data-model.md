# Data Model: Project Startup Wizard

**Feature**: 060-project-startup-wizard
**Date**: 2026-02-23

## Overview

This feature introduces **no new database entities or API contracts**. All entity creation (credentials, providers, roles) uses existing backend endpoints. The only new "data" is client-side state.

## Existing Entities (used, not modified)

### AI Credential
- **API**: `POST /api/v1/projects/{projectId}/ai-credentials`
- **Fields**: `label`, `providerType` (ollama|openai|anthropic|azure_openai|gemini), `endpointUrl`, `apiKey`
- **Used by wizard**: Inline credential creation form

### AI Provider
- **API**: `POST /api/v1/projects/{projectId}/ai-providers`
- **Fields**: `label`, `credentialId`, `defaultModel`, `roleIds[]`
- **Used by wizard**: Provider configuration form

### Agent Role
- **API**: `POST /api/v1/projects/{projectId}/agent-roles`
- **Fields**: `label`, `defaultContext`, `spawnTargetIds[]`, `permissionIds[]`
- **Used by wizard**: Role name field (simplified — only `label` is set during wizard, other fields use defaults)

### Agent Role (list)
- **API**: `GET /api/v1/projects/{projectId}/agent-roles`
- **Response**: `[{ id, label, ... }]`
- **Used by wizard**: Role selector dropdown and readiness check

### AI Credential Models
- **API**: `POST /api/v1/projects/{projectId}/ai-credentials/{credentialId}/models`
- **Response**: `[{ id, name }]` (model list for the credential's provider)
- **Used by wizard**: Model dropdown population after credential selection

## New Client-Side State

### Startup Completion Flag (localStorage)

| Key | Value | Purpose |
|-----|-------|---------|
| `orthanc-started-${projectId}` | `"true"` | Tracks whether the user has completed the startup wizard for this project |

**Set when**: Form submission succeeds and chat opens.
**Read when**: Project page loads — if flag exists, skip wizard and render chat directly.
**Cleared when**: Never (permanent for project lifetime). Cleared only if project is deleted (not implemented — localStorage cleanup is deferred).

### Test Helper Namespace (window.__orthanc_test)

| Function | Params | Purpose |
|----------|--------|---------|
| `resetStartupState(projectId)` | `string` | Removes localStorage flag — makes CTA reappear |
| `setStartupComplete(projectId)` | `string` | Sets localStorage flag — hides CTA |

Exposed only for e2e test state manipulation via `page.evaluate()`.
