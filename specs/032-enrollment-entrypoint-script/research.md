# Research: Enrollment Entrypoint Script

**Feature**: 032-enrollment-entrypoint-script
**Date**: 2026-02-18

## R1: Signal Propagation in Container Entrypoints

**Decision**: Use `exec` to replace the shell process with the daemon.

**Rationale**: When a shell script is PID 1 in a container, signals (SIGTERM from `docker stop`) are sent to PID 1. If the script launches the daemon as a child process (`orthanc-agent run &`), the shell must trap signals and forward them — error-prone and adds complexity. Using `exec orthanc-agent run` replaces the shell entirely, so the daemon becomes PID 1 and receives signals directly. Exit code propagation is automatic.

**Alternatives considered**:
- `trap` + background process + `wait`: More complex, requires careful cleanup, easy to get wrong with multiple signal types. Rejected for unnecessary complexity.
- `tini` or `dumb-init` as PID 1: Valid for multi-process containers, but overkill for a single-process entrypoint. Adds a dependency. Rejected.

## R2: POSIX Shell Compatibility

**Decision**: Use `#!/bin/sh` with strict POSIX-only features.

**Rationale**: Alpine Linux (common container base) ships busybox `ash` as `/bin/sh`. Bash is not installed by default. Using POSIX-only features ensures the script works on any container base image without additional dependencies.

**Key POSIX constraints**:
- Use `[ -n "$VAR" ]` instead of `[[ ... ]]` (bash-only)
- Use `$(command)` instead of backticks
- No `local` keyword in functions (use subshells if isolation needed)
- No arrays
- No `set -o pipefail` (bash-only; not needed for this script)

**Alternatives considered**:
- `#!/bin/bash`: Would require bash to be installed in all container images. Rejected for portability.
- `#!/usr/bin/env sh`: More portable for finding `sh`, but `/bin/sh` is guaranteed on all Linux containers. Either works; chose `/bin/sh` for simplicity.

## R3: Enrollment Command Construction

**Decision**: Pass `--control-plane-url` explicitly; let other flags use env var inheritance.

**Rationale**: The `orthanc-agent enroll` command has env var mappings for most flags (`ORTHANC_ENROLL_TOKEN` → `--token`, `ORTHANC_CA_CERT` → `--ca-cert-pem`, `ORTHANC_CREDENTIAL_DIR` → `--credential-dir`), but `--control-plane-url` has NO env var mapping. The script must pass it explicitly.

**Enrollment command construction**:
```sh
orthanc-agent enroll --control-plane-url "$ORTHANC_CONTROL_PLANE_URL"
```
All other flags are picked up from env vars automatically by clap.

## R4: Error Handling for Missing Binary

**Decision**: Check for `orthanc-agent` in PATH using `command -v` before proceeding.

**Rationale**: `command -v` is POSIX-compliant (unlike `which` which is not guaranteed). If the binary is missing, the script should fail immediately with a clear message rather than producing a confusing "command not found" error mid-execution.
