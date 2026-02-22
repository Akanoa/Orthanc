# Quickstart: Seed Project Roles

**Feature**: 056-seed-project-roles

## Test Scenarios

### Scenario 1: Verify seeded roles on new project

1. Log in and create a new project
2. Navigate to the project's AI Providers section
3. Expand the "Roles" subsection
4. **Expected**: Five roles are listed — Analyst, Architect, Designer, Merge Master, Developer
5. Each role has a non-empty default context visible in the card
6. Click "Edit" on the Analyst role
7. **Expected**: The form shows spawn targets with "Architect" checked/selected

### Scenario 2: Verify spawn permissions via API

```bash
# Create project
PROJECT_ID=$(curl -s -X POST /api/v1/projects \
  -d '{"name":"test-seed"}' | jq -r '.id')

# List roles
curl -s /api/v1/projects/$PROJECT_ID/agent-roles | jq '.[].label'
# Expected: "Analyst", "Architect", "Designer", "Developer", "Merge Master"

# Check Architect's spawn targets
curl -s /api/v1/projects/$PROJECT_ID/agent-roles | \
  jq '.[] | select(.label=="Architect") | .spawn_targets[].label'
# Expected: "Designer", "Developer", "Merge Master"
```

### Scenario 3: Edit spawn permissions

1. Navigate to the Architect role
2. Click "Edit"
3. Remove "Developer" from spawn targets
4. Save
5. **Expected**: Architect's spawn_targets no longer includes Developer
6. Reload page
7. **Expected**: Change persists

### Scenario 4: Seeded roles are fully editable

1. Edit the "Analyst" role — change label to "Lead Analyst"
2. **Expected**: Save succeeds, label updated
3. Delete the "Designer" role (ensure it's not assigned to any provider)
4. **Expected**: Delete succeeds, Designer removed from list
5. Check Architect's spawn targets
6. **Expected**: Designer is no longer listed (cascade delete removed the spawn permission)

### Scenario 5: Idempotent seeding (developer verification)

This is verified via unit tests, not manual testing:
- Create a project
- Manually insert a role named "Analyst" with custom context
- Call seedDefaultRoles again
- **Expected**: The custom "Analyst" role is unchanged, other 4 roles are inserted

### Scenario 6: Seeding failure does not block project creation

This is verified via unit tests:
- Mock the role repository to throw an exception on insert
- Create a project
- **Expected**: Project creation succeeds (Right), roles are empty, error is logged

## Integration Points

- **Project creation flow**: `ProjectService.createProject()` → `seedDefaultRoles()` (new)
- **Role list API**: `GET /agent-roles` returns spawn_targets on each role
- **Role create/update API**: `spawn_target_ids` field for managing spawn permissions
- **UI role form**: Multi-select for spawn targets
- **UI role cards**: Spawn target badges displayed
