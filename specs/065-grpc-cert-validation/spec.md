# Feature Specification: gRPC mTLS Certificate Identity Validation

**Feature Branch**: `065-grpc-cert-validation`
**Created**: 2026-02-25
**Status**: Draft
**Input**: Security review finding — HIGH severity authentication bypass (node identity spoofing via self-reported gRPC fields)

## Context

The platform uses mutual TLS (mTLS) to secure communication between node agents and the control plane. Each enrolled node receives a certificate containing its identity: the node ID in the Common Name (CN) field and the project ID in the Organizational Unit (OU) field. However, the control plane currently trusts the node's self-reported identity in protocol messages rather than extracting and validating the identity embedded in the peer certificate. This allows any enrolled node to impersonate another node or project, potentially receiving confidential credentials (AI provider API keys) meant for a different project.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Prevent Cross-Project Credential Theft via Chat Channel (Priority: P1)

When a node agent opens a chat communication channel, the control plane must verify that the node's claimed identity matches the identity in its certificate. A node enrolled in Project A must not be able to register as a chat-capable node for Project B and receive Project B's decrypted API keys.

**Why this priority**: This is the highest-impact attack vector. A malicious node can steal plaintext AI provider API keys belonging to other projects, enabling unauthorized usage and financial damage.

**Independent Test**: Attempt to open a chat channel with a certificate issued for Project A while claiming Project B in the protocol message. The control plane must reject the connection.

**Acceptance Scenarios**:

1. **Given** a node with a certificate for (nodeA, projectA), **When** it opens a chat channel and sends a ready message claiming projectA, **Then** the control plane accepts the registration and the node can receive task assignments.
2. **Given** a node with a certificate for (nodeA, projectA), **When** it opens a chat channel and sends a ready message claiming projectB, **Then** the control plane rejects the registration and closes the stream with an authorization error.
3. **Given** a node with a certificate for (nodeA, projectA), **When** it opens a chat channel and sends a ready message claiming a different nodeId but the correct projectA, **Then** the control plane rejects the registration.

---

### User Story 2 - Prevent Heartbeat Identity Spoofing (Priority: P2)

When a node sends periodic heartbeats, the control plane must verify that the heartbeat's claimed node and project identity match the certificate. A malicious node must not be able to send heartbeats on behalf of another node, potentially keeping a stale registration alive or intercepting directives.

**Why this priority**: Lower impact than US1 (heartbeats don't transmit secrets), but still allows a node to manipulate another node's registration state and intercept operational directives (e.g., drain commands).

**Independent Test**: Send a heartbeat with a certificate issued for (nodeA, projectA) but claiming (nodeB, projectB) in the request payload. The control plane must reject the heartbeat.

**Acceptance Scenarios**:

1. **Given** a node with a certificate for (nodeA, projectA), **When** it sends a heartbeat claiming (nodeA, projectA), **Then** the heartbeat is processed normally.
2. **Given** a node with a certificate for (nodeA, projectA), **When** it sends a heartbeat claiming (nodeB, projectB), **Then** the control plane rejects the heartbeat with an authorization error.
3. **Given** a node with a certificate for (nodeA, projectA), **When** it sends a heartbeat claiming (nodeA, projectB) (correct node, wrong project), **Then** the control plane rejects the heartbeat.

---

### User Story 3 - Centralized Certificate Identity Extraction (Priority: P3)

The certificate identity extraction logic should be reusable across all gRPC services (chat channel, heartbeat, and any future services). A shared utility should parse the peer certificate's CN and OU fields from the connection metadata, so each service does not need to implement its own extraction logic.

**Why this priority**: Reduces duplication and ensures consistent security enforcement across current and future gRPC services.

**Independent Test**: The shared extraction utility correctly parses node ID and project ID from a certificate's distinguished name fields, and returns an error for malformed or missing certificates.

**Acceptance Scenarios**:

1. **Given** a valid peer certificate with CN=node-{uuid} and OU=project-{uuid}, **When** the extraction utility is called, **Then** it returns the correct node ID and project ID.
2. **Given** a peer certificate with a malformed CN (not matching the node-{uuid} pattern), **When** the extraction utility is called, **Then** it returns a clear error.
3. **Given** a connection with no peer certificate (should not occur with mTLS, but as defense-in-depth), **When** the extraction utility is called, **Then** it returns an error indicating no certificate was presented.

---

### Edge Cases

- What happens when a node presents a certificate that has expired but was previously valid? The mTLS handshake rejects it before reaching the application layer — no application-level handling needed.
- What happens when a certificate's CN contains a valid UUID format but one that does not exist in the node registrations table? The identity check validates against the cert fields only. The existing heartbeat service already performs the separate DB lookup for registration existence.
- What happens if the certificate's OU field contains multiple values or an unexpected format? The extraction must fail with a clear error rather than silently accepting a partial match.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST extract the peer certificate's CN and OU fields from the mTLS connection on every gRPC service call (chat channel, heartbeat).
- **FR-002**: The system MUST parse the node ID from the certificate's CN field (format: `node-{uuid}`) and the project ID from the OU field (format: `project-{uuid}`).
- **FR-003**: The system MUST reject chat channel connections where the self-reported node ID or project ID in the NodeReady message does not match the certificate identity, returning an authorization error.
- **FR-004**: The system MUST reject heartbeat requests where the self-reported node ID or project ID does not match the certificate identity, returning an authorization error.
- **FR-005**: The system MUST log a warning-level security event when an identity mismatch is detected, including the claimed identity and the certificate identity (but never logging API keys or other secrets).
- **FR-006**: The system MUST continue to function correctly for legitimately enrolled nodes that send matching identity information.
- **FR-007**: The shared certificate identity extraction utility MUST return a structured error (not a crash) when the certificate is missing, malformed, or contains unexpected DN field formats.

### Key Entities

- **Peer Certificate Identity**: The node ID and project ID extracted from the mTLS client certificate's distinguished name (CN and OU fields). This is the trusted identity source.
- **Self-Reported Identity**: The node ID and project ID sent by the node in protocol messages (NodeReady, HeartbeatRequest). This is the untrusted identity that must be validated against the peer certificate.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100% of chat channel connections with mismatched identity are rejected before any task assignment occurs.
- **SC-002**: 100% of heartbeat requests with mismatched identity are rejected before any state mutation occurs.
- **SC-003**: 0 false rejections — all legitimately enrolled nodes with matching identities continue to operate without disruption.
- **SC-004**: Every identity mismatch rejection produces a security log entry within 1 second of detection.
- **SC-005**: All existing automated tests continue to pass without modification (no regression).

## Assumptions

- The mTLS handshake layer (transport-level) already correctly rejects clients without a CA-signed certificate. This feature adds application-level identity binding on top of that.
- The certificate DN format (CN=node-{uuid}, OU=project-{uuid}, O=orthanc) is stable and will not change without a coordinated migration.
- The peer certificate information is accessible from the connection metadata or TLS session within the gRPC service handler.
- The enrollment service (enrollNode RPC) does not require certificate validation — enrollment happens before a certificate exists, and uses token-based authentication instead.

## Out of Scope

- Changing the certificate format or DN fields.
- Adding certificate revocation checking (CRL/OCSP) — this is a separate concern.
- Validating the node registration exists in the database as part of this identity check — the heartbeat service already performs this lookup separately.
- Modifying the Rust node agent — the fix is entirely on the control plane side.
