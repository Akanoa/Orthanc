# Implementation Plan: Agent Shell Execution Capability

**Branch**: `078-agent-shell-exec` | **Date**: 2026-03-02 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/078-agent-shell-exec/spec.md`

## Summary

Implement the `shell_exec` and `shell_exec_internet` capabilities for the orthanc node agent. Both run shell commands in a sandboxed environment with filesystem write restriction (workspace + `/tmp` only), process group isolation, bounded output capture (512 KB), configurable timeout (30–300s), and dangerous command blocking. The `shell_exec` variant additionally isolates the child in a network namespace (`CLONE_NEWNET`) to block all network access. The `shell_exec_internet` variant allows outbound network connections. Both capabilities are permission-gated via the control-plane's PermissionCatalog.

**Technical approach**: Linux-specific sandboxing using `unshare(CLONE_NEWNET)` for network isolation, Landlock LSM for filesystem write restriction, `process_group(0)` + `killpg` for process tree cleanup, and async bounded output readers with pipe draining. The existing `ShellExecCapability` stub in `builtin.rs` is replaced with a real implementation backed by a new `shell_exec` module.

## Technical Context

**Language/Version**: Rust stable 1.93+ (node-agent only)
**Primary Dependencies**: tokio 1 (process, time, io), nix 0.29 (new — sched, signal, process), landlock 0.4 (new — filesystem restriction), regex 1 (new — dangerous pattern matching), async-trait 0.1 (existing), serde_json 1 (existing)
**Storage**: N/A (no database changes for node-agent; one Flyway migration for control-plane permission)
**Testing**: `cargo test` (unit tests), integration tests on Linux (sandbox tests require `CLONE_NEWNET` + Landlock support)
**Target Platform**: Linux (kernel 5.13+ for Landlock, 3.8+ for `CLONE_NEWNET`). Windows/macOS: capabilities return `Permanent` error.
**Project Type**: Single — extends existing `node-agent` crate
**Performance Goals**: <2s overhead for sandbox setup + output capture (SC-001)
**Constraints**: 512 KB max output per stream (stdout and stderr independently), 300s max timeout, Linux-only sandbox enforcement
**Scale/Scope**: 2 new capability implementations, 1 new module (~500 lines), ~100 lines control-plane changes

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained increment. shell_exec (P1) delivers value independently. shell_exec_internet (P2) extends it. No dependency on unimplemented features. |
| II. Contract-First Design | PASS | Capability trait is the contract (name, input_schema, output_schema). No new cross-boundary API. The capability operates within the existing node-agent execution loop. JSON schema defines the contract for AI tool calls. |
| III. Security by Default | PASS | Sandboxed by design: network isolation, filesystem write restriction, dangerous command blocking, environment sanitization, audit logging. Credentials excluded from child environment (FR-012). |
| IV. Technology Agnosticism | PASS | Implementation is behind the `Capability` trait adapter. No provider-specific types leak into orchestration logic. |
| V. Distributed Resilience | PASS | Shell execution is stateless per-invocation. No distributed state to recover. Timeout + process kill ensures no runaway processes. |
| VI. Formal Verification | N/A | No distributed protocol changes. Shell exec is a local operation with no state transitions requiring verification. De minimis exception applies. |

**Post-design re-check**: All gates still pass. No new violations introduced.

## Project Structure

### Documentation (this feature)

```text
specs/078-agent-shell-exec/
├── plan.md              # This file
├── research.md          # Phase 0 output — sandbox mechanism research
├── data-model.md        # Phase 1 output — entity definitions
├── quickstart.md        # Phase 1 output — integration test scenarios
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/
├── Cargo.toml                                    # Add nix, landlock deps
└── src/
    └── capability/
        ├── builtin.rs                            # Update ShellExecCapability, add ShellExecInternetCapability
        └── shell_exec/                           # NEW MODULE
            ├── mod.rs                            # Public API: run_command(), SandboxConfig, CommandResult
            ├── sandbox.rs                        # Process spawning with pre_exec sandbox (Landlock + unshare)
            ├── output.rs                         # Bounded output capture with truncation + pipe draining
            └── dangerous.rs                      # Dangerous command pattern detection

control-plane/
├── src/main/scala/.../service/PermissionCatalog.scala    # Add ShellExecInternet permission
└── src/main/resources/db/migration/V031__shell_exec_internet_permission.sql  # New permission INSERT
```

**Structure Decision**: The shell_exec module is placed under `capability/` alongside existing capability code. The three sub-modules (sandbox, output, dangerous) separate concerns cleanly: sandbox handles OS-level isolation, output handles bounded capture, dangerous handles pre-execution filtering.

## Architecture

### Capability Registration

Two separate capability structs share the same sandbox infrastructure:

- `ShellExecCapability` — name: `"shell_exec"`, network_isolated: `true`
- `ShellExecInternetCapability` — name: `"shell_exec_internet"`, network_isolated: `false`

Both are registered in `register_builtins()` and gated by separate permissions in the whitelist.

### Execution Flow

```
Agent calls shell_exec(command, args, timeout, working_dir)
  │
  ├─ 1. Validate input (non-empty command, timeout in range)
  ├─ 2. Check workspace is provisioned (required)
  ├─ 3. Resolve working directory (relative to workspace root)
  ├─ 4. Check dangerous command patterns → reject if match
  ├─ 5. Build SandboxConfig { workspace, network_isolated, timeout, max_output }
  ├─ 6. Spawn process via sandbox::run_command()
  │     └─ pre_exec: process_group(0) + Landlock + optional CLONE_NEWNET
  │     └─ env: PATH, HOME, LANG only
  ├─ 7. Capture stdout/stderr with bounded readers (tokio::join!)
  ├─ 8. Apply timeout (tokio::time::timeout)
  │     └─ On timeout: SIGTERM → 2s grace → SIGKILL → reap
  ├─ 9. Emit audit log (tracing structured event)
  └─ 10. Return { stdout, stderr, exit_code, timed_out, truncated }
```

### Sandbox Layers (Defense in Depth)

| Layer | Mechanism | What it prevents |
|-------|-----------|------------------|
| 1. Pre-execution | Dangerous pattern regex | Fork bombs, `rm -rf /`, disk wipers |
| 2. Process group | `process_group(0)` + `killpg` | Orphaned child processes |
| 3. Network (shell_exec only) | `unshare(CLONE_NEWNET)` | All network traffic |
| 4. Filesystem | Landlock LSM | Writes outside workspace + /tmp |
| 5. Environment | Sanitized env vars: `PATH=/usr/local/bin:/usr/bin:/bin`, `HOME=<workspace>`, `LANG=en_US.UTF-8` | Credential leakage |
| 6. Output | Bounded readers + pipe drain | Memory exhaustion |
| 7. Timeout | `tokio::time::timeout` | Runaway processes |

### Platform Handling

On non-Linux platforms (Windows, macOS), both capabilities return `CapabilityError::Permanent` with a message explaining that shell execution requires Linux. This matches the existing pattern for `#[cfg(unix)]` code in the codebase.

### Input Schema (Both Variants)

```json
{
  "type": "object",
  "properties": {
    "command": {
      "type": "string",
      "description": "Command string passed to /bin/sh -c, OR the program name when args are provided."
    },
    "args": {
      "type": "array",
      "items": { "type": "string" },
      "description": "Arguments passed directly to the program (bypasses shell interpretation). When provided, command is the program name."
    },
    "timeout_seconds": {
      "type": "integer",
      "minimum": 1,
      "maximum": 300,
      "default": 30,
      "description": "Maximum execution time in seconds."
    },
    "working_directory": {
      "type": "string",
      "description": "Working directory relative to workspace root."
    }
  },
  "required": ["command"]
}
```

**Command execution modes** (FR-010):
- `command` alone (no `args`): passed to `/bin/sh -c "<command>"` — shell interpretation enabled
- `command` + `args`: executed directly as `Command::new(command).args(args)` — no shell interpretation

### Output Schema

```json
{
  "type": "object",
  "properties": {
    "stdout": { "type": "string" },
    "stderr": { "type": "string" },
    "exit_code": { "type": "integer" },
    "timed_out": { "type": "boolean" },
    "truncated": { "type": "boolean" }
  },
  "required": ["stdout", "stderr", "exit_code", "timed_out", "truncated"]
}
```

### Audit Log Format (FR-009)

Structured tracing event emitted after every execution:

```rust
tracing::info!(
    task_id = %ctx.task_id,
    agent_role = ?ctx.agent_role,
    command = %command_string,
    exit_code = exit_code,
    duration_ms = duration.as_millis(),
    stdout_bytes = stdout.len(),
    stderr_bytes = stderr.len(),
    internet_enabled = !network_isolated,
    truncated = truncated,
    "shell_exec completed"
);
```

### Control-Plane Changes

1. **PermissionCatalog.scala**: Add `ShellExecInternet` permission definition
2. **Flyway V031**: INSERT `shell_exec_internet` into `platform_permissions` table
3. **Chat dispatch** (node-agent `chat.rs`): Add `"shell_exec" | "shell_exec_internet"` to workspace provisioning triggers

## Complexity Tracking

No constitution violations to justify. All principles pass cleanly.
