# Quickstart: AI Provider Adapters

## Prerequisites

- Control plane running locally (sbt run)
- PostgreSQL with migrations applied
- A logged-in user session with a project created
- For testing: valid API keys for Anthropic, OpenAI, and/or Azure OpenAI

## Scenario 1: Add Anthropic Provider

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers \
  -H "Content-Type: application/json" \
  -d '{"label": "Claude API", "provider_type": "anthropic", "endpoint_url": "https://api.anthropic.com", "api_key": "sk-ant-..."}'

# Expected: 201 Created, provider_type: "anthropic", has_api_key: true
```

## Scenario 2: Add OpenAI Provider

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers \
  -H "Content-Type: application/json" \
  -d '{"label": "GPT API", "provider_type": "openai", "endpoint_url": "https://api.openai.com", "api_key": "sk-..."}'

# Expected: 201 Created, provider_type: "openai", has_api_key: true
```

## Scenario 3: Add Azure OpenAI Provider

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers \
  -H "Content-Type: application/json" \
  -d '{"label": "Azure GPT", "provider_type": "azure_openai", "endpoint_url": "https://myresource.openai.azure.com", "api_key": "..."}'

# Expected: 201 Created, provider_type: "azure_openai", has_api_key: true
```

## Scenario 4: Test Connectivity (Anthropic)

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID}/test-connection

# Expected: { "success": true, "message": "Connected successfully. N model(s) available.", "models": ["claude-sonnet-4-20250514", ...] }
```

## Scenario 5: Test Connectivity (OpenAI)

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID}/test-connection

# Expected: { "success": true, "message": "Connected successfully. N model(s) available.", "models": ["gpt-4o", "gpt-4o-mini", ...] }
```

## Scenario 6: Ollama via /v1/models

```bash
# Verify Ollama still works after migration from /api/tags to /v1/models
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{OLLAMA_PROVIDER_ID}/test-connection

# Expected: { "success": true, "models": ["llama3", ...] }
```

## Scenario 7: Frontend Validation

1. Navigate to project detail page
2. Click "Add AI Provider"
3. Select "Anthropic" → verify URL field hidden
4. Select "OpenAI" → verify URL field hidden
5. Select "Azure OpenAI" → verify URL field visible with placeholder
6. Select "Ollama" → verify URL field visible with placeholder
7. Add an Anthropic provider with valid API key → verify card appears
8. Click "Test" → verify models listed
9. Click "Models" → verify dropdown populated

## Validation Checklist

- [ ] Anthropic test-connection works with valid API key
- [ ] OpenAI test-connection works with valid API key
- [ ] Azure OpenAI test-connection works with valid resource URL + API key
- [ ] Ollama test-connection works via /v1/models (not /api/tags)
- [ ] Frontend form adapts per provider type
- [ ] URL field hidden for Anthropic and OpenAI
- [ ] URL field visible for Ollama and Azure OpenAI
- [ ] Zero database migrations
