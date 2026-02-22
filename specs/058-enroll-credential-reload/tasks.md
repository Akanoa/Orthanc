# Tasks: Enrollment Credential Hot-Reload

**Input**: Design documents from `/specs/058-enroll-credential-reload/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md, data-model.md

**Tests**: Included per constitution mandate (unit tests MANDATORY for all business logic).

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

- **Single project**: `node-agent/src/` at repository root
- Tests inline via `#[cfg(test)] mod tests` (Rust convention)

---

## Phase 1: Setup

**Purpose**: CLI configuration and module registration for the new feature

- [x] T001 Add `--credential-poll-interval` CLI arg (default: 30, env: `ORTHANC_CREDENTIAL_POLL_INTERVAL`) to `Command::Run` in `node-agent/src/main.rs` and add `credential_poll_interval: Duration` field to `AgentConfig` in `node-agent/src/config.rs`. Convert from seconds to Duration in the match arm, same pattern as `heartbeat_interval`.
- [x] T002 Register new modules `pid` and `watcher` via `mod pid;` and `mod watcher;` declarations in `node-agent/src/main.rs`. Create empty placeholder files `node-agent/src/pid.rs` and `node-agent/src/watcher.rs` so the project compiles.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core building blocks that ALL user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T003 Create `node-agent/src/pid.rs` — Implement `PidFile` struct with: `write(credential_dir)` (atomic write via temp file + rename, `0600` perms on Unix via `#[cfg(unix)]`), `read(credential_dir) -> Option<u32>` (parse PID from `.daemon.pid`), `remove(credential_dir)` (best-effort delete), `signal_daemon(credential_dir)` (read PID, validate alive via `kill(pid, 0)` on Unix, send SIGHUP; on Windows `#[cfg(windows)]` log debug and return Ok). Implement `PidGuard` Drop wrapper that calls `remove()` on drop for automatic cleanup.
- [x] T004 [P] Add `CredentialSnapshot` and `CredentialDiff` to `node-agent/src/credential.rs` — `CredentialSnapshot` holds `HashMap<Uuid, SystemTime>`. Implement `CredentialSnapshot::scan(credential_dir) -> Self` (iterate `read_dir`, filter valid UUID directory names, check all 4 files exist via `is_complete()`, record `enrollment.json` mtime). Implement `CredentialSnapshot::diff(&self, &other) -> CredentialDiff` returning `added: Vec<Uuid>`, `changed: Vec<Uuid>`, `removed: Vec<Uuid>`. Add `CredentialStore::is_complete(project_dir) -> bool` helper checking existence of `client-cert.pem`, `client-key.pem`, `ca-cert.pem`, `enrollment.json`.
- [x] T005 [P] Add SIGHUP reload signal function to `node-agent/src/shutdown.rs` — Create `pub async fn reload_signal() -> mpsc::Receiver<()>` that: on Unix registers `tokio::signal::unix::signal(SignalKind::hangup())` and forwards each signal to an `mpsc::channel(1)` sender in a spawned task; on Windows returns a receiver whose sender is immediately dropped (never fires). The channel is bounded(1) so multiple rapid SIGHUPs coalesce into one scan.

**Checkpoint**: Foundation ready — PID file, credential scanning, and SIGHUP handler available

---

## Phase 3: User Story 1 - Enroll a New Project on a Running Node (Priority: P1) MVP

**Goal**: A running daemon automatically detects new enrollment credentials and starts heartbeating to the new project without restart. Signal path provides near-instant detection; polling is the fallback.

**Independent Test**: Enroll into a new project while daemon is running → verify heartbeat stream appears within seconds (signal) or within poll interval (fallback).

### Implementation for User Story 1

- [x] T006 [US1] Create `node-agent/src/watcher.rs` — Implement `CredentialWatcher` struct holding `CredentialStore`, current `CredentialSnapshot`, `credential_poll_interval: Duration`. Method `pub async fn run(self, mut sighup_rx: mpsc::Receiver<()>, diff_tx: mpsc::Sender<CredentialDiff>, mut shutdown: ShutdownSignal)`: loop with `tokio::select!` on (a) `sighup_rx.recv()`, (b) `tokio::time::sleep(poll_interval)`, (c) `shutdown.recv()`. On (a) or (b): call `scan()`, `diff()` against stored snapshot, if diff is non-empty send via `diff_tx`, update stored snapshot. On (c): break. Handle missing credential directory gracefully: if the directory does not exist at scan time, treat it as an empty snapshot (no credentials) and continue — the next scan will pick it up once the directory is created by the first enrollment.
- [x] T007 [US1] Refactor `run_daemon()` in `node-agent/src/heartbeat.rs` — Replace linear "spawn all loops + wait for shutdown" with reconciliation loop. Maintain `HashMap<Uuid, ActiveLoop>` where `ActiveLoop { join_handle: JoinHandle<()>, reload_tx: watch::Sender<bool> }`. Spawn CredentialWatcher task. Main loop: `tokio::select!` on (a) `diff_rx.recv()` → for each `added` project: load credential, spawn heartbeat_loop with new reload channel, insert into map; (b) `shutdown` → trigger shutdown, break; (c) `join_set.join_next()` → remove exited loop from map. Preserve existing initial load behavior.
- [x] T008 [US1] Add `reload: watch::Receiver<bool>` parameter to `heartbeat_loop()` in `node-agent/src/heartbeat.rs`. Add `reload.changed()` as a branch in the inner `tokio::select!` but initially just mark as received and continue (no-op placeholder — US2 implements actual reload logic). This unblocks US1 without coupling to US2.
- [x] T009 [US1] Wire PID file into `run_daemon()` in `node-agent/src/heartbeat.rs` — Call `PidGuard::write()` at daemon start (before watcher spawn). The `PidGuard` Drop trait handles cleanup on normal exit. Ensure PID file is written to `config.credential_dir / .daemon.pid`.
- [x] T010 [US1] Add `signal_daemon()` call in `node-agent/src/enrollment.rs` — After successful `credential_store.save()`, call `pid::signal_daemon(&credential_dir)`. Log result at debug level. Ensure enrollment returns success regardless of signal outcome (FR-010: best-effort).
- [x] T011 [P] [US1] Unit tests for `pid.rs` in `node-agent/src/pid.rs` `#[cfg(test)] mod tests` — Test: write then read returns current PID; remove then read returns None; signal_daemon with nonexistent PID file returns Ok (best-effort); PidGuard drop removes file. Use `tempfile` or `std::env::temp_dir()` for isolation.
- [x] T012 [P] [US1] Unit tests for `CredentialSnapshot` in `node-agent/src/credential.rs` `#[cfg(test)] mod tests` — Test: scan empty dir returns empty snapshot; scan dir with valid UUID subdir + all 4 files returns entry; scan skips non-UUID dirs; scan skips incomplete dirs (missing files); diff detects added project; diff detects removed project; diff detects changed mtime.
- [x] T013 [US1] Unit tests for `CredentialWatcher` in `node-agent/src/watcher.rs` `#[cfg(test)] mod tests` — Test: watcher detects new credential dir added between scans; watcher sends diff on channel when change detected; watcher coalesces rapid signals.
- [x] T014 [US1] Verify `cargo build` and `cargo test` pass — all existing heartbeat/enrollment tests plus new pid/credential/watcher tests. Run `cargo clippy` to catch early warnings.

**Checkpoint**: At this point, new project enrollment on a running daemon works end-to-end (signal + polling). Credential rotation (US2) and incomplete-file safety (US3) are enhanced in later phases.

---

## Phase 4: User Story 2 - Re-Enroll an Existing Project (Priority: P2)

**Goal**: When an operator re-enrolls into an already-active project (credential rotation), the daemon waits for the current heartbeat cycle to complete, then reconnects with new credentials. No duplicate loops, no heartbeat gap.

**Independent Test**: Re-enroll into an active project → verify heartbeat continues uninterrupted with new certificate (no duplicate connections on control plane).

### Implementation for User Story 2

- [x] T015 [US2] Implement credential reload in `heartbeat_loop()` in `node-agent/src/heartbeat.rs` — When `reload.changed()` fires in the `select!`: after the current heartbeat request-response completes, call `credential_store.load(project_id)` to reload from disk, call `create_mtls_channel()` with new credential to build a new gRPC channel, replace the existing `ObservabilityServiceClient` with one using the new channel, log the rotation at INFO level with project_id. Continue heartbeating on next tick with new credentials.
- [x] T016 [US2] Extend reconcile logic in `run_daemon()` in `node-agent/src/heartbeat.rs` — For `changed` entries in `CredentialDiff`: look up the project in `active_loops` HashMap, call `reload_tx.send(true)` to signal the existing loop. Do NOT spawn a new loop (FR-008: no duplicates). Log "credential change detected" at INFO level with project_id.
- [x] T017 [US2] Unit tests for reload path in `node-agent/src/heartbeat.rs` `#[cfg(test)] mod tests` — Test: reload signal triggers credential reload from disk; after reload, heartbeat uses new credential; sending reload to nonexistent project is a no-op; duplicate reload signals don't create duplicate loops.
- [x] T018 [US2] Verify `cargo test` passes — all existing + US1 + US2 tests.

**Checkpoint**: Both new enrollment and credential rotation work on a running daemon.

---

## Phase 5: User Story 3 - Ignore Incomplete Credentials (Priority: P3)

**Goal**: The daemon safely handles partial credential directories (mid-write by enrollment process) without spurious errors. Incomplete sets are skipped and picked up once complete.

**Independent Test**: Create a partial credential directory (1-3 files) → verify daemon skips it. Add the remaining files → verify next scan picks it up.

### Implementation for User Story 3

- [x] T019 [US3] Verify `is_complete()` coverage in `node-agent/src/credential.rs` — Ensure `CredentialSnapshot::scan()` (from T004) uses `is_complete()` to skip directories missing any of the 4 required files. If the check is already in place from T004, this task validates the behavior. Add a debug log when an incomplete directory is skipped (not warning — it's expected during enrollment).
- [x] T020 [US3] Unit tests for incomplete credential handling in `node-agent/src/credential.rs` `#[cfg(test)] mod tests` — Test each partial combination: dir with only `client-cert.pem`; dir with 3 of 4 files (missing `enrollment.json`); dir with all 4 files but one is empty (0 bytes — should still load, content validation is at connection time). Test: add missing file between two scans → second scan detects the now-complete credential set.
- [x] T021 [US3] Verify `cargo test` passes — all existing + US1 + US2 + US3 tests.

**Checkpoint**: All user stories are independently functional. The daemon handles new enrollments, credential rotation, and partial writes safely.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final quality pass across all user stories

- [x] T022 Run `cargo clippy` on `node-agent/` and fix all warnings in modified/new files
- [x] T023 Review logging for FR-007 compliance: verify all credential watcher events log project_id at INFO level — new enrollment detected, credential change detected, heartbeat loop started, credential reloaded
- [x] T024 Run full `cargo test` — confirm all existing and new tests pass with zero failures

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (module registration). T003, T004, T005 can run in parallel (different files).
- **US1 (Phase 3)**: Depends on Phase 2 completion. T011 || T012 can run in parallel (different files).
- **US2 (Phase 4)**: Depends on US1 (needs reconciliation loop and reload channel). Sequential after Phase 3.
- **US3 (Phase 5)**: Depends on Phase 2 (uses is_complete from T004). Can run in parallel with US2 if needed.
- **Polish (Phase 6)**: Depends on all user stories being complete.

### User Story Dependencies

- **US1 (P1)**: Depends on Foundational only. This is the MVP — delivers core value independently.
- **US2 (P2)**: Depends on US1 (needs the reconciliation loop and reload channel infrastructure).
- **US3 (P3)**: Depends on Foundational only (is_complete is foundational). Can technically start alongside US1, but logically tested after US1 establishes the watcher.

### Within Each User Story

- Foundation modules (pid, credential, shutdown) before watcher
- Watcher before heartbeat refactor
- Heartbeat refactor before enrollment signal integration
- Implementation before tests
- Tests before verification checkpoint

### Parallel Opportunities

Phase 2 parallel group:
```
T003 (pid.rs) || T004 (credential.rs) || T005 (shutdown.rs)
```

US1 test parallel group:
```
T011 (pid tests) || T012 (credential snapshot tests)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001-T002)
2. Complete Phase 2: Foundational (T003-T005)
3. Complete Phase 3: User Story 1 (T006-T014)
4. **STOP and VALIDATE**: New enrollment detection works via signal + polling
5. This alone solves the core problem described in the feature request

### Incremental Delivery

1. Phase 1 + 2 → Foundation ready
2. Add US1 → Test: enroll new project on running daemon → **MVP complete**
3. Add US2 → Test: re-enroll with credential rotation → Credential rotation works
4. Add US3 → Test: partial writes handled safely → Full robustness
5. Each story adds resilience without breaking previous stories

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- All tests use inline `#[cfg(test)] mod tests` per Rust convention
- No new crate dependencies — reuses existing tokio signal/channel infrastructure
- Platform guards (`#[cfg(unix)]`/`#[cfg(windows)]`) required for pid.rs and shutdown.rs changes
- The `enrollment.json` mtime serves as the "commit marker" for credential completeness — it is written last by `save()`
