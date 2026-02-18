# Feature Specification: Node Agent Liveness Probe

**Feature Branch**: `031-node-agent-liveness-probe`  
**Created**: 2026-02-18  
**Status**: Draft  
**Input**: User description: "The node agent must expose a liveness probe answering in HTTP a 200 OK response. It's a limitation of the hosting provider that I want to target."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Hosting Provider Health Check (Priority: P1)

As an operator deploying node agents on a hosting provider, I need each node agent to respond to HTTP health checks so the hosting platform can verify that the agent process is alive and route traffic accordingly. Without this, the hosting provider cannot determine whether the agent is running and may terminate or fail to route to it.

**Why this priority**: This is the core and only requirement — the hosting provider mandates an HTTP liveness endpoint. Without it, deployment on the target platform is impossible.

**Independent Test**: Can be fully tested by sending an HTTP GET request to `/` on the liveness port and verifying a 200 OK response is returned.

**Acceptance Scenarios**:

1. **Given** a node agent is running and healthy, **When** the hosting provider sends an HTTP GET request to `/`, **Then** the agent responds with HTTP 200 OK.
2. **Given** a node agent has just started, **When** the hosting provider sends an HTTP GET request to `/` before any gRPC connection is established, **Then** the agent responds with HTTP 200 OK (the agent process is alive even if not yet connected to the control plane).
3. **Given** a node agent is running, **When** multiple concurrent health check requests arrive, **Then** each request receives an HTTP 200 OK response without impacting agent performance.

---

### User Story 2 - Configurable Liveness Port (Priority: P2)

As an operator, I need to configure the port on which the liveness endpoint listens, so I can match the hosting provider's expected port configuration or avoid conflicts with other services.

**Why this priority**: Different hosting providers or deployment setups may require different ports. A configurable port avoids hardcoded assumptions and makes the agent flexible across environments.

**Independent Test**: Can be tested by starting the agent with a custom port setting and verifying the liveness endpoint responds on that port.

**Acceptance Scenarios**:

1. **Given** the operator specifies a custom liveness port, **When** the node agent starts, **Then** the liveness endpoint listens on the specified port.
2. **Given** no custom port is specified, **When** the node agent starts, **Then** the liveness endpoint listens on port 8080.

---

### Edge Cases

- What happens when the configured liveness port is already in use? The agent should fail to start with a clear error message indicating the port conflict.
- What happens when the liveness endpoint receives a non-GET request (e.g., POST, PUT)? The endpoint should still respond with 200 OK regardless of HTTP method, since hosting providers may vary in how they probe.
- What happens if the agent is in the process of shutting down? The liveness endpoint should continue responding until the process fully terminates (graceful shutdown).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The node agent MUST expose an HTTP endpoint at the root path (`/`) that responds with status code 200 OK to indicate the process is alive.
- **FR-002**: The liveness endpoint MUST be available as soon as the agent process starts, regardless of whether the agent has connected to the control plane.
- **FR-003**: The liveness endpoint MUST respond to any HTTP method with a 200 OK status.
- **FR-004**: The liveness endpoint MUST listen on a configurable port, with a default value of 8080 if none is specified.
- **FR-005**: The liveness endpoint MUST NOT interfere with the agent's primary gRPC communication with the control plane.
- **FR-006**: The liveness endpoint MUST remain responsive under concurrent health check requests without degrading agent performance.
- **FR-007**: If the configured port is unavailable at startup, the agent MUST fail fast with a clear error message describing the port conflict.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The liveness endpoint responds with 200 OK within 100 milliseconds under normal operating conditions.
- **SC-002**: The liveness endpoint is available within 1 second of the agent process starting.
- **SC-003**: The liveness endpoint handles at least 100 concurrent health check requests without errors or timeouts.
- **SC-004**: Node agents deployed on the target hosting provider pass the platform's built-in health check and remain in a "healthy" state.

## Assumptions

- The hosting provider probes liveness via a plain HTTP request (no TLS required on the liveness endpoint).
- The liveness probe only needs to confirm the process is alive — it does not need to reflect deeper readiness state (e.g., control plane connectivity). A simple "process is up" signal is sufficient.
- The response body content is not significant to the hosting provider; an empty body or minimal body (e.g., "OK") is acceptable.
- The default liveness port will be documented and chosen to avoid common port conflicts.

## Security Considerations

This endpoint is explicitly unauthenticated — justified as a stateless liveness probe exposing no application data, no internal state, and no operational details beyond "the process is running." The response is static (`200 OK` with body `OK\n`) and does not vary based on internal state. No secrets, credentials, or configuration values are exposed. See `contracts/health-endpoint.md` for the full threat analysis.

## Clarifications

### Session 2026-02-18

- Q: What HTTP path should the liveness endpoint respond on? → A: `/` (root path)
