# Quickstart: Chat Message Loading & Pagination

**Feature**: 069-chat-message-loading
**Date**: 2026-02-28

## What This Feature Does

Fixes the chat message loading so users always see the most recent messages when opening a conversation, and can scroll up to load older messages. Previously, only the 50 oldest messages were shown, making long conversations unusable.

## Changes Overview

### Backend (1 file)

**`ConversationMessageRepository.scala`**: Change the SQL query from `ORDER BY created_at ASC` to `ORDER BY created_at DESC`, then reverse the result list. This makes the default behavior return the newest messages instead of the oldest. The `before` cursor pagination continues to work, now returning pages of older messages in chronological display order.

### Frontend (2 files)

**`api.js`**: Add optional `limit` and `before` query parameters to the `getMessages()` function so the frontend can request specific pages.

**`chat.js`**:
- Track pagination state (`hasMore`, `isLoadingMore`, `oldestMessageId`)
- On initial load, store `has_more` and the oldest message ID from the response
- Add a scroll event listener that triggers loading older messages when scrolling near the top
- Prepend older messages to the DOM while preserving the user's scroll position
- Show a loading spinner while fetching older messages

## How to Test

### Manual Testing

1. Create a conversation with 60+ messages (send enough messages to exceed the 50-message page size)
2. Open the chat — verify you see the most recent messages, not the oldest
3. Scroll to the top — verify older messages load automatically
4. Verify scroll position doesn't jump when older messages appear
5. Keep scrolling up until all messages are loaded — verify no more loading occurs
6. Send a new message while scrolled up — verify it appears at the bottom without disrupting your position
7. Send a new message while at the bottom — verify auto-scroll to the new message

### Automated Testing

```bash
# Scala unit tests (repository layer)
cd control-plane && sbt "testOnly *ConversationMessageRepositorySpec"

# E2e tests (if added)
cd e2e && npx playwright test chat.spec.ts
```

## Files Modified

| File | Change Type | Description |
|------|-------------|-------------|
| `control-plane/src/main/scala/.../repository/ConversationMessageRepository.scala` | Modified | SQL query: ASC → DESC, reverse result list |
| `control-plane/src/main/resources/static/js/api.js` | Modified | Add query params to `getMessages()` |
| `control-plane/src/main/resources/static/js/views/chat.js` | Modified | Pagination state, scroll handler, prepend logic |
| `control-plane/src/test/scala/.../repository/ConversationMessageRepositorySpec.scala` | Modified | Update/add tests for DESC ordering |
