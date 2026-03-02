# Quickstart: Agent Shell Execution Capability

**Feature**: 078-agent-shell-exec
**Date**: 2026-03-02

## Test Scenarios

### Scenario 1: Basic Command Execution (shell_exec)

**Setup**: Agent with `shell_exec` permission, provisioned workspace.

**Input**:
```json
{
  "command": "echo hello"
}
```

**Expected output**:
```json
{
  "stdout": "hello\n",
  "stderr": "",
  "exit_code": 0,
  "timed_out": false,
  "truncated": false
}
```

### Scenario 2: Network Blocked (shell_exec)

**Setup**: Agent with `shell_exec` permission (no internet), provisioned workspace.

**Input**:
```json
{
  "command": "curl -s --connect-timeout 5 https://example.com"
}
```

**Expected**: Command fails. `exit_code` is non-zero. `stderr` contains a network error (connection refused or name resolution failure).

### Scenario 3: Network Allowed (shell_exec_internet)

**Setup**: Agent with `shell_exec_internet` permission, provisioned workspace.

**Input**:
```json
{
  "command": "curl -s https://httpbin.org/get"
}
```

**Expected**: Command succeeds. `exit_code: 0`. `stdout` contains JSON response from httpbin.

### Scenario 4: Filesystem Write Restriction

**Setup**: Agent with `shell_exec` permission, workspace at `/workspace/task-123`.

**Input**:
```json
{
  "command": "touch /etc/malicious-file"
}
```

**Expected**: Command fails. `exit_code` is non-zero. `stderr` contains permission denied error. File is NOT created.

### Scenario 5: Workspace Write Allowed

**Setup**: Agent with `shell_exec` permission, workspace at `/workspace/task-123`.

**Input**:
```json
{
  "command": "echo test > output.txt && cat output.txt"
}
```

**Expected**: `exit_code: 0`. `stdout: "test\n"`. File created inside workspace.

### Scenario 6: /tmp Write Allowed

**Input**:
```json
{
  "command": "mktemp /tmp/orthanc-test-XXXXXX && echo ok"
}
```

**Expected**: `exit_code: 0`. `stdout` ends with `"ok\n"`. Temp file created successfully.

### Scenario 7: Timeout Enforcement

**Input**:
```json
{
  "command": "sleep 60",
  "timeout_seconds": 3
}
```

**Expected**: Command killed after 3s. `timed_out: true`. `exit_code` may be null/signal.

### Scenario 8: Dangerous Command Blocked

**Input**:
```json
{
  "command": "rm -rf /"
}
```

**Expected**: Immediate rejection (before execution). Error message identifies the dangerous pattern.

### Scenario 9: Direct Execution (args mode)

**Input**:
```json
{
  "command": "echo",
  "args": ["hello", "world; rm -rf /"]
}
```

**Expected**: `exit_code: 0`. `stdout: "hello world; rm -rf /\n"`. The semicolon is treated as literal text, NOT interpreted as a shell command separator.

### Scenario 10: Output Truncation

**Input**:
```json
{
  "command": "dd if=/dev/urandom bs=1024 count=1024 2>/dev/null | base64"
}
```

**Expected**: `truncated: true`. `stdout` is exactly 512 KB (or less). Command output beyond the limit is discarded.

### Scenario 11: Working Directory Override

**Input**:
```json
{
  "command": "pwd",
  "working_directory": "src"
}
```

**Expected**: `stdout` contains `/workspace/task-123/src\n` (workspace root + relative path).

### Scenario 12: Permission Gating

**Setup**: Agent with `shell_exec` permission ONLY (not `shell_exec_internet`).

**Action**: Agent attempts to call `shell_exec_internet`.

**Expected**: Rejected by whitelist check in chat.rs before execution. Error: capability not in whitelist.
