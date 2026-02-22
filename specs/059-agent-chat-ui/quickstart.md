# Quickstart: Agent Chat UI

## Prerequisites

- Running control-plane instance (`sbt run` from `control-plane/`)
- A registered user (passkey auth)
- At least one tenant with a project containing an agent role (e.g., "Analyst")

## Getting Started

### 1. Navigate to the chat

1. Log in via passkey at `http://localhost:8080/#/login`
2. Select a tenant → select a project
3. In the project view, click the "Chat" button next to an agent role
4. Or navigate directly: `http://localhost:8080/#/tenants/{tenantId}/projects/{projectId}/chat/analyst`

### 2. Send a message

1. Type in the input area at the bottom of the chat
2. Press Enter or click the send button
3. Your message appears immediately (right-aligned, blue bubble)

### 3. Observe agent response

1. After sending a message, a simulated agent response appears after 1-3 seconds (mock layer)
2. Agent messages appear left-aligned with markdown rendering
3. Try sending messages that trigger different mock responses (code analysis, architecture review, etc.)

### 4. Verify markdown rendering

The mock agent responses include various markdown features:
- **Bold** and *italic* text
- Inline `code` snippets
- Fenced code blocks with syntax highlighting
- Bullet and numbered lists
- Links

### 5. Test connection status

1. The connection indicator (top-right of header) shows a green dot when connected
2. The mock layer periodically simulates disconnection/reconnection to demonstrate the status indicator

## Test Scenarios

### Scenario 1: Basic messaging round-trip
1. Open chat for any agent role
2. Type "Hello, can you help me?" and press Enter
3. Verify: message appears right-aligned in blue
4. Verify: agent response appears left-aligned after 1-3s delay
5. Verify: auto-scroll to latest message

### Scenario 2: Markdown rendering
1. Wait for an agent response containing a code block
2. Verify: code block has dark background, monospace font, syntax highlighting
3. Verify: bold text is bold, links are clickable, lists are properly formatted

### Scenario 3: Connection status
1. Open chat — verify green "Connected" indicator
2. Mock layer simulates disconnect — verify red "Disconnected" indicator
3. Mock layer reconnects — verify green "Connected" returns

### Scenario 4: Empty message prevention
1. With empty input, verify send button is disabled
2. Type spaces only, verify send button remains disabled
3. Type actual text, verify send button becomes enabled

### Scenario 5: Scroll behavior
1. Send multiple messages to fill the viewport
2. Verify: chat auto-scrolls to bottom on each new message
3. Scroll up manually to review history
4. Verify: new incoming message does NOT auto-scroll (user is reading history)
5. Scroll back to bottom, verify: next message auto-scrolls again

## E2E Test Commands

```bash
# Run all chat E2E tests
npx playwright test e2e/tests/chat.spec.ts

# Run with headed browser (for visual verification)
npx playwright test e2e/tests/chat.spec.ts --headed
```
