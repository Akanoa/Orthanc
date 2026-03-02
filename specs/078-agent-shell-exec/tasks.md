# Tasks: Agent Shell Execution Capability

**Input**: Design documents from `/specs/078-agent-shell-exec/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Add dependencies and create module skeleton

- [x] T001 Add `nix` 0.29 and `landlock` 0.4 as `cfg(unix)` dependencies and `regex` 1 as a regular dependency in `node-agent/Cargo.toml`. nix features: `["sched", "signal", "process"]`
- [x] T002 Create `node-agent/src/capability/shell_exec/mod.rs` module skeleton with `SandboxConfig`, `CommandResult`, and `run_command()` public API signature. Add `pub mod shell_exec;` to `node-agent/src/capability/mod.rs`. Create empty submodule files: `sandbox.rs`, `output.rs`, `dangerous.rs`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core sandbox infrastructure that ALL user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete

- [x] T003 [P] Implement bounded output reader in `node-agent/src/capability/shell_exec/output.rs`: `BoundedOutput` struct with `data: Vec<u8>` and `truncated: bool`. Async `read_bounded<R: AsyncRead + Unpin>(reader: R, max_bytes: usize) -> io::Result<BoundedOutput>` function that captures up to `max_bytes` per stream (512 KB each for stdout and stderr independently), sets truncated flag, and drains remaining pipe to `tokio::io::sink()` to prevent child deadlock
- [x] T004 [P] Implement dangerous command pattern detection in `node-agent/src/capability/shell_exec/dangerous.rs`: `DangerousPattern` struct with compiled `Regex`, description, and category. Static `PATTERNS` list covering fork bombs (`:(){ :|:& };:`), recursive root deletion (`rm -rf /`, `rm -rf /*`), disk wipers (`dd if=/dev/zero of=/dev/`), system control (`shutdown`, `reboot`, `halt`, `poweroff`). Public `check_command(cmd: &str) -> Result<(), DangerousCommandError>` function
- [x] T005 Implement sandbox process runner in `node-agent/src/capability/shell_exec/sandbox.rs`: `run_command(config: &SandboxConfig, program: &str, args: &[String]) -> Result<CommandResult, io::Error>`. Must: (1) build `tokio::process::Command` with `process_group(0)`, `kill_on_drop(true)`, piped stdout/stderr; (2) set sanitized env vars (PATH, HOME, LANG only); (3) set working directory; (4) in `#[cfg(unix)]` `pre_exec`: apply Landlock filesystem rules (workspace + /tmp read-write, system paths read-only) and optionally `unshare(CLONE_NEWNET)` when `config.network_isolated` is true; (5) spawn and capture output with `read_bounded` from output.rs; (6) enforce timeout via `tokio::time::timeout` with SIGTERM → 2s grace → SIGKILL → reap via `nix::sys::signal::killpg`; (7) return `CommandResult` with stdout, stderr, exit_code, timed_out, truncated flags, duration. On non-unix: return `io::Error` with "shell execution requires Linux". If Landlock is unavailable (kernel < 5.13), return an error — do NOT skip enforcement (FR-005 MUST)

**Checkpoint**: Foundation ready — sandbox infrastructure complete for both US1 and US2

---

## Phase 3: User Story 1 — Sandboxed Shell Execution Without Internet (Priority: P1) MVP

**Goal**: Agents can run local build/test commands (`cargo test`, `npm build`, `grep`) in a sandboxed environment with no network access and receive stdout/stderr/exit_code

**Independent Test**: Call `shell_exec` with `{"command": "echo hello"}` → receive `exit_code: 0, stdout: "hello\n"`. Call `shell_exec` with `{"command": "curl https://example.com"}` → network error

### Implementation

- [x] T006 [US1] Replace the `ShellExecCapability` stub in `node-agent/src/capability/builtin.rs` with a real implementation. The `execute()` method must: (1) validate input — reject empty command, clamp timeout to 1–300s with default 30s; (2) require `ctx.workspace_path` (return `Permanent` error if None); (3) resolve `working_directory` relative to workspace root, reject paths that escape workspace via `..`; (4) determine command mode — if `args` array present: direct exec (`Command::new(command).args(args)`), else: shell exec (`/bin/sh -c command`); (5) call `dangerous::check_command()` on the full command string; (6) build `SandboxConfig` with `network_isolated: true`, workspace, timeout, max_output=524288; (7) call `shell_exec::run_command()`; (8) return JSON with stdout (lossy UTF-8), stderr (lossy UTF-8), exit_code (default -1 if signal-killed), timed_out, truncated. Update the `description()` to reflect actual capabilities. Update `output_schema()` to include `timed_out` and `truncated` fields
- [x] T007 [US1] Add `"shell_exec"` to the workspace provisioning triggers in `node-agent/src/chat.rs` — update the `needs_workspace` match arm to include `"shell_exec"` alongside existing `"git_read" | "git_commit" | "file_write" | "file_read" | "create_branch"`

### Tests

- [x] T008 [P] [US1] Unit tests for bounded output reader in `node-agent/src/capability/shell_exec/output.rs` (inline `#[cfg(test)]` module): (1) small output within limit — data correct, truncated=false; (2) output exactly at limit — data correct, truncated=false; (3) output exceeding limit — data truncated to max_bytes, truncated=true; (4) empty output — empty vec, truncated=false
- [x] T009 [P] [US1] Unit tests for dangerous pattern detection in `node-agent/src/capability/shell_exec/dangerous.rs` (inline `#[cfg(test)]` module): (1) `rm -rf /` — blocked; (2) `rm -rf /*` — blocked; (3) fork bomb `:(){ :|:& };:` — blocked; (4) `dd if=/dev/zero of=/dev/sda` — blocked; (5) `shutdown -h now` — blocked; (6) safe commands pass: `echo hello`, `cargo test`, `ls -la`, `rm -rf ./build`; (7) `rm -rf /tmp/foo` — allowed (legitimate path)
- [x] T010 [P] [US1] Unit tests for `ShellExecCapability` in `node-agent/src/capability/shell_exec/mod.rs` (inline `#[cfg(test)]` module): (1) `check_command` integration with dangerous patterns; (2) `SandboxConfig` construction with defaults; (3) `CommandResult` JSON serialization produces expected fields. Add `#[cfg(unix)]` integration tests: (4) basic `echo hello` execution returns exit_code 0 and correct stdout; (5) timeout enforcement with `sleep 60` and 2s timeout; (6) exit code propagation — `false` command returns exit_code 1; (7) args mode bypasses shell interpretation: `command: "echo", args: ["hello; rm -rf /"]` → stdout contains literal `"hello; rm -rf /\n"`; (8) working directory override: `command: "pwd", working_directory: "src"` → stdout contains `workspace/src`; (9) working directory escape rejected: `working_directory: "../../etc"` → error; (10) env sanitization: `command: "env"` → stdout does NOT contain `ORTHANC_CRED_SOCKET` or `GIT_ASKPASS`; (11) filesystem write outside workspace blocked: `command: "touch /etc/test-file"` → non-zero exit code; (12) network blocked in no-internet mode: `command: "curl -s --connect-timeout 2 https://example.com"` → non-zero exit code with network error

**Checkpoint**: US1 complete — agents can run sandboxed commands without network access

---

## Phase 4: User Story 2 — Shell Execution With Internet Access (Priority: P2)

**Goal**: Agents can run commands that need network access (`npm install`, `cargo fetch`, `curl`) while maintaining filesystem restrictions and timeouts

**Independent Test**: Call `shell_exec_internet` with a network command → succeeds. Verify filesystem restriction still applies

### Implementation

- [x] T011 [US2] Add `ShellExecInternetCapability` struct in `node-agent/src/capability/builtin.rs`. Same as `ShellExecCapability` except: `name()` returns `"shell_exec_internet"`, `description()` mentions network access is allowed, and `execute()` builds `SandboxConfig` with `network_isolated: false`. Share all validation, dangerous pattern checking, and output handling logic with `ShellExecCapability` by extracting a private `execute_shell_command(input, ctx, network_isolated)` helper function used by both capabilities
- [x] T012 [US2] Register `ShellExecInternetCapability` in `register_builtins()` in `node-agent/src/capability/builtin.rs`
- [x] T013 [US2] Add `"shell_exec_internet"` to workspace provisioning triggers in `node-agent/src/chat.rs` — update the `needs_workspace` match arm
- [x] T014 [P] [US2] Add `ShellExecInternet` permission to `control-plane/src/main/scala/com/orthanc/controlplane/service/PermissionCatalog.scala` — add `val ShellExecInternet: PermissionDef = PermissionDef("shell_exec_internet", "Shell Execute (Internet)", "Execute shell commands in sandboxed environments with network access", "operational")` and add it to the `All` sequence
- [x] T015 [P] [US2] Create Flyway migration `control-plane/src/main/resources/db/migration/V031__shell_exec_internet_permission.sql` — INSERT `shell_exec_internet` into `platform_permissions` table matching the existing pattern from V024

### Tests

- [x] T016 [US2] Unit test for `ShellExecInternetCapability` in `node-agent/src/capability/builtin.rs` or `shell_exec/mod.rs`: verify `name()` returns `"shell_exec_internet"` and `input_schema()`/`output_schema()` match expected JSON schemas. Add `#[cfg(unix)]` test: verify `SandboxConfig` is built with `network_isolated: false`

**Checkpoint**: US2 complete — agents can run network-enabled commands with filesystem restrictions

---

## Phase 5: User Story 3 — Command Execution Safety and Audit Trail (Priority: P3)

**Goal**: Every shell execution emits a structured audit log entry. Dangerous commands are rejected before execution with clear error messages

**Independent Test**: Run a command and verify audit log contains task_id, command, exit_code, duration_ms, internet_enabled. Attempt a blocked pattern and verify rejection

### Implementation

- [x] T017 [US3] Add structured audit log emission in `node-agent/src/capability/shell_exec/mod.rs` — after `sandbox::run_command()` completes (or dangerous pattern is rejected), emit a `tracing::info!` event with fields: `task_id`, `agent_role`, `command`, `exit_code`, `duration_ms`, `stdout_bytes`, `stderr_bytes`, `internet_enabled`, `truncated`. For rejected dangerous commands, emit a `tracing::warn!` event with `task_id`, `agent_role`, `command`, `rejected_reason`, `pattern_category`
- [x] T018 [US3] Ensure dangerous command rejection returns `CapabilityError::InvalidInput` with a message that identifies the specific blocked pattern and category (e.g., "Command rejected: matches dangerous pattern 'recursive root deletion' (rm -rf /)")

### Tests

- [x] T019 [P] [US3] Unit test for audit log emission: use `tracing_subscriber::fmt::TestWriter` or a captured subscriber to verify that executing a command produces a log entry with all 9 required fields (task_id, agent_role, command, exit_code, duration_ms, stdout_bytes, stderr_bytes, internet_enabled, truncated)
- [x] T020 [P] [US3] Unit test for dangerous command rejection error format: verify `check_command("rm -rf /")` returns error containing both the pattern description and category

**Checkpoint**: All user stories complete — sandboxed execution with audit trail

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Code quality and validation

- [x] T021 Run `cargo fmt` on all modified/new files under `node-agent/`
- [x] T022 Run `cargo clippy --all-targets` and fix any warnings in new code
- [x] T023 Verify `cargo test` passes for all new and existing tests
- [x] T024 Verify `cargo build` compiles cleanly on the target (no `#[cfg(unix)]` compile errors on test platform)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Setup completion — BLOCKS all user stories
- **US1 (Phase 3)**: Depends on Foundational — core MVP
- **US2 (Phase 4)**: Depends on US1 (shares extracted helper function)
- **US3 (Phase 5)**: Depends on US1 (audit logging wraps the execution path)
- **Polish (Phase 6)**: Depends on all user stories being complete

### User Story Dependencies

- **US1 (P1)**: After Phase 2. No dependency on other stories
- **US2 (P2)**: After US1 (T011 extracts shared helper from T006). Control-plane tasks (T014, T015) can run in parallel with US1
- **US3 (P3)**: After US1 (audit wraps the execute path). Can start T019/T020 test design in parallel

### Parallel Opportunities

```text
Phase 2 parallel:
  T003 (output.rs) || T004 (dangerous.rs)
  → then T005 (sandbox.rs, depends on T003)

Phase 3 (US1) parallel:
  T008 (output tests) || T009 (dangerous tests) || T010 (mod tests)
  T006 (capability impl) → T007 (chat.rs triggers)

Phase 4 (US2) parallel:
  T014 (PermissionCatalog) || T015 (Flyway migration)  — can start during Phase 3
  T011 (internet capability) → T012 (register) → T013 (chat.rs)

Phase 5 (US3) parallel:
  T019 (audit tests) || T020 (rejection tests)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (T001–T002)
2. Complete Phase 2: Foundational (T003–T005)
3. Complete Phase 3: US1 (T006–T010)
4. **STOP and VALIDATE**: `cargo test` passes, manual test with `echo hello`
5. Deploy/demo shell_exec capability

### Incremental Delivery

1. Setup + Foundational → sandbox infrastructure ready
2. Add US1 → sandboxed local commands → MVP
3. Add US2 → internet-enabled commands → extended value
4. Add US3 → audit trail + safety → production-ready
5. Polish → code quality → merge-ready

---

## Notes

- All sandbox code is `#[cfg(unix)]` — non-Linux platforms return a clear error
- The `pre_exec` closure runs between fork() and exec() — must be async-signal-safe (no allocations). Pre-open `PathFd` handles in the parent
- After hitting output limit, MUST drain pipe to `sink()` to prevent child deadlock
- SIGTERM → 2s grace → SIGKILL sequence for timeout cleanup
- The `landlock` crate requires Linux 5.13+. If Landlock is unavailable, `run_command()` MUST return an error (strict enforcement per FR-005 MUST)
- `nix` features needed: `sched` (unshare), `signal` (killpg), `process`
