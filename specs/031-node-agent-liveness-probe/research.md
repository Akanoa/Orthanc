# Research: Node Agent Liveness Probe

**Feature**: 031-node-agent-liveness-probe  
**Date**: 2026-02-18

## R1: HTTP Framework for Liveness Endpoint

**Decision**: Use `hyper` directly (v1.x) — already in the dependency tree via `tonic`.

**Rationale**:
- `tonic 0.14` depends on `hyper 1.x` and `http 1.x` (both already compiled).
- Adding `axum` or `warp` would bring in additional dependencies for a single trivial endpoint.
- A raw `hyper` service is ~15 lines of code for an endpoint that always returns 200 OK.
- Since `tonic` already pulls in `hyper` with the `http1` feature (for gRPC-web compatibility), no new transitive deps are needed — only a direct `hyper` dependency declaration with `http1` + `server` features, plus `hyper-util` for the server builder and `http-body-util` for the response body.

**Alternatives considered**:
- `axum`: Heavier abstraction; unnecessary for a single static-response endpoint. Adds `matchit`, `axum-core`, etc.
- `warp`: Different paradigm (filter chains), unmaintained relative to hyper/axum, not in dep tree.
- `tonic` as HTTP server: Could reuse the tonic server, but it's designed for gRPC, not plain HTTP. Adding a gRPC `HealthService` would require the client to speak gRPC, which hosting providers don't.
- Raw `tokio::net::TcpListener` + manual HTTP: Too low-level, error-prone HTTP parsing.

## R2: Port Configuration Strategy

**Decision**: Add `--health-port` CLI flag (env: `ORTHANC_HEALTH_PORT`) to the `Run` subcommand. Default: `8080`.

**Rationale**:
- Consistent with existing CLI/env pattern (clap `derive` + `env` attribute).
- `8080` is a standard health check port convention, avoids privileged ports (<1024).
- Environment variable support is critical for container/PaaS deployments where the hosting provider injects the port (e.g., `PORT` env var).

**Alternatives considered**:
- Separate config file: Overkill for a single port value; the agent has no config file today.
- Sharing the gRPC port: Not possible — tonic gRPC and plain HTTP on the same port would require protocol detection (h2c vs HTTP/1.1), adding complexity.

## R3: Lifecycle Integration

**Decision**: Start the HTTP health server as the first task in `run_daemon()`, before loading credentials or spawning heartbeat loops. Shut it down via the existing `ShutdownSignal`.

**Rationale**:
- FR-002 requires the endpoint to be available "as soon as the agent process starts, regardless of whether the agent has connected to the control plane."
- Starting it first ensures the hosting provider sees 200 OK even if credential loading or gRPC connections take time.
- Reusing `ShutdownSignal` ensures the HTTP server stops cleanly during graceful shutdown, consistent with the existing architecture.

**Alternatives considered**:
- Starting the health server in `main.rs` before `run_daemon()`: Would work but spreads the daemon's concerns across two functions. Better to keep all daemon runtime in `run_daemon()`.
- Running the health server in a separate OS thread: Unnecessary — Tokio tasks are sufficient and avoid inter-thread synchronization overhead.

## R4: Response Behavior

**Decision**: Return `HTTP 200 OK` with body `OK\n` for any request to `/`. Return `HTTP 404 Not Found` for any other path.

**Rationale**:
- FR-003 requires responding to any HTTP method with 200 OK.
- Responding to all paths with 200 would mask routing issues; 404 for non-root paths is standard.
- A minimal text body (`OK\n`) is easier to debug with `curl` than an empty body.
- `Content-Length` and `Content-Type: text/plain` headers keep it HTTP-correct.

**Alternatives considered**:
- Empty body: Slightly smaller but harder to debug; some HTTP clients display warnings on empty 200 responses.
- JSON body (`{"status":"ok"}`): Unnecessary overhead for a liveness probe.
