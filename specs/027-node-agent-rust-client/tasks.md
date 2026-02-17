# Tasks: Node Agent Rust Client — Enrollment & Heartbeat

**Input**: Design documents from `/specs/027-node-agent-rust-client/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md

**Tests**: Unit tests included per spec section 6 (Testing Strategy).

**Organization**: Tasks are grouped by user story mapped from spec goals G1-G6.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3, US4)
- Paths are relative to `node-agent/` crate root

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Scaffold the first Rust crate in the Orthanc repository

- [x] T001 Create `node-agent/Cargo.toml` with dependencies: tonic 0.14 (features: tls-ring), prost 0.14, prost-types 0.14, tokio 1 (features: full), clap 4 (features: derive), tracing 0.1, tracing-subscriber 0.3 (features: env-filter, json), serde 1 (features: derive), serde_json 1, uuid 1 (features: v4, serde), chrono 0.4 (features: serde); dev-deps: tempfile; build-deps: tonic-build 0.14
- [x] T002 Create `node-agent/build.rs` — tonic-build proto codegen for `node_enrollment.proto` and `uruk_observability.proto` with `build_server(false)`, proto include path `../proto`
- [x] T003 Create `node-agent/src/main.rs` — skeleton with clap `#[derive(Parser)]`, three subcommands (Enroll, Run, Status), tokio main, tracing-subscriber init
- [x] T004 Verify `cargo build` compiles successfully with generated proto stubs in `node-agent/`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core modules that all user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T005 Implement `node-agent/src/config.rs` — `AgentConfig` struct with fields: credential_dir (PathBuf), control_plane_url (Option\<String\>), heartbeat_interval (Duration, default 10s), log_level (String), hostname (String). Env var precedence: `ORTHANC_CONTROL_PLANE_URL` > CLI flag > enrollment.json. Add `resolve_url(&self, enrollment_url: &str) -> String` method
- [x] T006 [P] Implement `node-agent/src/credential.rs` — `CredentialStore` with methods: `save(project_id, EnrollNodeResponse, control_plane_url)` (writes PEM files + enrollment.json, creates .bak if exists, sets unix mode 0600/0700), `load(project_id) -> Result<ProjectCredential>`, `load_all() -> Vec<ProjectCredential>`, `remove(project_id)`. `ProjectCredential` struct per data-model.md. `EnrollmentMetadata` struct with serde for enrollment.json
- [x] T007 [P] Implement `node-agent/src/shutdown.rs` — `ShutdownCoordinator` using `tokio::sync::watch` channel. Methods: `new() -> (ShutdownCoordinator, ShutdownSignal)`, `trigger(&self)`. `ShutdownSignal` implements `Clone` and exposes `async fn recv(&mut self)`. Register SIGTERM + SIGINT handlers via `tokio::signal::unix`. Second signal = force exit via `std::process::exit(1)`

**Checkpoint**: Config parsing, credential I/O, and shutdown coordination ready

---

## Phase 3: User Story 1 — Enrollment (Priority: P1) MVP

**Goal**: Agent can enroll to a project using a pre-shared token and store mTLS credentials on disk (G1, G2)

**Independent Test**: Run `orthanc-agent enroll --control-plane-url <url> --token <token> --ca-cert <ca>` against a running control plane. Verify PEM files appear in credential directory. Run again to verify `.bak` rotation.

### Tests for User Story 1

- [x] T008 [P] [US1] Contract test in `node-agent/tests/contract_test.rs` — verify `EnrollNodeRequest` and `EnrollNodeResponse` proto round-trip serialization via prost `encode`/`decode`. Verify all fields survive serialization. Verify `EnrollNodeResponse` with `accepted=false` and `rejection_reason` deserializes correctly. This validates the gRPC boundary contract per Constitution Principle II
- [x] T009 [P] [US1] Unit test in `node-agent/tests/credential_test.rs` — test `CredentialStore::save` writes correct PEM files with 0600 permissions, creates directory with 0700; test `load` reads back correctly; test save-over-existing creates `.bak` files; test `.bak` is overwritten on third enrollment; test `load` fails gracefully on missing/corrupt files; test `save` returns `Err` on disk write failure
- [x] T010 [P] [US1] Unit test in `node-agent/tests/config_test.rs` — test `AgentConfig` parses CLI args correctly; test env var `ORTHANC_CONTROL_PLANE_URL` overrides CLI; test `resolve_url` precedence (env > cli > json); test default values
- [x] T011 [P] [US1] Unit test in `node-agent/tests/enrollment_test.rs` — test `handle_enroll_response` with accepted=true returns Ok with node_id/project_id; test accepted=false returns Err with rejection_reason; test token value is never included in error messages (secret sanitization)

### Implementation for User Story 1

- [x] T012 [US1] Implement `node-agent/src/connection.rs` — `create_enrollment_channel(control_plane_url: &str, ca_cert_path: &Path) -> Result<Channel>` function. Loads CA cert via `Certificate::from_pem`, builds `ClientTlsConfig` with `.ca_certificate()` (no `.identity()` yet — enrollment is pre-mTLS), connects channel
- [x] T013 [US1] Implement `node-agent/src/enrollment.rs` — `enroll(channel: Channel, token: &str, hostname: &str) -> Result<EnrollNodeResponse>` function. Builds `EnrollNodeRequest` with token, hostname, OS info (`std::env::consts::OS`), agent version (`env!("CARGO_PKG_VERSION")`), capacity declaration. Calls `NodeEnrollmentServiceClient::enroll_node`. Handles rejection (accepted=false → error with rejection_reason). MUST NOT log or include the token value in any error message or tracing field
- [x] T014 [US1] Wire `enroll` subcommand in `node-agent/src/main.rs` — parse Enroll args (control_plane_url, token/ORTHANC_ENROLL_TOKEN, ca_cert, credential_dir, hostname), call `create_enrollment_channel`, call `enroll`, call `CredentialStore::save`, log success with node_id and project_id, exit 0 on success / exit 1 on error (including disk write failures)

**Checkpoint**: `orthanc-agent enroll` works end-to-end against the control plane

---

## Phase 4: User Story 2 — Heartbeat & Shutdown (Priority: P2)

**Goal**: Agent sends periodic heartbeats and handles directives for graceful shutdown (G3, G4)

**Independent Test**: Run `orthanc-agent enroll` then `orthanc-agent run`. Verify heartbeats appear in control-plane logs. Send SIGTERM and verify clean shutdown. Set node to DRAINING in control plane and verify agent stops.

### Tests for User Story 2

- [x] T015 [P] [US2] Contract test in `node-agent/tests/contract_test.rs` — verify `HeartbeatRequest` and `HeartbeatResponse` proto round-trip serialization via prost `encode`/`decode`. Verify `Directive` with all `DirectiveType` variants (DRAIN_NODE, UNENROLL_PROJECT, CANCEL_TASK) deserializes correctly. This validates the gRPC boundary contract per Constitution Principle II
- [x] T016 [P] [US2] Unit test in `node-agent/tests/heartbeat_test.rs` — test `process_directives` with DRAIN_NODE returns Shutdown; test UNENROLL_PROJECT returns Unenroll; test CANCEL_TASK returns Continue (ignored, no tasks); test empty directives returns Continue; test duplicate directive_ids are logged but not re-processed

### Implementation for User Story 2

- [x] T017 [US2] Add `create_mtls_channel(credential: &ProjectCredential, control_plane_url: &str) -> Result<Channel>` to `node-agent/src/connection.rs` — loads client cert + key via `Identity::from_pem`, CA cert via `Certificate::from_pem`, builds `ClientTlsConfig` with `.ca_certificate()` and `.identity()`, connects channel
- [x] T018 [US2] Implement `node-agent/src/heartbeat.rs` — `heartbeat_loop(credential: ProjectCredential, channel: Channel, interval: Duration, mut shutdown: ShutdownSignal)` async function. Builds `ObservabilityServiceClient`. Loop: `tokio::select!` on interval tick vs shutdown signal. Sends `HeartbeatRequest` with node_id, project_id, timestamp, current_state=IDLE; set uruk_id, task_id, fencing_token to empty/zero (no task execution in this feature). Extract `process_directives(directives: &[Directive]) -> HeartbeatAction` as a testable pure function. On DRAIN_NODE or UNENROLL_PROJECT: log and break loop. On CANCEL_TASK: log and ignore. Log each heartbeat at DEBUG, directives at INFO
- [x] T019 [US2] Handle heartbeat rejection in `node-agent/src/heartbeat.rs` — on gRPC NOT_FOUND or PERMISSION_DENIED from Heartbeat RPC: log error with project_id, call `CredentialStore::remove(project_id)` to clean up invalid credentials, break this project's heartbeat loop, continue with other projects. This implements the recovery strategy per Constitution Principle V (Distributed Resilience)
- [x] T020 [US2] Wire `run` subcommand in `node-agent/src/main.rs` — parse Run args, init `ShutdownCoordinator`, load single project credential via `CredentialStore::load_all` (take first for now), resolve URL, create mTLS channel, spawn `heartbeat_loop` as tokio task, await shutdown signal, log shutdown, exit 0
- [x] T021 [US2] Wire `status` subcommand in `node-agent/src/main.rs` — load all credentials via `CredentialStore::load_all`, print table: project_id, node_id, enrolled_at, control_plane_url. Exit 0

**Checkpoint**: `orthanc-agent run` heartbeats to control plane and shuts down on signal or directive

---

## Phase 5: User Story 3 — Multi-Project Support (Priority: P3)

**Goal**: Agent manages multiple project enrollments concurrently (G5)

**Independent Test**: Enroll to two different projects. Run `orthanc-agent run`. Verify both projects receive heartbeats. Unenroll one project — verify agent continues heartbeating the other.

### Implementation for User Story 3

- [x] T022 [US3] Refactor `run` subcommand in `node-agent/src/main.rs` — load ALL credentials via `CredentialStore::load_all`, skip credentials that fail to load (log WARN, continue). For each valid credential: resolve URL, create mTLS channel, spawn independent `heartbeat_loop` task. Use `tokio::JoinSet` to manage all tasks. Await shutdown or all tasks completing. Log per-project lifecycle at INFO
- [x] T023 [US3] Handle per-project UNENROLL_PROJECT directive in `node-agent/src/heartbeat.rs` — when UNENROLL_PROJECT received for this project, break this project's heartbeat loop only (other projects continue). Log which project is being unenrolled. Optionally call `CredentialStore::remove` for that project

**Checkpoint**: `orthanc-agent run` handles N projects concurrently, each with independent lifecycle

---

## Phase 6: User Story 4 — Reconnection (Priority: P4)

**Goal**: Agent reconnects automatically after transient network failures (G6)

**Independent Test**: Start agent, kill control plane, verify WARN logs with backoff. Restart control plane, verify heartbeats resume.

### Tests for User Story 4

- [x] T024 [P] [US4] Unit test in `node-agent/tests/backoff_test.rs` — test `backoff_duration` calculation: 1s, 2s, 4s, 8s, 16s, 32s, capped at 60s; test jitter stays within ±20% bounds; test retry_count resets on success

### Implementation for User Story 4

- [x] T025 [US4] Add reconnection logic to `node-agent/src/heartbeat.rs` — on gRPC error (UNAVAILABLE, DEADLINE_EXCEEDED, connection refused): log WARN with retry count, compute backoff delay = min(2^retry_count * 1s, 60s) ± 20% jitter, sleep, rebuild channel via `create_mtls_channel`, retry heartbeat. Reset retry_count on success. Use `tokio::select!` to respect shutdown signal during sleep. Extract `backoff_duration(retry_count: u32) -> Duration` as a testable pure function
- [x] T026 [US4] Add `ConnectionStatus` enum to `node-agent/src/connection.rs` — CONNECTED, RECONNECTING, DRAINING, DISCONNECTED. Log state transitions at INFO. Used by heartbeat loop to track per-project connection state

**Checkpoint**: Agent survives transient failures and reconnects with backoff

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: CI integration, lint compliance, final validation

- [x] T027 [P] Add `node-agent` to `.gitlab-ci.yml` — new `rust:build` job: image `rust:1.85`, install protobuf-compiler, `cargo build --release`, `cargo clippy -- -D warnings`, `cargo fmt --check`. Rules: `changes: [node-agent/**/*]`
- [x] T028 [P] Add `rust:test` job to `.gitlab-ci.yml` — same image, `cargo test` in `node-agent/`. Rules: `changes: [node-agent/**/*]`
- [x] T029 Verify `cargo clippy -- -D warnings` passes with zero warnings in `node-agent/`
- [x] T030 Run `cargo fmt --check` and fix any formatting issues in `node-agent/`
- [x] T031 Run full test suite: `cargo test` in `node-agent/` — all unit tests pass
- [x] T032 Validate quickstart.md steps: build, enroll (requires running CP), run, status

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (T004 must pass) — BLOCKS all user stories
- **US1 Enrollment (Phase 3)**: Depends on Phase 2 — MVP, implement first
- **US2 Heartbeat (Phase 4)**: Depends on US1 (needs stored credentials + connection module)
- **US3 Multi-Project (Phase 5)**: Depends on US2 (refactors the run command)
- **US4 Reconnection (Phase 6)**: Depends on US2 (extends heartbeat loop)
- **Polish (Phase 7)**: Depends on all user stories

### User Story Dependencies

```
Phase 1 (Setup) → Phase 2 (Foundation)
                       │
                       ▼
              Phase 3 (US1: Enrollment) ← MVP stop point
                       │
                       ▼
              Phase 4 (US2: Heartbeat)
                      ╱ ╲
                     ╱   ╲
                    ▼     ▼
   Phase 5 (US3: Multi)  Phase 6 (US4: Reconnect) ← can run in parallel
                    ╲     ╱
                     ╲   ╱
                      ▼ ▼
              Phase 7 (Polish)
```

### Within Each User Story

- Tests (if included) written alongside or before implementation
- Core logic before CLI wiring
- Each phase checkpoint is independently verifiable

### Parallel Opportunities

- **Phase 2**: T006 (credential.rs) and T007 (shutdown.rs) are independent — run in parallel
- **Phase 3**: T008, T009, T010, T011 (tests) are all independent — run in parallel
- **Phase 4**: T015 and T016 (tests) are independent — run in parallel
- **Phase 5 & 6**: US3 (multi-project) and US4 (reconnection) can run in parallel after US2
- **Phase 7**: T027 and T028 (CI jobs) are independent — run in parallel

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup → `cargo build` works
2. Complete Phase 2: Foundation → config, credentials, shutdown ready
3. Complete Phase 3: US1 Enrollment → `orthanc-agent enroll` works
4. **STOP and VALIDATE**: Enroll against running control plane, verify PEM files
5. This is a deployable/demoable increment

### Incremental Delivery

1. Setup + Foundation → Crate compiles with proto stubs
2. US1: Enrollment → Agent can enroll (MVP)
3. US2: Heartbeat → Agent heartbeats and shuts down cleanly
4. US3 + US4 (parallel): Multi-project + Reconnection → Production-ready daemon
5. Polish: CI, lint, format → Merge-ready

---

## Notes

- All file paths are relative to `node-agent/` crate root
- Proto files are at repo root `proto/` — referenced by `build.rs`
- Unix-only: `std::os::unix::fs::PermissionsExt` for file permissions
- Token values MUST NEVER appear in logs — use `tracing` field exclusion
- Commit after each task or logical group
- Stop at any checkpoint to validate independently
