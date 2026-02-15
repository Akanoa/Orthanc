# Research: Graceful Shutdown

## R1: Pekko CoordinatedShutdown

**Decision**: Use Pekko's built-in `CoordinatedShutdown` instead of raw `sys.addShutdownHook`.

**Rationale**: CoordinatedShutdown provides ordered, phased shutdown with timeout enforcement. It already handles SIGTERM/SIGINT via JVM shutdown hooks internally. It integrates natively with Pekko HTTP server binding unbind/terminate. The current `sys.addShutdownHook` in Main.scala is a manual approximation of what CoordinatedShutdown does properly.

**Alternatives considered**:
- `sys.addShutdownHook` (current): No ordering guarantees, no timeout, no phasing. Insufficient for the requirements.
- Custom signal handlers via `sun.misc.Signal`: Non-portable, JVM-internal API. CoordinatedShutdown already wraps this cleanly.

**Key API**:
- `CoordinatedShutdown(system).addTask(phase, taskName) { () => Future { ... } }` to register shutdown tasks in specific phases.
- Built-in phases: `before-service-unbind`, `service-unbind`, `service-requests-done`, `service-stop`, `before-actor-system-terminate`.
- `ServerBinding.addToCoordinatedShutdown(hardTerminationDeadline)` registers unbind + terminate in the correct phases automatically.
- Timeout is per-phase, configured via `pekko.coordinated-shutdown.phases.<phase>.timeout`.

## R2: Health Status During Shutdown

**Decision**: Add a `ShuttingDown` variant to the `HealthStatus` enum. Use a shared `AtomicReference[HealthStatus]` that the health endpoint reads and the shutdown sequence sets.

**Rationale**: The health endpoint currently hardcodes `HealthStatus.Healthy`. To reflect shutdown state, it needs a mutable reference to current status. `AtomicReference` is the simplest thread-safe mechanism for a single status value -- no need for actors or streams.

**Alternatives considered**:
- Pekko Actor holding state: Overkill for a single boolean-like flag. Adds message-passing latency.
- `volatile var`: Works but `AtomicReference` is more idiomatic and explicit about thread-safety intent.

## R3: HTTP Hard Termination Deadline

**Decision**: Use `ServerBinding.addToCoordinatedShutdown(hardTerminationDeadline)` with the configured shutdown timeout.

**Rationale**: This single call registers the correct shutdown phases:
1. `service-unbind`: Stops accepting new connections.
2. `service-requests-done`: Waits for in-flight requests up to `hardTerminationDeadline`.
3. After deadline: Forces connection termination.

This matches FR-003 (stop new connections), FR-004 (drain in-flight), and FR-005 (timeout enforcement) with a single API call.

**Alternatives considered**:
- Manual `binding.unbind()` + `binding.terminate()`: What `addToCoordinatedShutdown` does internally, but without phase ordering guarantees.

## R4: Shutdown Timeout Configuration

**Decision**: Add `orthanc.shutdown.timeout` to `application.conf` with a 30-second default. Map it to `AppConfig.shutdownTimeout` as a `scala.concurrent.duration.FiniteDuration`.

**Rationale**: HOCON natively supports duration syntax (`30s`, `1m`). This feeds directly into `addToCoordinatedShutdown(hardTerminationDeadline)`.

**Alternatives considered**:
- Environment variable only: Less flexible than HOCON which supports env var override AND config file.
- Separate Pekko config path: Would work but mixing `orthanc.*` namespace with `pekko.*` namespace creates confusion.

## R5: Health Endpoint HTTP Status During Shutdown

**Decision**: Return HTTP 503 (Service Unavailable) when health status is `ShuttingDown`. Return HTTP 200 for `Healthy`.

**Rationale**: Load balancers (AWS ALB, nginx, HAProxy) use HTTP status codes to determine backend health. 503 is the standard signal to stop routing traffic. The response body will still contain the JSON health payload with `"status": "shutting_down"` for programmatic consumers.

**Alternatives considered**:
- HTTP 200 with non-healthy body: Load balancers that only check status codes would not detect the drain state.
- HTTP 500: Semantically incorrect; the service is not erroring, it's intentionally draining.
