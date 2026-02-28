# Tasks: SearXNG Search Provider

**Input**: Design documents from `/specs/070-searxng-search-provider/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, contracts/searxng-api.md

**Tests**: Included — the constitution mandates unit tests for business logic. Unit tests for JSON response parsing are required by FR-011.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: User Story 1 — SearXNG Provider Implementation (Priority: P1) MVP

**Goal**: Replace the stub `SearxngProvider` with a real implementation that calls SearXNG's JSON API, including optional Bearer token authentication and comprehensive error handling.

**Independent Test**: Set `SEARCH_PROVIDER=searxng`, `SEARXNG_URL=http://localhost:8080`, start a SearXNG instance, and verify the agent returns search results. Unit tests validate JSON parsing without a live instance.

### Implementation for User Story 1

- [ ] T001 [US1] Replace the stub implementation in `node-agent/src/capability/search/searxng.rs`. The `SearxngProvider` struct must hold three fields: `client: reqwest::Client` (with 15s timeout and `orthanc-agent/0.1` user-agent), `base_url: String` (from `SEARXNG_URL` env var), and `api_key: Option<String>` (from `SEARXNG_API_KEY`). Add a `new(base_url: String, api_key: Option<String>) -> Self` constructor. Add serde deserialization structs: `SearxngApiResponse { results: Vec<SearxngApiResult> }` and `SearxngApiResult { title: String, url: String, content: Option<String> }` — use `#[serde(default)]` on optional fields, do NOT use `deny_unknown_fields`. Add a `pub fn parse_response(body: &str, max_results: usize) -> Vec<SearchResult>` helper that deserializes the JSON, filters results with empty URL or title, truncates fields (title: 200, url: 2048, snippet: 500), and maps `content` → `snippet`. Add a private `truncate_str()` helper matching the pattern in `brave.rs`.
- [ ] T002 [US1] Implement `SearchProvider::search()` for `SearxngProvider` in `node-agent/src/capability/search/searxng.rs`. The method must: (a) build the URL as `{base_url}/search` with query params `q`, `format=json`, `categories=general`, `pageno=1`, (b) if `self.api_key` is `Some`, add `Authorization: Bearer {key}` header, (c) add `Accept: application/json` header, (d) send GET request via `self.client`, (e) map reqwest errors (timeout, connection) to `SearchError::Transient`, (f) map HTTP status codes: 401/403 → Transient with auth error message, 429 → Transient with rate limit message, 5xx → Transient with server error, (g) read body, call `Self::parse_response()`, (h) return `SearchResponse { results, query }`.
- [ ] T003 [US1] Add unit tests in `node-agent/src/capability/search/searxng.rs` under `#[cfg(test)] mod tests`. Write at least 6 tests for `parse_response()`: (a) `test_parse_basic_response` — 2 results with title/url/content, verify all fields mapped correctly, (b) `test_parse_empty_results` — `{"results":[]}` returns empty vec, (c) `test_parse_malformed_json` — invalid JSON returns empty vec (not panic), (d) `test_parse_missing_content` — result with no `content` field maps snippet to `""`, (e) `test_parse_respects_max_results` — 3 results with `max_results=2` returns only 2, (f) `test_parse_filters_empty_url` — results with empty url are skipped, (g) `test_parse_truncates_long_snippet` — snippet >500 chars is truncated with `...` suffix.
- [ ] T004 [US1] Update `create_search_provider()` in `node-agent/src/capability/search/mod.rs`. Replace the existing `Ok("searxng") => Box::new(searxng::SearxngProvider::new())` arm with: read `SEARXNG_URL` env var (panic with message `"SEARXNG_URL is required when SEARCH_PROVIDER=searxng"` if missing), read optional `SEARXNG_API_KEY`, call `Box::new(searxng::SearxngProvider::new(url, api_key))` where `api_key` is `Option<String>`.
- [ ] T005 [US1] Run `cargo build` and `cargo test` from `node-agent/` directory to verify compilation and all tests pass (existing Brave/DuckDuckGo tests must remain green).

**Checkpoint**: SearXNG provider works end-to-end with `SEARCH_PROVIDER=searxng`. Unit tests validate parsing. Existing providers unchanged.

---

## Phase 2: User Story 2 — SearXNG Docker Deployment (Priority: P2)

**Goal**: Provide a turnkey Docker image that bundles SearXNG with an nginx auth proxy, deployable with a single `docker run` command.

**Independent Test**: Build the Docker image, run with `SEARXNG_SECRET_KEY=test`, verify auth enforcement.

### Implementation for User Story 2

- [ ] T006 [P] [US2] Create `docker/searxng-nginx.conf.template` with the following nginx configuration: (a) `events` block with `worker_connections 1024`, (b) `http` block containing a `map $http_authorization $auth_valid` that matches `"Bearer ${BEARER_SECRET}"` → 1, default → 0, (c) `server` listening on port 8080, (d) `location /` that: checks `$skip_auth` (set from `${BEARER_SECRET}`), if empty bypasses auth with `proxy_pass http://127.0.0.1:8888` + `break`, if auth required and `$auth_valid = 0` returns `403 '{"error":"forbidden"}\n'`, otherwise proxies to `http://127.0.0.1:8888` with standard proxy headers (`Host`, `X-Real-IP`, `X-Forwarded-For`).
- [ ] T007 [P] [US2] Create `docker/searxng-entrypoint.sh` shell script. The script must: (a) `#!/bin/sh` with `set -e`, (b) map `SEARXNG_SECRET_KEY` to `BEARER_SECRET` for nginx: `export BEARER_SECRET="${SEARXNG_SECRET_KEY:-}"`, (c) run `envsubst '${BEARER_SECRET}' < /etc/nginx/nginx.conf.template > /etc/nginx/nginx.conf`, (d) patch SearXNG `settings.yml` to enable JSON format: use `sed` to add `json` to `formats` list if not present, or write a minimal settings overlay, (e) if `BEARER_SECRET` is empty, log a warning: `"WARNING: No SEARXNG_SECRET_KEY set — auth disabled"`, (f) start nginx in background: `nginx`, (g) exec SearXNG: `exec /usr/local/searxng/dockerfiles/docker-entrypoint.sh`. Make the script executable (`chmod +x`).
- [ ] T008 [US2] Create `docker/searxng.Dockerfile`. The Dockerfile must: (a) `FROM searxng/searxng:latest`, (b) install nginx: `RUN apk add --no-cache nginx`, (c) `COPY docker/searxng-nginx.conf.template /etc/nginx/nginx.conf.template`, (d) `COPY docker/searxng-entrypoint.sh /usr/local/bin/searxng-entrypoint.sh`, (e) `RUN chmod +x /usr/local/bin/searxng-entrypoint.sh`, (f) create SearXNG settings overlay to enable JSON format (write a `settings.yml` that sets `search.formats: [html, json]` and `server.limiter: false`), (g) `EXPOSE 8080`, (h) `ENTRYPOINT ["/usr/local/bin/searxng-entrypoint.sh"]`.
- [ ] T009 [US2] Manually verify Docker deployment: (a) build with `docker build -f docker/searxng.Dockerfile -t orthanc-searxng .`, (b) run with auth: `docker run -d -e SEARXNG_SECRET_KEY=test -p 8080:8080 orthanc-searxng`, (c) wait ~10s for SearXNG to start, (d) verify 403 without auth: `curl -s -o /dev/null -w "%{http_code}" http://localhost:8080/search?q=test&format=json`, (e) verify 200 with auth: `curl -s -H "Authorization: Bearer test" "http://localhost:8080/search?q=test&format=json"`, (f) stop and rerun without secret to verify open access.

**Checkpoint**: Docker image builds and works with Bearer auth. Operators can deploy SearXNG with a single command.

---

## Phase 3: User Story 3 — Auto-Detection in Provider Factory (Priority: P3)

**Goal**: When `SEARXNG_URL` is set but `SEARCH_PROVIDER` is not, the factory auto-selects SearXNG (after Brave, before DuckDuckGo).

**Independent Test**: Set `SEARXNG_URL` without `SEARCH_PROVIDER`, verify SearXNG is selected.

### Implementation for User Story 3

- [ ] T010 [US3] Update the auto-detection fallback branch in `create_search_provider()` in `node-agent/src/capability/search/mod.rs`. In the `_ =>` match arm, after the existing `if let Ok(api_key) = std::env::var("BRAVE_SEARCH_API_KEY")` block, add an `else if let Ok(url) = std::env::var("SEARXNG_URL")` block that creates `SearxngProvider::new(url, std::env::var("SEARXNG_API_KEY").ok())`. The DuckDuckGo fallback becomes the final `else` branch. This preserves the priority: Brave > SearXNG > DuckDuckGo.
- [ ] T011 [US3] Manually verify: set `SEARXNG_URL=http://localhost:8080` without `SEARCH_PROVIDER`, start the node agent, confirm it logs/uses SearXNG provider. Then set `BRAVE_SEARCH_API_KEY=test` alongside `SEARXNG_URL`, confirm Brave is selected.

**Checkpoint**: All three user stories complete. Provider factory supports explicit selection and auto-detection.

---

## Phase 4: Polish & Cross-Cutting Concerns

**Purpose**: Final validation, formatting, documentation, and quickstart verification.

- [ ] T012 Run `cargo fmt --check` from `node-agent/` to verify code formatting. Fix any issues with `cargo fmt`.
- [ ] T013 Run `cargo clippy` from `node-agent/` to verify no warnings. Fix any clippy suggestions.
- [ ] T014 Write `docs/architecture/internet_search.md` documenting the internet search capability architecture. The document must cover: (a) **Overview** — what the internet search capability does and how it fits into the agent tool system, (b) **SearchProvider trait** — the pluggable interface (`search()` method, `SearchResult`/`SearchResponse`/`SearchError` types), (c) **Provider descriptions** — one section per provider: **Brave Search** (API-key-based, `BRAVE_SEARCH_API_KEY`, calls `api.search.brave.com`, best for production), **DuckDuckGo** (no key needed, HTML scraping via VQD token + d.js endpoint, fallback when no API key available, may be rate-limited on datacenter IPs), **SearXNG** (self-hosted meta-search engine, `SEARXNG_URL` + optional `SEARXNG_API_KEY`, calls `/search?format=json`, Docker image with nginx auth proxy available at `docker/searxng.Dockerfile`), (d) **Provider selection** — how `create_search_provider()` works: explicit via `SEARCH_PROVIDER` env var, or auto-detection priority (Brave > SearXNG > DuckDuckGo), (e) **Environment variables** — table of all env vars (`SEARCH_PROVIDER`, `BRAVE_SEARCH_API_KEY`, `SEARXNG_URL`, `SEARXNG_API_KEY`, `SEARXNG_SECRET_KEY`) with descriptions, (f) **Docker deployment** — brief reference to `docker/searxng.Dockerfile` with build/run commands and auth explanation.
- [ ] T015 Run quickstart.md validation: follow the manual testing steps in `specs/070-searxng-search-provider/quickstart.md` and confirm all pass.

---

## Dependencies & Execution Order

### Phase Dependencies

- **User Story 1 (Phase 1)**: No dependencies — starts immediately. BLOCKS US3 (factory changes).
- **User Story 2 (Phase 2)**: No dependencies on US1 — Docker files are independent. Can run in parallel with US1.
- **User Story 3 (Phase 3)**: Depends on US1 (T004 creates the factory arm that T010 modifies for auto-detection).
- **Polish (Phase 4)**: Depends on all user stories being complete.

### Within Each User Story

- T001 → T002 → T003 (sequential: struct → trait impl → tests, same file)
- T004 depends on T001 (needs new constructor signature)
- T005 depends on T003 + T004 (verifies everything compiles and tests pass)
- T006 and T007 can run in parallel (different files)
- T008 depends on T006 + T007 (Dockerfile copies both files)
- T010 depends on T004 (modifies the same function)

### Parallel Opportunities

```text
Phase 1 (US1):  T001 → T002 → T003 → T004 → T005

Phase 2 (US2):  T006 ─┐
                T007 ─┤→ T008 → T009

Phase 1 & 2 can run in parallel (different file sets):
  US1: searxng.rs + mod.rs (Rust)
  US2: docker/* (Docker/nginx/shell)

Phase 3 (US3):  T010 → T011  (after T004)

Phase 4:        T012 ─┐
                T013 ─┤→ T014 → T015

```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: SearXNG provider implementation (T001-T005)
2. **STOP and VALIDATE**: Run `cargo test`, verify unit tests pass
3. This alone enables internet search via self-hosted SearXNG

### Incremental Delivery

1. Phase 1 (US1: Rust provider) → Deploy → SearXNG search works with explicit `SEARCH_PROVIDER=searxng`
2. Phase 2 (US2: Docker image) → Deploy → Turnkey deployment for operators
3. Phase 3 (US3: auto-detection) → Deploy → Simpler configuration
4. Each phase adds value without breaking previous work

### Parallel Strategy

US1 (Rust) and US2 (Docker) can be implemented simultaneously since they modify completely different file sets.

---

## Notes

- No new Rust crate dependencies — only `reqwest`, `serde`, `serde_json`, `async-trait` (all existing)
- 2 existing files modified: `searxng.rs` (replace stub), `mod.rs` (factory update)
- 4 new files created: `docker/searxng.Dockerfile`, `docker/searxng-nginx.conf.template`, `docker/searxng-entrypoint.sh`, `docs/architecture/internet_search.md`
- SearXNG JSON API uses `content` for the snippet field (not `description` or `snippet`)
- The Docker image uses a single container (searxng + nginx), not docker-compose
- `SEARXNG_API_KEY` (Rust) and `SEARXNG_SECRET_KEY` (Docker) are separate env vars but should have the same value in production
