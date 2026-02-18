# Research: Unified HTTP/gRPC Port

**Feature**: 033-unified-http-grpc-port
**Date**: 2026-02-18

## R1: gRPC Integration Approach

**Decision**: Replace grpc-netty-shaded with pekko-grpc (1.2.0).

**Rationale**: Pekko gRPC generates gRPC service handlers as `PartialFunction[HttpRequest, Future[HttpResponse]]` that run natively on Pekko HTTP. This allows multiplexing REST and gRPC on the same server using `ServiceHandler.concatOrNotFound` + `handle()`. The grpc-netty-shaded server is standalone and cannot share a port with Pekko HTTP.

**Alternatives considered**:
- **Keep grpc-netty-shaded + reverse proxy**: Would require an external nginx/HAProxy to multiplex ports. Adds operational complexity for every deployment. Rejected — defeats the purpose of simplification.
- **Manual HTTP/2 frame routing in Pekko HTTP**: Would require implementing gRPC wire protocol manually. Error-prone and unmaintainable. Rejected.
- **Armeria or grpc-java InProcessServer**: Different framework entirely, would not integrate with Pekko HTTP. Rejected.

## R2: Code Generation Plugin Migration

**Decision**: Replace `sbt-protoc` + `scalapb.compilerplugin` with `pekko-grpc-sbt-plugin` (1.2.0).

**Rationale**: `pekko-grpc-sbt-plugin` wraps `sbt-protoc` internally and uses ScalaPB for message codegen, but additionally generates Pekko HTTP handler classes (`FooHandler`, `FooClient`) for each service. It replaces the existing codegen pipeline entirely — keeping both would produce duplicate classes.

**Key configuration**:
```sbt
// plugins.sbt
addSbtPlugin("org.apache.pekko" % "pekko-grpc-sbt-plugin" % "1.2.0")
// Remove: addSbtPlugin("com.thesamet" % "sbt-protoc" % "...")
// Remove: libraryDependencies += "com.thesamet.scalapb" %% "compilerplugin" % "..."

// build.sbt
enablePlugins(PekkoGrpcPlugin)
pekkoGrpcGeneratedSources := Seq(PekkoGrpc.Server)
pekkoGrpcGeneratedLanguages := Seq(PekkoGrpc.Scala)
pekkoGrpcCodeGeneratorSettings += "server_power_apis"
```

**Impact on generated code**:
- Message classes (case classes for proto messages): Identical — pekko-grpc uses ScalaPB internally.
- Service traits: Change from `FooGrpc.FooService` to `Foo` (pekko-grpc style).
- Handlers: New `FooHandler` objects generated for Pekko HTTP integration.

## R3: Session Interceptor Migration

**Decision**: Migrate from grpc-java `ServerInterceptor` to pekko-grpc Power API.

**Rationale**: grpc-java interceptors (`io.grpc.ServerInterceptor`) are tied to the grpc-java/Netty transport. Pekko gRPC uses a different mechanism: "Power APIs" where generated service traits receive a `Metadata` parameter alongside the request, allowing header extraction within the service method itself.

**Migration approach**:
1. Enable `server_power_apis` in codegen settings.
2. Generated trait methods receive `(request, metadata)` instead of just `(request)`.
3. Extract `session-token` from metadata in a shared helper method.
4. Validate via `SessionManager` — same logic as current interceptor.
5. The `EnrollNode` bypass (token-in-body) is handled by not checking session in that method.

**Alternatives considered**:
- **Pekko HTTP directive wrapping the gRPC route**: Would intercept at the HTTP level, but lacks access to gRPC method names for per-method bypass. Rejected — less granular.
- **Custom `ServiceHandler` wrapper**: Would add complexity without benefit over Power APIs. Rejected.

## R4: Streaming RPC Migration

**Decision**: Trivial — all streaming RPCs currently return UNIMPLEMENTED.

**Rationale**: The current codebase has 3 streaming RPC stubs (streamEvents, subscribeFleetStatus) that all return `Status.UNIMPLEMENTED`. The pekko-grpc trait uses `Source` instead of `StreamObserver`, but since the implementations are stubs, the migration is:

```scala
// Current (grpc-java StreamObserver)
override def streamEvents(observer: StreamObserver[EventStreamAck]): StreamObserver[UrukEvent] =
  observer.onError(Status.UNIMPLEMENTED.withDescription("...").asRuntimeException())
  new StreamObserver[UrukEvent] { ... }

// After (pekko-grpc Source)
override def streamEvents(in: Source[UrukEvent, NotUsed]): Source[EventStreamAck, NotUsed] =
  Source.failed(Status.UNIMPLEMENTED.withDescription("...").asRuntimeException())
```

## R5: TLS Termination

**Decision**: External TLS only. The application serves plain HTTP/2 (h2c).

**Rationale**: The hosting provider (Clever Cloud) terminates TLS at the edge. The application receives decrypted HTTP/2 traffic. Pekko HTTP already has `enable-http2 = on`, which supports h2c (HTTP/2 cleartext). No certificate management in the application.

## R6: Deprecated Config Handling

**Decision**: Log a warning if `orthanc.grpc.host` or `orthanc.grpc.port` is present in config, then ignore.

**Rationale**: Operators with existing configs should not have their application fail to start. A deprecation warning in logs gives them visibility to update their configuration.

**Implementation**: In `AppConfig.load()`, check `config.hasPath("orthanc.grpc")` and log via `LazyLogging` if present.
