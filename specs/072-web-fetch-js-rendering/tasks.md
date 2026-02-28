# Tasks: Web Fetch JS Rendering

**Input**: Design documents from `/specs/072-web-fetch-js-rendering/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Create the render module structure and prepare the codebase for rendering integration.

- [ ] T001 Create `node-agent/src/capability/render/` directory and add `pub mod render;` to `node-agent/src/capability/mod.rs`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Define shared types and contracts that ALL user stories depend on. No user story work can begin until this phase is complete.

**CRITICAL**: No user story work can begin until this phase is complete.

- [ ] T002 Define `RenderProvider` trait, `RenderResult` struct, and `RenderError` enum in `node-agent/src/capability/render/mod.rs` — follow the contract in `specs/072-web-fetch-js-rendering/contracts/render-provider.md`. Also implement `create_render_provider()` factory function with env var auto-detection (`RENDER_PROVIDER`, `BROWSERLESS_URL`, `BROWSERLESS_TOKEN`) following the `create_search_provider()` pattern in `node-agent/src/capability/search/mod.rs`
- [ ] T003 [P] Add `rendered: bool` field to the `FetchResult` struct in `node-agent/src/capability/fetch/mod.rs`. Set it to `false` in the existing `Ok(FetchResult { ... })` return statement at the end of `fetch_url()` to maintain backward compatibility

**Checkpoint**: Foundation ready — render types and extended FetchResult available for all stories.

---

## Phase 3: User Story 1 — Agent Fetches a JS-Rendered Page (Priority: P1) MVP

**Goal**: An AI agent calls `web_fetch` on a JS-rendered page and receives fully rendered content instead of skeleton HTML.

**Independent Test**: Fetch a known JS-rendered page and verify the returned content contains actual rendered text, not loading placeholders. Verify `rendered: true` in output.

### Implementation for User Story 1

- [ ] T004 [P] [US1] Implement `BrowserlessProvider` struct in `node-agent/src/capability/render/browserless.rs`. Must: (1) hold `base_url: String` and `token: Option<String>`, (2) implement `RenderProvider` trait, (3) POST to `{base_url}/content` with JSON body `{"url": url, "gotoOptions": {"waitUntil": "networkidle2", "timeout": timeout_ms}}`, (4) send `Authorization: Bearer {token}` header when token is set, (5) map HTTP 408 to `RenderError::Timeout`, 500 to `RenderError::RenderFailed`, 503/connection errors to `RenderError::ServiceUnavailable`, (6) return rendered HTML body and URL on 200. Add `pub mod browserless;` to `render/mod.rs`
- [ ] T005 [US1] Modify `fetch_url()` signature in `node-agent/src/capability/fetch/mod.rs` to accept two new parameters: `render_provider: Option<&dyn RenderProvider>` and `render: bool`. When `render` is `true`, the content type is HTML, and a render provider is available: call `provider.render(url, RENDER_TIMEOUT)` before the HTML-to-Markdown conversion. On success, use the rendered HTML for `html2md::rewrite_html()` and set `rendered = true`. On any `RenderError`, log a warning and fall through to the existing raw HTML path with `rendered = false`. Add a `const RENDER_TIMEOUT: Duration = Duration::from_secs(15);`
- [ ] T006 [US1] Update `WebFetchCapability` in `node-agent/src/capability/builtin.rs`: (1) change from unit struct to `struct WebFetchCapability { render_provider: Option<Box<dyn RenderProvider>> }`, (2) in `execute()`, extract `render` param (default `true`), pass `self.render_provider.as_deref()` and `render` to `fetch_url()`, (3) add `"rendered": result.rendered` to output JSON, (4) update `register_builtins()` to create `WebFetchCapability { render_provider: render::create_render_provider() }`
- [ ] T007 [P] [US1] Add unit tests for `BrowserlessProvider` in `node-agent/src/capability/render/browserless.rs`: (1) test request body construction (URL, gotoOptions), (2) test Authorization header is added when token is set and omitted when None, (3) test successful response parsing (200 with HTML body), (4) test error mapping (408→Timeout, 500→RenderFailed, 503→ServiceUnavailable, connection error→ServiceUnavailable). Use `mockito` or inline mock HTTP server if available, otherwise test the request/response logic with unit-testable helper functions
- [ ] T008 [P] [US1] Add unit tests for `create_render_provider()` factory in `node-agent/src/capability/render/mod.rs`: (1) `RENDER_PROVIDER=browserless` + `BROWSERLESS_URL` set → returns Some(BrowserlessProvider), (2) `RENDER_PROVIDER=none` → returns None, (3) no env vars set → returns None, (4) `BROWSERLESS_URL` set without `RENDER_PROVIDER` → auto-detects as Browserless

**Checkpoint**: At this point, fetching a JS-rendered page with a running Browserless instance returns fully rendered content. Static pages still work. `rendered` flag is present in output.

---

## Phase 4: User Story 2 — Graceful Fallback on Rendering Failure (Priority: P2)

**Goal**: When JS rendering fails or times out, the system returns raw HTML content (same as today) instead of an error.

**Independent Test**: Stop the Browserless container, fetch a page, verify raw HTML content is returned with `rendered: false` and no error.

### Implementation for User Story 2

- [ ] T009 [US2] Review and harden fallback logic in `fetch_url()` in `node-agent/src/capability/fetch/mod.rs`: ensure ALL `RenderError` variants (`Timeout`, `ServiceUnavailable`, `RenderFailed`) are caught and result in (1) warn-level log with provider name, error variant, and URL, (2) continuation to raw HTML fetch path, (3) `rendered = false` in the returned `FetchResult`. Ensure the raw HTTP response body is still available for fallback (the raw fetch must happen before or in parallel with the render attempt, OR the fallback must re-fetch with the existing raw path)
- [ ] T010 [P] [US2] Add unit tests for fallback behavior in `node-agent/src/capability/fetch/mod.rs`: (1) render provider returns `RenderError::Timeout` → `FetchResult` has content from raw HTML and `rendered == false`, (2) render provider returns `RenderError::ServiceUnavailable` → same fallback, (3) render provider returns `RenderError::RenderFailed` → same fallback, (4) render provider is `None` (unconfigured) → raw HTML with `rendered == false`, (5) verify no `CapabilityError` is returned in any fallback case

**Checkpoint**: Rendering failures never propagate as errors. The system always returns content.

---

## Phase 5: User Story 3 — Rendering Opt-In Control (Priority: P3)

**Goal**: The agent can explicitly control whether JS rendering is attempted via the `render` parameter.

**Independent Test**: Call `web_fetch` with `render: false` on a JS-rendered page and verify raw HTML is returned; call with `render: true` and verify rendered content is returned.

### Implementation for User Story 3

- [ ] T011 [US3] Add `render` boolean parameter to `WebFetchCapability.input_schema()` in `node-agent/src/capability/builtin.rs` per the contract in `specs/072-web-fetch-js-rendering/contracts/web-fetch-tool-v2.md`: `{"type": "boolean", "description": "Whether to execute JavaScript and render the page before extracting content. Default: true. Set to false for known-static pages to reduce latency.", "default": true}`
- [ ] T012 [US3] Update `WebFetchCapability.description()` in `node-agent/src/capability/builtin.rs` to mention JS rendering: `"Fetch a web page and return its content as Markdown (for HTML) or raw text (for JSON, XML, CSV, plain text). JavaScript-rendered pages are fully rendered before content extraction. Use this to read the full content of a URL you already know. Supports only public http:// and https:// pages."`
- [ ] T013 [P] [US3] Add unit tests for render parameter behavior in `node-agent/src/capability/builtin.rs` or `node-agent/src/capability/fetch/mod.rs`: (1) no `render` param in input → defaults to `true`, (2) `render: false` → rendering is skipped even when provider is available, (3) `render: true` → rendering is attempted

**Checkpoint**: All three user stories are independently functional. Agents have full control over rendering behavior.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Docker setup, code quality, backward compatibility verification.

- [ ] T014 [P] Create Docker Compose snippet for Browserless in `docker/docker-compose.browserless.yml` with `ghcr.io/browserless/chromium` image, port 3000, `MAX_CONCURRENT_SESSIONS=5`, `TIMEOUT=30000` environment variables. Add a brief comment explaining how to start it for local development
- [ ] T015 Run `cargo fmt` on all modified and new files in `node-agent/`
- [ ] T016 Run `cargo clippy` on `node-agent/` and fix any warnings
- [ ] T017 Verify all existing `web_fetch` unit tests in `node-agent/src/capability/fetch/mod.rs` pass without modification (backward compatibility per SC-005)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup completion — BLOCKS all user stories
- **User Story 1 (Phase 3)**: Depends on Foundational phase (T002, T003)
- **User Story 2 (Phase 4)**: Depends on US1 (T005 integration must exist before fallback can be hardened)
- **User Story 3 (Phase 5)**: Depends on US1 (T006 must exist to wire the render parameter)
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Can start after Foundational (Phase 2) — No dependencies on other stories
- **User Story 2 (P2)**: Depends on US1 T005 (fetch_url integration) being in place — tests the error paths
- **User Story 3 (P3)**: Depends on US1 T006 (WebFetchCapability restructure) being in place — adds parameter to existing structure

### Within Each User Story

- Models/types before services (T004 before T005)
- Integration before output wiring (T005 before T006)
- Implementation before tests (T004 before T007)

### Parallel Opportunities

- T002 and T003 can run in parallel (different files)
- T004 can run in parallel with T005 setup (different files: browserless.rs vs fetch/mod.rs)
- T007 and T008 can run in parallel (different test files)
- T010 can run in parallel within Phase 4
- T013 can run in parallel within Phase 5
- T014 can run in parallel with any Phase 6 task

---

## Parallel Example: User Story 1

```bash
# After Phase 2 is complete, launch in parallel:
Task: "Implement BrowserlessProvider in render/browserless.rs"         # T004
# (T005 modifies fetch/mod.rs — runs after T004)
# (T006 modifies builtin.rs — runs after T005)

# After T004 and T006 complete, launch tests in parallel:
Task: "Unit tests for BrowserlessProvider in render/browserless.rs"    # T007
Task: "Unit tests for render factory in render/mod.rs"                 # T008
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001)
2. Complete Phase 2: Foundational (T002, T003)
3. Complete Phase 3: User Story 1 (T004–T008)
4. **STOP and VALIDATE**: Test with a running Browserless instance — fetch a JS-rendered page and verify full content is returned
5. Deploy/demo if ready

### Incremental Delivery

1. Complete Setup + Foundational → Foundation ready
2. Add User Story 1 → Test independently → Deploy/Demo (MVP!)
3. Add User Story 2 → Verify fallback resilience → Deploy/Demo
4. Add User Story 3 → Verify opt-in control → Deploy/Demo
5. Polish → Final quality pass

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- All rendering failures are caught and result in fallback — no new error types exposed to agents
- The `render` parameter defaults to `true` per clarification (always-render)
- Non-HTML content types are never rendered regardless of the `render` parameter
- Existing `fetch_url()` unit tests must continue to pass — the new parameters have backward-compatible defaults
- Docker setup (T014) is for development convenience — Browserless is an optional dependency
