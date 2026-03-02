# Quickstart: Agent-Role Separation

## Prerequisites

- Project exists with at least one role and one AI provider configured
- User is authenticated and has access to the project

## Scenario 1: Migration Verification

**Steps**:
1. Start with a project that has roles with linked providers (pre-migration state)
2. Run the V030 migration
3. Open the chat view

**Expected**:
- Chat dropdown shows agents (migrated from role-provider links) as "Firstname (Role)"
- Existing conversations are preserved — messages still visible
- No provider selector dropdown (removed)
- Project settings shows separate "Roles" and "Agents" sections

## Scenario 2: Create Agent from Chat

**Steps**:
1. Open the chat view
2. Click the agent dropdown → select "+ Create Agent"
3. In the dialog: select "Analyst" role, select "Ollama" provider
4. Leave persona name blank → submit

**Expected**:
- Agent is created with an auto-assigned persona name (e.g., "Felix")
- New agent appears in the dropdown as "Felix (Analyst)"
- Agent is auto-selected in dropdown
- Chat area is empty (new conversation)
- Typing a message sends it through the Ollama provider

## Scenario 3: Create Agent with Custom Name

**Steps**:
1. Open chat → "+ Create Agent"
2. Select "Architect" role, "Anthropic" provider
3. Enter persona name "Maxime" → submit

**Expected**:
- Agent appears as "Maxime (Architect)" in dropdown
- Chatting routes through Anthropic

## Scenario 4: Duplicate Persona Name Rejected

**Steps**:
1. Create agent "Alice (Analyst)"
2. Open "+ Create Agent" dialog
3. Enter persona name "Alice" → submit

**Expected**:
- Validation error: "Persona name 'Alice' is already used in this project"
- Dialog stays open, no agent created

## Scenario 5: Multiple Agents Same Role

**Steps**:
1. Create agent "Alice (Analyst)" with Ollama provider
2. Create agent "Bob (Analyst)" with Anthropic provider
3. Chat with Alice → send "Explain recursion"
4. Switch to Bob → send "Explain recursion"

**Expected**:
- Both agents appear in dropdown
- Each has its own independent conversation
- Alice's response comes from Ollama
- Bob's response comes from Anthropic

## Scenario 6: Manage Agents in Settings

**Steps**:
1. Navigate to project settings
2. Find the "Agents" section
3. Click "Edit" on an agent → change persona name to "Zara"
4. Return to chat view

**Expected**:
- Dropdown shows updated name "Zara (Analyst)"
- Conversation history preserved

## Scenario 7: Delete Agent

**Steps**:
1. In project settings, click "Delete" on an agent
2. Confirm deletion

**Expected**:
- Agent removed from settings and chat dropdown
- Conversation and messages permanently deleted

## Scenario 8: Delete Role with Agents

**Steps**:
1. Have role "Analyst" with 2 agents (Alice, Bob)
2. In project settings, delete role "Analyst"
3. Confirmation dialog shows: "This role has 2 agents (Alice, Bob). Deleting it will also delete all agents and their conversations."
4. Confirm

**Expected**:
- Role "Analyst" removed
- Both agents and their conversations deleted
- Chat dropdown no longer shows Alice or Bob

## Scenario 9: Delete Provider Blocked by Agents

**Steps**:
1. Have provider "Ollama" used by agent "Alice (Analyst)"
2. Try to delete provider "Ollama"

**Expected**:
- Error: "Cannot delete provider 'Ollama': used by agent Alice (Analyst)"
- Provider not deleted

## Scenario 10: Empty State — No Agents

**Steps**:
1. Open chat view in a project with roles and providers but no agents

**Expected**:
- Dropdown shows only "+ Create Agent" option
- Chat area shows empty state with message prompting to create an agent
