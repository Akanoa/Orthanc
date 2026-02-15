# Feature Specification: Graceful Shutdown

**Feature Branch**: `020-graceful-shutdown`
**Created**: 2026-02-15
**Status**: Draft
**Input**: User description: "implement a graceful quit on control-plane when sigterm and sigkill"

## User Scenarios & Testing

### User Story 1 - Graceful Shutdown on Termination Signal (Priority: P1)

When an operator stops the control-plane service (e.g., via `Ctrl+C`, `docker stop`, or a process manager sending SIGTERM), the service should finish processing any in-flight HTTP requests before shutting down. No request should be dropped mid-response, and all resources (connections, threads, file handles) should be released cleanly.

**Why this priority**: This is the core feature. Without graceful shutdown, stopping the service causes dropped requests and potential data corruption. Every production deployment relies on clean shutdown behavior.

**Independent Test**: Send a long-running request to the service, trigger a shutdown signal during processing, and verify the response is fully delivered before the process exits.

**Acceptance Scenarios**:

1. **Given** the control-plane is running and serving requests, **When** the process receives a SIGTERM signal, **Then** the service stops accepting new connections, finishes in-flight requests, and exits with code 0.
2. **Given** the control-plane is running with no in-flight requests, **When** the process receives a SIGTERM signal, **Then** the service shuts down and exits with code 0 within 2 seconds.
3. **Given** the control-plane is running, **When** the operator presses `Ctrl+C` (SIGINT), **Then** the service performs the same graceful shutdown as for SIGTERM.

---

### User Story 2 - Shutdown Timeout Enforcement (Priority: P1)

If in-flight requests do not complete within a configurable timeout after receiving a shutdown signal, the service should force-terminate to avoid hanging indefinitely. This prevents the service from becoming stuck during deployments.

**Why this priority**: Equal priority with US1 because a graceful shutdown without a timeout bound is a production risk -- a single stuck request could block rolling deployments indefinitely.

**Independent Test**: Send a request that intentionally takes longer than the shutdown timeout, trigger SIGTERM, and verify the service exits after the timeout even though the request is still in progress.

**Acceptance Scenarios**:

1. **Given** the control-plane is shutting down and in-flight requests have not completed, **When** the shutdown timeout elapses, **Then** the service terminates forcefully and exits.
2. **Given** the control-plane is shutting down and all in-flight requests complete before the timeout, **Then** the service exits immediately without waiting for the full timeout duration.

---

### User Story 3 - Shutdown Status Visibility (Priority: P2)

During the shutdown window, operators and load balancers need to know the service is draining. The health endpoint should reflect the shutting-down state so that load balancers can stop routing new traffic to this instance.

**Why this priority**: Important for production deployments behind load balancers, but the service can function correctly without it -- it's an operational improvement over the core shutdown behavior.

**Independent Test**: Trigger SIGTERM and immediately query the health endpoint; verify it returns a non-healthy status indicating the service is shutting down.

**Acceptance Scenarios**:

1. **Given** the control-plane has received a shutdown signal, **When** a client queries the health endpoint during the drain period, **Then** the response indicates the service is shutting down (not healthy).
2. **Given** the control-plane has received a shutdown signal, **When** a client queries the health endpoint during the drain period, **Then** the response HTTP status code indicates the service is unhealthy (non-200).

---

### Edge Cases

- What happens when the service receives a SIGKILL? SIGKILL cannot be intercepted or handled by any process -- the OS terminates it immediately. This is by design and outside the scope of this feature. The system must tolerate abrupt termination (SIGKILL, power loss) through existing crash-recovery mechanisms rather than in-process signal handling.
- What happens when multiple SIGTERM signals are received in quick succession? The service should treat subsequent signals as no-ops and continue the already-initiated shutdown sequence.
- What happens when a shutdown signal is received before the HTTP server has finished binding? The service should abort startup and exit cleanly.

## Requirements

### Functional Requirements

- **FR-001**: The service MUST register a handler for SIGTERM that initiates graceful shutdown.
- **FR-002**: The service MUST register a handler for SIGINT that initiates the same graceful shutdown sequence as SIGTERM.
- **FR-003**: Upon receiving a shutdown signal, the service MUST stop accepting new HTTP connections.
- **FR-004**: Upon receiving a shutdown signal, the service MUST allow in-flight HTTP requests to complete before exiting.
- **FR-005**: The service MUST enforce a configurable shutdown timeout, after which it terminates forcefully regardless of in-flight request status.
- **FR-006**: The shutdown timeout MUST be configurable and default to 30 seconds.
- **FR-007**: The health endpoint MUST return a non-healthy status once shutdown has been initiated.
- **FR-008**: The service MUST log a message when shutdown is initiated, including the reason (signal type).
- **FR-009**: The service MUST log a message when shutdown completes, including whether it was graceful or forced (timeout).
- **FR-010**: The service MUST exit with code 0 on graceful shutdown.

## Assumptions

- SIGKILL is explicitly out of scope as it cannot be handled at the application level. Resilience against SIGKILL relies on the existing crash-recovery design (ADR-0014 checkpointing).
- The JVM's `Runtime.addShutdownHook` mechanism handles both SIGTERM and SIGINT. Pekko's `CoordinatedShutdown` provides the orchestration framework for ordered shutdown phases.
- The service runs as a single-instance process (not clustered) for this feature scope. Cluster-aware shutdown will be addressed when Pekko Cluster is introduced.

## Security Considerations

- No new security concerns. Signal handling is an OS-level interaction with no user-facing attack surface.

## Success Criteria

### Measurable Outcomes

- **SC-001**: The service completes shutdown within 2 seconds when there are no in-flight requests.
- **SC-002**: In-flight requests at the time of SIGTERM are fully served before the service exits (up to the timeout).
- **SC-003**: The service exits within the configured timeout even when in-flight requests are stuck.
- **SC-004**: The health endpoint returns a shutting-down status within 100ms of receiving a shutdown signal.
