# API Contract: AI Provider Credentials

All endpoints require session authentication (cookie). Authorization: project owner or tenant Admin/Owner (ManageAnyProject permission).

## POST /api/v1/projects/{project_id}/ai-providers

**Add an AI provider configuration to a project.**

- **Auth**: Session + project ownership or ManageAnyProject
- **Request body**: `AddAiProviderRequest`
  ```json
  {
    "label": "Local Ollama",
    "provider_type": "ollama",
    "endpoint_url": "http://localhost:11434",
    "api_key": "optional-bearer-token",
    "default_model": "llama3"
  }
  ```
- **201 Created**: `AiProviderResponse`
  ```json
  {
    "id": "uuid",
    "project_id": "uuid",
    "label": "Local Ollama",
    "provider_type": "ollama",
    "endpoint_url": "http://localhost:11434",
    "default_model": "llama3",
    "has_api_key": true,
    "created_at": "2026-02-21T...",
    "updated_at": "2026-02-21T..."
  }
  ```
- **400 Bad Request**: Invalid URL, empty label, label > 100 chars, empty provider_type
- **404 Not Found**: Project not found or user not authorized
- **409 Conflict**: Label already exists for this project

---

## GET /api/v1/projects/{project_id}/ai-providers

**List all AI provider configurations for a project.**

- **Auth**: Session + tenant membership
- **200 OK**: `List[AiProviderResponse]`
  ```json
  [
    {
      "id": "uuid",
      "project_id": "uuid",
      "label": "Local Ollama",
      "provider_type": "ollama",
      "endpoint_url": "http://localhost:11434",
      "default_model": "llama3",
      "has_api_key": false,
      "created_at": "...",
      "updated_at": "..."
    }
  ]
  ```

---

## PUT /api/v1/projects/{project_id}/ai-providers/{provider_id}

**Update an existing AI provider configuration.**

- **Auth**: Session + project ownership or ManageAnyProject
- **Request body**: `UpdateAiProviderRequest` (all fields optional)
  ```json
  {
    "label": "Remote Ollama",
    "endpoint_url": "https://ollama.example.com",
    "api_key": "new-key-or-omit-to-keep",
    "default_model": "codellama"
  }
  ```
- **200 OK**: `AiProviderResponse` (updated)
- **400 Bad Request**: Invalid URL, empty label, label > 100 chars
- **404 Not Found**: Provider or project not found
- **409 Conflict**: New label already exists for this project

**Credential merging**: If `api_key` is omitted from the request, the existing encrypted key is preserved. To clear the API key, send `"api_key": null` explicitly.

---

## DELETE /api/v1/projects/{project_id}/ai-providers/{provider_id}

**Remove an AI provider configuration.**

- **Auth**: Session + project ownership or ManageAnyProject
- **204 No Content**: Successfully deleted
- **404 Not Found**: Provider or project not found

---

## POST /api/v1/projects/{project_id}/ai-providers/{provider_id}/test-connection

**Test connectivity to the AI provider and return available models.**

- **Auth**: Session + project ownership or ManageAnyProject
- **200 OK**: `TestConnectionResponse`
  ```json
  {
    "success": true,
    "message": "Connected successfully. 3 models available.",
    "models": ["llama3", "codellama", "mistral"]
  }
  ```
- **200 OK (failure)**: `TestConnectionResponse`
  ```json
  {
    "success": false,
    "message": "Connection refused: http://localhost:11434",
    "models": null
  }
  ```
- **404 Not Found**: Provider or project not found

**Behavior**: Decrypts the stored API key (if any), sends a request to the provider's model listing endpoint (e.g., Ollama's `GET /api/tags`), and returns the result. Timeout: 10 seconds.

---

## POST /api/v1/projects/{project_id}/ai-providers/{provider_id}/models

**Fetch available models from the AI provider (dedicated endpoint for model dropdown).**

- **Auth**: Session + tenant membership
- **200 OK**: `ListModelsResponse`
  ```json
  {
    "models": ["llama3", "codellama", "mistral"]
  }
  ```
- **200 OK (failure)**: `ListModelsResponse`
  ```json
  {
    "models": []
  }
  ```
- **404 Not Found**: Provider or project not found

**Note**: This is functionally the same call as test-connection but returns only the model list (for the dropdown). Could be merged with test-connection if preferred during implementation.

---

## Error Response Format

All error responses follow the existing pattern:

```json
{
  "error": "Human-readable error message"
}
```

## OpenAPI Compliance

All endpoints MUST include:
- Summary and description
- Request/response schemas with examples
- Error response schemas (400, 404, 409)
- Security requirement: session cookie authentication
