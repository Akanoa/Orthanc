# Quickstart: Platform Permission Catalog for Agent Roles

**Feature**: 057-role-permissions
**Date**: 2026-02-22

## Verification Scenarios

### Scenario 1: Permission Catalog Available After Migration

```bash
# After running Flyway migration V024
# Query the permissions endpoint
curl -b session=<cookie> http://localhost:8080/api/v1/permissions | jq length
# Expected: 28
```

### Scenario 2: Seeded Roles Have Default Permissions

```bash
# Create a new project (triggers role + permission seeding)
curl -b session=<cookie> -X POST http://localhost:8080/api/v1/tenants/<tid>/projects \
  -H 'Content-Type: application/json' -d '{"name":"Test Project"}'

# List roles — each seeded role should have permissions
curl -b session=<cookie> http://localhost:8080/api/v1/projects/<pid>/agent-roles | jq '.[0].permissions'
# Expected for Analyst: ["initiate_analysis","internet_search","refine_scope","send_order","send_peer_message","send_response","spawn_architect"]
```

### Scenario 3: Assign Permissions to a Custom Role

```bash
# Create a role with specific permissions
curl -b session=<cookie> -X POST http://localhost:8080/api/v1/projects/<pid>/agent-roles \
  -H 'Content-Type: application/json' \
  -d '{"label":"Security Auditor","permission_ids":["git_read","send_response","approve_security_review"]}'

# Response includes permissions field
# Expected: {"permissions":["approve_security_review","git_read","send_response"], ...}
```

### Scenario 4: Update Permissions (Replace Semantics)

```bash
# Update role to change permissions (replaces all)
curl -b session=<cookie> -X PUT http://localhost:8080/api/v1/projects/<pid>/agent-roles/<rid> \
  -H 'Content-Type: application/json' \
  -d '{"permission_ids":["git_commit","file_write"]}'

# Expected: permissions now ["file_write","git_commit"] (previous ones removed)
```

### Scenario 5: Invalid Permission Rejected

```bash
curl -b session=<cookie> -X POST http://localhost:8080/api/v1/projects/<pid>/agent-roles \
  -H 'Content-Type: application/json' \
  -d '{"label":"Bad Role","permission_ids":["git_commit","fly_to_moon"]}'

# Expected: 400 Bad Request
# {"statusCode":400,"error":"Bad Request","message":"Invalid permission IDs: fly_to_moon"}
```

### Scenario 6: UI — Permission Badges on Role Cards

1. Navigate to project detail page
2. Expand "AI Providers & Roles" section
3. Expand "Agent Roles" subsection
4. Each role card shows permission badges (small colored badges like spawn target badges)
5. Analyst card shows: `send_order`, `send_peer_message`, `send_response`, `internet_search`, `spawn_architect`, `initiate_analysis`, `refine_scope`

### Scenario 7: UI — Multi-Select in Role Form

1. Click "Add Role" or "Edit" on an existing role
2. Below spawn targets, a "Permissions" section appears with checkboxes
3. All 28 permissions are listed, grouped by category
4. For edit: current permissions are pre-checked
5. Save updates the role's permissions

### Scenario 8: Role Deletion Cascades Permissions

```bash
# Delete a role with permissions assigned
curl -b session=<cookie> -X DELETE http://localhost:8080/api/v1/projects/<pid>/agent-roles/<rid>

# Expected: 204 No Content
# Permission associations removed (DB cascade)
```

## Build & Run

```bash
# Compile backend
cd control-plane && sbt compile

# Run tests
sbt test

# Run E2E tests
npx playwright test e2e/ai-providers.spec.ts
```
