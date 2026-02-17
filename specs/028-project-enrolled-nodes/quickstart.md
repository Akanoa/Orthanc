# Quickstart: Project Enrolled Nodes Display

## Prerequisites

- Control plane running locally (`sbt run` in `control-plane/`)
- PostgreSQL running with Flyway migrations applied
- At least one enrolled node agent (via `orthanc-agent enroll`)

## Steps

### 1. Backend endpoint

The new REST endpoint is added to `EnrollmentEndpoints.scala`:

```
GET /api/v1/projects/{project_id}/nodes
```

Returns a JSON array of enrolled nodes with hostname, status, resources, and timestamps.

### 2. Frontend navigation flow

```
#/tenants → click tenant card → #/tenants/:id/projects → click project card → #/tenants/:tenantId/projects/:projectId (nodes view)
```

### 3. Verify locally

1. Start the control plane: `cd control-plane && sbt run`
2. Open `http://localhost:8080` in a browser
3. Register/login via passkey
4. Create a tenant and project (if not already done)
5. Enroll a node agent to the project
6. Navigate to the tenant → project → see the enrolled node listed

### 4. Run tests

```bash
# Unit tests (includes OpenAPI validation)
cd control-plane && sbt test

# E2E tests
cd e2e && npx playwright test enrollment.spec.ts
```

## Key files

| File | Purpose |
|------|---------|
| `control-plane/.../api/EnrollmentEndpoints.scala` | REST endpoint |
| `control-plane/.../resources/static/js/views/nodes.js` | Frontend view |
| `control-plane/.../resources/static/js/views/projects.js` | Make cards clickable |
| `control-plane/.../resources/static/js/api.js` | API client function |
| `control-plane/.../resources/static/index.html` | Route registration |
| `control-plane/.../resources/static/css/app.css` | Badge styles |
