# Research: Chat Message Loading & Pagination

**Feature**: 069-chat-message-loading
**Date**: 2026-02-28

## R1: Current Message Loading Behavior (Root Cause Analysis)

**Decision**: The root cause is confirmed: the SQL query fetches `ORDER BY created_at ASC LIMIT 50`, which returns the 50 oldest messages in a conversation. Conversations exceeding 50 messages have all newer messages invisible.

**Evidence**:
- `ConversationMessageRepository.findByConversation()` (lines 56-63): Without a `before` cursor, it runs:
  ```sql
  SELECT ... FROM conversation_messages
  WHERE conversation_id = ?
  ORDER BY created_at ASC
  LIMIT ?
  ```
- `ChatService.getMessages()` (lines 258-286): Defaults `effectiveLimit` to 50, fetches `effectiveLimit + 1` to detect `has_more`, but the frontend never uses `has_more`.
- `chat.js` `loadMessages()` (lines 319-335): Calls `getMessages(projectId, agentRole)` with no query parameters.
- `api.js` `getMessages()` (lines 197-199): Hardcoded URL with no query params.

**Alternatives considered**: None — this is a factual analysis, not a choice.

## R2: Query Strategy for "Most Recent Messages First"

**Decision**: Use `ORDER BY created_at DESC LIMIT N` then `.reverse` the result list in Scala.

**Rationale**:
- The existing composite index `(conversation_id, created_at)` supports both ASC and DESC scans efficiently in PostgreSQL (B-tree indexes support reverse traversal natively).
- Reversing a 50-element list in memory is negligible overhead.
- No schema changes, no new indexes, no API contract changes.
- The `before` cursor mechanism continues to work: `WHERE created_at < (subquery) ORDER BY created_at DESC LIMIT N` returns the N messages just before the cursor, newest-first, which gets reversed for chronological display.

**Alternatives considered**:
- **Subquery approach** (`SELECT * FROM (SELECT ... ORDER BY created_at DESC LIMIT N) sub ORDER BY created_at ASC`): More SQL complexity for no benefit. PostgreSQL optimizes both equally.
- **Two separate methods** (one for "latest", one for "before cursor"): Unnecessary code duplication. A single method with the DESC+reverse pattern handles both cases.

## R3: Scroll Position Preservation on Prepend

**Decision**: Measure `scrollHeight` before DOM insertion, prepend messages, then set `scrollTop += (newScrollHeight - oldScrollHeight)`.

**Rationale**: This is the standard browser technique for maintaining visual position when content is added above the viewport. It works because:
1. Before prepend: record `scrollHeight` and `scrollTop`
2. After prepend: `scrollTop = scrollTop + (scrollHeight - previousScrollHeight)`
3. The user sees exactly the same messages at the same position; older messages appear above, scrollable upward.

**Alternatives considered**:
- **CSS `overflow-anchor`**: Not universally supported and anchors to bottom, not arbitrary position.
- **`scrollIntoView()` on a marker element**: Less precise, can cause visual flicker.

## R4: Debouncing Scroll Events for Pagination

**Decision**: Use a simple boolean `isLoadingMore` guard rather than debounce/throttle.

**Rationale**: The scroll handler only triggers a network request when `scrollTop < threshold AND !isLoadingMore AND hasMore`. Once a request starts, `isLoadingMore = true` prevents re-triggering until the response completes. This is simpler and more predictable than time-based debouncing.

**Alternatives considered**:
- **`IntersectionObserver` on a sentinel element**: Elegant but overkill for a single scroll container. Adds complexity with no UX benefit.
- **`requestAnimationFrame` throttling**: Unnecessary since the guard flag prevents multiple requests regardless of scroll event frequency.

## R5: Frontend API Client Changes

**Decision**: Add optional `limit` and `before` parameters to `api.js` `getMessages()`.

**Rationale**: The backend already accepts these as query params. The frontend just needs to pass them through. URL construction uses `URLSearchParams` to cleanly append optional params.

```javascript
export function getMessages(projectId, roleId, { limit, before } = {}) {
  const params = new URLSearchParams();
  if (limit != null) params.set("limit", limit);
  if (before != null) params.set("before", before);
  const qs = params.toString();
  const url = `/api/v1/projects/${projectId}/chat/${roleId}/messages${qs ? `?${qs}` : ""}`;
  return request("GET", url);
}
```

**Alternatives considered**: None — this is the natural extension of the existing API client pattern.
