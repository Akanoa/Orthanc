# Quickstart: Project Startup Wizard

## Prerequisites

- Control plane running locally (`sbt run` from `control-plane/`)
- Browser at `http://localhost:8080`
- Registered user with at least one tenant

## Development

### Files to modify/create

```text
control-plane/src/main/resources/static/
├── js/
│   ├── views/
│   │   ├── chat.js              # MODIFY — add readiness check, conditional render
│   │   └── startup-wizard.js    # NEW — wizard CTA card + inline form
│   └── api.js                   # NO CHANGES — uses existing endpoints
└── css/
    └── app.css                  # MODIFY — add CTA card + wizard form styles

e2e/
└── startup-wizard.spec.ts       # NEW — Playwright e2e tests
```

### Quick verification

1. Start control plane: `cd control-plane && sbt run`
2. Register/login and create a tenant + project
3. Navigate to the project — you should see the CTA card instead of chat
4. Fill out the wizard form and submit
5. Chat interface should appear with the selected agent role
6. Refresh the page — chat should appear directly (CTA hidden via localStorage)

### Running e2e tests

```bash
cd e2e
npx playwright test startup-wizard.spec.ts
```

### Resetting wizard state (for development)

Open browser console on the project page:
```javascript
localStorage.removeItem("orthanc-started-<projectId>");
location.reload();
```
