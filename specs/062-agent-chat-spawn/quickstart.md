# Quickstart: Agent Chat Spawn

**Feature**: 062-agent-chat-spawn
**Date**: 2026-02-24

## Prerequisites

Before testing this feature, ensure:

1. **Control plane running** with PostgreSQL (migration V027 applied)
2. **A tenant and project** created via the UI
3. **An AI credential** configured (e.g., Anthropic API key)
4. **An AI provider** linked to the credential with a model selected
5. **An agent role** (e.g., "Analyst") linked to the provider
6. **A node enrolled** and ACTIVE (heartbeating)
7. **Startup wizard completed** (localStorage flag set)

## Test Scenarios

### Scenario 1: Send Message and Receive AI Response (US1 — P1)

**Setup**: Complete prerequisites above.

**Steps**:
1. Navigate to the project chat page
2. Verify the agent role dropdown shows available roles
3. Type a message: "Hello, what can you help me with?"
4. Click Send

**Expected**:
- User message appears immediately in chat
- Within 3 seconds, agent response begins streaming
- Response contains AI-generated content (not canned mock)
- Response is rendered with markdown formatting
- After streaming completes, the message is finalized

**Verification**:
- Check `conversation_messages` table: should contain 2 rows (user + agent)
- Check `project_conversations` table: should contain 1 row for (project, role)

### Scenario 2: Streaming Response (US2 — P1)

**Setup**: Same as Scenario 1.

**Steps**:
1. Send a message that will generate a long response: "Write a detailed analysis of microservice architecture patterns, including pros and cons of each"
2. Watch the response area

**Expected**:
- First token appears within 3 seconds
- Tokens appear progressively (not all at once)
- Markdown renders correctly as streaming completes (code blocks, lists, etc.)
- After completion, the full message is in the database

### Scenario 3: Multi-Turn Conversation (US3 — P2)

**Setup**: Same as Scenario 1.

**Steps**:
1. Send: "What is the SOLID principle in software engineering?"
2. Wait for response
3. Send: "Can you elaborate on the second one?"

**Expected**:
- Agent's second response references the Open/Closed Principle (the "O" in SOLID)
- This proves conversation history is being sent to the AI provider
- Database shows 4 messages (2 user + 2 agent)

### Scenario 4: Role Switch Starts New Conversation (US1/US3)

**Steps**:
1. Chat as "Analyst" role — send a message and get a response
2. Switch to "Developer" role in the dropdown
3. Send a message

**Expected**:
- Chat area clears (new conversation for Developer role)
- New conversation created in database for (project, developer_role)
- Agent response uses Developer role's default_context, not Analyst's
- Old Analyst conversation persists (switching back shows previous history)

### Scenario 5: Page Reload Preserves History (US3 — P2)

**Steps**:
1. Send 2-3 messages as Analyst
2. Reload the page (F5)

**Expected**:
- All previous messages are displayed on reload (loaded from database)
- Agent role dropdown still shows Analyst
- Sending a new message continues the same conversation

### Scenario 6: Error — Invalid AI Credentials (US4 — P2)

**Setup**: Configure a provider with an invalid API key.

**Steps**:
1. Send a message

**Expected**:
- User message appears in chat
- Within 10 seconds, an error message appears in the chat: "AI provider returned an error: ..."
- The error is displayed as a system message in the chat
- User can retry by sending another message

### Scenario 7: Error — No Provider Linked to Role (Edge Case)

**Setup**: Create a role with no linked AI provider.

**Steps**:
1. Select the unlinked role
2. Send a message

**Expected**:
- Error message appears: "No AI provider configured for this role"
- User is directed to configure a provider in settings

### Scenario 8: Error — No ACTIVE Nodes (Edge Case)

**Setup**: All enrolled nodes are STALE or DECOMMISSIONED.

**Steps**:
1. Send a message

**Expected**:
- Error message appears indicating no active nodes are available
- User is directed to check node enrollment

## E2E Test Strategy

E2E tests cannot make real AI provider calls (no API keys in CI). Use one of:

1. **Mock AI provider**: Spin up a local HTTP server that responds with canned SSE streams
2. **Ollama in CI**: Run a small local model (e.g., `tinyllama`) — adds Docker dependency
3. **Control plane mock mode**: Add a test flag that makes `AiChatService` return hardcoded streaming responses without calling any external API

**Recommended**: Option 3 (mock mode) — simplest, no external dependencies, matches the existing test pattern of `window.__orthanc_test.*` helpers.

## Database Verification Queries

```sql
-- Check conversations
SELECT c.id, p.name AS project, r.label AS role, c.created_at, c.updated_at
FROM project_conversations c
JOIN projects p ON c.project_id = p.id
JOIN project_agent_roles r ON c.role_id = r.id;

-- Check messages
SELECT m.id, m.sender_type, m.sender_name,
       LEFT(m.content, 50) AS preview, m.created_at
FROM conversation_messages m
JOIN project_conversations c ON m.conversation_id = c.id
ORDER BY m.created_at;

-- Count messages per conversation
SELECT c.id, r.label AS role, COUNT(m.id) AS message_count
FROM project_conversations c
JOIN project_agent_roles r ON c.role_id = r.id
LEFT JOIN conversation_messages m ON m.conversation_id = c.id
GROUP BY c.id, r.label;
```
