# Quickstart: Chat Agent Personas

## Verification Scenarios

### Scenario 1: Default Persona Names After Project Creation

1. Create a new project via the UI
2. Navigate to the project chat view
3. Open the agent dropdown
4. **Verify**: Dropdown shows "Alice (Analyst)", "Bruno (Architect)", "Diana (Designer)", "Marcus (Merge Master)", "Devon (Developer)"
5. **Verify**: Avatar shows first 2 letters of persona name (e.g., "AL" for Alice)

### Scenario 2: Chat Messages Display Persona Format

1. Select "Alice (Analyst)" from the dropdown
2. Send a message: "Hello"
3. **Verify**: User message shows sender "You"
4. Wait for agent response
5. **Verify**: Agent message shows sender "Alice (Analyst)"

### Scenario 3: Create Role Gets Auto-Assigned Persona

1. Navigate to project settings > Agent Roles
2. Add a new role with label "Tester"
3. **Verify**: The new role appears in the chat dropdown as "Clara (Tester)" (or next available name from pool)
4. **Verify**: The role details show the assigned persona name

### Scenario 4: Provider Selector (Multi-Provider Role)

1. Link 2 AI providers to the "Analyst" role (e.g., Anthropic + OpenAI)
2. Open the chat view, select "Alice (Analyst)"
3. **Verify**: A provider selector appears with options: "Default", "Anthropic Prod (anthropic)", "OpenAI (openai)"
4. Select "OpenAI (openai)"
5. Send a message
6. **Verify**: Response comes from the OpenAI provider
7. Reload the page
8. **Verify**: Provider selection is remembered (stored in localStorage)

### Scenario 5: Edit Persona Name

1. Navigate to project settings > Agent Roles
2. Edit the "Analyst" role, change persona name from "Alice" to "Clara"
3. **Verify**: Save succeeds
4. Navigate to chat view
5. **Verify**: Dropdown shows "Clara (Analyst)" instead of "Alice (Analyst)"
6. Try changing another role's persona to "Clara"
7. **Verify**: Error: "Persona name 'Clara' is already used by role 'Analyst' in this project"

## Test Scenarios

### Unit Tests (Scala)

| # | Test | Module |
|---|------|--------|
| 1 | Creating a role without persona_name auto-assigns from pool | AgentRoleService |
| 2 | Creating a role with explicit persona_name uses provided name | AgentRoleService |
| 3 | Creating a role with duplicate persona_name returns 409 | AgentRoleService |
| 4 | Updating persona_name to unique value succeeds | AgentRoleService |
| 5 | Updating persona_name to duplicate value returns 409 | AgentRoleService |
| 6 | Persona name validated: non-empty, ≤50 chars | AgentRoleService |
| 7 | seedDefaultRoles assigns predefined persona names | AgentRoleService |
| 8 | seedDefaultRoles skips persona assignment for existing roles | AgentRoleService |
| 9 | listRoles includes persona_name in response | AgentRoleService |
| 10 | Auto-assignment skips names already in use within project | AgentRoleService |
| 11 | sendMessage uses persona format for sender_name | ChatService |
| 12 | sendMessage with provider_id routes to specified provider | ChatService |
| 13 | sendMessage with invalid provider_id returns 400 | ChatService |
| 14 | findProvidersByRoleId returns all linked providers | AiProviderRepository |

### E2E Tests (Playwright)

| # | Test | Scope |
|---|------|-------|
| 15 | Chat dropdown shows "Firstname (Role)" format | Frontend |
| 16 | Agent message sender shows persona format | Frontend |
| 17 | Provider selector appears for multi-provider roles | Frontend |
| 18 | Provider selector hidden for single-provider roles | Frontend |
| 19 | Creating role auto-assigns persona name | API + Frontend |
| 20 | Editing persona name updates chat dropdown | API + Frontend |
