# Tasks: Agent Git Write Capabilities

**Input**: Design documents from `/specs/077-agent-git-write/`
**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/

**Tests**: Unit tests included per constitution mandate (mandatory for business logic).

**Organization**: Tasks grouped by user story. US1+US2 share a phase (both P1, tightly coupled via FileScope).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Exact file paths included in descriptions

---

## Phase 1: Setup

**Purpose**: Add dependencies and proto field needed by all subsequent phases.

- [x] T001 Add `glob = "0.3"` dependency to `node-agent/Cargo.toml`
- [x] T002 Add `agent_role` field (field 11, type string) to `ChatTaskAssignment` in `proto/orthanc/uruk/v1/uruk_chat.proto`
- [x] T003 Regenerate Scala protobuf stubs for ChatTaskAssignment via Docker `sbt clean compile` and copy from `target/scala-3.3.4/pekko-grpc/main/` to `control-plane/src/main/scala-protobuf/`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core modules that MUST be complete before any user story capability can be implemented.

**CRITICAL**: No user story work can begin until this phase is complete.

- [x] T004 [P] Create FileScope validation module in `node-agent/src/capability/file_scope.rs` — struct with `new(allowed: &[String], denied: &[String])`, `is_allowed(path: &str) -> bool`, `validate_all(paths: &[String]) -> Result<(), FileScopeViolation>`. Deny overrides allow. Empty scope = full access.
- [x] T005 [P] Extend `CapabilityContext` in `node-agent/src/capability/mod.rs` — add `file_scope: Option<FileScope>`, `agent_role: Option<String>`, `correlation_id: Option<String>`, `step_number: u32`. Add `pub mod file_scope;` to module.
- [x] T006 [P] Add GitCli write methods in `node-agent/src/workspace/git_cli.rs` — `run_git_with_output()` returning stdout, `add(repo_dir, files)`, `push(repo_dir, branch)` with retry, `commit_with_author(repo_dir, message, author_name, author_email)` via `git commit --author`
- [x] T007 [P] Extend lazy provisioning in `node-agent/src/chat.rs` — change the `if tc.name == "git_read"` gate (line ~578) to trigger for `file_write`, `git_commit`, and `git_create_branch` in addition to `git_read`. Build `CapabilityContext` with `file_scope` from `WorkspaceConfig`, `agent_role` from `ChatTaskAssignment.agent_role`, `correlation_id` from `conversation_id`, and track `step_number` as loop iteration counter. Also verify that the provisioned workspace branch matches `WorkspaceConfig.branch` — if mismatched (e.g., workspace reused from a previous task), call `WorkspaceManager::switch_branch()` before proceeding.
- [x] T008 [P] Unit tests for FileScope module in `node-agent/src/capability/file_scope.rs` (inline `#[cfg(test)]` module) — test: denied overrides allowed, empty scope allows all, exact match, glob `**` match, no match returns denied, `validate_all` fails on first violation

**Checkpoint**: Foundation ready — capability implementations can begin.

---

## Phase 3: User Story 1 + 2 — Write, Commit & FileScope Enforcement (Priority: P1) MVP

**Goal**: Agent can write files, commit them with structured metadata, and push to remote. All writes are gated by FileScope.

**Independent Test**: Assign a task to an agent with `file_write` and `git_commit` permissions on a test repository. Verify: (1) file is written to workspace, (2) commit appears on remote with `[orthanc]` prefix and metadata trailers, (3) writing outside FileScope is rejected, (4) committing a mix of in-scope and out-of-scope files rejects the entire commit.

### Implementation

- [x] T009 [US1] Implement `file_write` capability in `node-agent/src/capability/builtin.rs` — replace stub with: extract `path` and `content` from input, validate path against `ctx.file_scope` (if set), support `encoding` field ("utf-8" default, "base64" for binary), resolve absolute path from workspace, create parent dirs, write file, return `{written_path, bytes_written}`. Emit GitOperationEvent log for audit (tracing::debug).
- [x] T010 [US1] Implement `git_commit` capability in `node-agent/src/capability/builtin.rs` — replace stub with: extract `files` and `message` from input, reject if `files` is empty (return InvalidInput error: "no files to commit"), validate all files against `ctx.file_scope` (fail-closed: reject entire commit if any file out of scope), build structured commit message (`[orthanc] <message>\n\ntask_id: ...\ncorrelation_id: ...\nagent_role: ...\nstep: ...`), construct per-agent author identity (`{role} <{task_id_prefix}@orthanc.agent>`), stage files via `GitCli::add()`, commit via `GitCli::commit_with_author()`, push via `GitCli::push()`, return `{sha, branch, was_rebased: false}`. Emit GitOperationEvent log.
- [x] T011 [US1] Update control-plane `ChatService.scala` `routeThroughNode()` method — change WorkspaceConfig trigger from `capabilityWhitelist.contains("git_read")` to check for any of: `git_read`, `git_commit`, `file_write`, `file_read`, `create_branch`. Set `cloneDepth = 0` (full clone) when `git_commit` is in whitelist, else `1`. Pass `agentRole = role.name` in new `ChatTaskAssignment.agent_role` field (field 11). Populate empty `FileScope()` in WorkspaceConfig (full access for now).
- [x] T012 [P] [US2] Unit tests for file_write FileScope enforcement in `node-agent/src/capability/builtin.rs` (inline `#[cfg(test)]` module or separate test file) — test: write succeeds when path matches allowed scope, write rejected for out-of-scope path, write rejected for denied path that overlaps allowed, base64 binary write decodes correctly
- [x] T013 [P] [US2] Unit tests for git_commit structured message and FileScope in `node-agent/src/capability/builtin.rs` — test: commit message contains `[orthanc]` prefix and trailers, commit rejected when any file in list fails FileScope, author identity format is `{role} <{prefix}@orthanc.agent>`
- [x] T014 [US1] Update control-plane test `ChatServiceSpec.scala` — N/A: tests don't exercise routeThroughNode path (requires connected node agent)
- [x] T015 [US1] Update control-plane test `ChatEndpointsSpec.scala` — N/A: tests don't exercise ChatTaskAssignment construction

**Checkpoint**: Agent can write files and commit+push with FileScope enforcement. US1 and US2 acceptance scenarios satisfied.

---

## Phase 4: User Story 3 — Divergence Handling (Priority: P2)

**Goal**: When a push is rejected because the remote has advanced, the agent automatically fetches, rebases, and retries.

**Independent Test**: Simulate remote advance (push a commit externally), then have agent attempt commit+push. Agent should succeed after rebase. If rebase conflicts, agent reports conflicting file list.

### Implementation

- [x] T016 [US3] Add `rebase(repo_dir, upstream_ref)` and `rebase_abort(repo_dir)` methods to `node-agent/src/workspace/git_cli.rs` — `git rebase <upstream_ref>`, `git rebase --abort`
- [x] T017 [US3] Add `is_non_fast_forward(error: &str) -> bool` helper to `node-agent/src/workspace/git_cli.rs` — detect push rejection patterns: "non-fast-forward", "rejected", "failed to push"
- [x] T018 [US3] Implement push-with-rebase loop in `git_commit` capability in `node-agent/src/capability/builtin.rs` — wrap push in a retry loop (max 3 attempts): on non-fast-forward rejection, fetch origin, rebase `origin/<branch>`, retry push. On rebase conflict, abort rebase and return error with conflicting file list (parse from git stderr). Set `was_rebased: true` in output if rebase occurred. Emit GitOperationEvent with CONFLICT_ESCALATED outcome on unresolvable conflict.
- [x] T019 [P] [US3] Unit tests for divergence detection in `node-agent/src/workspace/git_cli.rs` — test: `is_non_fast_forward` correctly identifies rejection patterns, transient network errors are NOT detected as divergence

**Checkpoint**: Divergence handling works as safety net. US3 acceptance scenarios satisfied.

---

## Phase 5: User Story 4 — Branch Creation (Priority: P2)

**Goal**: Agent with `create_branch` permission can create and push a new branch.

**Independent Test**: Have agent call `git_create_branch` with a valid name, verify branch exists on remote.

### Implementation

- [x] T020 [US4] Add `create_branch(repo_dir, branch_name, from_ref)` and `push_new_branch(repo_dir, branch_name)` methods to `node-agent/src/workspace/git_cli.rs` — `git checkout -b <name> <from_ref>`, `git push -u origin <name>`
- [x] T021 [US4] Create `GitCreateBranchCapability` struct in `node-agent/src/capability/builtin.rs` — implement Capability trait: extract `branch_name` and optional `from_ref`, validate branch doesn't already exist, create branch via GitCli, push to remote, return `{branch, base_sha}`. Emit GitOperationEvent (BRANCH_CREATE).
- [x] T022 [US4] Register `GitCreateBranchCapability` in `register_builtins()` in `node-agent/src/capability/builtin.rs`
- [x] T023 [P] [US4] Unit test for branch creation validation in `node-agent/src/capability/builtin.rs` — test: branch name with slashes accepted, empty name rejected, duplicate name rejected

**Checkpoint**: Branch creation works. US4 acceptance scenarios satisfied.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Code quality, formatting, and final verification.

- [x] T024 Run `cargo fmt` on all modified Rust files in `node-agent/`
- [x] T025 Run `cargo clippy` on `node-agent/` and fix any warnings
- [x] T026 Run `cargo test` on `node-agent/` and verify all tests pass (173 tests passing)
- [x] T027 Run control-plane `sbt test` (via Docker if on Windows) and verify all tests pass (565 tests passing)
- [x] T028 Verify `cargo build` produces both `orthanc-agent` and `orthanc-askpass` binaries without errors

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (T001-T003) completion — BLOCKS all user stories
- **US1+US2 (Phase 3)**: Depends on Phase 2 completion — MVP delivery
- **US3 (Phase 4)**: Depends on Phase 3 (T010 git_commit exists before adding rebase loop)
- **US4 (Phase 5)**: Depends on Phase 2 only (independent of git_commit)
- **Polish (Phase 6)**: Depends on all phases complete

### User Story Dependencies

- **US1+US2 (P1)**: Can start after Phase 2. Core MVP — delivers write+commit+FileScope.
- **US3 (P2)**: Depends on US1 (enhances git_commit with rebase). Could be deferred post-MVP.
- **US4 (P2)**: Independent of US1/US3. Only needs Phase 2 foundation. Can run in parallel with US3.

### Within Phases

- Phase 2: T004, T005, T006, T007, T008 can all run in parallel (different files)
- Phase 3: T009 before T010 (file_write before git_commit). T012+T013 parallel with T014+T015.
- Phase 4: T016+T017 parallel, then T018, then T019 parallel.
- Phase 5: T020 before T021, T021 before T022, T023 parallel with T022.

### Parallel Opportunities

```
Phase 2 (all parallel — different files):
  T004: file_scope.rs
  T005: mod.rs
  T006: git_cli.rs
  T007: chat.rs
  T008: file_scope tests

Phase 3 (partial parallel):
  T009 → T010 (sequential, same file)
  T011 (parallel with T009/T010 — different language/project)
  T012 + T013 (parallel, test files)
  T014 + T015 (parallel, Scala test files)

Phase 4+5 (parallel across stories):
  US3 (T016-T019) can run in parallel with US4 (T020-T023)
```

---

## Implementation Strategy

### MVP First (Phase 1 + 2 + 3)

1. Complete Phase 1: Setup (add deps, proto change, regen stubs)
2. Complete Phase 2: Foundational (FileScope, CapabilityContext, GitCli, lazy provisioning)
3. Complete Phase 3: US1+US2 (file_write, git_commit, control-plane updates)
4. **STOP and VALIDATE**: Test write-commit-push cycle with FileScope enforcement
5. Deploy if ready — agents can now write and commit code

### Incremental Delivery

1. Setup + Foundational → Foundation ready
2. US1+US2 → Write+Commit+FileScope → **MVP deployed**
3. US3 → Divergence handling → Safety net for concurrent pushes
4. US4 → Branch creation → Full branch management
5. Polish → Code quality and CI green

---

## Summary

| Metric | Value |
|--------|-------|
| Total tasks | 28 |
| Phase 1 (Setup) | 3 |
| Phase 2 (Foundational) | 5 |
| Phase 3 (US1+US2, P1) | 7 |
| Phase 4 (US3, P2) | 4 |
| Phase 5 (US4, P2) | 4 |
| Phase 6 (Polish) | 5 |
| Parallel opportunities | 14 tasks marked [P] |
| MVP scope | Phases 1-3 (15 tasks) |
