# Feature Specification: Control-Plane gRPC Endpoints for Node Enrollment & Heartbeat

**Feature Branch**: `026-node-agent-enroll-heartbeat`
**Created**: 2026-02-17
**Status**: Draft
**Input**: "Create the gRPC endpoints needed for node enrollment and heartbeat"

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Node Enrolls via gRPC (Priority: P1)

A node agent presents an enrollment token to the control plane's gRPC `EnrollNode` RPC. The control plane validates the token (hash lookup, status, expiration, usage count), checks resource capacity, and within a single atomic transaction inserts a node registration, increments token usage, and issues an X.509 mTLS certificate. The response contains the node's assigned ID, project ID, client certificate, private key, and CA certificate.

**Why this priority**: Without the `EnrollNode` handler, no node can join the orchestrator. This is the foundational gRPC endpoint that all node-agent communication depends on.

**Independent Test**: Call `EnrollNode` with a valid token secret, verify the response contains a node ID, project ID, and PEM-encoded certificates. Call again with an expired/revoked token and verify rejection.

**Acceptance Scenarios**:

1. **Given** a valid, active enrollment token exists for a project, **When** a node agent calls `EnrollNode` with the correct `token_secret` and its capacity declaration, **Then** the control plane returns `accepted=true` with a `node_id`, `project_id`, PEM-encoded `client_certificate`, `client_private_key`, `ca_certificate`, and `reserved_resources`.
2. **Given** a single-use enrollment token that has already been consumed, **When** a node agent calls `EnrollNode` with that token, **Then** the control plane returns `accepted=false` with a `rejection_reason` indicating the token is exhausted.
3. **Given** a multi-use enrollment token with `max_uses=5` and `usage_count=4`, **When** a node agent calls `EnrollNode`, **Then** the token's `usage_count` is atomically incremented to 5 and the token transitions to EXHAUSTED status.
4. **Given** an enrollment token that has expired, **When** a node agent calls `EnrollNode`, **Then** the control plane returns `accepted=false` with `rejection_reason` indicating expiration.
5. **Given** two concurrent `EnrollNode` calls with the same single-use token, **When** both are processed, **Then** exactly one succeeds and one is rejected due to atomic token consumption.
6. **Given** a valid token but the node's declared capacity cannot satisfy the token's resource envelope (e.g., requested 16 CPU cores but node declares 8), **When** the node calls `EnrollNode`, **Then** the control plane returns `accepted=false` with a descriptive `rejection_reason`.

---

### User Story 2 — Node Sends Heartbeat via gRPC (Priority: P1)

An enrolled node sends periodic heartbeats to the control plane via the `ObservabilityService.Heartbeat` RPC. Each heartbeat carries the node's resource usage snapshot and project ID. The control plane acknowledges the heartbeat, updates the node's `last_heartbeat_at` timestamp, and may return directives (e.g., unenroll).

**Why this priority**: Heartbeating is the liveness signal that enables the control plane to detect node failures and make scheduling decisions. Without the heartbeat handler, enrolled nodes have no way to report their status.

**Independent Test**: Enroll a node, then call `Heartbeat` with valid resource usage data. Verify the response is `acknowledged=true` and the node's `last_heartbeat_at` is updated in the database.

**Acceptance Scenarios**:

1. **Given** an enrolled node with a valid mTLS credential, **When** the node calls `Heartbeat` with its `node_id`, `project_id`, and `ResourceUsage`, **Then** the control plane returns `acknowledged=true` and updates `last_heartbeat_at` on the registration.
2. **Given** a node whose registration status is DRAINING, **When** the node calls `Heartbeat`, **Then** the response includes a `DIRECTIVE_UNENROLL_PROJECT` directive so the node can gracefully shut down.
3. **Given** a heartbeat from a `node_id` that does not exist in the database, **When** the heartbeat is received, **Then** the control plane returns `acknowledged=false` (the node must re-enroll).
4. **Given** a heartbeat with a `project_id` that does not match the node's registration, **When** the heartbeat is received, **Then** the control plane rejects it with an appropriate error.

---

### User Story 3 — gRPC Token Management (CreateEnrollmentToken, ListEnrollmentTokens, RevokeEnrollmentToken) (Priority: P1)

A project owner manages enrollment tokens via gRPC RPCs. `CreateEnrollmentToken` generates a new token and returns the raw secret (shown once). `ListEnrollmentTokens` returns token metadata for a project. `RevokeEnrollmentToken` immediately invalidates a token.

**Why this priority**: Tokens must be creatable before any node can enroll. The existing REST endpoints create tokens in a different format (UUID-only, no hash, no resource envelope). The gRPC token management RPCs implement the full ADR-0017 token model with hashed secrets, resource envelopes, expiration, and usage modes.

**Independent Test**: Call `CreateEnrollmentToken`, verify the response contains a `token_secret`. Call `ListEnrollmentTokens` and verify the token appears. Call `RevokeEnrollmentToken` and verify subsequent `EnrollNode` with that token fails.

**Acceptance Scenarios**:

1. **Given** a valid project ID and authenticated user (project owner), **When** `CreateEnrollmentToken` is called with a resource envelope and expiration, **Then** a token is created, the raw secret is returned (base64url-encoded), and only the SHA-256 hash is stored in the database.
2. **Given** tokens exist for a project, **When** `ListEnrollmentTokens` is called with that project ID, **Then** all matching tokens are returned with metadata (ID, status, usage count, resource envelope, expiration) but NOT the raw secret.
3. **Given** an active token, **When** `RevokeEnrollmentToken` is called with the token ID, **Then** the token transitions to REVOKED status and any subsequent `EnrollNode` call with that token is rejected.

---

### User Story 4 — Node Lifecycle Management (UnenrollNode, ListEnrolledNodes) (Priority: P2)

A project owner can list enrolled nodes and initiate unenrollment. `ListEnrolledNodes` returns node metadata for a project. `UnenrollNode` transitions a node's registration to DRAINING, which causes the next heartbeat response to include a `DIRECTIVE_UNENROLL_PROJECT` directive.

**Why this priority**: These are management endpoints needed for operational control but not required for the initial enroll-and-heartbeat loop.

**Independent Test**: Enroll a node, call `ListEnrolledNodes` and verify it appears. Call `UnenrollNode`, then call `Heartbeat` and verify the unenroll directive is present in the response.

**Acceptance Scenarios**:

1. **Given** nodes are enrolled in a project, **When** `ListEnrolledNodes` is called for that project, **Then** all enrolled nodes are returned with their registration status, reserved resources, hostname, agent version, enrollment time, and last heartbeat time.
2. **Given** an enrolled node with status ACTIVE, **When** `UnenrollNode` is called, **Then** the registration transitions to DRAINING and the next heartbeat response includes `DIRECTIVE_UNENROLL_PROJECT`.
3. **Given** a node with status DECOMMISSIONED, **When** `UnenrollNode` is called, **Then** the request is rejected with an appropriate error (already decommissioned).

---

### Edge Cases

- What happens when `EnrollNode` is called with a token whose project has been deleted? The control plane rejects the enrollment with "project not found".
- What happens when two nodes enroll simultaneously with a multi-use token and both would exceed the token's `max_uses`? The atomic `UPDATE ... WHERE usage_count < max_uses` serializes the operations — at most `max_uses` enrollments succeed.
- What happens when the heartbeat arrives for a registration with status DECOMMISSIONED? The heartbeat is rejected with `acknowledged=false` — the node must re-enroll.
- What happens when the X.509 CA key is not configured? The `EnrollNode` handler returns an internal error. Certificate issuance is a prerequisite for the enrollment flow.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The control plane MUST implement the `NodeEnrollmentService` gRPC service (from `node_enrollment.proto`) with at minimum: `CreateEnrollmentToken`, `ListEnrollmentTokens`, `RevokeEnrollmentToken`, `EnrollNode`, `UnenrollNode`, and `ListEnrolledNodes`.
- **FR-002**: The `EnrollNode` handler MUST validate the token by computing SHA-256 of the provided secret, looking up the hash in the database, and checking status (ACTIVE), expiration, and usage count — all within a single database transaction.
- **FR-003**: The `EnrollNode` handler MUST atomically (single transaction) insert a `node_registrations` row, increment the token's `usage_count`, transition the token to EXHAUSTED if limits are reached, and issue an X.509 client certificate.
- **FR-004**: The `EnrollNode` handler MUST validate that the node's declared capacity can satisfy the token's requested resource envelope before accepting enrollment.
- **FR-005**: The `CreateEnrollmentToken` handler MUST generate a 256-bit cryptographically random token, return the raw base64url-encoded secret in the response, and store only the SHA-256 hash in the database.
- **FR-006**: The control plane MUST implement the `ObservabilityService.Heartbeat` RPC handler, accepting heartbeats from enrolled nodes and updating `last_heartbeat_at` on the node registration.
- **FR-007**: The `Heartbeat` handler MUST include a `DIRECTIVE_UNENROLL_PROJECT` directive in the response when the node's registration status is DRAINING.
- **FR-008**: The `RevokeEnrollmentToken` handler MUST immediately transition the token to REVOKED status. Nodes already enrolled via that token are unaffected.
- **FR-009**: Enrollment token secrets MUST NOT appear in database records, log output, or error messages. Only the SHA-256 hash is stored; only the `token_id` (UUID) is used in logs.
- **FR-010**: The control plane MUST issue a self-signed X.509 client certificate during enrollment, with the `node_id` and `project_id` encoded in the certificate subject. A simple self-signed CA is sufficient for this feature; production CA integration is deferred.
- **FR-011**: All enrollment lifecycle events (token created, token revoked, node enrolled, node unenrolled) MUST be recorded in the audit trail.
- **FR-012**: Database migrations MUST create the base `enrollment_tokens`, `node_registrations`, and `node_credentials` tables as defined in ADR-0017, since they do not yet exist (V007 only extends them conditionally).

### Key Entities

- **Enrollment Token**: A short-lived bearer secret for bootstrapping node enrollment. Stored as SHA-256 hash with metadata (project_id, resource envelope, usage mode, status, expiration). State machine: ACTIVE → EXPIRED / REVOKED / EXHAUSTED.
- **Node Registration**: A record of a node's enrollment in a project. Tracks reserved resources, status (ACTIVE / DRAINING / DECOMMISSIONED), and `last_heartbeat_at`.
- **Node Credential**: An X.509 client certificate issued during enrollment. Tracks certificate serial, fingerprint, status (ACTIVE / GRACE_PERIOD / REVOKED), and lifecycle timestamps.

## Assumptions

- The control plane does not yet have a gRPC server running. This feature will set up the Pekko gRPC / ScalaPB infrastructure needed to serve `NodeEnrollmentService` and the `Heartbeat` RPC from `ObservabilityService`.
- `RotateCredential` and `RevokeCredential` RPCs are deferred to a future feature (credential rotation). This feature implements the minimum set of RPCs needed for enrollment and heartbeat.
- Authentication for gRPC management RPCs (CreateEnrollmentToken, ListEnrollmentTokens, RevokeEnrollmentToken, UnenrollNode, ListEnrolledNodes) reuses the existing `SessionManager` via a gRPC metadata interceptor. The client passes the session token in a `session-token` gRPC metadata key; the interceptor validates it and injects the authenticated account ID into the call context. Full mTLS-based per-RPC authorization is deferred.
- The existing REST enrollment endpoints (`EnrollmentEndpoints` / `EnrollmentScopeService`) will be migrated to use the new `enrollment_tokens` schema with hashed secrets. This ensures a single consistent token format across REST and gRPC, and avoids breaking the REST endpoints when the V011 migration adds the `secret_hash NOT NULL` column.
- The X.509 CA for this feature is a self-signed CA with a generated root key, stored in a configurable path. Integration with external CAs (e.g., HashiCorp Vault) is out of scope.
- The heartbeat handler in this feature does not implement automatic decommissioning on heartbeat timeout. That requires a background scheduler and is deferred to a future feature.

## Security Considerations

- Enrollment token secrets are 256-bit random values, base64url-encoded, shown once at creation and never stored or logged. Only the SHA-256 hash is persisted in the database.
- All gRPC communication should be served over TLS. For this feature, the gRPC server will be configured with server-side TLS at minimum.
- The `EnrollNode` RPC is the only endpoint accessible with just an enrollment token. All other management RPCs require an authenticated session.
- X.509 private keys generated during enrollment are transmitted once in the `EnrollNodeResponse` and not stored by the control plane. The node is responsible for secure storage.
- Log sanitization: token secrets and private keys must never appear in log output at any level.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The `EnrollNode` RPC accepts a valid token and returns a node ID, project ID, and PEM-encoded certificates within 500ms on a local deployment.
- **SC-002**: The `EnrollNode` RPC rejects an expired, revoked, or exhausted token within 100ms with a descriptive `rejection_reason`.
- **SC-003**: Concurrent enrollment attempts with the same single-use token result in exactly one success and one rejection (atomic token consumption).
- **SC-004**: The `Heartbeat` RPC updates `last_heartbeat_at` and returns `acknowledged=true` within 50ms for an active registration.
- **SC-005**: No enrollment token secret or X.509 private key appears in any log output at any verbosity level.
- **SC-006**: All enrollment lifecycle events are captured in the audit trail with timestamps and actor identity.
