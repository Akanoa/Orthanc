# Implementation Plan: Agent Git Write Capabilities

**Branch**: `077-agent-git-write` | **Date**: 2026-03-02 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/077-agent-git-write/spec.md`

## Summary

Implement `file_write`, `git_commit`, and `git_create_branch` capabilities on the node-agent so AI agents can modify files, commit changes, and create branches within their assigned workspace. All write operations are gated by a FileScope (glob-based allowed/denied path rules). Commits use per-agent author identity and structured metadata. Push includes automatic divergence handling (fetch+rebase+retry). The control plane is extended to populate `FileScope` and dynamic branch in `WorkspaceConfig`.

## Technical Context

**Language/Version**: Rust stable (node-agent), Scala 3.5+/JVM 21 (control-plane)
**Primary Dependencies**: git2 0.20 (local reads via git_read only), git CLI >= 2.30 (all write operations: add, commit, push, fetch, rebase), glob 0.3 (FileScope matching), secrecy 0.10 (credentials), tokio 1 (async), tonic 0.14 (gRPC); existing Scala deps (ScalikeJDBC, pekko-grpc)
**Storage**: No schema changes. Existing `project_repositories` (V019), `platform_permissions` (V024/V025), `project_agent_role_permissions` (V024)
**Testing**: `cargo test` (unit + integration), `sbt test` (control-plane unit)
**Target Platform**: Linux server (primary), Windows (dev/CI with `#[cfg]` guards)
**Project Type**: Distributed — Rust node-agent + Scala control-plane
**Performance Goals**: Write-commit-push cycle < 30s (SC-001)
**Constraints**: Credentials never visible to AI agent (SC-005). FileScope violations caught before remote push (SC-002).
**Scale/Scope**: Single-agent write operations. Multi-agent concurrent pushes handled as safety net only.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained increment building on 076 (workspace provisioning). No unimplemented dependencies. Scope explicitly excludes merge coordination (future feature). |
| II. Contract-First Design | PASS | Proto contracts already defined (WorkspaceConfig, FileScope, GitOperationEvent, CommitDetails). Capability JSON Schemas defined in stubs. No new proto messages needed — only populating existing fields. |
| III. Security by Default | PASS | FileScope enforcement prevents unauthorized writes. Credentials injected via GIT_ASKPASS (never visible to agent). FR-013 explicitly addresses credential security. |
| IV. Technology Agnosticism | PASS | Domain logic (FileScope matching, commit metadata) is language-agnostic. AI provider adapters untouched. |
| V. Distributed Resilience | PASS | Divergence handling (fetch+rebase+retry) addresses concurrent push scenarios. Agent workspaces are isolated. Push failures are recoverable. |
| VI. Formal Verification | N/A | No new distributed protocol or state machine introduced. Existing protocols unchanged. De minimis exception applies. |

## Project Structure

### Documentation (this feature)

```text
specs/077-agent-git-write/
├── plan.md              # This file
├── spec.md              # Feature specification
├── research.md          # Phase 0 research
├── data-model.md        # Phase 1 data model
├── quickstart.md        # Phase 1 quickstart
├── contracts/           # Phase 1 contracts (JSON Schemas)
└── checklists/
    └── requirements.md  # Spec quality checklist
```

### Source Code (repository root)

```text
node-agent/
├── src/
│   ├── capability/
│   │   ├── mod.rs            # CapabilityContext extension (add file_scope, agent metadata)
│   │   ├── builtin.rs        # Implement file_write, git_commit stubs + new git_create_branch
│   │   └── file_scope.rs     # NEW: FileScope validation (glob matching)
│   ├── workspace/
│   │   ├── mod.rs            # WorkspaceManager: add branch checkout for write ops
│   │   └── git_cli.rs        # GitCli: add push(), add(), commit_with_author(), rebase()
│   └── chat.rs               # Extend lazy provisioning to file_write/git_commit/git_create_branch
└── Cargo.toml                # Add glob dependency

control-plane/
└── src/main/scala/com/orthanc/controlplane/service/
    └── ChatService.scala     # Populate FileScope + branch in WorkspaceConfig; trigger on any git perm
```

**Structure Decision**: Extends existing Rust node-agent capability system and Scala control-plane ChatService. No new crates/projects. One new Rust module (`file_scope.rs`). All changes within existing project structure.

## Complexity Tracking

No violations to justify.
