# Tasks: Agent Git Workspace Provisioning

**Input**: Design documents from `/specs/076-agent-git-workspace/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Proto modifications, dependency additions, crate scaffolding

- [X] T001 Add `git2`, `secrecy` dependencies to node-agent/Cargo.toml
- [X] T002 [P] Create `orthanc-askpass` crate in node-agent workspace with Cargo.toml (minimal deps: no async runtime, just std::os::unix::net or windows named pipe) and empty src/main.rs stub
- [X] T003 Add `FetchProjectCredentials` RPC to `CredentialService`, add `FetchProjectCredentialsRequest`, `FetchProjectCredentialsResponse`, `RepositoryCredential` messages, and add `string repository_url = 4` to `RenewCredentialsRequest` in proto/orthanc/git/v1/git_operations.proto
- [X] T004 [P] Add `optional orthanc.git.v1.WorkspaceConfig workspace_config = 10` field to `ChatTaskAssignment` and add `import "orthanc/git/v1/git_operations.proto"` in proto/orthanc/uruk/v1/uruk_chat.proto
- [X] T005 [P] Add `EVENT_TYPE_GIT_OPERATION = 24` to `UrukEventType` enum in proto/orthanc/uruk/v1/uruk_observability.proto
- [X] T006 Add git_operations.proto to tonic-prost-build compilation in node-agent/build.rs and wire proto module exports in node-agent/src/lib.rs
- [ ] T007 [P] Add git_operations.proto to PB.targets in control-plane/build.sbt (conditionally skipped on Windows per existing pattern)
- [X] T008 Verify proto compilation succeeds on node-agent side with `cargo build` in node-agent/
- [ ] T009 [P] Verify proto compilation succeeds on control-plane side with `sbt compile` in control-plane/

**Checkpoint**: All proto changes compiled, new crate scaffolded, dependencies available

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Module structure and shared types that ALL user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [X] T010 Create `credential_broker` module with mod.rs, lease.rs, transport.rs, renewal.rs in node-agent/src/credential_broker/
- [X] T011 [P] Create `workspace` module with mod.rs, git_cli.rs in node-agent/src/workspace/
- [X] T012 [P] Implement `CredentialLease` struct with `SecretString` fields (uruk_id, task_id, fencing_token, repository_url, username, token, provisioned_at, expires_at, state) and `LeaseState` enum (Active, Renewing, Wiped) in node-agent/src/credential_broker/lease.rs
- [X] T013 [P] Implement `GitWorkspace` struct (uruk_id, project_id, repository_url, branch, clone_depth, workspace_path, state) and `WorkspaceState` enum (Unprovisioned, Cloning, Ready, Failed) in node-agent/src/workspace/mod.rs

**Checkpoint**: Foundation ready — module structure and core types available for user stories

---

## Phase 3: User Story 2 — Securely Deliver Git Credentials (Priority: P1) MVP

**Goal**: Control plane delivers git credentials to node agent via `FetchProjectCredentials` RPC; node agent stores them in an in-memory broker that serves credentials to git processes via a `GIT_ASKPASS` IPC helper.

**Independent Test**: Call `FetchProjectCredentials` with test credentials, verify broker stores them keyed by `(uruk_id, repository_url)`, invoke askpass helper, verify credential is served. Check no credentials in logs or on disk.

### Implementation for User Story 2

- [X] T014 [US2] Implement `CredentialBrokerTransport` trait (bind, accept, path, cleanup) and Unix domain socket implementation using `std::os::unix::net::UnixListener` in node-agent/src/credential_broker/transport.rs
- [X] T015 [US2] Implement `CredentialBroker` core: new(), store_lease(), lookup_by_url() with exact URL match, wipe_for_uruk(), start_ipc_server() spawning async handler per connection in node-agent/src/credential_broker/mod.rs
- [X] T016 [US2] Implement IPC request handler in broker: parse `<type>\t<url>\n` from askpass, match URL to stored lease, respond with credential or `ERROR\t<message>\n` in node-agent/src/credential_broker/mod.rs
- [X] T017 [US2] Implement `orthanc-askpass` binary: parse git prompt to extract URL and type (username/password), read `ORTHANC_CRED_SOCKET` env var, connect to Unix socket, send request, print response to stdout in node-agent/orthanc-askpass/src/main.rs
- [ ] T018 [US2] Implement `CredentialServiceImpl` handler: `fetchProjectCredentials()` that validates mTLS peer project_id, queries `ProjectRepositoryService.getDecryptedCredentials()`, builds `FetchProjectCredentialsResponse` with all repository credentials in control-plane/src/main/scala/com/orthanc/controlplane/grpc/CredentialServiceImpl.scala
- [ ] T019 [US2] Add `getDecryptedCredentialsForProject(projectId)` method to `ProjectRepositoryService` that returns all repositories with decrypted HTTPS credentials for a project in control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectRepositoryService.scala
- [ ] T020 [US2] Register `CredentialServicePowerApiHandler` in the mTLS gRPC route composition (`ServiceHandler.concatOrNotFound`) in control-plane/src/main/scala/com/orthanc/controlplane/grpc/GrpcRoutes.scala
- [X] T021 [US2] Wire `FetchProjectCredentials` RPC client call in node-agent: when `ChatTaskAssignment` has `workspace_config`, call `FetchProjectCredentials` and store credentials in broker before processing task in node-agent/src/chat.rs

**Checkpoint**: Credential broker operational — credentials fetched from CP, stored in memory, served via askpass IPC

---

## Phase 4: User Story 1 — Clone a Project Repository (Priority: P1)

**Goal**: Node agent clones a git repository into an isolated per-Uruk workspace directory using `GIT_ASKPASS` for credential injection. Supports shallow/full clones and branch switching.

**Independent Test**: Assign task with `WorkspaceConfig`, trigger workspace provisioning, verify repository files present in workspace directory. Verify branch switch works for existing workspace.

**Dependencies**: US2 must be complete (credentials needed for clone)

### Implementation for User Story 1

- [X] T022 [US1] Implement `GitCli` wrapper: clone(), fetch(), checkout() methods that set `GIT_ASKPASS`, `ORTHANC_CRED_SOCKET`, `GIT_TRACE=0`, `GIT_TERMINAL_PROMPT=0` as process-level env vars via `std::process::Command::env()` in node-agent/src/workspace/git_cli.rs
- [X] T023 [US1] Implement `WorkspaceManager`: new(), provision_workspace() (clone with depth and branch), get_or_provision(), switch_branch() (fetch + checkout), cleanup_workspace() (remove dir) in node-agent/src/workspace/mod.rs
- [X] T024 [US1] Add exponential backoff retry logic (1s, 2s, 4s, 8s, 16s, max 5 retries with ~25% jitter) to git CLI network operations (clone, fetch) in node-agent/src/workspace/git_cli.rs
- [ ] T025 [US1] (control-plane — deferred) Populate `workspace_config` in `ChatTaskAssignment`: when agent has `git_read` in capability_whitelist, look up primary project repository from `project_repositories` and build `WorkspaceConfig` (url, branch="main", clone_depth=1) in control-plane/src/main/scala/com/orthanc/controlplane/grpc/ChatExecutionServiceImpl.scala
- [X] T026 [US1] Wire WorkspaceManager into chat task execution: store workspace_config from ChatTaskAssignment, make workspace available to capabilities via CapabilityContext in node-agent/src/chat.rs

**Checkpoint**: Agent can clone repository with credentials — workspace provisioned lazily on first git operation

---

## Phase 5: User Story 3 — Read Files from Git Workspace (Priority: P1)

**Goal**: `git_read` capability reads file contents from the workspace at branch HEAD, specific commit SHA, or tag using git2-rs. Lazily provisions workspace if not yet cloned. Emits `GitOperationEvent` for FETCH and READ.

**Independent Test**: Provision workspace, invoke `git_read` with file path, verify correct contents returned. Invoke on unprovisioned workspace, verify lazy clone then read.

**Dependencies**: US1 must be complete (workspace provisioning needed)

### Implementation for User Story 3

- [X] T027 [US3] Replace `git_read` stub with real implementation using git2-rs: open repo at workspace_path, resolve ref (branch HEAD / commit SHA / tag), read file blob at path, return contents as string in node-agent/src/capability/builtin.rs
- [X] T028 [US3] Add lazy provisioning trigger in `git_read`: if workspace is UNPROVISIONED, call WorkspaceManager.get_or_provision() before reading in node-agent/src/capability/builtin.rs
- [X] T029 [US3] Emit `GitOperationEvent` (type FETCH) via `ObservabilityService.ReportEvent` after each clone/fetch operation, serialized as JSON in `UrukEvent.details` with operation_id, outcome, timing, branch, uruk/task/correlation IDs in node-agent/src/workspace/mod.rs
- [X] T030 [P] [US3] Emit `GitOperationEvent` (type READ) via `ObservabilityService.ReportEvent` after each `git_read` invocation, including ref and file_paths in details JSON in node-agent/src/capability/builtin.rs

**Checkpoint**: Agent can read any file from its project's git repository — full P1 MVP functional

---

## Phase 6: User Story 4 — Credential Renewal (Priority: P2)

**Goal**: Credential broker proactively renews credentials at 80% of TTL and reactively renews on HTTP 401/403, ensuring long-running tasks (>1 hour) continue without interruption.

**Independent Test**: Provision credential with short TTL, wait past 80% threshold, verify broker calls `RenewCredentials` and updates cached credential. Simulate 401 rejection, verify reactive renewal.

**Dependencies**: US2 must be complete (extends credential broker)

### Implementation for User Story 4

- [ ] T031 [US4] Implement proactive TTL renewal: spawn background tokio task per lease that sleeps until 80% of TTL, calls `RenewCredentials` RPC, updates lease with fresh credential (or retries with backoff 1s, 2s, 4s, max 3 retries) in node-agent/src/credential_broker/renewal.rs
- [ ] T032 [US4] Implement reactive 401/403 renewal: add `report_auth_failure(uruk_id, repo_url)` method to broker that transitions lease to RENEWING, calls `RenewCredentials`, updates lease, and signals waiting askpass requests in node-agent/src/credential_broker/renewal.rs
- [ ] T033 [US4] Wire `RenewCredentials` RPC client in credential broker: build gRPC client from existing mTLS channel, call RPC with uruk_id, task_id, fencing_token, repository_url in node-agent/src/credential_broker/mod.rs

**Checkpoint**: Credential renewal operational — long-running tasks survive token expiry

---

## Phase 7: User Story 5 — Multi-Repository Credential Dispatch (Priority: P3)

**Goal**: Credential broker dispatches correct credential based on repository URL using longest-prefix matching, supporting projects with multiple configured repositories.

**Independent Test**: Provision credentials for two different repo URLs, invoke askpass for each URL, verify correct credential dispatched.

**Dependencies**: US2 must be complete (extends credential broker)

### Implementation for User Story 5

- [X] T034 [US5] Replace exact URL match in `lookup_by_url()` with longest-prefix matching: normalize URLs (strip trailing slashes, lowercase host), iterate stored credentials, select longest matching prefix in node-agent/src/credential_broker/mod.rs
- [X] T035 [US5] Handle multiple `RepositoryCredential` entries from `FetchProjectCredentialsResponse`: store each as a separate lease keyed by `(uruk_id, repository_url)` in node-agent/src/credential_broker/mod.rs

**Checkpoint**: Multi-repo credential dispatch functional — correct credential served per repository URL

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: Cleanup, logging, security hardening, cross-platform support

- [X] T036 Add workspace cleanup on Uruk exit: remove workspace directory, wipe all credentials for uruk_id, remove IPC socket file in node-agent/src/chat.rs
- [ ] T037 [P] Add fencing token validation in credential broker: reject store/lookup operations where fencing token doesn't match active lease in node-agent/src/credential_broker/mod.rs
- [X] T038 [P] Add debug-level tracing for workspace events (clone start/complete, branch switch, cleanup) and credential broker events (provision, renewal, wipe, askpass serve) in node-agent/src/credential_broker/mod.rs and node-agent/src/workspace/mod.rs
- [ ] T039 [P] Implement Windows named pipe transport (`\\.\pipe\orthanc-cred-{uruk_id}` with process-owner ACL) behind `#[cfg(windows)]` in node-agent/src/credential_broker/transport.rs
- [X] T040 Run `cargo fmt` on all modified Rust files and `cargo clippy` for lint checks in node-agent/
- [X] T041 Run full test suite: `cargo test` in node-agent/ and `sbt test` in control-plane/

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Setup (Phase 1) — proto must compile first
- **US2 — Credentials (Phase 3)**: Depends on Foundational — BLOCKS US1 and US3
- **US1 — Clone (Phase 4)**: Depends on US2 — needs credentials for clone
- **US3 — Read (Phase 5)**: Depends on US1 — needs workspace to read from
- **US4 — Renewal (Phase 6)**: Depends on US2 — extends credential broker (independent of US1/US3)
- **US5 — Multi-Repo (Phase 7)**: Depends on US2 — extends credential broker (independent of US1/US3)
- **Polish (Phase 8)**: Depends on US3 complete (full P1 MVP) — can run alongside US4/US5

### User Story Dependencies

```
Phase 1: Setup
    │
    ▼
Phase 2: Foundational
    │
    ▼
Phase 3: US2 (Credential Delivery) ──────────┐
    │                                          │
    ▼                                          ▼
Phase 4: US1 (Clone Repository)    Phase 6: US4 (Renewal) [P]
    │                              Phase 7: US5 (Multi-Repo) [P]
    ▼
Phase 5: US3 (Read Files)
    │
    ▼
Phase 8: Polish
```

### Within Each User Story

- Models/types before services
- Services before wiring/integration
- Node agent before control plane (for pull-model RPCs, CP handler can be built in parallel)
- Core implementation before observability/logging

### Parallel Opportunities

- **Setup**: T002, T004, T005, T007 can run in parallel with each other
- **Foundational**: T011, T012, T013 can run in parallel (different files)
- **US2**: T014 (transport) parallel with T018, T019 (CP handler + service)
- **US4 and US5**: Can run in parallel with each other (both extend US2, different files)
- **Polish**: T037, T038, T039 can run in parallel

---

## Parallel Example: User Story 2

```bash
# After Foundational phase, launch in parallel:
Task T014: "Implement CredentialBrokerTransport trait + Unix socket in transport.rs"
Task T018: "Implement CredentialServiceImpl handler in CredentialServiceImpl.scala"
Task T019: "Add getDecryptedCredentialsForProject to ProjectRepositoryService.scala"

# Then sequentially:
Task T015: "Implement CredentialBroker core in mod.rs" (needs T014)
Task T016: "Implement IPC request handler in mod.rs" (needs T015)
Task T017: "Implement orthanc-askpass binary" (needs T016 for protocol)
Task T020: "Register handler in GrpcRoutes" (needs T018)
Task T021: "Wire FetchProjectCredentials in chat.rs" (needs T015, T020)
```

---

## Implementation Strategy

### MVP First (US2 + US1 + US3)

1. Complete Phase 1: Setup (proto changes, deps)
2. Complete Phase 2: Foundational (module structure, core types)
3. Complete Phase 3: US2 — Credential Delivery (broker + askpass + CP handler)
4. Complete Phase 4: US1 — Clone Repository (workspace manager + git CLI)
5. Complete Phase 5: US3 — Read Files (git_read capability + events)
6. **STOP and VALIDATE**: Agent can read files from git repository via chat

### Incremental Delivery

1. Setup + Foundational → Proto and types ready
2. US2 → Credentials flow from CP to node → Validate with test credential
3. US1 → Repository cloned with credentials → Validate workspace exists
4. US3 → git_read works end-to-end → **MVP COMPLETE**
5. US4 → Credential renewal → Validate with short-TTL tokens
6. US5 → Multi-repo dispatch → Validate with multiple repos

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story
- Proto changes affect both node-agent (Rust/tonic) and control-plane (Scala/pekko-grpc)
- On Windows, pekko-grpc codegen is skipped; CP proto changes verified in CI (Linux)
- `orthanc-askpass` is a synchronous binary (no tokio) — intentionally minimal
- All credential material uses `secrecy::SecretString` with Zeroize on drop
- `GIT_ASKPASS`, `ORTHANC_CRED_SOCKET`, `GIT_TRACE=0`, `GIT_TERMINAL_PROMPT=0` set per-process, never globally
