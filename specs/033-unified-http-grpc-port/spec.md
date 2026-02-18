# Feature Specification: Unified HTTP/gRPC Port

**Feature Branch**: `033-unified-http-grpc-port`
**Created**: 2026-02-18
**Status**: Draft
**Input**: User description: "For technical reason, we need the REST and gRPC endpoints running on the same port to be able to use TLS."

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Single-Port Deployment (Priority: P1)

As an operator deploying Orthanc on a hosting provider, I need both REST (human-facing) and gRPC (node agent) endpoints served on a single port so that I can terminate TLS once and expose a single address for all traffic. Hosting providers typically provide a single TLS-terminated port per application; running two ports requires complex proxy configuration or a second deployment.

**Why this priority**: This is the core problem — without single-port serving, TLS-enabled deployments on typical hosting providers are impractical. The current dual-port setup (8080 for REST, 9090 for gRPC) forces operators to either run without TLS or set up custom proxy infrastructure.

**Independent Test**: Can be tested by starting the control plane on a single port and verifying that both a REST request (e.g., `GET /health`) and a gRPC call (e.g., node enrollment) succeed against the same host:port.

**Acceptance Scenarios**:

1. **Given** the control plane is started with a single port configuration, **When** an HTTP/1.1 REST request is sent to that port, **Then** the request is handled by the REST API and returns a valid response.
2. **Given** the control plane is started with a single port configuration, **When** an HTTP/2 gRPC request (with `content-type: application/grpc`) is sent to that port, **Then** the request is handled by the gRPC service and returns a valid response.
3. **Given** the control plane is started with a single port, **When** both REST and gRPC requests arrive concurrently, **Then** both are served correctly without interference.

---

### User Story 2 — Simplified Configuration (Priority: P2)

As an operator, I want a single port configuration parameter instead of managing separate HTTP and gRPC port settings, reducing the chance of misconfiguration.

**Why this priority**: Configuration simplification follows naturally from the single-port architecture. Fewer knobs mean fewer mistakes in production.

**Independent Test**: Can be tested by starting the control plane with only the HTTP port configured and verifying that gRPC services are reachable on that same port, with no separate gRPC port setting required.

**Acceptance Scenarios**:

1. **Given** the control plane is configured with a single port (e.g., `ORTHANC_HTTP_PORT=8080`), **When** the application starts, **Then** both REST and gRPC services are available on port 8080.
2. **Given** the separate gRPC port configuration is removed, **When** an operator reviews the configuration, **Then** there is a single port parameter for all network traffic.

---

### User Story 3 — Graceful Shutdown (Priority: P3)

As an operator, I need the unified server to shut down gracefully — draining in-flight REST and gRPC requests before stopping — so that deployments and restarts do not cause request failures.

**Why this priority**: Graceful shutdown is already implemented for both servers independently. Unifying them must preserve this behavior, not regress it.

**Independent Test**: Can be tested by sending a shutdown signal while requests are in-flight and verifying they complete before the server exits.

**Acceptance Scenarios**:

1. **Given** the control plane is running with active REST and gRPC connections, **When** a shutdown signal (SIGTERM) is received, **Then** in-flight requests complete and the server exits cleanly.
2. **Given** the control plane is shutting down, **When** new requests arrive, **Then** they are rejected (connection refused or HTTP 503).

---

### Edge Cases

- What happens when TLS is needed? TLS is terminated externally by the hosting provider or reverse proxy. The application serves plain HTTP/2 (h2c); both REST and gRPC traffic arrive already decrypted.
- What happens when a client sends HTTP/1.1 to the unified port? REST requests should work normally over HTTP/1.1; gRPC requires HTTP/2 and should fail with an appropriate error if HTTP/2 is not negotiated.
- What happens when the gRPC port configuration is still present in an operator's existing config? The application should ignore the deprecated setting and log a warning, not fail to start.
- What happens under high concurrency with mixed REST and gRPC traffic? Both protocols should be served without head-of-line blocking between them.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The control plane MUST serve both REST and gRPC endpoints on a single network port.
- **FR-002**: The control plane MUST route incoming requests based on protocol: HTTP/2 requests with `content-type: application/grpc` to gRPC handlers, all other requests to REST handlers.
- **FR-003**: All existing REST endpoints (health, version, OpenAPI docs, WebAuthn, sessions, accounts, tenants, projects, enrollment tokens) MUST continue to function identically.
- **FR-004**: All existing gRPC services (node enrollment, heartbeat/observability) MUST continue to function identically.
- **FR-005**: The separate gRPC port configuration (`ORTHANC_GRPC_PORT`, `ORTHANC_GRPC_HOST`) MUST be removed. A single port setting (`ORTHANC_HTTP_PORT`) MUST serve all traffic.
- **FR-006**: If a deprecated gRPC port configuration is detected, the application MUST log a warning and ignore it (not fail to start).
- **FR-007**: Graceful shutdown MUST drain both REST and gRPC in-flight requests before stopping the server.
- **FR-008**: The unified server MUST support plain HTTP/2 (h2c) so that an external TLS-terminating proxy (hosting provider) can forward both REST and gRPC traffic to a single backend port.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An operator can deploy the control plane with a single port and have both REST and gRPC reachable on that port.
- **SC-002**: All existing REST endpoint tests pass without modification (no behavioral regression).
- **SC-003**: Node agents can enroll and send heartbeats to the unified port.
- **SC-004**: The configuration surface is reduced from 4 network parameters (HTTP host/port + gRPC host/port) to 2 (host/port).

## Assumptions

- The server framework supports HTTP/2 multiplexing with content-type routing (Pekko HTTP supports this natively via Pekko gRPC integration).
- The standalone gRPC server library (grpc-netty-shaded) will be replaced with a framework-integrated alternative that can share the HTTP server.
- Existing node agents do not need changes — they connect to a URL and speak gRPC regardless of which server library handles the connection.
- HTTP/1.1 clients (browsers, curl) can still reach REST endpoints; HTTP/2 is required only for gRPC.

## Security Considerations

This feature enables TLS for gRPC traffic by unifying it onto the same port as REST, where the hosting provider terminates TLS externally. The application itself serves plain HTTP/2 (h2c) and does not handle certificates. No new attack surface is introduced; the gRPC services remain the same, just served through the same transport layer as REST.

## Clarifications

### Session 2026-02-18

- Q: Is TLS terminated in-app or externally? → A: Externally (hosting provider / reverse proxy). The app serves plain HTTP/2 (h2c).
