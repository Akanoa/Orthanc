# Quickstart: AI Provider Credentials

## Prerequisites

- Control plane running locally (sbt run)
- PostgreSQL with migrations applied (Flyway)
- `ORTHANC_ENCRYPTION_KEY` environment variable set
- A logged-in user session with a project created
- (For connectivity test) Ollama running locally: `ollama serve`

## Scenario 1: Add an Ollama Provider (Backend)

```bash
# Add provider (no API key needed for local Ollama)
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers \
  -H "Content-Type: application/json" \
  -d '{"label": "Local Ollama", "provider_type": "ollama", "endpoint_url": "http://localhost:11434"}'

# Expected: 201 Created with AiProviderResponse (has_api_key: false)
```

## Scenario 2: Add a Provider with API Key

```bash
# Add provider behind auth proxy
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers \
  -H "Content-Type: application/json" \
  -d '{"label": "Secured Ollama", "provider_type": "ollama", "endpoint_url": "https://ollama.example.com", "api_key": "my-secret-token"}'

# Expected: 201 Created with has_api_key: true (key NOT in response)
```

## Scenario 3: List Providers

```bash
curl -s -b cookies.txt http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers

# Expected: Array of AiProviderResponse objects
```

## Scenario 4: Update Provider (Rotate API Key)

```bash
curl -s -b cookies.txt -X PUT http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID} \
  -H "Content-Type: application/json" \
  -d '{"api_key": "new-rotated-token"}'

# Expected: 200 OK, endpoint_url unchanged, has_api_key still true
```

## Scenario 5: Test Connectivity

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID}/test-connection

# Expected (Ollama running with models):
# { "success": true, "message": "Connected successfully. 2 models available.", "models": ["llama3", "codellama"] }

# Expected (Ollama not running):
# { "success": false, "message": "Connection refused: http://localhost:11434", "models": null }
```

## Scenario 6: Fetch Models for Dropdown

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID}/models

# Expected: { "models": ["llama3", "codellama"] }
```

## Scenario 7: Delete Provider

```bash
curl -s -b cookies.txt -X DELETE http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID}

# Expected: 204 No Content
```

## Scenario 8: Frontend Validation

1. Navigate to project detail page (`#/tenants/{tenant}/projects/{project}`)
2. Scroll to "AI Providers" section
3. Click "Add AI Provider"
4. Fill in: Label = "My Ollama", Type = Ollama, URL = "http://localhost:11434"
5. Click Save → provider card appears
6. Click "Test" → should show success with model list
7. Click "Fetch Models" → dropdown populates with available models
8. Select a model → save → model shown on card
9. Click "Edit" → change URL → Save → URL updated
10. Click "Remove" → confirm → card disappears

## Validation Checklist

- [ ] API key never visible in responses, logs, or browser dev tools
- [ ] Duplicate label returns 409
- [ ] Invalid URL returns 400
- [ ] Connectivity test with unreachable endpoint returns failure within 10s
- [ ] Deleting project cascades to AI provider configs
- [ ] Model dropdown populates from live provider data
- [ ] Free-text model input works when provider is unreachable
