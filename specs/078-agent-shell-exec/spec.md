# Feature Specification: Agent Shell Execution Capability

**Feature Branch**: `078-agent-shell-exec`
**Created**: 2026-03-02
**Status**: Draft
**Input**: User description: "implement the shell_exec capability with variation internet and no internet"

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Sandboxed Shell Execution Without Internet (Priority: P1)

An AI agent assigned a development task needs to run build commands, linters, test suites, or file-processing utilities inside the project workspace. The agent invokes `shell_exec` with a command string and an optional working directory. The command runs in a sandboxed environment with **no network access**, restricted to the task workspace filesystem, and subject to a configurable timeout. The agent receives the command's stdout, stderr, and exit code.

**Why this priority**: This is the core value — agents can run `cargo test`, `npm build`, `grep`, `wc`, or any local command to validate their work before committing. Without this, agents cannot verify that code changes compile, pass tests, or conform to style rules.

**Independent Test**: Assign a task with `shell_exec` permission to an agent. Have the agent run `echo hello` and verify it receives `{"exit_code": 0, "stdout": "hello\n", "stderr": ""}`. Then have the agent attempt `curl https://example.com` and verify the command fails due to network restriction.

**Acceptance Scenarios**:

1. **Given** an agent with `shell_exec` permission and a provisioned workspace, **When** it calls `shell_exec` with `{"command": "echo hello"}`, **Then** it receives `exit_code: 0`, `stdout` containing "hello", and empty `stderr`.
2. **Given** an agent running with the no-internet variant, **When** the command attempts any outbound network connection (e.g., `curl`, `wget`, DNS resolution), **Then** the connection fails and the command reports a network error in stderr or exit code.
3. **Given** a command that exceeds the configured timeout, **When** the timeout elapses, **Then** the process is killed and the agent receives a timeout error with partial output captured so far.
4. **Given** a command that attempts to write files outside the task workspace or `/tmp`, **When** the command writes to a path outside the workspace and `/tmp`, **Then** the write is denied by the sandbox. Reading system paths (e.g., `/usr/bin`, `/lib`) is allowed.
5. **Given** a command that produces output exceeding the maximum allowed size, **When** the output grows beyond the limit, **Then** the output is truncated and the agent is informed that truncation occurred.

---

### User Story 2 — Shell Execution With Internet Access (Priority: P2)

An AI agent working on integration tasks or dependency management needs to run commands that require network access — for example, `npm install`, `pip install`, `cargo fetch`, or `apt-get`. The agent invokes `shell_exec_internet` in a sandboxed environment that **allows outbound network connections** while still enforcing filesystem restrictions and timeouts.

**Why this priority**: Dependency installation and package fetching are common development tasks, but they require network access. This variant extends US1 with controlled internet access while maintaining other safety boundaries.

**Independent Test**: Assign a task with `shell_exec_internet` permission. Have the agent run a command that fetches a resource from the internet (e.g., `curl -s https://httpbin.org/get`) and verify it succeeds. Verify that filesystem restrictions still apply.

**Acceptance Scenarios**:

1. **Given** an agent with `shell_exec_internet` permission and a provisioned workspace, **When** it calls `shell_exec_internet` with a command that needs network access (e.g., `curl https://httpbin.org/get`), **Then** the command succeeds and the agent receives the response in stdout.
2. **Given** an agent with only `shell_exec` permission (no internet variant), **When** it attempts to call `shell_exec_internet`, **Then** the call is rejected because the permission is not in the agent's whitelist.
3. **Given** a network-enabled command running in the sandbox, **When** it attempts to write files outside the workspace and `/tmp`, **Then** the filesystem write restriction still applies and the write is denied.

---

### User Story 3 — Command Execution Safety and Audit Trail (Priority: P3)

Platform operators need visibility into what commands agents execute, for both security monitoring and debugging. Every shell execution is logged with the task ID, agent role, command string, exit code, execution duration, and whether internet access was enabled. Dangerous command patterns (e.g., `rm -rf /`, `:(){ :|:& };:`, `dd if=/dev/zero`) are detected and rejected before execution.

**Why this priority**: Builds on US1/US2 with operational safety. Without audit logging, operators cannot diagnose agent misbehavior. Without dangerous command filtering, a misconfigured agent could damage the host system.

**Independent Test**: Run a shell command and verify the audit log entry contains task_id, command, exit_code, duration_ms, and internet_enabled. Then attempt a blocked command pattern and verify it is rejected with a clear error message.

**Acceptance Scenarios**:

1. **Given** any shell command execution, **When** the command completes (or times out), **Then** a structured audit log entry is emitted with: task_id, agent_role, command, exit_code, duration_ms, stdout_bytes, stderr_bytes, internet_enabled, and truncated flag.
2. **Given** a command matching a known dangerous pattern, **When** the agent attempts to execute it, **Then** the command is rejected before execution with an error message identifying the blocked pattern.
3. **Given** a command containing shell injection metacharacters in arguments, **When** executed, **Then** the command is run safely without unintended interpretation of metacharacters (commands are not passed through an intermediary shell unless explicitly requested).

---

### Edge Cases

- What happens when the command writes to stdout and stderr simultaneously in large volumes? Output is captured in order and both streams are returned up to the size limit.
- What happens when the command spawns background processes? The sandbox kills all child processes when the parent exits or the timeout is reached.
- What happens when the workspace is not yet provisioned? The capability returns an error instructing the agent that a workspace is required.
- What happens if the command is an empty string? The capability rejects it with an InvalidInput error.
- What happens if the agent sends a command array instead of a string? The capability accepts either a single command string or an array of arguments (first element is the program, rest are arguments).
- What happens on concurrent shell_exec calls from the same agent? Each execution runs independently in its own process; no shared state between invocations.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST execute shell commands in an isolated process with configurable timeout (default: 30 seconds, maximum: 300 seconds).
- **FR-002**: System MUST capture and return stdout, stderr, and the integer exit code of the executed command.
- **FR-003**: System MUST enforce a maximum output size per stream (default: 512 KB each for stdout and stderr) and truncate output exceeding this limit, indicating truncation occurred.
- **FR-004**: System MUST provide two permission-gated variants: `shell_exec` (no network) and `shell_exec_internet` (network allowed), each requiring its own permission in the agent's capability whitelist.
- **FR-005**: System MUST restrict filesystem **write** access to the task's provisioned workspace directory and `/tmp` — commands can read system paths (binaries, libraries, configuration) but cannot write outside the workspace or `/tmp` boundaries. Read restrictions may be refined in a future iteration.
- **FR-006**: System MUST block network access for the `shell_exec` variant using operating system-level network isolation.
- **FR-007**: System MUST kill the process and all its children when the timeout is exceeded, returning partial output captured before termination.
- **FR-008**: System MUST reject commands matching known dangerous patterns (e.g., fork bombs, recursive deletions of root filesystem, disk-wiping commands) before execution.
- **FR-009**: System MUST emit a structured audit log entry for every command execution, containing: task_id, agent_role, command, exit_code, duration_ms, stdout_bytes, stderr_bytes, internet_enabled, and whether output was truncated.
- **FR-010**: System MUST accept commands as either a single string (passed to `/bin/sh -c`) or an array of arguments (executed directly without shell interpretation).
- **FR-011**: System MUST set the working directory to the task workspace root by default, with an optional override relative to the workspace root.
- **FR-012**: System MUST inject only safe environment variables (PATH, HOME, LANG) and exclude credentials, API keys, and internal socket paths from the child process environment.

### Key Entities

- **SandboxConfig**: Configuration for a single sandboxed execution — contains workspace directory, network-isolated flag, timeout, and maximum output size.
- **CommandResult**: Output of a command invocation — contains stdout, stderr, exit code, duration, timed-out flag, and truncation flags.
- **DangerousPattern**: A configurable set of command patterns that are rejected before execution — contains pattern, description, and category.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Agents can execute local build/test commands and receive results within 2 seconds of command completion (overhead from sandbox setup and output capture).
- **SC-002**: 100% of commands executed via the no-internet variant fail to make any outbound network connection, verified by attempting network-dependent commands.
- **SC-003**: 100% of commands that attempt to **write** outside the workspace and `/tmp` boundaries are blocked.
- **SC-004**: Commands exceeding the timeout are killed within 5 seconds of the timeout elapsing.
- **SC-005**: All known dangerous command patterns are blocked before execution, with zero false negatives for the defined pattern set.
- **SC-006**: Every command execution produces an audit log entry with all required fields, enabling post-incident investigation.
- **SC-007**: The internet-enabled variant allows agents to successfully run dependency installation commands (e.g., package manager fetch operations).

## Assumptions

- The node agent runs on Linux. Network isolation uses Linux-specific mechanisms (network namespaces, `unshare`, or similar). Windows/macOS support is out of scope for the initial implementation.
- The FileScope mechanism already enforced by other capabilities (file_write, git_commit) provides the model for filesystem restriction, but shell_exec needs OS-level enforcement since arbitrary commands bypass application-level path checks.
- The `shell_exec` permission already exists in the PermissionCatalog (ID: `shell_exec`). A new `shell_exec_internet` permission must be added.
- Default timeout of 30 seconds is sufficient for most build/test commands. Long-running tasks like large compilations may need the agent to set a higher timeout (up to 300 seconds).
- Output truncation at 512 KB balances between providing useful output to the agent and preventing memory exhaustion from commands producing unlimited output.

## Clarifications

### Session 2026-03-02

- Q: Should filesystem restriction apply to writes only or both reads and writes? → A: Write-only restriction. Commands can read system paths but only write inside the workspace and `/tmp`. Read restrictions may be refined later.
- Q: Should the internet-enabled variant restrict which network destinations are reachable? → A: All outbound connections allowed. No destination filtering for the internet variant.

## Security Considerations

Security is a first-class concern for shell execution. The following threat model is addressed by the functional requirements and sandbox architecture:

- **Credential leakage**: FR-012 sanitizes the child environment, excluding `ORTHANC_CRED_SOCKET`, `GIT_ASKPASS`, and all non-essential variables.
- **Filesystem escape**: FR-005 enforces OS-level write restriction (Landlock LSM) to workspace + `/tmp`. Arbitrary commands cannot bypass application-level path checks.
- **Network exfiltration**: FR-006 uses `CLONE_NEWNET` to fully isolate the no-internet variant. The internet variant allows all outbound but maintains filesystem and timeout boundaries.
- **Denial of service**: FR-001/FR-007 enforce timeouts with process group kill. FR-003 caps output at 512 KB per stream. FR-008 blocks known fork bombs and disk wipers before execution.
- **Shell injection**: FR-010 provides a direct-exec mode (args array) that bypasses shell interpretation entirely. When using shell mode (`/bin/sh -c`), the agent explicitly opts into shell semantics.
- **Privilege escalation**: Landlock calls `PR_SET_NO_NEW_PRIVS`, preventing SUID exploitation in child processes.

No new unauthenticated surfaces are introduced. Shell execution is gated by the existing capability permission whitelist.

## Out of Scope

- Interactive/TTY commands (vi, less, top) — these require terminal emulation and are not supported.
- Persistent background processes — all processes are killed when the command completes or times out.
- Custom environment variables passed from the agent — the environment is locked down to prevent credential leakage.
- Windows/macOS sandbox implementations — Linux only for initial release.
- Resource limits beyond timeout (CPU cores, memory caps) — may be added in a future iteration.
