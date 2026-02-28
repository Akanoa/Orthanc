# Implementation Plan: Chat Message Loading & Pagination

**Branch**: `069-chat-message-loading` | **Date**: 2026-02-28 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/069-chat-message-loading/spec.md`

## Summary

The chat UI currently loads only the 50 oldest messages (`ORDER BY created_at ASC LIMIT 50`), making conversations with 50+ messages unusable since newer messages are invisible. The backend already supports cursor-based pagination (`before` UUID parameter, `has_more` flag, `limit` capping) but the frontend never uses it.

**Fix**: (1) Add a backend query mode to fetch the **most recent** messages (query DESC, then reverse for display), (2) update the frontend API client to pass pagination parameters, and (3) implement scroll-to-top triggered loading of older messages with scroll position preservation.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane backend), vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: ScalikeJDBC 4.3.2 (DB), Pekko HTTP 1.1.0 (REST), Tapir 1.11.11 (endpoint definitions), Circe (JSON)
**Storage**: PostgreSQL (existing `conversation_messages` table, V027 migration, composite index on `(conversation_id, created_at)`)
**Testing**: sbt test (Scala unit/integration), Playwright (e2e)
**Target Platform**: Web (server-rendered HTML + vanilla JS frontend)
**Project Type**: Web application (Scala backend + JS frontend)
**Performance Goals**: Initial chat load < 2 seconds for any conversation size
**Constraints**: No new dependencies; leverage existing pagination infrastructure
**Scale/Scope**: 3 files modified (1 Scala repository, 1 JS API client, 1 JS chat view)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained fix to existing chat feature. No new abstractions — uses existing pagination infrastructure. |
| II. Contract-First Design | PASS | The REST endpoint contract (`GET /messages?limit=&before=`) already exists and is unchanged. Only the query behavior changes (new default: fetch newest). Contract documented in contracts/ below. |
| III. Security by Default | PASS | No new attack surface. Endpoint already requires authentication. No new data exposed. |
| IV. Technology Agnosticism | PASS | Changes are within existing tech stack (Scala backend, JS frontend). No new dependencies. |
| V. Distributed Resilience | N/A | Chat is a control-plane-only feature; no distributed protocol changes. |
| VI. Formal Verification | N/A | No protocol state transitions or safety-critical algorithms affected. De minimis exemption applies. |

## Project Structure

### Documentation (this feature)

```text
specs/069-chat-message-loading/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   └── messages-api.md  # Updated endpoint contract
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── src/main/scala/com/orthanc/controlplane/
│   └── repository/
│       └── ConversationMessageRepository.scala  # Modified: add "latest" query mode
├── src/main/resources/static/js/
│   ├── api.js                                   # Modified: add query params to getMessages()
│   └── views/chat.js                            # Modified: pagination UI + scroll handling
└── src/test/scala/com/orthanc/controlplane/
    └── repository/
        └── ConversationMessageRepositorySpec.scala  # Modified: test for DESC+reverse behavior
```

**Structure Decision**: Web application pattern. Backend changes are minimal (one repository method). The bulk of changes are in the frontend JS (chat.js for pagination UX, api.js for parameter passing).

## Design Decisions

### D1: How to fetch the most recent messages

**Problem**: The current query `ORDER BY created_at ASC LIMIT 50` returns the 50 oldest messages. We need the 50 newest.

**Chosen approach**: Query `ORDER BY created_at DESC LIMIT N`, then reverse the result list in Scala before returning to the client. This gives us the N most recent messages in chronological (ASC) display order.

**Why**: This requires minimal change — only the repository SQL query changes. The rest of the stack (service, endpoint, response format) stays identical. The `before` cursor continues to work naturally: when loading older messages, the client passes the ID of the oldest currently-displayed message, and the existing `WHERE created_at < (subquery)` + `ORDER BY created_at DESC LIMIT N` returns the next page of older messages in reverse-chronological order, which gets reversed again for display.

**Alternative rejected**: Adding a separate `after` cursor or a `direction` parameter. This would add API complexity for no user-facing benefit. The "fetch newest, paginate backwards" pattern is sufficient.

### D2: Scroll-to-top triggered loading

**Chosen approach**: Detect when `scrollTop` is near 0 (within a small threshold), trigger a fetch for older messages using `before={oldest-visible-message-id}`. Prepend the results to the DOM and adjust `scrollTop` to preserve the user's reading position.

**Why**: This is the standard infinite-scroll-up pattern used by all major chat apps. It avoids extra UI elements (no "Load More" button needed) while being natural and expected behavior.

### D3: Frontend state tracking

**Chosen approach**: Track three pieces of state in the chat view:
- `hasMore`: Boolean from backend response, controls whether to attempt loading older messages
- `isLoadingMore`: Boolean to prevent duplicate requests during fetch
- `oldestMessageId`: UUID of the oldest message currently in the DOM, used as the `before` cursor

**Why**: Minimal state. No complex pagination state machine needed. These three values fully control the pagination behavior.

## Complexity Tracking

> No constitution violations. No complexity tracking needed.
