# Implementation Plan: Unified HTTP/gRPC Port

**Branch**: `033-unified-http-grpc-port` | **Date**: 2026-02-18 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/033-unified-http-grpc-port/spec.md`

## Summary

Replace the standalone grpc-netty-shaded gRPC server (port 9090) with Pekko gRPC, which integrates natively into the existing Pekko HTTP server (port 8080). Both REST and gRPC traffic will be served on a single port. The migration requires replacing the sbt code generation plugin, rewriting gRPC service implementations to use Pekko gRPC traits, converting the gRPC interceptor to a Power API approach, and composing the gRPC handler as a Pekko HTTP `Route` alongside existing Tapir routes.

## Technical Context

**Language/Version**: Scala 3.3.4 / JVM 21
**Primary Dependencies**: Pekko HTTP 1.1.0, Pekko gRPC 1.2.0 (replacing grpc-netty-shaded), Tapir 1.11.11, ScalaPB (bundled inside pekko-grpc)
**Storage**: PostgreSQL (unchanged)
**Testing**: ScalaTest + Pekko HTTP TestKit + Pekko gRPC TestKit
**Target Platform**: Linux containers with external TLS termination (h2c)
**Project Type**: Single Scala project (`control-plane/`)
**Performance Goals**: No regression — same throughput for both REST and gRPC
**Constraints**: HTTP/2 already enabled (`pekko.http.server.enable-http2 = on`). Proto files unchanged. Node agents unchanged.
**Scale/Scope**: ~6 files modified, 1 file deleted, 1 file added

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained migration — replaces one transport with another, no new features added. All existing tests must continue to pass. |
| II. Contract-First Design | PASS | Proto contracts unchanged. gRPC service behavior unchanged. Only the transport layer changes. No REST endpoint changes. |
| III. Security by Default | PASS | Enables TLS for gRPC (was plain-text). Session interceptor rewritten with equivalent logic. |
| IV. Technology Agnosticism | PASS | Still gRPC over protobuf. Pekko gRPC is the Apache fork of Akka gRPC — same ecosystem, same proto files. |
| V. Distributed Resilience | PASS | Graceful shutdown preserved — single server drains both REST and gRPC. |
| VI. Formal Verification | PASS (exempt) | No protocol changes. De minimis exception. |

## Project Structure

### Documentation (this feature)

```text
specs/033-unified-http-grpc-port/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (via /speckit.tasks)
```

### Source Code Changes

```text
control-plane/
├── build.sbt                                    # MODIFY: replace deps
├── project/plugins.sbt                          # MODIFY: replace sbt-protoc with pekko-grpc-sbt-plugin
├── src/main/resources/application.conf          # MODIFY: remove grpc section, add deprecation handling
├── src/main/scala/com/orthanc/controlplane/
│   ├── Main.scala                               # MODIFY: remove GrpcServer, compose grpcRoute with REST
│   ├── config/AppConfig.scala                   # MODIFY: remove GrpcConfig, add deprecation warning
│   ├── grpc/
│   │   ├── GrpcServer.scala                     # DELETE: standalone server no longer needed
│   │   ├── GrpcSessionInterceptor.scala         # REWRITE: to Power API metadata access
│   │   ├── NodeEnrollmentServiceImpl.scala      # MODIFY: implement new pekko-grpc trait
│   │   ├── HeartbeatServiceImpl.scala           # MODIFY: implement new pekko-grpc trait
│   │   └── GrpcRoutes.scala                     # NEW: ServiceHandler composition
│   └── api/ApiRoutes.scala                      # MODIFY: accept gRPC Route for composition
└── src/test/                                    # MODIFY: update gRPC-related tests
```

## Migration Strategy

### What changes

| Component | Current | After |
|-----------|---------|-------|
| sbt plugin | `sbt-protoc` + `scalapb.compilerplugin` | `pekko-grpc-sbt-plugin` (includes ScalaPB) |
| Runtime dep | `grpc-netty-shaded` + `scalapb-runtime-grpc` | `pekko-grpc-runtime` |
| Service trait | `FooGrpc.FooService` (grpc-java `Future`) | `Foo` (pekko-grpc, `Future` for unary / `Source` for streaming) |
| Server | `io.grpc.ServerBuilder` (standalone, port 9090) | Pekko HTTP `Route` (composed, port 8080) |
| Interceptor | `io.grpc.ServerInterceptor` | Pekko gRPC Power API (request metadata access) |
| Handler composition | N/A | `ServiceHandler.concatOrNotFound` + `handle()` |
| Config | `orthanc.grpc.host` + `orthanc.grpc.port` | Removed (single `orthanc.http.port`) |

### What stays the same

- Proto files (`.proto`) — unchanged
- ScalaPB message case classes — pekko-grpc uses ScalaPB internally
- Business logic layer (`EnrollmentService`, `HeartbeatService`, etc.) — unchanged
- REST endpoints and Tapir definitions — unchanged
- Database layer — unchanged
- `pekko.http.server.enable-http2 = on` — already configured

### Service Implementation Changes

The main difference is the generated trait signature:

**Current (ScalaPB + grpc-java):**
```scala
class HeartbeatServiceImpl extends ObservabilityServiceGrpc.ObservabilityService:
  override def heartbeat(request: HeartbeatRequest): Future[HeartbeatResponse] = ...
  override def streamEvents(observer: StreamObserver[EventStreamAck]): StreamObserver[UrukEvent] = ...
```

**After (Pekko gRPC):**
```scala
class HeartbeatServiceImpl extends ObservabilityService:
  override def heartbeat(request: HeartbeatRequest): Future[HeartbeatResponse] = ...
  override def streamEvents(in: Source[UrukEvent, NotUsed]): Source[EventStreamAck, NotUsed] = ...
```

Unary RPCs keep the same `Future` signature. Streaming RPCs change from `StreamObserver` callbacks to Pekko Streams `Source` (currently all streaming RPCs return UNIMPLEMENTED, so the migration is trivial).

### Session Interceptor Migration

**Current**: `GrpcSessionInterceptor extends ServerInterceptor` using grpc-java `Context` and `Metadata` APIs.

**After**: Use pekko-grpc Power API. Enable `server_power_apis` in codegen settings. The generated trait methods receive a `Metadata` parameter (pekko-grpc metadata, not grpc-java). Extract `session-token` from request metadata and validate via `SessionManager`.

### GrpcRoutes Composition

New file `GrpcRoutes.scala`:
```scala
val grpcHandler = ServiceHandler.concatOrNotFound(
  NodeEnrollmentServiceHandler.partial(enrollmentImpl),
  ObservabilityServiceHandler.partial(heartbeatImpl),
  ServerReflection.partial(List(NodeEnrollmentService, ObservabilityService))
)
val grpcRoute: Route = handle(grpcHandler)
```

In `Main.scala`, compose with REST:
```scala
val combinedRoute = concat(restRoutes, grpcRoute)
Http().newServerAt(config.httpHost, config.httpPort).bind(combinedRoute)
```

### Generated Code Location

Current: `src/main/scala-protobuf/` (ScalaPB output, gitignored)
After: pekko-grpc generates to the same or similar location. Configure via:
```scala
Compile / PB.targets := Seq(
  PekkoGrpc.Server -> baseDirectory.value / "src" / "main" / "scala-protobuf"
)
```

The Windows codegen issue (already documented) still applies — regenerate via Docker on Windows.
