# Tasks: Agent Chat UI

**Input**: Design documents from `/specs/059-agent-chat-ui/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/

**Tests**: E2E tests included (Playwright — matching existing test infrastructure). Unit tests are not included: this feature contains no business logic services — only UI rendering and a mock data layer. E2E tests (T023) cover all functional requirements and acceptance scenarios end-to-end.

**Organization**: Tasks grouped by user story for independent implementation and testing.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4)
- Include exact file paths in descriptions

---

## Phase 1: Setup (CDN Imports & Route Registration)

**Purpose**: Add CDN dependencies and register the chat route in the application shell.

- [X] T001 Add Prism.js CDN imports (core, autoloader, theme CSS) and chat route registration in control-plane/src/main/resources/static/index.html
- [X] T002 [P] Create markdown rendering wrapper module (marked + DOMPurify ESM imports, custom Prism renderer, sanitized output function) in control-plane/src/main/resources/static/js/markdown.js

---

## Phase 2: Foundational (Mock Data Layer)

**Purpose**: Build the mock data store and simulated SSE stream that ALL user stories depend on.

**CRITICAL**: No user story work can begin until this phase is complete.

- [X] T003 Create mock data layer with in-memory message store, getMessages(), sendMessage(), connectStream() per contract, MockEventSource class with readyState/open/message/error events, and pre-written agent responses demonstrating markdown features (code blocks, lists, bold, links) in control-plane/src/main/resources/static/js/chat-mock.js

**Checkpoint**: Mock layer ready — chat view can consume it for all user stories.

---

## Phase 3: User Story 1 — View and Send Chat Messages (Priority: P1) MVP

**Goal**: User opens chat for an agent, types messages that appear instantly, and receives real-time mock agent responses via simulated SSE stream.

**Independent Test**: Open chat view, type a message, see it in the thread, see agent response appear after 1-3s delay.

### Implementation for User Story 1

- [X] T004 [US1] Create chat view skeleton with renderChat(app, params) export — toolbar with "Back to project" button, chat container (header, messages area, input area), extract tenantId/projectId/agentRole from route params — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T005 [US1] Add base chat CSS styles to control-plane/src/main/resources/static/css/app.css — .chat-container (flex column, calc height), .chat-header, .chat-messages (scrollable area, #fafafa bg), .chat-input-area (flex row), .chat-input (rounded textarea), .send-btn (circular blue button with SVG arrow icon)
- [X] T006 [US1] Implement message display: loadMessages() calls mock getMessages(), renderMessage() creates DOM elements for each message, appendMessage() adds to thread, wire up on chat view load — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T007 [US1] Implement message sending: wire Enter key and send button click, read input value, call mock sendMessage(), create optimistic user message DOM element (right-aligned, blue), clear input, disable send button while empty — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T008 [US1] Implement SSE stream connection: on view load call mock connectStream(), onMessage callback appends agent message to thread, onOpen/onError for connection state, close stream on view teardown (hashchange listener) — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T009 [US1] Implement auto-scroll behavior: detect if user is near bottom (within 50px threshold), auto-scroll on new message only when near bottom, scroll to bottom on initial load — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T010 [US1] Add chat API stub functions (getMessages, sendMessage — delegate to chat-mock.js; connectStream stays in chat-mock.js directly) in control-plane/src/main/resources/static/js/api.js

**Checkpoint**: User can navigate to chat, send messages, see them appear, receive mock agent responses, auto-scroll works.

---

## Phase 4: User Story 2 — Visual Distinction of Participants (Priority: P2)

**Goal**: User messages, agent messages, and system messages are visually distinct with sender labels, timestamps, alignment, and colors.

**Independent Test**: Open chat with mock history containing all three sender types, verify visual distinction.

### Implementation for User Story 2

- [X] T011 [US2] Add message bubble CSS styles — .message (max-width 80%), .message-user (right-aligned), .message-agent (left-aligned), .message-system (centered), .message-bubble with per-type colors (blue for user, white+border for agent, gray for system), .message-meta with sender name and timestamp — in control-plane/src/main/resources/static/css/app.css
- [X] T012 [US2] Update renderMessage() to include sender label (.message-sender with font-weight 600), formatted timestamp (HH:MM), agent role name display, and system message centered pill style — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T013 [US2] Add chat header with agent avatar (initials circle, #e0e7ff bg), agent name, and agent role subtitle — in control-plane/src/main/resources/static/js/views/chat.js

**Checkpoint**: Messages from user (blue, right), agent (white, left, with role name), and system (centered, gray) are visually distinct.

---

## Phase 5: User Story 3 — Chat Connection Status (Priority: P3)

**Goal**: User sees a connection status indicator (green/red/amber dot) that reflects the real-time stream state.

**Independent Test**: Open chat, verify green dot; mock simulates disconnect, verify red dot; mock reconnects, verify green returns.

### Implementation for User Story 3

- [X] T014 [US3] Add connection status CSS — .connection-status (flex, gap, font-size 0.75rem), .status-dot (8px circle), .status-dot.connected (green #22c55e), .status-dot.disconnected (red #ef4444), .status-dot.connecting (amber #f59e0b with pulse animation) — in control-plane/src/main/resources/static/css/app.css
- [X] T015 [US3] Add connection status indicator to chat header (dot + label text), implement updateConnectionStatus() that sets dot class and label based on ConnectionState enum, wire to SSE onOpen/onError callbacks — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T016 [US3] Add mock disconnection/reconnection simulation: after 30s of connection emit an error event, wait 3s, re-emit open event — demonstrates the status indicator transitions — in control-plane/src/main/resources/static/js/chat-mock.js

**Checkpoint**: Connection indicator shows green when stream active, red on disconnect, amber during reconnection, green again after recovery.

---

## Phase 6: User Story 4 — Message Formatting and Markdown Rendering (Priority: P4)

**Goal**: Agent messages render markdown (code blocks with syntax highlighting, bold, italic, links, lists). User messages render as plain text.

**Independent Test**: Mock agent sends message with code block + bold + list, verify formatted rendering. User message with markdown syntax shows raw text.

### Implementation for User Story 4

- [X] T017 [US4] Integrate markdown.js into renderMessage(): for agent messages call renderMarkdown(content) from markdown.js and set innerHTML (DOMPurify-sanitized), for user messages use textContent (plain text, no markdown) — in control-plane/src/main/resources/static/js/views/chat.js
- [X] T018 [US4] Add markdown rendering CSS — .message-agent code (gray bg, mono font), .message-agent pre (dark bg #1e293b, light text, rounded, overflow-x auto), .message-agent ul/ol (left margin), .message-agent a (blue, underline), .message-agent strong (font-weight 600) — in control-plane/src/main/resources/static/css/app.css
- [X] T019 [US4] Add mock agent responses that exercise all markdown features: one response with fenced code block (JavaScript), one with bullet list + bold + link, one with inline code — ensure mock data store returns these in conversation history — in control-plane/src/main/resources/static/js/chat-mock.js

**Checkpoint**: Agent messages render with syntax-highlighted code blocks, formatted lists, bold text, clickable links. User messages remain plain text.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Entry point from project view, edge cases, responsive layout, E2E tests.

- [X] T020 Add "Chat" button to agent role cards in renderRoleCard() — navigates to #/tenants/:tid/projects/:pid/chat/:roleLabel using encodeURIComponent(r.label) for URL safety — in control-plane/src/main/resources/static/js/views/nodes.js
- [X] T021 Handle edge cases: empty message prevention (disable send button when input is empty/whitespace-only via input event listener), long unbroken text wrapping (word-wrap: break-word on .message-bubble), stream connection failure on initial load (show "connecting..." state, retry, error message after 3 failures) — in control-plane/src/main/resources/static/js/views/chat.js and control-plane/src/main/resources/static/css/app.css
- [X] T022 Add responsive layout CSS: ensure chat renders correctly from 768px to 2560px width, message max-width adjusts, input area stays fixed at bottom — in control-plane/src/main/resources/static/css/app.css
- [X] T023 [P] Write E2E tests: chat view loads with mock data, send message appears in thread, agent response appears after delay, connection indicator shows connected, empty input disables send button, markdown renders in agent messages — in e2e/tests/chat.spec.ts
- [X] T024 Run quickstart.md validation scenarios manually and verify all 5 test scenarios pass

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup completion — BLOCKS all user stories
- **User Story 1 (Phase 3)**: Depends on Phase 2 (mock layer)
- **User Story 2 (Phase 4)**: Depends on Phase 3 (needs message rendering to style)
- **User Story 3 (Phase 5)**: Depends on Phase 3 (needs SSE stream to show status)
- **User Story 4 (Phase 6)**: Depends on Phase 3 (needs message rendering) + Phase 1 (markdown.js)
- **Polish (Phase 7)**: Depends on all user stories complete

### User Story Dependencies

- **User Story 1 (P1)**: Foundation only — MVP milestone
- **User Story 2 (P2)**: Builds on US1 message rendering (adds CSS + meta info to existing DOM)
- **User Story 3 (P3)**: Builds on US1 SSE stream (adds status indicator to existing connection)
- **User Story 4 (P4)**: Builds on US1 message rendering (adds markdown processing to agent messages)

### Within Each User Story

- CSS before JS (styles ready when DOM is created)
- View logic before integration
- Mock data updates last (to add test data)

### Parallel Opportunities

- T001 and T002 can run in parallel (different files: index.html vs markdown.js)
- T004 and T005 can run in parallel (chat.js skeleton vs CSS)
- US3 and US4 can run in parallel after US2 (independent concerns: connection status vs markdown)
- T023 (E2E tests) can run in parallel with T020-T022 (different files)

---

## Parallel Example: Phase 1

```
# These can run at the same time:
T001: Add CDN imports + route to index.html
T002: Create markdown.js wrapper module
```

## Parallel Example: User Story 1 Start

```
# These can run at the same time:
T004: Chat view skeleton in chat.js
T005: Base chat CSS in app.css
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T002)
2. Complete Phase 2: Mock layer (T003)
3. Complete Phase 3: User Story 1 (T004-T010)
4. **STOP and VALIDATE**: Can send and receive messages in the chat
5. This is a functional, demonstrable chat UI

### Incremental Delivery

1. Setup + Mock layer → Foundation ready
2. User Story 1 → Basic messaging works → MVP
3. User Story 2 → Visual distinction of participants → Usable
4. User Story 3 → Connection status indicator → Trustworthy
5. User Story 4 → Markdown rendering → Production-quality
6. Polish → Entry point, edge cases, E2E tests → Complete

---

## Notes

- All paths relative to repository root
- No backend changes — this is purely frontend (static files + CDN)
- The mock layer (`chat-mock.js`) will be replaced with real API calls when the backend feature is implemented
- CDN libraries (marked, DOMPurify, Prism.js) are loaded at runtime, not bundled
- E2E tests use the mock layer (no backend needed to run tests)
