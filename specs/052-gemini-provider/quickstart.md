# Quickstart: Gemini AI Provider

## Prerequisites

- Control plane running locally (sbt run)
- PostgreSQL with migrations applied
- A logged-in user session with a project created
- For testing: a valid Google AI API key (from https://aistudio.google.com/apikey)

## Scenario 1: Add Gemini Provider

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers \
  -H "Content-Type: application/json" \
  -d '{"label": "Google Gemini", "provider_type": "gemini", "endpoint_url": "https://generativelanguage.googleapis.com", "api_key": "AIzaSy..."}'

# Expected: 201 Created, provider_type: "gemini", has_api_key: true
```

## Scenario 2: Test Connectivity

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID}/test-connection

# Expected: { "success": true, "message": "Connected successfully. N model(s) available.", "models": ["gemini-2.0-flash", "gemini-2.5-pro", ...] }
```

## Scenario 3: Fetch Models

```bash
curl -s -b cookies.txt -X POST http://localhost:8080/api/v1/projects/{PROJECT_ID}/ai-providers/{PROVIDER_ID}/models

# Expected: { "models": ["gemini-2.0-flash", "gemini-1.5-pro", ...] }
```

## Scenario 4: Frontend Validation

1. Navigate to project detail page
2. Click "Add AI Provider"
3. Select "Gemini" → verify URL field is hidden
4. Enter label "Google Gemini" and paste API key
5. Save → verify card appears without URL row
6. Click "Test" → verify models listed
7. Click "Models" → verify dropdown populated with Gemini model names

## Validation Checklist

- [ ] Gemini test-connection works with valid API key
- [ ] Gemini test-connection fails with invalid API key (auth error)
- [ ] Gemini model names show without `models/` prefix (e.g., "gemini-2.0-flash" not "models/gemini-2.0-flash")
- [ ] Frontend form hides URL field for Gemini
- [ ] Frontend card hides URL row for Gemini
- [ ] Existing providers (Ollama, OpenAI, Anthropic, Azure) still work
- [ ] Zero database migrations
