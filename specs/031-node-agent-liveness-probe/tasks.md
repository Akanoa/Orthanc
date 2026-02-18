# Tasks: Node Agent Liveness Probe

**Input**: Design documents from `/specs/031-node-agent-liveness-probe/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/health-endpoint.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

## Phase 1: Setup (Dependencies & Module Scaffolding)

**Purpose**: Add HTTP dependencies and create the new module file

- [x] T001 Add `hyper` (features: `http1`, `server`), `hyper-util` (features: `tokio`, `http1`), and `http-body-util` dependencies to `node-agent/Cargo.toml`
- [x] T002 [P] Create empty `node-agent/src/health.rs` module and export it via `pub mod health;` in `node-agent/src/lib.rs`

---

## Phase 2: Foundational (Configuration Plumbing)

**Purpose**: Wire the `health_port` config through CLI → config struct so both user stories can use it

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T003 Add `health_port: u16` field to `AgentConfig` struct in `node-agent/src/config.rs`
- [x] T004 Add `--health-port` CLI argument (env: `ORTHANC_HEALTH_PORT`, default: `8080`) to the `Run` subcommand in `node-agent/src/main.rs` and pass it into `AgentConfig` construction

**Checkpoint**: `cargo build` succeeds with the new dependency and config field

---

## Phase 3: User Story 1 — Hosting Provider Health Check (Priority: P1) MVP

**Goal**: The node agent exposes an HTTP endpoint at `/` returning `200 OK` on a default port, available immediately on process start, shut down gracefully.

**Independent Test**: `cargo run -- run` then `curl http://localhost:8080/` returns `200 OK` with body `OK`

### Implementation for User Story 1

- [x] T005 [US1] Implement `run_health_server(port: u16, shutdown: ShutdownSignal) -> Result<(), String>` in `node-agent/src/health.rs` — bind HTTP/1.1 server on `0.0.0.0:<port>`, respond `200 OK` with body `OK\n` and `Content-Type: text/plain` for path `/`, respond `404 Not Found` for all other paths, accept any HTTP method, shut down when `ShutdownSignal` triggers
- [x] T006 [US1] Integrate health server into `run_daemon()` in `node-agent/src/heartbeat.rs` — spawn the health server as the first `tokio::spawn` task (before credential loading and heartbeat loop spawning), pass a cloned `ShutdownSignal`, await the spawned task during shutdown cleanup
- [x] T007 [US1] Write contract test in `node-agent/tests/health_test.rs` — start `run_health_server` on a random available port, send GET `/` and assert `200 OK` with body `OK\n` and `Content-Type: text/plain`, send GET `/nonexistent` and assert `404 Not Found`, send POST `/` and assert `200 OK` (any method), then trigger shutdown and assert the server stops cleanly

**Checkpoint**: `cargo test` passes, `cargo run -- run` serves `200 OK` on port 8080

---

## Phase 4: User Story 2 — Configurable Liveness Port (Priority: P2)

**Goal**: The operator can configure the health endpoint port via CLI flag or environment variable.

**Independent Test**: `cargo run -- run --health-port 3000` then `curl http://localhost:3000/` returns `200 OK`

### Implementation for User Story 2

- [x] T008 [US2] Write test in `node-agent/tests/health_test.rs` — start `run_health_server` on a specific non-default port (e.g., `9999`), send GET `/` and assert `200 OK`, confirming the server respects the port argument
- [x] T009 [US2] Write test in `node-agent/tests/health_test.rs` — attempt to bind `run_health_server` on a port that is already in use, assert the function returns an error with a message containing the port number

**Checkpoint**: `cargo test` passes, agent can be started with custom ports and fails clearly on port conflicts

---

## Phase 5: Polish & Cross-Cutting Concerns

**Purpose**: Final validation and cleanup

- [x] T010 Run `cargo clippy` and fix any warnings introduced by the new code
- [x] T011 Run full `cargo test` and confirm all existing tests still pass alongside new health tests

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (deps must be in Cargo.toml, module must exist)
- **User Story 1 (Phase 3)**: Depends on Phase 2 (needs `health_port` in config)
- **User Story 2 (Phase 4)**: Depends on Phase 3 (health server must exist to test port config)
- **Polish (Phase 5)**: Depends on all user stories being complete

### Within Each Phase

- T001 and T002 can run in parallel (different files)
- T003 and T004 are sequential (T004 uses the field added by T003)
- T005 → T006 → T007 are sequential (implement → integrate → test)
- T008 and T009 can run in parallel (independent test cases in same file)

### Parallel Opportunities

```text
Phase 1:  T001 ──┐
          T002 ──┤ (parallel — different files)
                 ↓
Phase 2:  T003 → T004 (sequential — same struct used)
                 ↓
Phase 3:  T005 → T006 → T007 (sequential — build → integrate → test)
                 ↓
Phase 4:  T008 ──┐
          T009 ──┤ (parallel — independent tests)
                 ↓
Phase 5:  T010 → T011 (sequential — fix then verify)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001–T002)
2. Complete Phase 2: Foundational (T003–T004)
3. Complete Phase 3: User Story 1 (T005–T007)
4. **STOP and VALIDATE**: `curl http://localhost:8080/` → `200 OK`
5. This is a fully deployable MVP — the hosting provider health check works

### Incremental Delivery

1. Setup + Foundational → Agent compiles with new deps and config
2. User Story 1 → Health endpoint works on default port (MVP!)
3. User Story 2 → Port is configurable, error on conflict
4. Polish → Clean clippy, full test suite green

---

## Notes

- Total tasks: **11**
- Tasks per user story: US1 = 3, US2 = 2
- Setup/Foundational: 4 tasks, Polish: 2 tasks
- The feature is small enough that sequential execution (P1 → P2) is the natural path
- Commit after each phase completion
