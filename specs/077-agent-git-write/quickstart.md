# Quickstart: Agent Git Write Capabilities

**Feature**: 077-agent-git-write | **Date**: 2026-03-02

## What This Feature Does

Enables AI agents to write files, commit changes, and create branches in their assigned git workspace. Previously agents could only read files (feature 076). Now agents with appropriate permissions can:

1. **Write files** (`file_write`) — create/overwrite files in the workspace, gated by FileScope
2. **Commit & push** (`git_commit`) — stage files, create a commit with structured metadata, push to remote
3. **Create branches** (`git_create_branch`) — create and push new feature branches

## Prerequisites

- Feature 076 (agent-git-workspace) deployed — provides workspace provisioning, credential broker, and askpass
- Git CLI >= 2.30 on node agents
- `orthanc-askpass` binary deployed alongside `orthanc-agent`
- Project has a configured git repository with credentials in the control plane

## Implementation Order

### Phase 1 — Foundation (P1)
1. **FileScope module** — glob matching validation (`file_scope.rs`)
2. **CapabilityContext extension** — add file_scope, agent_role, correlation_id, step_number
3. **Proto change** — add `agent_role` field to `ChatTaskAssignment`
4. **GitCli extensions** — add(), push(), commit_with_author(), run_git_with_output()

### Phase 2 — Core Capabilities (P1)
5. **file_write implementation** — write files with FileScope validation
6. **git_commit implementation** — stage, commit (git2-rs), push (CLI), divergence handling
7. **Lazy provisioning extension** — trigger workspace provisioning for write caps too
8. **Control-plane WorkspaceConfig** — populate for any git permission, dynamic branch/clone_depth

### Phase 3 — Branch Management (P2)
9. **git_create_branch implementation** — create + push with naming validation
10. **Rebase conflict reporting** — detect conflict files, emit CONFLICT_ESCALATED event

### Phase 4 — Testing & Audit
11. **Unit tests** — FileScope, commit message formatting, author identity, rebase detection
12. **Integration tests** — full write-commit-push cycle with real git repo
13. **Control-plane tests** — WorkspaceConfig population, agent_role propagation

## Key Files to Modify

| File | Change |
|------|--------|
| `node-agent/src/capability/file_scope.rs` | NEW: FileScope validation module |
| `node-agent/src/capability/mod.rs` | Extend CapabilityContext |
| `node-agent/src/capability/builtin.rs` | Implement file_write, git_commit stubs; add git_create_branch |
| `node-agent/src/workspace/git_cli.rs` | Add push, add, rebase, commit methods |
| `node-agent/src/chat.rs` | Extend lazy provisioning to write caps |
| `node-agent/Cargo.toml` | Add `glob` dependency |
| `proto/orthanc/uruk/v1/uruk_chat.proto` | Add `agent_role` field 11 |
| `control-plane/.../ChatService.scala` | Populate WorkspaceConfig for all git perms |

## Verification

```bash
# Node-agent
cd node-agent && cargo test
cd node-agent && cargo clippy

# Control-plane (Docker on Windows)
MSYS_NO_PATHCONV=1 docker run --rm \
  -v "F:\Projets\Lab\Rust\orthanc:/workspace" \
  -w /workspace/control-plane \
  registry.gitlab.com/akanoa/orthanc/e2e:latest \
  sbt test
```
