# Tasks: Web Fetch Capability

**Input**: Design documents from `/specs/071-web-fetch-capability/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md, data-model.md, contracts/

**Tests**: Included — FR-014 explicitly requires unit tests for HTML-to-Markdown conversion, SSRF blocking, URL validation, content-type routing, and truncation.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Add new dependency and create module skeleton

- [X] T001 Add `fast_html2md` dependency (with `stream` feature) to `node-agent/Cargo.toml`
- [X] T002 Create `node-agent/src/capability/fetch/` module directory and declare `pub mod fetch;` in `node-agent/src/capability/mod.rs`

---

## Phase 2: Foundational (SSRF + Fetch Infrastructure)

**Purpose**: Core fetch infrastructure that MUST be complete before the capability can be implemented

**CRITICAL**: No user story work can begin until this phase is complete

- [X] T003 Implement SSRF protection in `node-agent/src/capability/fetch/ssrf.rs` — `is_blocked_ip(ip: IpAddr) -> bool` function checking loopback (127.0.0.0/8, ::1), private (10/8, 172.16/12, 192.168/16), link-local (169.254/16, fe80::/10), and unspecified (0.0.0.0/8) ranges
- [X] T004 Implement fetch orchestration in `node-agent/src/capability/fetch/mod.rs` — URL validation (scheme check, length), DNS pre-resolution via `tokio::net::lookup_host()`, SSRF check on resolved IPs, HTTP client with reqwest `resolve()` pinning, content-type routing (HTML→Markdown via fast_html2md, text/json/xml/csv→as-is, binary→reject), streaming download with 5 MB limit, content truncation at max_length

**Checkpoint**: Fetch infrastructure ready — capability implementation can now begin

---

## Phase 3: User Story 1 — Agent Fetches a Web Page (Priority: P1) MVP

**Goal**: An AI agent can call `web_fetch` with a URL and receive page content as Markdown (HTML) or raw text (JSON/XML/CSV/plain text)

**Independent Test**: `cargo test -- web_fetch` — all unit tests pass for SSRF blocking, URL validation, content-type routing, HTML-to-Markdown conversion, and truncation

### Implementation for User Story 1

- [X] T005 [US1] Implement `WebFetchCapability` struct and `Capability` trait in `node-agent/src/capability/builtin.rs` — struct fields (client, max_download_bytes, max_content_chars), `name()` returns "web_fetch", `description()` per contracts/web-fetch-tool.md, `input_schema()` and `output_schema()` per contracts/web-fetch-tool.md, `execute()` delegates to fetch module, error mapping to CapabilityError variants (InvalidInput, Transient, Permanent) per data-model.md error table
- [X] T006 [US1] Register `web_fetch` capability in `CapabilityRegistry::new()` in `node-agent/src/capability/mod.rs`

### Tests for User Story 1

- [X] T007 [US1] Write unit tests for web_fetch in `node-agent/tests/capability_test.rs` — SSRF blocking (localhost, private IPs, link-local, cloud metadata 169.254.169.254), URL validation (reject non-HTTP schemes, empty URL, too-long URL), content-type routing (HTML→Markdown, JSON→as-is, binary→reject), HTML-to-Markdown conversion (tables, headings, links, lists, scripts/styles stripped), content truncation at max_length with truncated flag
- [X] T008 [US1] Compile and run all web_fetch tests via `cargo test -- web_fetch`

**Checkpoint**: At this point, User Story 1 should be fully functional and testable independently

---

## Phase 4: User Story 2 — Permission-Gated Access (Priority: P2)

**Goal**: `web_fetch` permission registered in control plane, assigned to Analyst and Developer roles only

**Independent Test**: Query `platform_permissions` table for `web_fetch` row; verify Analyst and Developer roles have `web_fetch` in their permission set; verify Designer/Architect/Merge Master do not

### Implementation for User Story 2

- [X] T009 [P] [US2] Create Flyway migration `control-plane/src/main/resources/db/migration/V028__add_web_fetch_permission.sql` — INSERT into `platform_permissions` (id='web_fetch', label='Web Fetch', description='Fetch and read web page content', category='operational'), INSERT into `project_agent_role_permissions` for Analyst and Developer roles (follow V024/V025 pattern)
- [X] T010 [P] [US2] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/PermissionCatalog.scala` — add `WebFetch` permission val (id="web_fetch", label="Web Fetch", description="Fetch and read web page content", category="operational"), add to `all` list, add to Analyst and Developer in `defaultPermissionsForRole`
- [X] T011 [US2] Verify control plane compiles via `sbt compile` (Docker or local)

**Checkpoint**: At this point, User Stories 1 AND 2 should both work independently

---

## Phase 5: User Story 3 — Architecture Documentation (Priority: P3)

**Goal**: ADR and architecture docs updated to reflect the new `web_fetch` capability

**Independent Test**: Read ADR-0015 and architecture doc 06 — `web_fetch` is documented with its purpose, input/output contract, and capability registry entry

### Implementation for User Story 3

- [X] T012 [P] [US3] Update `docs/ADR/0015-capability-model.md` — add `web_fetch` to the built-in capability table with description: "Fetch a web page and return content as Markdown (HTML) or raw text (JSON/XML/plain text)"
- [X] T013 [P] [US3] Update `docs/architecture/06-internet-search.md` — add `web_fetch` section documenting the tool's purpose, input/output contract (from contracts/web-fetch-tool.md), SSRF protection, content-type routing, and relationship to `internet_search`

**Checkpoint**: All user stories should now be independently functional

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation across all stories

- [ ] T014 Run full test suite (`cargo test` in node-agent) and verify no regressions
- [ ] T015 Run quickstart.md validation scenarios (manual integration tests 1-5)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup completion — BLOCKS User Story 1
- **User Story 1 (Phase 3)**: Depends on Foundational phase completion
- **User Story 2 (Phase 4)**: Independent of Phases 2-3 (different project: Scala vs Rust). Can run in parallel with US1
- **User Story 3 (Phase 5)**: Independent of all implementation phases. Can run in parallel with US1/US2
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **User Story 1 (P1)**: Depends on Phase 2 (fetch infrastructure). Core Rust implementation.
- **User Story 2 (P2)**: No dependencies on other stories. Purely control-plane Scala/SQL.
- **User Story 3 (P3)**: No dependencies on other stories. Documentation only.

### Within Each User Story

- Implementation before tests (Rust requires compilable types for test imports)
- Core module before capability struct
- Capability struct before registry registration
- All implementation before test verification

### Parallel Opportunities

- T009 and T010 can run in parallel (different files: SQL migration vs Scala source)
- T012 and T013 can run in parallel (different doc files)
- US2 (Phase 4) and US3 (Phase 5) can run in parallel with US1 (Phase 3) — entirely different projects/files

---

## Parallel Example: User Story 2 + User Story 3

```bash
# These can run in parallel since they touch completely different files:
# US2 — Control plane (Scala/SQL):
Task: "Create V028 migration in control-plane/.../V028__add_web_fetch_permission.sql"
Task: "Update PermissionCatalog.scala"

# US3 — Documentation (Markdown):
Task: "Update ADR 0015-capability-model.md"
Task: "Update architecture doc 06-internet-search.md"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T002)
2. Complete Phase 2: Foundational SSRF + fetch infrastructure (T003-T004)
3. Complete Phase 3: User Story 1 — capability + tests (T005-T008)
4. **STOP and VALIDATE**: `cargo test -- web_fetch` passes
5. Core capability is functional — agents can fetch web pages

### Incremental Delivery

1. Setup + Foundational → Fetch infrastructure ready
2. Add User Story 1 → Test with `cargo test` → MVP complete
3. Add User Story 2 → Verify `sbt compile` → Permission gating active
4. Add User Story 3 → Review docs → Full feature documented
5. Polish → Full test suite + quickstart validation

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- US2 and US3 are independent of US1 and can be done in any order after Setup
- Tests in T007 cover FR-014 requirements explicitly (HTML-to-Markdown conversion tests)
- Commit after each task or logical group
- Stop at any checkpoint to validate story independently
