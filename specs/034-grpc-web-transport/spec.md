# Feature Specification: gRPC-Web Transport

**Feature Branch**: `034-grpc-web-transport`  
**Created**: 2026-02-18  
**Status**: Draft  
**Input**: User description: "Enable gRPC-Web transport so that gRPC calls work through HTTP/1.1 reverse proxies (e.g., Clever Cloud). The control plane must serve gRPC-Web alongside REST on the same port, and the Rust node agent must use gRPC-Web transport for enrollment and observability RPCs."

## Clarifications

### Session 2026-02-18

- Q: How should client-streaming RPCs (like `StreamEvents`) be adapted for gRPC-Web compatibility? → A: Convert client-streaming RPCs to repeated unary calls (each event is a separate RPC).

## User Scenarios & Testing

### User Story 1 - Node Agent Enrolls Through HTTP/1.1 Proxy (Priority: P1)

A node agent connects to the control plane through an HTTP/1.1 reverse proxy (such as a cloud platform load balancer) and successfully completes enrollment using gRPC-Web transport. The agent receives its certificate and can begin operating.

**Why this priority**: Without this, node agents cannot communicate with the control plane when deployed behind standard cloud load balancers that do not support end-to-end HTTP/2. This is the primary use case that is currently broken.

**Independent Test**: Deploy the control plane behind an HTTP/1.1 reverse proxy, run the node agent enrollment CLI command, and verify the agent receives a valid certificate.

**Acceptance Scenarios**:

1. **Given** a control plane running behind an HTTP/1.1-only reverse proxy, **When** a node agent initiates enrollment with a valid token, **Then** enrollment completes successfully and the agent receives a certificate.
2. **Given** a control plane running behind an HTTP/1.1-only reverse proxy, **When** a node agent initiates enrollment with an invalid token, **Then** the agent receives a clear authentication error.
3. **Given** a control plane accessible directly (no proxy), **When** a node agent initiates enrollment, **Then** enrollment works identically whether using gRPC-Web or native gRPC.

---

### User Story 2 - Node Agent Streams Observability Data Through HTTP/1.1 Proxy (Priority: P2)

A node agent sends heartbeats and event streams to the control plane through an HTTP/1.1 reverse proxy using gRPC-Web transport. The control plane receives and processes the observability data normally.

**Why this priority**: After enrollment, agents must continuously report status. Streaming RPCs over gRPC-Web have specific constraints (server-streaming works, but bidirectional streaming requires adaptation) that need to be addressed.

**Independent Test**: After enrollment, start the agent and verify heartbeat/event data reaches the control plane through the proxy.

**Acceptance Scenarios**:

1. **Given** an enrolled node agent behind an HTTP/1.1 proxy, **When** the agent sends heartbeat events, **Then** the control plane receives and records them.
2. **Given** an enrolled node agent behind an HTTP/1.1 proxy, **When** the agent subscribes to fleet status updates, **Then** the agent receives server-streamed updates.
3. **Given** an enrolled node agent behind an HTTP/1.1 proxy, **When** the agent sends a batch of events via repeated unary calls, **Then** the control plane acknowledges receipt of each event individually.

---

### User Story 3 - REST Endpoints Remain Unaffected (Priority: P3)

All existing REST endpoints (health, accounts, tenants, projects, enrollment tokens, WebAuthn) continue to function normally after enabling gRPC-Web. There is no performance degradation or behavioral change for REST clients.

**Why this priority**: Ensuring backward compatibility is essential. REST clients (the web UI, API consumers) must not be affected by the gRPC-Web addition.

**Independent Test**: Run the full existing REST e2e test suite and verify all tests pass without modification.

**Acceptance Scenarios**:

1. **Given** the control plane with gRPC-Web enabled, **When** a REST client calls any existing endpoint, **Then** the response is identical to the pre-change behavior.
2. **Given** the control plane with gRPC-Web enabled, **When** a browser loads the web UI, **Then** all pages and API calls work correctly.

---

### Edge Cases

- **Malformed gRPC-Web request** (wrong content type, truncated payload): The control plane returns HTTP 415 Unsupported Media Type for invalid content types on gRPC paths, or a gRPC `INTERNAL` error for truncated payloads.
- **Native gRPC through HTTP/1.1-only proxy**: The proxy downgrades the connection to HTTP/1.1, which breaks native gRPC framing. The client receives a connection error (EOF or protocol error). The node agent uses gRPC-Web by default, avoiding this scenario.
- **Streaming connection interrupted mid-stream by proxy**: The node agent's existing reconnection logic (exponential backoff with jitter) handles the disconnection and re-establishes the connection automatically.
- **Bidirectional streaming RPC attempted over gRPC-Web**: The server returns a gRPC `UNIMPLEMENTED` error. Client-streaming is handled via repeated unary calls instead.

## Requirements

### Functional Requirements

- **FR-001**: The control plane MUST accept gRPC-Web requests (both `application/grpc-web` and `application/grpc-web+proto` content types) on the same port as REST.
- **FR-002**: The control plane MUST continue to accept native gRPC requests (HTTP/2) alongside gRPC-Web.
- **FR-003**: The node agent MUST use gRPC-Web transport by default for all RPC calls to the control plane.
- **FR-004**: The node agent MUST support both `grpc-web` (binary) and optionally `grpc-web-text` (base64) wire formats.
- **FR-005**: Unary RPCs (e.g., `EnrollNode`, `CreateEnrollmentToken`) MUST work over gRPC-Web through an HTTP/1.1 proxy.
- **FR-006**: Server-streaming RPCs (e.g., `SubscribeFleetStatus`) MUST work over gRPC-Web through an HTTP/1.1 proxy.
- **FR-007**: Client-streaming RPCs (e.g., `StreamEvents`) MUST be converted to repeated unary calls for gRPC-Web compatibility. Each event is sent as a separate RPC call.
- **FR-008**: The system MUST handle CORS preflight requests for gRPC-Web calls originating from browser clients.
- **FR-009**: All existing REST endpoints MUST remain fully functional and unaffected by the gRPC-Web addition.
- **FR-010**: The gRPC session authentication mechanism (session-token header) MUST work identically over gRPC-Web.

### Key Entities

- **gRPC-Web Request**: An HTTP/1.1-compatible representation of a gRPC call, using specific content types and trailer encoding to bypass HTTP/2 requirements.
- **Transport Configuration**: The node agent's connection settings determining whether to use native gRPC or gRPC-Web for communication with the control plane.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Node agents can complete enrollment through an HTTP/1.1 reverse proxy in under 5 seconds.
- **SC-002**: All existing REST e2e tests pass without modification after enabling gRPC-Web.
- **SC-003**: Server-streaming RPCs deliver updates to node agents through an HTTP/1.1 proxy with less than 1 second additional latency compared to direct connections.
- **SC-004**: 100% of unary and server-streaming gRPC service methods are accessible via gRPC-Web transport.
- **SC-005**: The enrollment e2e test passes when the control plane is accessed through an HTTP/1.1-only proxy.

## Security Considerations

- **CORS**: `WebHandler.defaultCorsSettings` allows all origins (`*`). This is acceptable because the primary gRPC-Web client is the Rust node agent, not a browser. When browser-based gRPC-Web clients are added (out of scope for this feature), CORS origins MUST be restricted to known UI domains.
- **Session authentication**: The `session-token` gRPC metadata header is transmitted as a standard HTTP header over gRPC-Web. No change in authentication surface — the same `GrpcSessionInterceptor` validates sessions regardless of transport.
- **mTLS**: Heartbeat connections use mTLS with per-project client certificates. The switch from `tonic::transport::Channel` to `hyper-rustls` preserves the same TLS guarantees (rustls + ring backend).
- **No new attack surface**: gRPC-Web is a strict subset of gRPC functionality (unary + server-streaming only). It does not expose additional endpoints or bypass existing authorization checks.

## Assumptions

- The Clever Cloud reverse proxy supports HTTP/1.1 with standard chunked transfer encoding, which is sufficient for gRPC-Web.
- Native gRPC (HTTP/2) will still work for direct connections (e.g., in development, CI, or environments with HTTP/2 support).
- Browser-based gRPC-Web clients are not required in this iteration; the primary consumer is the Rust node agent. CORS support is included for future browser use.
- Client-streaming RPCs will be converted to repeated unary calls for gRPC-Web compatibility. Bidirectional streaming RPCs (if any exist) are not supported over gRPC-Web and will return an error.

## Scope

### In Scope

- Enabling gRPC-Web filter/handler on the control plane
- Updating the Rust node agent to use gRPC-Web transport
- Verifying all existing gRPC service methods work over gRPC-Web
- CORS configuration for gRPC-Web requests
- Updating e2e tests to validate gRPC-Web through an HTTP/1.1 proxy

### Out of Scope

- Browser-based gRPC-Web client implementation
- Changes to the proto/IDL definitions
- New gRPC service methods or RPCs
- Load balancing or multi-instance topology changes
