# Feature Specification: Chat Message Loading & Pagination

**Feature Branch**: `069-chat-message-loading`
**Created**: 2026-02-28
**Status**: Draft
**Input**: User description: "Chat message loading is limited to 50 oldest messages. When a conversation exceeds 50 messages, the UI only shows the first 50 (oldest) and the user cannot see newer messages. The backend returns has_more flag and supports cursor-based pagination but the frontend never uses it. Need to load most recent messages first and add load-older pagination."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - See Most Recent Messages on Load (Priority: P1)

As a user opening a chat conversation, I want to see the most recent messages immediately so I can continue the conversation from where it left off, regardless of how many messages exist in the conversation history.

**Why this priority**: This is the core bug — users currently see only the 50 oldest messages and cannot see any newer messages. Conversations become unusable once they exceed 50 messages because the most recent exchange is invisible.

**Independent Test**: Can be fully tested by opening a conversation with 60+ messages and verifying the latest messages are displayed on initial load.

**Acceptance Scenarios**:

1. **Given** a conversation with 80 messages, **When** the user opens the chat, **Then** the most recent messages are displayed (up to the configured page size) and the view is scrolled to the bottom (newest message visible).
2. **Given** a conversation with 10 messages, **When** the user opens the chat, **Then** all 10 messages are displayed in chronological order.
3. **Given** a conversation with exactly 50 messages, **When** the user opens the chat, **Then** all 50 messages are displayed in chronological order.

---

### User Story 2 - Load Older Messages (Priority: P2)

As a user viewing a chat conversation, I want to scroll up and load older messages so I can review the full conversation history when needed.

**Why this priority**: Once the most recent messages are shown, users need a way to access earlier messages. This leverages the existing backend cursor-based pagination that is already implemented but unused.

**Independent Test**: Can be tested by opening a conversation with 100+ messages, scrolling to the top, and triggering older message loading to verify earlier messages appear above the current ones.

**Acceptance Scenarios**:

1. **Given** a conversation with 100 messages and the most recent 50 are displayed, **When** the user scrolls to the top of the message list, **Then** the next batch of older messages is loaded and prepended above the existing messages.
2. **Given** a conversation with 100 messages and the user has scrolled to the top, **When** older messages are loaded, **Then** the user's scroll position is preserved (the messages they were looking at remain in view, not jumping to the top of the newly loaded batch).
3. **Given** all messages in a conversation have been loaded, **When** the user scrolls to the top, **Then** no additional load is triggered and no "load more" indicator is shown.
4. **Given** older messages are being loaded, **When** the request is in progress, **Then** a loading indicator is displayed at the top of the message list.

---

### User Story 3 - Continuous Conversation Flow (Priority: P3)

As a user who has scrolled up to read older messages, I want new incoming messages to appear at the bottom without disrupting my reading position, so I can review history while the conversation continues.

**Why this priority**: This preserves the existing SSE streaming behavior while ensuring the pagination doesn't break the real-time message flow.

**Independent Test**: Can be tested by scrolling up to view older messages, then having the agent respond, and verifying the new message appears at the bottom without forcing the user back to the bottom.

**Acceptance Scenarios**:

1. **Given** the user has scrolled up to view older messages, **When** a new agent message arrives via SSE, **Then** the message is appended to the bottom of the list but the user's scroll position is not changed.
2. **Given** the user is viewing the most recent messages (scrolled to bottom), **When** a new agent message arrives, **Then** the view auto-scrolls to show the new message.

---

### Edge Cases

- What happens when a conversation has exactly 0 messages? The empty state should be displayed as it does today.
- What happens if the cursor message referenced by `before` has been deleted? The system should fall back gracefully and load the most recent messages.
- What happens if messages arrive via SSE while the user is loading older messages? New messages should still append to the bottom; the older-message load should complete independently.
- What happens on slow network connections? Loading indicators should provide feedback and no duplicate load requests should be triggered by repeated scrolling.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST load the most recent messages first when a conversation is opened (fetch newest page, display in chronological order).
- **FR-002**: System MUST support loading older messages on demand when the user scrolls to the top of the message list.
- **FR-003**: System MUST indicate when older messages are available (using the existing `has_more` flag from the backend response).
- **FR-004**: System MUST preserve the user's scroll position when older messages are prepended to the list.
- **FR-005**: System MUST display a loading indicator while older messages are being fetched.
- **FR-006**: System MUST prevent duplicate load requests while a fetch is already in progress.
- **FR-007**: System MUST continue to auto-scroll to the bottom for new incoming messages only when the user is already viewing the bottom of the conversation.
- **FR-008**: System MUST maintain chronological message order in the display regardless of the fetch direction.
- **FR-009**: System MUST handle conversations of any length without degradation of the initial load experience.

### Key Entities

- **Conversation Message**: A single message in a conversation, with sender type (user/agent/system), content, and timestamp. Messages are ordered chronologically by creation time.
- **Message Page**: A batch of messages returned by the backend, containing an ordered list of messages, a `has_more` flag indicating whether older messages exist, and implicitly supporting cursor-based pagination via the oldest message's ID.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Users always see the most recent messages when opening a conversation, regardless of conversation length (100% of conversations display the latest exchange on load).
- **SC-002**: Users can access the full conversation history by scrolling up and loading older messages (100% of messages reachable through pagination).
- **SC-003**: Initial chat load time remains under 2 seconds for conversations of any size (loading only the most recent page, not the full history).
- **SC-004**: Scroll position is preserved when loading older messages — users do not lose their place in the conversation.

## Assumptions

- The backend already supports cursor-based pagination with `limit` and `before` query parameters, returning a `has_more` flag. The pagination mechanism itself exists but the query ordering needs adjustment to fetch the most recent page first.
- The backend currently returns messages in `created_at ASC` order with LIMIT, which returns the oldest messages. The query needs to be adjusted to support fetching the newest messages (query DESC with LIMIT, then reverse for display order).
- The default page size of 50 messages is appropriate. This remains unchanged.
- The SSE streaming mechanism for new messages is independent of pagination and will continue to work as-is.
- The existing optimistic user message append (to avoid the race condition fixed in commit 9bf6b3f) is preserved and compatible with the new pagination approach.
