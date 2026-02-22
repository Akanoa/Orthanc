# Quickstart: Agent Role Management

**Feature**: 055-agent-roles
**Date**: 2026-02-22

## Test Scenarios

### Scenario 1: Role CRUD (US1)

```text
1. Navigate to a project page
2. Open the AI Providers section
3. Expand the "Roles" subsection
4. Create a role "Architect" with context "You are a software architect..."
   → Role appears in list with label and truncated context
5. Create a role "Developer" with empty context
   → Role appears with label only
6. Edit "Architect" label to "Lead Architect"
   → Label updates immediately
7. Delete "Developer"
   → Role removed from list
8. Try to create "Lead Architect" again
   → Error: "already exists"
```

### Scenario 2: Role Assignment via Provider Form (US2)

```text
1. Create roles: "Architect", "Developer", "Analyst"
2. Create a provider "Claude Opus" with credential selected
3. Edit "Claude Opus" → see multi-select with available roles
4. Select "Architect" and "Developer" → Save
   → Provider card shows role badges: [Architect] [Developer]
5. Edit "Claude Opus" → deselect "Developer", select "Analyst" → Save
   → Provider card shows: [Analyst] [Architect]
6. Create another provider "Gemini Pro"
7. Edit "Gemini Pro" → select "Architect" → Save
   → Both providers show "Architect" badge
```

### Scenario 3: Deletion Protection (US1 + US2)

```text
1. Create role "Analyst" and assign to provider "Claude Opus"
2. Try to delete role "Analyst"
   → Error: "Role 'Analyst' is still assigned to providers: Claude Opus"
3. Edit "Claude Opus" → deselect "Analyst" → Save
4. Delete role "Analyst"
   → Role removed successfully
```

### Scenario 4: Provider Deletion Cascade (FR-010)

```text
1. Create role "Developer" and assign to provider "Claude Opus"
2. Delete provider "Claude Opus"
   → Provider removed
   → Role "Developer" still exists in the roles list
   → Role "Developer" provider_count drops to 0
```

### Scenario 5: Role Context on Provider Cards (US3)

```text
1. Create role "Architect" with context "You are a software architect responsible for..."
2. Assign "Architect" to provider "Claude Opus"
3. View provider card
   → Badge shows "Architect"
   → Expanding/hovering shows the context text
```

## API Smoke Tests

```bash
# Create role
curl -X POST /api/v1/projects/{pid}/agent-roles \
  -H "Content-Type: application/json" \
  -d '{"label":"Architect","default_context":"You design systems."}'
# → 201, returns AgentRoleResponse

# List roles
curl /api/v1/projects/{pid}/agent-roles
# → 200, returns sorted array

# Update role
curl -X PUT /api/v1/projects/{pid}/agent-roles/{rid} \
  -d '{"label":"Lead Architect"}'
# → 200, returns updated role

# Delete role (not assigned)
curl -X DELETE /api/v1/projects/{pid}/agent-roles/{rid}
# → 204

# Delete role (assigned) → blocked
curl -X DELETE /api/v1/projects/{pid}/agent-roles/{rid}
# → 409, error with provider names

# Create provider with roles
curl -X POST /api/v1/projects/{pid}/ai-providers \
  -d '{"label":"Claude","credential_id":"...","role_ids":["rid1","rid2"]}'
# → 201, response includes roles array

# Update provider roles
curl -X PUT /api/v1/projects/{pid}/ai-providers/{provId} \
  -d '{"role_ids":["rid1"]}'
# → 200, response shows updated roles
```

## Verification Checklist

- [ ] `sbt compile` — all backend compiles
- [ ] `sbt test` — AgentRoleServiceSpec + updated AiProviderServiceSpec pass
- [ ] E2E: Role CRUD works from UI
- [ ] E2E: Multi-select on provider form persists assignments
- [ ] E2E: Role badges visible on provider cards
- [ ] E2E: Deletion blocked when role is assigned
- [ ] E2E: Provider deletion preserves roles
- [ ] Audit entries created for all role operations
