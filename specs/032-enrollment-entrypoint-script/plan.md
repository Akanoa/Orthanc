# Implementation Plan: Enrollment Entrypoint Script

**Branch**: `032-enrollment-entrypoint-script` | **Date**: 2026-02-18 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/032-enrollment-entrypoint-script/spec.md`

## Summary

Create a POSIX shell script (`node-agent/scripts/enrollment.sh`) that conditionally enrolls the node agent using environment variables, then starts the agent daemon. The script handles four scenarios: no token (skip enrollment), token + first boot (enroll then run), token + already enrolled (attempt enroll, continue regardless), and token + enrollment failure (log and continue to run). Signals are propagated to the daemon process and the script exits with the daemon's exit code.

## Technical Context

**Language/Version**: POSIX shell (`#!/bin/sh`) for maximum container portability
**Primary Dependencies**: `orthanc-agent` binary (must be in PATH)
**Storage**: N/A (delegates to orthanc-agent credential storage)
**Testing**: Manual script testing + shell-based acceptance tests (bats or inline shell assertions)
**Target Platform**: Linux containers (Alpine, Debian, Ubuntu base images)
**Project Type**: Single script file
**Performance Goals**: N/A — startup script, runs once per container boot
**Constraints**: POSIX-only shell features (no bashisms); must work on Alpine's `/bin/sh` (busybox ash)
**Scale/Scope**: Single file: `node-agent/scripts/enrollment.sh`

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained script, no dependencies on unimplemented features. Delivers value immediately. |
| II. Contract-First Design | PASS | No new boundaries introduced. Script delegates to existing `orthanc-agent enroll` and `orthanc-agent run` CLI contracts. |
| III. Security by Default | PASS | Token never logged/echoed. Passed via env var inheritance to the binary. Security Considerations section in spec. |
| IV. Technology Agnosticism | PASS | POSIX shell is maximally portable. No framework coupling. |
| V. Distributed Resilience | PASS | Script handles enrollment failure gracefully — daemon starts regardless, health endpoint stays available. |
| VI. Formal Verification | PASS (exempt) | No distributed protocols or safety-critical algorithms. De minimis exception applies. |

## Project Structure

### Documentation (this feature)

```text
specs/032-enrollment-entrypoint-script/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (via /speckit.tasks)
```

### Source Code (repository root)

```text
node-agent/
└── scripts/
    └── enrollment.sh    # The entrypoint script (new file)
```

## CLI Interface Reference

### `orthanc-agent enroll`

| Flag | Env Var | Required | Default |
|------|---------|----------|---------|
| `--control-plane-url` | *(none)* | Yes | N/A |
| `--token` | `ORTHANC_ENROLL_TOKEN` | Yes | N/A |
| `--ca-cert` | *(none)* | No | N/A |
| `--ca-cert-pem` | `ORTHANC_CA_CERT` | No | N/A |
| `--credential-dir` | `ORTHANC_CREDENTIAL_DIR` | No | `~/.orthanc/credentials` |
| `--hostname` | *(none)* | No | System hostname |

### `orthanc-agent run`

| Flag | Env Var | Required | Default |
|------|---------|----------|---------|
| `--credential-dir` | `ORTHANC_CREDENTIAL_DIR` | No | `~/.orthanc/credentials` |
| `--control-plane-url` | `ORTHANC_CONTROL_PLANE_URL` | No | Enrollment value |
| `--heartbeat-interval` | *(none)* | No | `10` |
| `--log-level` | *(none)* | No | `info` |
| `--log-format` | `ORTHANC_LOG_FORMAT` | No | `text` |
| `--health-port` | `ORTHANC_HEALTH_PORT` | No | `8080` |

### Script Environment Variables

| Variable | Used By | Purpose |
|----------|---------|---------|
| `ORTHANC_ENROLL_TOKEN` | Script + `enroll --token` | Enrollment token; if unset/empty, enrollment is skipped |
| `ORTHANC_CONTROL_PLANE_URL` | `enroll --control-plane-url` + `run` | Control plane gRPC URL |
| `ORTHANC_CA_CERT` | `enroll --ca-cert-pem` | Inline CA certificate PEM |
| `ORTHANC_CREDENTIAL_DIR` | `enroll` + `run` | Credential storage directory |
| `ORTHANC_HEALTH_PORT` | `run` | Health endpoint port |
| `ORTHANC_LOG_FORMAT` | `run` | Log format (text/json) |

**Key design note**: `enroll --control-plane-url` has no env var mapping in the CLI. The script must pass `ORTHANC_CONTROL_PLANE_URL` explicitly via `--control-plane-url "$ORTHANC_CONTROL_PLANE_URL"` when invoking the enroll command.

## Script Design

### Flow

```
START
  │
  ├─ Check: orthanc-agent in PATH?
  │    └─ No → log error, exit 1
  │
  ├─ Check: ORTHANC_ENROLL_TOKEN set and non-empty?
  │    ├─ No → log "enrollment skipped", goto DAEMON
  │    └─ Yes → build enroll command with env vars
  │              ├─ --control-plane-url "$ORTHANC_CONTROL_PLANE_URL"
  │              ├─ (--ca-cert-pem handled via ORTHANC_CA_CERT env)
  │              ├─ (--credential-dir handled via ORTHANC_CREDENTIAL_DIR env)
  │              └─ (--token handled via ORTHANC_ENROLL_TOKEN env)
  │              Execute enroll
  │              ├─ Success → log "enrollment succeeded"
  │              └─ Failure → log "enrollment failed (exit code N)"
  │
  DAEMON:
  ├─ Set up signal trap (SIGTERM, SIGINT → forward to daemon PID)
  ├─ exec orthanc-agent run "$@"
  │    (env vars auto-inherited: ORTHANC_CREDENTIAL_DIR, ORTHANC_CONTROL_PLANE_URL, etc.)
  └─ Exit with daemon's exit code (exec replaces shell process)
```

### Signal Handling Strategy

Use `exec` to replace the shell process with the daemon. This means:
- The daemon gets PID 1 (or the shell's PID) in the container
- Signals are delivered directly to the daemon — no trap needed
- Exit code is the daemon's exit code automatically
- Simplest possible approach; no background process management

### Logging Convention

All script log messages go to stderr with a prefix:
```
[orthanc-enrollment] enrollment skipped: ORTHANC_ENROLL_TOKEN not set
[orthanc-enrollment] attempting enrollment...
[orthanc-enrollment] enrollment succeeded
[orthanc-enrollment] enrollment failed (exit code 1), continuing to start daemon
[orthanc-enrollment] starting agent daemon...
```

Token value is never included in any log message.
