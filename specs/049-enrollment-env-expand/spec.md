# Feature Specification: Enrollment Script Environment Variable Expansion

**Feature Branch**: `049-enrollment-env-expand`
**Created**: 2026-02-21
**Status**: Draft
**Input**: User description: "The enrollment.sh script must expand the ORTHANC_CREDENTIAL_DIR env var for example '${APP_HOME}/credentials/node1' => '/home/bas/app_bfab647f-04fb-4a9e-87d0-12f613dddc0d/credentials/node1' where $APP_HOME is '/home/bas/app_bfab647f-04fb-4a9e-87d0-12f613dddc0d'"

## User Scenarios & Testing

### User Story 1 - Expand Environment Variables in Credential Directory Path (Priority: P1)

An operator configures the node agent container with `ORTHANC_CREDENTIAL_DIR` set to a path containing environment variable references (e.g., `${APP_HOME}/credentials/node1`). When the enrollment script runs, it resolves all environment variable references in the credential directory path before passing it to the agent binary, so that the agent receives a fully resolved absolute path.

**Why this priority**: Without this, enrollment fails on platforms that inject paths via environment variables (e.g., dynamic home directories where `$APP_HOME` varies per deployment instance). This is the only user story and blocks enrollment on such platforms.

**Independent Test**: Can be fully tested by setting `ORTHANC_CREDENTIAL_DIR` to a path containing `${APP_HOME}` (or any other env var reference), running the enrollment script, and verifying the agent receives the expanded absolute path.

**Acceptance Scenarios**:

1. **Given** `APP_HOME=/home/bas/app_abc123` and `ORTHANC_CREDENTIAL_DIR=${APP_HOME}/credentials/node1`, **When** the enrollment script runs, **Then** the agent receives `/home/bas/app_abc123/credentials/node1` as the credential directory.
2. **Given** `ORTHANC_CREDENTIAL_DIR=/fixed/path/credentials`, **When** the enrollment script runs, **Then** the agent receives `/fixed/path/credentials` unchanged (no variable references to expand).
3. **Given** `FOO=/opt` and `BAR=data` and `ORTHANC_CREDENTIAL_DIR=${FOO}/${BAR}/creds`, **When** the enrollment script runs, **Then** the agent receives `/opt/data/creds` (multiple variable references expanded).
4. **Given** `ORTHANC_CREDENTIAL_DIR=${UNDEFINED_VAR}/credentials`, **When** the enrollment script runs, **Then** the undefined variable is replaced with an empty string and the script logs a warning about the unresolved variable.

---

### Edge Cases

- What happens when `ORTHANC_CREDENTIAL_DIR` contains a reference to an undefined environment variable? The undefined reference should resolve to an empty string, and a warning should be logged.
- What happens when `ORTHANC_CREDENTIAL_DIR` is not set at all? The script should not fail — the agent binary already has a default value.
- What happens when `ORTHANC_CREDENTIAL_DIR` contains `~` (tilde)? The agent binary already handles tilde expansion; the script should not interfere with this.
- What happens when `ORTHANC_CREDENTIAL_DIR` contains both `~` and `${VAR}` references? Both should be resolved — variable expansion by the script, tilde expansion by the agent.
- What happens when variable names contain special characters or are malformed (e.g., `${}`)? Malformed references should be left as-is (no expansion) to avoid silent data corruption.

## Requirements

### Functional Requirements

- **FR-001**: The enrollment script MUST expand all `${VAR}` and `$VAR` environment variable references in `ORTHANC_CREDENTIAL_DIR` before the agent binary uses the value.
- **FR-002**: The expansion MUST support multiple variable references within a single path (e.g., `${FOO}/${BAR}/creds`).
- **FR-003**: If `ORTHANC_CREDENTIAL_DIR` contains no variable references, the value MUST pass through unchanged.
- **FR-004**: If a referenced environment variable is undefined, the reference MUST resolve to an empty string and a warning MUST be logged to stderr.
- **FR-005**: The expansion MUST NOT alter other environment variables — only `ORTHANC_CREDENTIAL_DIR` is affected.
- **FR-006**: The expansion MUST preserve literal characters (spaces, special characters) in both the variable values and the surrounding path.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Enrollment succeeds when `ORTHANC_CREDENTIAL_DIR` contains environment variable references that resolve to valid paths.
- **SC-002**: 100% of `${VAR}` and `$VAR` patterns in the credential directory path are resolved before the agent binary uses the value.
- **SC-003**: No regression — enrollment continues to work when `ORTHANC_CREDENTIAL_DIR` contains a plain absolute path with no variable references.

## Assumptions

- The enrollment script runs in a POSIX-compliant shell (`sh`), consistent with the existing `#!/bin/sh` shebang.
- The deployment platform sets `APP_HOME` (or similar) as an environment variable available to the container at runtime.
- The `orthanc-agent` binary is not responsible for environment variable expansion — this is the script's responsibility.
- Only `ORTHANC_CREDENTIAL_DIR` needs expansion; other env vars passed to the agent (like `ORTHANC_CONTROL_PLANE_URL`, `ORTHANC_ENROLL_TOKEN`) contain literal values.

## Scope

### In Scope

- Environment variable expansion in `ORTHANC_CREDENTIAL_DIR` within `enrollment.sh`
- Warning logging for undefined variable references

### Out of Scope

- Modifying the Rust `expand_path()` function (it already handles `~` correctly)
- Expanding env vars in other configuration values (e.g., `ORTHANC_CONTROL_PLANE_URL`)
- Supporting nested variable references (e.g., `${${PREFIX}_HOME}`)
- Supporting command substitution (e.g., `$(whoami)`) — security risk
