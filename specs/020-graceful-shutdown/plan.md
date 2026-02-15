# Implementation Plan: Graceful Shutdown

**Branch**: `020-graceful-shutdown` | **Date**: 2026-02-15 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/020-graceful-shutdown/spec.md`

## Summary

Implement graceful shutdown for the Scala control-plane service. On SIGTERM or SIGINT, the service stops accepting new connections, drains in-flight HTTP requests (up to a configurable timeout), transitions the health endpoint to a "shutting_down" status, and exits cleanly. Uses Pekko's built-in CoordinatedShutdown with custom phases for health status transition and HTTP unbind ordering.

## Technical Context

**Language/Version**: Scala 3.3.4 LTS / JVM 21
**Primary Dependencies**: Pekko HTTP 1.1.0, Pekko Actor Typed 1.1.3, Tapir 1.11.11
**Storage**: N/A
**Testing**: ScalaTest 3.2.19, Pekko HTTP TestKit, Pekko TestKit
**Target Platform**: JVM (Linux/macOS/Windows server)
**Project Type**: Single service (`control-plane/`)
**Performance Goals**: Shutdown within 2s when idle; health endpoint reflects shutting-down within 100ms of signal
**Constraints**: Shutdown timeout configurable, default 30s
**Scale/Scope**: Single-instance service (cluster-aware shutdown deferred)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained increment; modifies existing Main.scala, HealthEndpoint, HealthStatus, AppConfig, application.conf. No new unimplemented dependencies. |
| II. Contract-First Design | PASS | No new external boundaries. Health endpoint contract unchanged (same response shape, new enum value). |
| III. Security by Default | PASS | No new attack surface. Signal handling is OS-level. Spec includes Security Considerations section. |
| IV. Technology Agnosticism | PASS | Uses Pekko CoordinatedShutdown which is the standard Pekko mechanism. Domain logic (health status transition) is framework-agnostic. |
| V. Distributed Resilience | PASS | Graceful shutdown improves resilience by ensuring clean exits. SIGKILL tolerance relies on existing checkpoint/recovery design (ADR-0014). |
| VI. Formal Verification | PASS | De minimis exception: no protocol state transitions or algorithm invariants are modified. Shutdown is an operational concern, not a distributed protocol change. |

## Project Structure

### Documentation (this feature)

```text
specs/020-graceful-shutdown/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (created by /speckit.tasks)
```

### Source Code (modified files)

```text
control-plane/
├── build.sbt                          # No changes needed
├── src/main/resources/
│   └── application.conf               # Add shutdown timeout config
└── src/
    ├── main/scala/com/orthanc/controlplane/
    │   ├── Main.scala                 # Replace shutdown hook with CoordinatedShutdown
    │   ├── config/AppConfig.scala     # Add shutdownTimeout field
    │   ├── model/HealthStatus.scala   # Add ShuttingDown variant
    │   └── api/HealthEndpoint.scala   # Accept AtomicReference for dynamic health status
    └── test/scala/com/orthanc/controlplane/
        ├── api/HealthEndpointSpec.scala    # Update for new HealthStatus variant
        └── shutdown/GracefulShutdownSpec.scala  # New: shutdown behavior tests
```

## Complexity Tracking

No constitution violations to justify.
