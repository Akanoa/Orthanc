# Tasks: Internet Search Capability

**Input**: Design documents from `/specs/068-internet-search-capability/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Tests**: Included — constitution mandates automated tests for all business logic.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

- **Node agent**: `node-agent/src/`, `node-agent/tests/` from repository root

---

## Phase 1: Setup

**Purpose**: Add dependency and create module structure

- [X] T001 Add `scraper` dependency to `node-agent/Cargo.toml`
- [X] T002 Create `node-agent/src/capability/search/` module directory with `mod.rs`, `duckduckgo.rs`, `searxng.rs`
- [X] T003 Add `pub mod search;` to `node-agent/src/capability/mod.rs`

---

## Phase 2: Foundational (SearchProvider Trait & Types)

**Purpose**: Define the pluggable trait and shared types that all user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [X] T004 Define `SearchProvider` trait, `SearchResult`, `SearchResponse`, `SearchError` types in `node-agent/src/capability/search/mod.rs`
- [X] T005 Implement `DuckDuckGoProvider` struct with HTML parsing in `node-agent/src/capability/search/duckduckgo.rs` — parse `https://html.duckduckgo.com/html/?q={query}` using `scraper` crate, extract title (`.result__a`), URL (href), snippet (`.result__snippet`); set browser-like User-Agent header; handle HTTP 202 as rate-limit (return `SearchError::Transient`)
- [X] T006 Stub `SearxngProvider` in `node-agent/src/capability/search/searxng.rs` — struct definition + `SearchProvider` impl that returns `SearchError::Transient { message: "SearXNG provider not yet implemented" }`
- [X] T007 Implement `create_search_provider()` factory function in `node-agent/src/capability/search/mod.rs` — read `SEARCH_PROVIDER` env var, return `DuckDuckGoProvider` by default or `SearxngProvider` for `"searxng"`
- [X] T008 Add `InternetSearchCapability` struct (holding `Box<dyn SearchProvider>`) to `node-agent/src/capability/builtin.rs` — implement all 5 `Capability` trait methods: `name()` → `"internet_search"`, `description()` with usage guidance for the AI, `input_schema()` with `query` (required, string) and `max_results` (optional, integer 1-10, default 5), `output_schema()` with results array, `execute()` delegating to the provider
- [X] T009 Register `InternetSearchCapability` in `register_builtins()` in `node-agent/src/capability/builtin.rs` — call `create_search_provider()` and pass to constructor

**Checkpoint**: Foundation ready — `cargo build` passes, `internet_search` capability registered in the registry

---

## Phase 3: User Story 1 — Agent Performs a Web Search (Priority: P1) MVP

**Goal**: An Analyst agent can invoke `internet_search` with a query and receive structured results (title, URL, snippet) from DuckDuckGo

**Independent Test**: Send a research question to an Analyst agent; verify the response cites web sources

### Tests for User Story 1

- [X] T010 [P] [US1] Unit test: `DuckDuckGoProvider` parses a sample HTML response into `SearchResult` list — use a hardcoded HTML fixture matching DuckDuckGo's `.result__body` structure in `node-agent/tests/capability_test.rs`
- [X] T011 [P] [US1] Unit test: `InternetSearchCapability` returns correct JSON output structure when given mock `SearchProvider` results — verify `results` array, `result_count`, `query` fields in `node-agent/tests/capability_test.rs`
- [X] T012 [P] [US1] Unit test: `internet_search` tool definition appears in registry when whitelisted, absent when not — reuse existing whitelist test pattern in `node-agent/tests/capability_test.rs`

### Implementation for User Story 1

- [X] T013 [US1] Implement `execute()` in `InternetSearchCapability` in `node-agent/src/capability/builtin.rs` — extract `query` and `max_results` from input JSON, delegate to `self.provider.search()`, build output JSON with `results`, `result_count`, `query` fields
- [X] T014 [US1] Implement result sanitization in `node-agent/src/capability/search/duckduckgo.rs` — strip HTML tags from title and snippet, truncate snippet to 500 chars, truncate title to 200 chars, limit URL to 2048 chars

**Checkpoint**: `cargo test internet_search` passes. The Analyst role gets the `internet_search` tool in its definitions. A real search query returns structured results.

---

## Phase 4: User Story 2 — Graceful Error Handling (Priority: P2)

**Goal**: Search failures (network error, rate limit, timeout) return structured errors that the agent can act on (retry or inform user)

**Independent Test**: Simulate provider failures; verify the agent receives clear errors and continues the conversation

### Tests for User Story 2

- [X] T015 [P] [US2] Unit test: `DuckDuckGoProvider` returns `SearchError::Transient` on HTTP 202 (rate limit) in `node-agent/tests/capability_test.rs`
- [X] T016 [P] [US2] Unit test: `InternetSearchCapability` maps `SearchError::Transient` to `CapabilityError::Transient` and `SearchError::InvalidQuery` to `CapabilityError::InvalidInput` in `node-agent/tests/capability_test.rs`
- [X] T017 [P] [US2] Unit test: empty/whitespace query returns `CapabilityError::InvalidInput` in `node-agent/tests/capability_test.rs`

### Implementation for User Story 2

- [X] T018 [US2] Add input validation in `InternetSearchCapability.execute()` in `node-agent/src/capability/builtin.rs` — reject empty/whitespace `query` with `CapabilityError::InvalidInput`, reject `query` > 500 chars
- [X] T019 [US2] Add timeout handling in `DuckDuckGoProvider.search()` in `node-agent/src/capability/search/duckduckgo.rs` — set 15-second `reqwest` timeout, map timeout error to `SearchError::Transient`
- [X] T020 [US2] Handle HTTP error codes in `DuckDuckGoProvider.search()` in `node-agent/src/capability/search/duckduckgo.rs` — 202 → `Transient` (rate limit), 403 → `Transient` (blocked), 5xx → `Transient`, connection refused → `Transient` with descriptive messages

**Checkpoint**: Error scenarios produce clean, actionable error messages. The agent receives errors and can continue the conversation.

---

## Phase 5: User Story 3 — Bounded and Relevant Results (Priority: P2)

**Goal**: Results are capped at max_results, snippets truncated, total payload bounded to protect AI context window

**Independent Test**: Perform a broad search; verify result count is bounded, snippets are truncated, fields are all present

### Tests for User Story 3

- [X] T021 [P] [US3] Unit test: `DuckDuckGoProvider` respects `max_results` parameter — parse HTML with 20 results, request 5, get exactly 5 in `node-agent/tests/capability_test.rs`
- [X] T022 [P] [US3] Unit test: snippets > 500 chars are truncated, titles > 200 chars are truncated in `node-agent/tests/capability_test.rs`
- [X] T023 [P] [US3] Unit test: zero results from provider returns `{"results": [], "result_count": 0, "query": "..."}` in `node-agent/tests/capability_test.rs`

### Implementation for User Story 3

- [X] T024 [US3] Enforce `max_results` cap in `DuckDuckGoProvider.search()` in `node-agent/src/capability/search/duckduckgo.rs` — take at most `max_results` from parsed HTML, default 5 if not specified
- [X] T025 [US3] Handle zero-results case in `InternetSearchCapability.execute()` in `node-agent/src/capability/builtin.rs` — return empty results array with `result_count: 0` (not an error)

**Checkpoint**: All three user stories pass independently. `cargo test` green.

---

## Phase 6: Polish & Cross-Cutting Concerns

- [X] T026 Run `cargo fmt` on all modified files in `node-agent/`
- [X] T027 Run `cargo clippy` and fix any warnings in `node-agent/`
- [X] T028 Run full `cargo test` suite to verify no regressions
- [ ] T029 Validate quickstart.md scenarios manually (if node + SearXNG available)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 — BLOCKS all user stories
- **User Story 1 (Phase 3)**: Depends on Phase 2 — delivers MVP
- **User Story 2 (Phase 4)**: Depends on Phase 2 — can run in parallel with US1 (different concerns)
- **User Story 3 (Phase 5)**: Depends on Phase 2 — can run in parallel with US1/US2
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: Can start after Phase 2 — core search functionality
- **US2 (P2)**: Can start after Phase 2 — error handling paths (independent of US1)
- **US3 (P2)**: Can start after Phase 2 — result bounding (independent of US1/US2)

### Within Each User Story

- Tests first (write and verify they fail)
- Implementation tasks in order
- Story complete before checkpoint

### Parallel Opportunities

- T010, T011, T012 (US1 tests) can run in parallel
- T015, T016, T017 (US2 tests) can run in parallel
- T021, T022, T023 (US3 tests) can run in parallel
- After Phase 2: US1, US2, US3 phases can proceed in parallel

---

## Parallel Example: User Story 1

```bash
# Launch all US1 tests together:
Task: "Unit test: DuckDuckGoProvider parses HTML fixture" (T010)
Task: "Unit test: InternetSearchCapability output structure" (T011)
Task: "Unit test: internet_search tool definition whitelist" (T012)

# Then implement sequentially:
Task: "Implement execute() in InternetSearchCapability" (T013)
Task: "Implement result sanitization" (T014)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001–T003)
2. Complete Phase 2: Foundational (T004–T009)
3. Complete Phase 3: User Story 1 (T010–T014)
4. **STOP and VALIDATE**: `cargo test internet_search` — Analyst can search the web
5. Deploy if ready — this alone unblocks the Analyst role

### Incremental Delivery

1. Setup + Foundational → capability registered, compiles
2. Add US1 → Analyst can search → MVP
3. Add US2 → errors handled gracefully → robust
4. Add US3 → results bounded → production-ready
5. Polish → clean code, no warnings, formatted

---

## Notes

- [P] tasks = different files or test functions, no dependencies
- [Story] label maps task to specific user story
- All tests go in `node-agent/tests/capability_test.rs` (existing file, append new test functions)
- DuckDuckGo HTML structure may change — tests use hardcoded fixtures, not live requests
- `cargo fmt` MUST be run before pushing (constitution v1.2.1)
- Commit after each phase or logical group
