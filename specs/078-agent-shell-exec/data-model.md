# Data Model: Agent Shell Execution Capability

**Feature**: 078-agent-shell-exec
**Date**: 2026-03-02

## Entities

### SandboxConfig

Configuration for a single sandboxed command execution.

| Field | Type | Required | Default | Description |
|-------|------|----------|---------|-------------|
| workspace_dir | PathBuf | Yes | — | Absolute path to the task's provisioned workspace |
| network_isolated | bool | Yes | — | `true` for shell_exec, `false` for shell_exec_internet |
| timeout | Duration | Yes | 30s | Maximum execution time (1–300s) |
| max_output_bytes | usize | Yes | 524288 | Maximum output size per stream — 512 KB each for stdout and stderr |

### CommandResult

Output of a sandboxed command execution.

| Field | Type | Description |
|-------|------|-------------|
| stdout | Vec\<u8\> | Captured standard output (up to max_output_bytes) |
| stderr | Vec\<u8\> | Captured standard error (up to max_output_bytes) |
| exit_code | Option\<i32\> | Process exit code (None if killed by signal) |
| timed_out | bool | Whether the command was killed due to timeout |
| stdout_truncated | bool | Whether stdout was truncated at the size limit |
| stderr_truncated | bool | Whether stderr was truncated at the size limit |
| duration | Duration | Wall-clock execution time |

### BoundedOutput

Internal representation of a size-limited output stream.

| Field | Type | Description |
|-------|------|-------------|
| data | Vec\<u8\> | Captured bytes (up to limit) |
| truncated | bool | Whether the stream exceeded the limit |

### DangerousPattern

A pattern used to reject dangerous commands before execution.

| Field | Type | Description |
|-------|------|-------------|
| pattern | Regex | Compiled regex pattern |
| description | String | Human-readable explanation of why this pattern is dangerous |
| category | String | Category: "fork_bomb", "destructive_delete", "disk_wipe", "system_control" |

## State Transitions

Shell execution is stateless — no lifecycle or state machine. Each invocation is independent.

## Relationships

- `SandboxConfig` is constructed from `CapabilityContext.workspace_path` + capability-specific defaults
- `CommandResult` is returned by `sandbox::run_command(SandboxConfig, ...)` and converted to JSON `Value` for the AI
- `DangerousPattern` list is static (compiled once at module load)

## Control-Plane Entity

### platform_permissions (existing table, new row)

| Column | Value |
|--------|-------|
| id | `shell_exec_internet` |
| name | `Shell Execute (Internet)` |
| description | `Execute shell commands in sandboxed environments with network access` |
| category | `operational` |
