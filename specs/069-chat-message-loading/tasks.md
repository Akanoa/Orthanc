# Tasks: Chat Message Loading & Pagination

**Input**: Design documents from `/specs/069-chat-message-loading/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/

**Tests**: Included — the constitution mandates unit tests for business logic and integration tests for cross-component features.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup (E2E Test Infrastructure)

**Purpose**: Add the `pg` dependency to the e2e test project so tests can seed conversation messages directly into PostgreSQL. The existing chat API has no bulk-insert endpoint, so direct DB access is needed to create conversations with 60+ messages for pagination testing.

- [x] T001 Add `pg` (node-postgres) as a dev dependency in `e2e/package.json`. Run `cd e2e && npm install --save-dev pg @types/pg` to add the PostgreSQL client. This is needed for the e2e test to insert messages directly into the `conversation_messages` table.
- [x] T002 Create a `seedMessages` helper function in `e2e/chat.spec.ts` (alongside the existing helpers at the top of the file). The function must: (a) connect to PostgreSQL using env vars `POSTGRESQL_ADDON_HOST`, `POSTGRESQL_ADDON_PORT`, `POSTGRESQL_ADDON_DB`, `POSTGRESQL_ADDON_USER`, `POSTGRESQL_ADDON_PASSWORD` (matching the CI e2e job config), with fallback defaults for local dev (`localhost`, `5432`, `orthanc`, `orthanc`, `orthanc`), (b) accept `projectId`, `roleId`, `createdBy` (account UUID), and `count` (number of messages), (c) first insert a conversation via `INSERT INTO project_conversations (id, project_id, role_id, created_by) VALUES (...) ON CONFLICT DO NOTHING` and retrieve the conversation ID, (d) insert `count` messages into `conversation_messages` with sequential content like `"Message 1"`, `"Message 2"`, ..., alternating `sender_type` between `'user'` and `'agent'`, with `sender_name` set to `'User'` or `'Analyst'` respectively, with 1-second gaps between `created_at` timestamps to ensure deterministic ordering, (e) close the DB connection, (f) return `{ conversationId, messageContents: string[] }` with the list of message contents in chronological order.

---

## Phase 2: Foundational (Backend Query Fix)

**Purpose**: Fix the SQL query ordering so the backend returns the most recent messages by default. This is the prerequisite for all frontend work.

- [x] T003 Change `findByConversation()` SQL query from `ORDER BY created_at ASC` to `ORDER BY created_at DESC` in `control-plane/src/main/scala/com/orthanc/controlplane/repository/ConversationMessageRepository.scala`. Both the no-cursor and with-cursor branches must use DESC ordering. The method must reverse the result list (`.reverse`) before returning so messages are in chronological (ASC) display order.
- [x] T004 Update existing unit tests and add new test for DESC+reverse behavior in `control-plane/src/test/scala/com/orthanc/controlplane/repository/ConversationMessageRepositorySpec.scala`. Specifically: (a) update the existing "orders by created_at ASC" test to verify messages are still returned in chronological order (ASC) even though the query uses DESC internally, (b) add a test that inserts 60 messages with limit=50, verifies the returned 50 are the newest 50 (not the oldest), and `has_more` detection still works via the service layer, (c) verify the existing cursor pagination test still passes (cursor returns messages before the cursor in chronological order).
- [x] T005 Compile and run all existing tests to verify no regressions: `sbt compile` and `sbt test` from the `control-plane/` directory.

**Checkpoint**: Backend now returns newest messages by default. Existing API contract unchanged. All tests green.

---

## Phase 3: User Story 1 — See Most Recent Messages on Load (Priority: P1) MVP

**Goal**: When a user opens a chat conversation, they see the most recent messages (up to 50) instead of the oldest 50.

**Independent Test**: Open a conversation with 60+ messages and verify the latest messages are displayed on initial load.

### Implementation for User Story 1

- [x] T006 [P] [US1] Update `getMessages()` in `control-plane/src/main/resources/static/js/api.js` to accept optional `{ limit, before }` options parameter. Build URL with `URLSearchParams` to append query params when provided. Existing callers passing no options must continue to work (backward-compatible signature).
- [x] T007 [P] [US1] Add pagination state variables to the chat view in `control-plane/src/main/resources/static/js/views/chat.js`: declare `let hasMore = false`, `let isLoadingMore = false`, `let oldestMessageId = null` at module scope alongside existing state variables (`isStreaming`, `isProcessing`, etc.).
- [x] T008 [US1] Update `loadMessages()` in `control-plane/src/main/resources/static/js/views/chat.js` to capture the `has_more` flag and the oldest message ID from the API response. After rendering messages: (a) set `hasMore = response.has_more`, (b) set `oldestMessageId` to the `id` of the first message in the response array (which is the oldest, since messages are in chronological order), (c) keep existing behavior: clear container, render messages, scroll to bottom.
- [x] T009 [US1] Add an e2e test in `e2e/chat.spec.ts` that verifies newest messages are displayed on initial load. The test must: (a) use `setupAndRegister()` to create a project with an enrolled node and an agent role, (b) call `seedMessages(projectId, roleId, createdBy, 60)` to insert 60 messages directly into the database, (c) navigate to the chat UI for that project/role, (d) assert that the newest messages (e.g., content containing "Message 60", "Message 59") are visible in the chat container, (e) assert that the oldest messages (e.g., "Message 1", "Message 2") are NOT visible (since only the latest 50 should be loaded), (f) verify the page shows no errors in the console.
- [x] T010 [US1] Manually verify end-to-end: open the chat UI at `https://orthanc.laforge.works`, navigate to a project with a conversation that has 50+ messages, confirm the most recent messages are now displayed on load instead of the oldest. Verify conversations with fewer than 50 messages still show all messages.

**Checkpoint**: User Story 1 complete. Users see the most recent messages on chat open. No pagination UI yet — that's User Story 2.

---

## Phase 4: User Story 2 — Load Older Messages (Priority: P2)

**Goal**: Users can scroll to the top of the chat to load older messages, with scroll position preserved and a loading indicator shown during fetch.

**Independent Test**: Open a conversation with 100+ messages, scroll to the top, verify older messages load and scroll position is preserved.

### Implementation for User Story 2

- [x] T011 [US2] Add a loading indicator element to the chat container in `control-plane/src/main/resources/static/js/views/chat.js`. Create a helper function `showLoadingIndicator(container)` that prepends a `<div class="loading-more">Loading older messages...</div>` element at the top of the messages container, and `hideLoadingIndicator(container)` that removes it. Style with CSS (add to the existing `<style>` block in the chat view or the shared CSS file).
- [x] T012 [US2] Implement `loadOlderMessages(container, projectId, roleId)` async function in `control-plane/src/main/resources/static/js/views/chat.js`. This function must: (a) guard with `if (isLoadingMore || !hasMore) return`, (b) set `isLoadingMore = true`, (c) show loading indicator, (d) record `previousScrollHeight = container.scrollHeight`, (e) call `getMessages(projectId, roleId, { before: oldestMessageId })`, (f) prepend each returned message to the container (before existing messages) using a document fragment, (g) update `hasMore` and `oldestMessageId` from the response, (h) restore scroll position: `container.scrollTop = container.scrollHeight - previousScrollHeight`, (i) hide loading indicator, (j) set `isLoadingMore = false`. Wrap in try/catch for error handling.
- [x] T013 [US2] Add scroll event listener to the messages container in `control-plane/src/main/resources/static/js/views/chat.js`. In the chat initialization (where the EventSource is set up), add: `messagesEl.addEventListener("scroll", () => { if (messagesEl.scrollTop < 100 && hasMore && !isLoadingMore) { loadOlderMessages(messagesEl, projectId, currentRole); } })`. The threshold of 100px triggers loading before the user hits the absolute top.
- [x] T014 [US2] Handle the edge case where all messages have been loaded: when `hasMore` becomes `false` after a `loadOlderMessages()` call, ensure no further scroll-triggered requests are made. The existing guard `if (!hasMore) return` in `loadOlderMessages()` handles this.
- [x] T015 [US2] Reset pagination state when switching roles in `control-plane/src/main/resources/static/js/views/chat.js`. In the role-switching handler (where `loadMessages()` is called for the new role), reset `hasMore = false`, `isLoadingMore = false`, `oldestMessageId = null` before calling `loadMessages()`.
- [x] T016 [US2] Manually verify: open a conversation with 100+ messages, scroll to the top, confirm older messages load automatically, scroll position is preserved, loading indicator appears/disappears, and scrolling up again loads the next batch until all messages are shown.

**Checkpoint**: User Stories 1 AND 2 complete. Users see recent messages on load and can scroll up to access full history.

---

## Phase 5: User Story 3 — Continuous Conversation Flow (Priority: P3)

**Goal**: New SSE messages appear at the bottom without disrupting the user's scroll position when they've scrolled up to read history.

**Independent Test**: Scroll up to view older messages, have the agent respond, verify the new message appears at the bottom without forcing scroll.

### Implementation for User Story 3

- [x] T017 [US3] Review and verify the existing SSE `message` event handler in `control-plane/src/main/resources/static/js/views/chat.js` (the `stream.addEventListener("message", ...)` block). It already uses `isNearBottom(messagesEl)` to conditionally auto-scroll. Verify this existing behavior is compatible with the new pagination state — the `isNearBottom()` check should correctly distinguish between "user scrolled up to view history" and "user is at the bottom". If the function uses a threshold (e.g., 100px from bottom), confirm it doesn't conflict with the scroll-to-top pagination threshold.
- [x] T018 [US3] Verify that the optimistic user message append (lines ~143-150 in chat.js, where user messages are appended before the POST response) still works correctly with pagination state. The optimistic append should not affect `oldestMessageId` or `hasMore` since new messages are always at the bottom (newest).
- [x] T019 [US3] Manually verify: open a conversation, scroll up to trigger older message loading, then send a message or wait for an agent response. Confirm: (a) new message appears at the bottom, (b) scroll position is NOT forced to the bottom when scrolled up, (c) scroll DOES auto-scroll to the bottom when already at the bottom.

**Checkpoint**: All user stories complete. Chat pagination works end-to-end with real-time message flow.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation, edge cases, and cleanup.

- [x] T020 Compile and run all Scala tests to verify no regressions: `sbt test` from the `control-plane/` directory.
- [x] T021 Run `cargo fmt --check` and `cargo clippy` on node-agent to verify no Rust regressions (even though no Rust changes were made, this is a CI gate).
- [x] T022 Test edge cases manually: (a) empty conversation (0 messages) still shows empty state, (b) conversation with exactly 50 messages loads all without showing "load more", (c) conversation with 51 messages shows the newest 50 and allows loading 1 older message, (d) rapid scrolling up/down does not trigger duplicate requests.
- [x] T023 Run quickstart.md validation: follow the manual testing steps in `specs/069-chat-message-loading/quickstart.md` and confirm all pass.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Foundational (Phase 2)**: No dependencies — starts immediately. BLOCKS all frontend work.
- **User Story 1 (Phase 3)**: Depends on Phase 2 (backend fix must be deployed first).
- **User Story 2 (Phase 4)**: Depends on Phase 3 (needs pagination state variables from US1).
- **User Story 3 (Phase 5)**: Depends on Phase 3 (needs pagination state). Can run in parallel with US2 since it modifies different code sections (SSE handler vs scroll handler).
- **Polish (Phase 6)**: Depends on all user stories being complete.

### Within Each User Story

- T006 and T007 can run in parallel (different files: api.js vs chat.js)
- T008 depends on both T006 and T007
- T009 depends on T008 (needs pagination state to verify against)
- T011 can run independently (CSS/helper functions)
- T012 depends on T011 (uses loading indicator functions)
- T013 depends on T012 (attaches scroll handler that calls loadOlderMessages)
- T017, T018 are independent review tasks (read-only verification)

### Parallel Opportunities

```text
Phase 1: T001 → T002 (sequential — dependency then helper)

Phase 2: T003 → T004 → T005 (sequential — same file, then test)

Phase 3: T006 ─┐
         T007 ─┤→ T008 → T009 → T010

Phase 4: T011 → T012 → T013 → T014 → T015 → T016

Phase 5: T017 ─┐
         T018 ─┤→ T019
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: E2E test infrastructure (T001-T002)
2. Complete Phase 2: Backend query fix (T003-T005)
3. Complete Phase 3: Frontend initial load fix + e2e test (T006-T010)
4. **STOP and VALIDATE**: Run e2e test (T009) + manual check (T010) — newest messages should be visible
5. This alone fixes the core bug reported by the user

### Incremental Delivery

1. Phase 1 (e2e infra) → Sets up test infrastructure for validation
2. Phase 2 (backend) → Deploy → Backend now returns newest messages
3. Phase 3 (US1: initial load + e2e test) → Deploy → **Core bug fixed** (MVP), verified by automated test
4. Phase 4 (US2: load older) → Deploy → Full history accessible
5. Phase 5 (US3: SSE compat) → Deploy → Real-time flow preserved
6. Each phase adds value without breaking previous work

---

## Notes

- No new files are created — all changes modify existing files
- No schema changes — only SQL query ordering changes
- One new dev dependency: `pg` (node-postgres) for e2e test DB seeding
- The backend API contract is unchanged — same endpoint, same params, same response shape
- The only behavioral change: default message set is now "newest 50" instead of "oldest 50"
- E2E test (T009) validates the core fix automatically by seeding 60 messages and asserting newest are visible
