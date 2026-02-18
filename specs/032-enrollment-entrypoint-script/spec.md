# Feature Specification: Enrollment Entrypoint Script

**Feature Branch**: `032-enrollment-entrypoint-script`  
**Created**: 2026-02-18  
**Status**: Draft  
**Input**: User description: "Create a bash script which allows to perform the enrollment using env vars defined. The enrollment may fail. If ORTHANC_ENROLL_TOKEN isn't defined, do nothing. If already enrolled, it's not an error."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Conditional Enrollment on Container Start (Priority: P1)

As an operator deploying node agents on a hosting provider, I need a single entrypoint script that conditionally enrolls the agent (if enrollment credentials are provided via environment variables) and then starts the agent daemon. This allows me to use the same container image for both first-time deployment (with enrollment token) and subsequent restarts (already enrolled).

**Why this priority**: This is the core use case — a hosting provider restarts containers frequently. The script must handle both "first boot with token" and "restart without token" seamlessly, without operator intervention.

**Independent Test**: Can be tested by running the script with `ORTHANC_ENROLL_TOKEN` set and verifying enrollment is attempted, then running again without the token and verifying the agent starts directly.

**Acceptance Scenarios**:

1. **Given** `ORTHANC_ENROLL_TOKEN` is set and the agent is not yet enrolled, **When** the entrypoint script runs, **Then** the script attempts enrollment using the environment variables, and if enrollment succeeds, starts the agent daemon.
2. **Given** `ORTHANC_ENROLL_TOKEN` is not set, **When** the entrypoint script runs, **Then** the script skips enrollment entirely and starts the agent daemon directly.
3. **Given** `ORTHANC_ENROLL_TOKEN` is set but the agent is already enrolled, **When** the entrypoint script runs, **Then** the script attempts enrollment (which may succeed as a re-enrollment or fail gracefully), and regardless of the enrollment outcome, starts the agent daemon.
4. **Given** `ORTHANC_ENROLL_TOKEN` is set but enrollment fails (e.g., invalid token, control plane unreachable), **When** the entrypoint script runs, **Then** the script logs the enrollment failure and still starts the agent daemon (the agent will run with health server only if not enrolled).

---

### User Story 2 - Logging Visibility (Priority: P2)

As an operator, I need the entrypoint script to produce clear log output so I can diagnose enrollment issues from the hosting provider's log viewer.

**Why this priority**: When something goes wrong on a remote hosting provider, logs are the only debugging tool. Clear log messages distinguish between "skipped enrollment" and "enrollment failed."

**Independent Test**: Can be tested by running the script in each scenario and verifying the expected log messages appear on standard output/error.

**Acceptance Scenarios**:

1. **Given** `ORTHANC_ENROLL_TOKEN` is not set, **When** the script runs, **Then** a log message indicates enrollment was skipped.
2. **Given** enrollment is attempted and succeeds, **When** the script runs, **Then** a log message confirms successful enrollment.
3. **Given** enrollment is attempted and fails, **When** the script runs, **Then** a log message reports the failure, and the script continues to start the daemon.

---

### Edge Cases

- What happens when `ORTHANC_ENROLL_TOKEN` is set to an empty string? Treated the same as unset — enrollment is skipped.
- What happens when `ORTHANC_CONTROL_PLANE_URL` is not set but `ORTHANC_ENROLL_TOKEN` is? Enrollment is attempted and will fail (the agent CLI handles this validation). The script continues to start the daemon.
- What happens when the script is interrupted during enrollment (e.g., SIGTERM)? The script should propagate signals to the agent process and exit cleanly.
- What happens when the script is run on a system without the `orthanc-agent` binary in PATH? The script should fail immediately with a clear error message.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The script MUST check whether `ORTHANC_ENROLL_TOKEN` is set and non-empty before attempting enrollment.
- **FR-002**: If `ORTHANC_ENROLL_TOKEN` is unset or empty, the script MUST skip enrollment and proceed directly to starting the agent daemon.
- **FR-003**: If `ORTHANC_ENROLL_TOKEN` is set, the script MUST attempt enrollment by invoking the agent's enroll command, passing `ORTHANC_CONTROL_PLANE_URL` as the `--control-plane-url` flag and letting the remaining variables (`ORTHANC_ENROLL_TOKEN`, `ORTHANC_CA_CERT`, `ORTHANC_CREDENTIAL_DIR`) be picked up via env var inheritance by the CLI.
- **FR-004**: If enrollment fails (non-zero exit code), the script MUST log the failure and continue to start the agent daemon.
- **FR-005**: After the enrollment step (whether skipped, succeeded, or failed), the script MUST start the agent daemon via the agent's `run` command.
- **FR-006**: The script MUST propagate OS signals (SIGTERM, SIGINT) to the agent daemon process so that graceful shutdown works correctly.
- **FR-007**: The script MUST produce human-readable log messages indicating the outcome of each step (enrollment skipped, enrollment succeeded, enrollment failed, daemon starting).
- **FR-008**: The script MUST exit with the same exit code as the agent daemon process.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An operator can deploy the agent to a hosting provider using a single entrypoint command that handles both enrollment and daemon startup.
- **SC-002**: Re-deploying the same container (restart) without `ORTHANC_ENROLL_TOKEN` starts the daemon without errors or delays.
- **SC-003**: A failed enrollment does not prevent the daemon from starting — the health endpoint remains available to the hosting provider.
- **SC-004**: All enrollment-related environment variables are passed through correctly — no manual CLI flag construction is needed by the operator.

## Assumptions

- The entrypoint script is located at `node-agent/scripts/enrollment.sh`.
- The `orthanc-agent` binary is available in the system PATH or at a known location.
- The script will be used as a container entrypoint (e.g., `ENTRYPOINT ["enrollment.sh"]` or `CMD`).
- The script uses only POSIX-compatible shell features (`#!/bin/sh`) for maximum portability across container base images.
- Environment variables used by the agent (`ORTHANC_HEALTH_PORT`, `ORTHANC_LOG_FORMAT`, `ORTHANC_CREDENTIAL_DIR`, etc.) are passed through to the daemon automatically since they are process-inherited.

## Security Considerations

The script handles `ORTHANC_ENROLL_TOKEN` which is a sensitive credential. The token value MUST NOT be logged or printed to stdout/stderr. The script only passes it through to the agent binary via the existing `--token` flag or environment variable inheritance — it never echoes, writes to disk, or includes it in error messages.

## Clarifications

### Session 2026-02-18

- Q: Where should the entrypoint script be located? → A: `node-agent/scripts/enrollment.sh`.
