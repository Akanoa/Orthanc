# Research: Agent Git Write Capabilities

**Feature**: 077-agent-git-write | **Date**: 2026-03-02

## Decision 1: Git Library Strategy for Write Operations

**Decision**: git CLI for all write operations (staging, commit, push, fetch, rebase). git2-rs retained only for read operations (`git_read` capability).

**Rationale**: ADR-0021 §2 recommends hybrid, but for write operations git CLI is strictly superior: `git commit --author` handles custom author identity simply, `git add` handles staging reliably, and all network operations (push, fetch, rebase) already use CLI via GIT_ASKPASS (feature 076). Using git2-rs for staging/commit would add complexity (index manipulation, tree/commit object construction) with no practical benefit, since the commit must be pushed via CLI anyway. git2-rs remains for `git_read` (blame, log, file content) where its in-process speed matters.

**Alternatives considered**:
- git2-rs for local + CLI for network (original hybrid plan): Rejected — unnecessary complexity for staging/commit when CLI handles it cleanly with `--author` flag.
- git2-rs only: Rejected — no GIT_ASKPASS support for push, broken rebase implementation.
- git CLI only (including reads): Rejected — git2-rs is already working well for read operations.

## Decision 2: FileScope Glob Matching Implementation

**Decision**: Use the `glob` crate's `Pattern::matches_path_with()` for FileScope validation. Implement a `FileScope` struct in a new `node-agent/src/capability/file_scope.rs` module.

**Rationale**: The `glob` crate is Rust's standard glob matching library (90M+ downloads). It supports `**`, `*`, `?` patterns that match the proto's `FileScope` contract (repeated string glob patterns). Matching is done purely on relative paths within the workspace — no filesystem access needed for validation.

**Alternatives considered**:
- `globset` (ripgrep's crate): More powerful (compiled glob sets, regex backend) but heavier. Overkill for per-file scope checks.
- Manual regex: Error-prone, doesn't handle `**` nesting correctly.
- `ignore` crate (gitignore-style): Closest to .gitignore semantics but adds directory walking features we don't need.

**Implementation**:
```
FileScope { allowed_paths: Vec<String>, denied_paths: Vec<String> }
  - is_allowed(path: &str) -> bool:
    1. If denied_paths contains any pattern matching path → DENIED (deny overrides)
    2. If allowed_paths is empty → ALLOWED (no restrictions per Q1 clarification)
    3. If any allowed_paths pattern matches path → ALLOWED
    4. Otherwise → DENIED
```

## Decision 3: Commit Author Identity Construction

**Decision**: Derive git author from agent role name and a truncated task ID. Format: `{role_name} <{task_id_prefix}@orthanc.agent>`.

**Rationale**: Per spec clarification Q2, each agent gets a unique author identity based on role/ID. Using role_name provides human-readable `git blame` output. Using task_id prefix provides uniqueness without exposing internal UUIDs in full. The `@orthanc.agent` domain makes agent commits visually distinct from human commits.

**Example**: `developer <abc123de@orthanc.agent>` for a developer agent with task_id starting with `abc123de-...`.

**Future extension**: User-defined author override with agent as `Co-authored-by` trailer (deferred per spec).

## Decision 4: Structured Commit Message Format

**Decision**: Follow ADR-0021 §3 format:
```
[orthanc] <user-provided summary>

task_id: <uuid>
correlation_id: <uuid>
agent_role: <role_name>
step: <step_number>
```

**Rationale**: The `[orthanc]` prefix enables filtering agent commits. Trailers provide machine-parseable metadata for audit and traceability. `correlation_id` maps to `conversation_id` from ChatTaskAssignment.

## Decision 5: Divergence Handling Strategy

**Decision**: Fetch + rebase + retry loop with max 3 push attempts.

**Rationale**: Per ADR-0021 §4, rebase produces linear history on feature branches. Since agents work on isolated disposable branches (clarification Q3), divergence is rare — this is a safety net. Three attempts (push → fetch+rebase → push → fetch+rebase → push) balances reliability against infinite loops.

**Sequence**:
1. `git push origin <branch>` (via CLI)
2. If rejected (non-fast-forward): `git fetch origin` → `git rebase origin/<branch>`
3. If rebase succeeds: retry push
4. If rebase conflicts: `git rebase --abort`, return error with conflicting file list
5. Max 3 total push attempts before permanent failure

## Decision 6: CapabilityContext Extension

**Decision**: Extend `CapabilityContext` with four new fields: `file_scope`, `agent_role`, `correlation_id`, and `step_number`.

**Rationale**: `file_write` and `git_commit` capabilities need FileScope for validation. `git_commit` needs agent_role, correlation_id, and step_number for structured commit messages. Adding these to the context is cleaner than passing them as hidden parameters in the input JSON.

**Proto change needed**: Add `agent_role` field to `ChatTaskAssignment` (field 11) so the control plane can convey it. `correlation_id` maps from existing `conversation_id`. `step_number` is tracked in the execution loop.

## Decision 7: Control-Plane WorkspaceConfig Population

**Decision**: Extend `ChatService.routeThroughNode()` to populate `WorkspaceConfig` when any git/file permission is in the capability whitelist (not just `git_read`). Populate `file_scope` from role configuration and `branch` from task context or a default convention.

**Rationale**: Currently, WorkspaceConfig is only built when `git_read` is in the whitelist, with hardcoded `branch="main"` and no FileScope. Write capabilities need the workspace too, with proper branch assignment and scope restrictions.

**Implementation**:
- Trigger: any of `git_read`, `git_commit`, `file_write`, `file_read`, `create_branch` in whitelist
- `branch`: Use repository's default branch for now (from `RepositoryCredential.default_branch` or fallback to "main"). Dynamic branch assignment deferred to task orchestration feature.
- `file_scope`: Empty for now (full access per Q1 clarification). Future: load from role configuration.
- `clone_depth`: 0 (full clone) when `git_commit` is in whitelist (need history for rebase); 1 (shallow) otherwise.

## Decision 8: Lazy Provisioning for Write Capabilities

**Decision**: Extend the lazy provisioning gate in `chat.rs` to trigger on `file_write`, `git_commit`, and `git_create_branch` in addition to `git_read`.

**Rationale**: Write operations need a workspace just like read operations. The existing lazy provisioning pattern works well — provision on first use, reuse afterward. A single gate check for any git/file capability avoids code duplication.

## Decision 9: New Dependency — `glob` Crate

**Decision**: Add `glob = "0.3"` to `node-agent/Cargo.toml`.

**Rationale**: Standard, minimal glob matching. No transitive dependencies. Already widely used in the Rust ecosystem. Only used for FileScope path validation.

**Alternative**: Could implement basic glob matching manually, but the `glob` crate handles edge cases (`**` across directories, character classes) that are easy to get wrong.

## Decision 10: Edge Case Handling — Disk Full & Credential Expiry

**Decision**: Rely on existing infrastructure for disk full and credential expiry edge cases. No special handling in write capabilities.

**Rationale**: Disk full during `file_write` produces a standard I/O error that propagates as a `Permanent` capability error — no special detection needed. Credential expiry between staging and pushing is handled by `orthanc-askpass` which fetches fresh credentials from the credential broker on each git CLI invocation (feature 076). If the broker itself is down, the CLI push fails with a transient error that triggers the existing retry loop.

## Decision 11: Audit Observability — tracing::debug for MVP

**Decision**: Use `tracing::debug!` structured log events as the audit mechanism for `GitOperationEvent` in the MVP. Defer integration with a dedicated observability pipeline.

**Rationale**: SC-004 requires "traceable audit event in the observability pipeline." For MVP, structured tracing events satisfy this: they are machine-parseable, filterable, and can be forwarded to any log aggregator (ELK, Loki, etc.) via standard tracing subscribers. A dedicated event bus or gRPC audit stream is a future enhancement when the platform matures.
