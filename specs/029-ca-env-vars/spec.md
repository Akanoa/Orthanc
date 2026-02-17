# Feature Specification: CA Credentials via Environment Variables

**Feature Branch**: `029-ca-env-vars`
**Created**: 2026-02-17
**Status**: Draft
**Input**: User description: "Replace ORTHANC_CA_KEY_PATH and ORTHANC_CA_CERT_PATH with ORTHANC_CA_KEY and ORTHANC_CA_CERT env vars containing the PEM-armored content of x509 files"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Configure CA credentials entirely via environment variables (Priority: P1)

As an operator deploying the control plane to a cloud environment (containers, PaaS), I want to provide the CA private key and certificate as environment variable values (PEM-armored content) so that I do not need to mount files on disk. This removes the requirement to manage volume mounts or file provisioning during deployment.

**Why this priority**: This is the core ask. Without this, deploying to environments where file provisioning is impractical (e.g., Clever Cloud, Heroku, Railway, Fly.io) requires workarounds.

**Independent Test**: Set `ORTHANC_CA_KEY` and `ORTHANC_CA_CERT` environment variables with valid PEM content, start the control plane without any CA files on disk, and verify the application starts successfully and can issue node certificates.

**Acceptance Scenarios**:

1. **Given** the environment variables `ORTHANC_CA_KEY` and `ORTHANC_CA_CERT` contain valid PEM-armored CA key and certificate, **When** the control plane starts, **Then** it loads the CA credentials from the environment and operates normally (node enrollment with certificate issuance works).
2. **Given** both `ORTHANC_CA_KEY`/`ORTHANC_CA_CERT` env vars and `ORTHANC_CA_KEY_PATH`/`ORTHANC_CA_CERT_PATH` file paths are provided, **When** the control plane starts, **Then** the inline env vars (`ORTHANC_CA_KEY`/`ORTHANC_CA_CERT`) take precedence over file paths.
3. **Given** neither inline env vars nor file paths are configured, **When** the control plane starts, **Then** it falls back to the default file paths (`./ca-key.pem`, `./ca-cert.pem`).

---

### User Story 2 - Clear error messages for invalid CA configuration (Priority: P2)

As an operator, when I provide malformed PEM content in the environment variables, I want a clear error message at startup so I can diagnose and fix the problem quickly.

**Why this priority**: Operators need fast feedback when configuration is wrong. PEM encoding issues are common (missing newlines, wrong headers, base64 corruption).

**Independent Test**: Set `ORTHANC_CA_KEY` to an invalid string, start the control plane, and verify the error message clearly indicates the PEM content is malformed.

**Acceptance Scenarios**:

1. **Given** `ORTHANC_CA_CERT` contains a string that is not valid PEM, **When** the control plane starts, **Then** it fails with a clear error message indicating the certificate PEM content is invalid.
2. **Given** `ORTHANC_CA_KEY` contains a string that is not valid PEM, **When** the control plane starts, **Then** it fails with a clear error message indicating the key PEM content is invalid.
3. **Given** `ORTHANC_CA_CERT` is set but `ORTHANC_CA_KEY` is not (and no file path fallback exists), **When** the control plane starts, **Then** it fails with a clear error message indicating both CA key and certificate must be provided.

---

### Edge Cases

- What happens when the PEM content contains escaped newlines (`\n` literals) instead of actual newline characters? The system should handle both real newlines and `\n` escape sequences, since many deployment platforms escape newlines in env vars.
- What happens when the PEM content has extra whitespace or trailing newlines? The system should trim whitespace and still parse successfully.
- What happens when the CA key and certificate do not match (different key pairs)? The system should detect this mismatch at startup and report it clearly.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST accept CA private key content via the `ORTHANC_CA_KEY` environment variable as PEM-armored text.
- **FR-002**: System MUST accept CA certificate content via the `ORTHANC_CA_CERT` environment variable as PEM-armored text.
- **FR-003**: When `ORTHANC_CA_KEY` and `ORTHANC_CA_CERT` are set, they MUST take precedence over `ORTHANC_CA_KEY_PATH` and `ORTHANC_CA_CERT_PATH` file-based configuration.
- **FR-004**: System MUST retain backward compatibility with `ORTHANC_CA_KEY_PATH` and `ORTHANC_CA_CERT_PATH` as fallback when inline env vars are not set.
- **FR-005**: System MUST handle `\n` escape sequences in env var values by converting them to actual newline characters before parsing PEM content.
- **FR-006**: System MUST fail at startup with a descriptive error message if the provided PEM content is malformed or cannot be parsed.
- **FR-007**: System MUST fail at startup with a descriptive error message if only one of `ORTHANC_CA_KEY` or `ORTHANC_CA_CERT` is provided (both must be set together, or neither).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Operators can deploy the control plane to a container or PaaS environment using only environment variables for all configuration, with zero files mounted.
- **SC-002**: The control plane starts and issues node certificates correctly when CA credentials are provided via env vars, with identical behavior to file-based configuration.
- **SC-003**: Configuration errors (malformed PEM, mismatched key/cert, missing counterpart) are reported at startup within the first 5 seconds with an actionable error message.
- **SC-004**: Existing deployments using `ORTHANC_CA_KEY_PATH` and `ORTHANC_CA_CERT_PATH` continue to work without any changes.

## Assumptions

- PEM content in environment variables uses standard PEM armor format (`-----BEGIN ...-----` / `-----END ...-----`).
- Deployment platforms that escape newlines in env vars use the `\n` two-character sequence (backslash + n), which is the most common convention.
- The CA key is an unencrypted private key (no passphrase protection), consistent with the current file-based behavior.
