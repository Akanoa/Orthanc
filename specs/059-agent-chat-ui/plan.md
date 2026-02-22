# Implementation Plan: Agent Chat UI

**Branch**: `059-agent-chat-ui` | **Date**: 2026-02-22 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/059-agent-chat-ui/spec.md`

## Summary

Build an IRC-style chat UI within the existing control-plane frontend for human-to-agent communication. The chat view renders a scrollable message thread with user messages (right-aligned, blue) and agent messages (left-aligned, white, markdown-rendered). A real-time SSE client receives incoming agent messages. The UI uses mock data and a simulated SSE stream; the backend will be implemented in a follow-up feature.

## Technical Context

**Language/Version**: Vanilla JavaScript ES2020+ (matching existing frontend), CSS3
**Primary Dependencies**: marked 17.x (markdown rendering, ESM), DOMPurify 3.x (XSS sanitization, ESM), Prism.js 1.29+ (syntax highlighting, CDN autoloader)
**Storage**: In-memory mock store (client-side); localStorage for UI state persistence
**Testing**: Playwright E2E tests (existing test infrastructure)
**Target Platform**: Modern browsers (Chrome, Firefox, Safari, Edge — same as existing app)
**Project Type**: Web application — frontend-only changes within existing control-plane
**Performance Goals**: Message rendering < 200ms perceived, SSE message display < 1s
**Constraints**: No build step, no bundler, CDN imports only for new libraries; < 80 KB total new JS payload (gzipped ~30 KB)
**Scale/Scope**: Single new view (chat.js), CSS additions to app.css, route addition in index.html, 2 new API stubs in api.js (getMessages + sendMessage; connectStream stays in chat-mock.js), "Chat" button added to nodes.js role cards

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained UI increment with mock data. Compiles, testable, demonstrable in isolation. No dependency on unimplemented backend. |
| II. Contract-First Design | PASS | Mock data interface defined as a contract (data-model.md + contracts/). The UI-to-backend boundary is documented now; implementation deferred to follow-up feature. No new REST endpoints added in this feature (mock-only). |
| III. Security by Default | PASS | Chat inherits existing session authentication. No new attack surface — all data is client-side mock. Agent messages are rendered through DOMPurify to prevent XSS. No secrets involved. Security Considerations section added to spec. |
| IV. Technology Agnosticism | PASS | Vanilla JS, no framework lock-in. CDN dependencies (marked, DOMPurify, Prism) are standard libraries replaceable without architectural changes. |
| V. Distributed Resilience | N/A | UI-only feature; no distributed protocols involved. |
| VI. Formal Verification | N/A | No protocols or algorithms requiring formal verification. De minimis exemption applies. |

**OpenAPI rule (Principle II addendum)**: No new REST endpoints are added in this feature. The mock layer simulates future endpoints but does not expose them. OpenAPI documentation will be required when the backend endpoints are implemented in the follow-up feature.

## Project Structure

### Documentation (this feature)

```text
specs/059-agent-chat-ui/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── wireframe.html
├── contracts/
│   └── chat-api-mock.md
├── checklists/
│   └── requirements.md
└── tasks.md
```

### Source Code (repository root)

```text
control-plane/src/main/resources/static/
├── index.html                          # Modified: add chat route + CDN imports
├── css/
│   └── app.css                         # Modified: add chat styles
└── js/
    ├── api.js                          # Modified: add chat API stubs (mock)
    ├── chat-mock.js                    # New: mock data store + simulated SSE
    ├── markdown.js                     # New: marked + DOMPurify wrapper
    └── views/
        └── chat.js                     # New: chat view (render, send, SSE)

e2e/tests/
└── chat.spec.ts                        # New: E2E tests for chat UI
```

**Structure Decision**: Frontend-only changes within the existing `control-plane/src/main/resources/static/` directory. Follows the established pattern of one view file per route, shared api.js module, and single app.css. Two new utility modules (`chat-mock.js` for the mock data layer, `markdown.js` for rendering) keep the chat view focused on UI logic.

## Complexity Tracking

No constitution violations. No complexity justifications needed.
