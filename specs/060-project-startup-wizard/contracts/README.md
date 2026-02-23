# Contracts: Project Startup Wizard

**No new API contracts are introduced by this feature.**

All entity creation (credentials, providers, roles) uses existing REST endpoints:

- `POST /api/v1/projects/{projectId}/ai-credentials` (feature 054)
- `POST /api/v1/projects/{projectId}/ai-providers` (feature 050)
- `POST /api/v1/projects/{projectId}/agent-roles` (feature 055)
- `GET /api/v1/projects/{projectId}/ai-credentials` (feature 054)
- `GET /api/v1/projects/{projectId}/ai-providers` (feature 050)
- `GET /api/v1/projects/{projectId}/agent-roles` (feature 055)
- `POST /api/v1/projects/{projectId}/ai-credentials/{credentialId}/models` (feature 054)

The only new interface is the `window.__orthanc_test` namespace for e2e test state manipulation (see data-model.md).
