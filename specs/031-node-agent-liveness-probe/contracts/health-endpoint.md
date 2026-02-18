# Contract: Health Liveness Endpoint

**Feature**: 031-node-agent-liveness-probe  
**Boundary**: Node agent ↔ Hosting provider health checker  
**Protocol**: HTTP/1.1 (plain, no TLS)  
**Version**: 1.0.0

## Endpoint

| Method | Path | Response Status | Response Body | Content-Type |
|--------|------|-----------------|---------------|--------------|
| ANY    | `/`  | `200 OK`        | `OK\n`        | `text/plain` |
| ANY    | `/*` | `404 Not Found` | (empty)       | —            |

## Behavior

- The endpoint responds identically to all HTTP methods (GET, POST, HEAD, PUT, DELETE, etc.).
- The root path `/` always returns `200 OK` as long as the agent process is running.
- Any other path returns `404 Not Found`.
- No authentication is required.
- No request body is read or expected.
- The endpoint is available immediately upon process startup, before gRPC connections are established.

## Configuration

| Parameter        | CLI Flag         | Environment Variable    | Default |
|------------------|------------------|-------------------------|---------|
| Listen port      | `--health-port`  | `ORTHANC_HEALTH_PORT`   | `8080`  |

The endpoint binds to `0.0.0.0:<port>` (all interfaces).

## Non-Functional

- Response latency: < 100ms under normal conditions.
- Concurrency: Handles 100+ concurrent requests without degradation.
- Lifecycle: Available within 1 second of process start; remains available until process termination.

## Security Considerations

This endpoint is explicitly unauthenticated and serves only as a process liveness signal. It exposes no application state, no internal data, and no operational details beyond "the process is running." The `OK` body and `200` status are static — they do not vary based on internal state.

**Threat surface**: Minimal. An attacker who can reach this port learns only that the agent process is up. No denial-of-service amplification vector exists (response is tiny and static). Rate limiting is deferred — the hosting provider is the primary consumer, and its probe frequency is bounded by platform configuration.
