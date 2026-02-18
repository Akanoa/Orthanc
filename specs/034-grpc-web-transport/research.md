# Research: gRPC-Web Transport

**Feature**: 034-grpc-web-transport
**Date**: 2026-02-18

## R1: pekko-grpc gRPC-Web Server Support

**Decision**: Use `org.apache.pekko.grpc.scaladsl.WebHandler.grpcWebHandler()` to serve gRPC-Web on the control plane.

**Rationale**: pekko-grpc natively supports gRPC-Web via `WebHandler`, inherited from akka-grpc. It handles content-type detection (`application/grpc-web`, `application/grpc-web+proto`, `application/grpc-web-text`), trailer encoding, and CORS preflight — all built-in. No third-party libraries needed beyond `pekko-http-cors` (already a dependency in this project).

**Alternatives considered**:
- **Envoy sidecar proxy**: Adds infrastructure complexity; Clever Cloud doesn't support custom sidecars.
- **grpc-gateway (REST transcoding)**: Would require maintaining REST endpoint definitions in addition to proto; defeats the purpose of gRPC.
- **Custom HTTP/1.1 adapter**: Reinventing the wheel; pekko-grpc already solves this.

**Key API**:
```scala
import org.apache.pekko.grpc.scaladsl.WebHandler

val handler = WebHandler.grpcWebHandler(
  enrollmentHandler,
  observabilityHandler,
  reflectionHandler
)
```

**Important details**:
- `WebHandler.grpcWebHandler` internally calls `ServiceHandler.concat` (not `concatOrNotFound`) and wraps in CORS + media-type validation.
- Returns 404 for unhandled paths, 415 for invalid content types on handled paths.
- The `@ApiMayChange` annotation means API is experimental but functional.
- Requires `pekko-http-cors` as an explicit dependency (already present in build.sbt).

**CORS defaults** (via `WebHandler.defaultCorsSettings`):
- Allows credentials
- Permits POST and OPTIONS methods
- Exposes `grpc-status`, `grpc-message` headers
- Accepts `x-grpc-web`, `x-user-agent`, content-type headers

## R2: tonic gRPC-Web Client Support (Rust)

**Decision**: Use `tonic-web = "0.14"` with `GrpcWebClientLayer` for the Rust node agent.

**Rationale**: `tonic-web` is the official first-party crate from the tonic project. It provides `GrpcWebClientLayer` (a Tower layer) that transparently converts tonic gRPC client calls into HTTP/1.1 gRPC-Web requests. Version 0.14 matches the project's existing tonic 0.14 dependency.

**Alternatives considered**:
- **`tonic-web-wasm-client`**: WASM-only, builds only for `wasm32` targets. Not usable for native Rust.
- **`grpc-web-client`**: Dead project, depends on tonic 0.4.3, undocumented.
- **Custom HTTP/1.1 adapter**: Unnecessary when official crate exists.

**Key architectural change**: Cannot use `tonic::transport::Channel` (HTTP/2-native). Must use `hyper_util::client::legacy::Client` with `GrpcWebClientLayer` and pass to generated client's `with_origin()`.

**Pattern**:
```rust
use tonic_web::GrpcWebClientLayer;
use hyper_util::client::legacy::Client;
use hyper_util::rt::TokioExecutor;

let client = Client::builder(TokioExecutor::new()).build_http();
let svc = tower::ServiceBuilder::new()
    .layer(GrpcWebClientLayer::new())
    .service(client);

let mut grpc_client = NodeEnrollmentServiceClient::with_origin(
    svc,
    "https://control-plane.example.com".try_into()?
);
```

**New dependencies required**:
- `tonic-web = "0.14"`
- `tower = "0.5"` (for `ServiceBuilder`)
- `hyper-util` needs `http1` feature (already has `tokio`)

**TLS consideration**: When using `hyper_util::client::legacy::Client` directly, TLS must be configured via a connector (e.g., `hyper-rustls` or `hyper-tls`) rather than tonic's built-in TLS. The project already uses `tonic` with `tls-ring` feature, so `hyper-rustls` with `ring` backend is the natural choice.

## R3: Combined REST + gRPC-Web on Single Port

**Decision**: Use `WebHandler.grpcWebHandler` for gRPC-Web, then fall back to REST handler for non-gRPC requests, similar to the current `combinedHandler` pattern.

**Rationale**: The current architecture already multiplexes gRPC + REST on port 8080 using a "try gRPC first, fall back to REST on NotFound" pattern. Replacing `ServiceHandler.concatOrNotFound` with `WebHandler.grpcWebHandler` preserves this pattern while adding gRPC-Web support.

**Alternatives considered**:
- **Separate port for gRPC-Web**: Adds port management complexity; Clever Cloud only forwards one port.
- **Route-level multiplexing with `handle()`**: `handle()` swallows all requests (learned from feature 033). The fallback pattern at binding level is better.

**Updated Main.scala pattern**:
```scala
val grpcWebHandler = WebHandler.grpcWebHandler(
  enrollmentHandler, observabilityHandler, reflectionHandler
)
val restHandler = Route.toFunction(restRoute)

val combinedHandler: HttpRequest => Future[HttpResponse] = { request =>
  grpcWebHandler(request).flatMap { response =>
    if response.status == StatusCodes.NotFound then restHandler(request)
    else Future.successful(response)
  }
}
```

**Key difference from current code**: `WebHandler.grpcWebHandler` replaces `ServiceHandler.concatOrNotFound`. It handles both native gRPC (HTTP/2) AND gRPC-Web (HTTP/1.1) requests, plus CORS preflight.

## R4: Streaming Compatibility

**Decision**: Client-streaming RPCs (`StreamEvents`) will be converted to repeated unary calls. Server-streaming RPCs (`SubscribeFleetStatus`) work natively over gRPC-Web.

**Rationale**: gRPC-Web protocol supports only unary and server-streaming. The `StreamEvents` RPC is currently UNIMPLEMENTED in the control plane, so the conversion has zero migration cost. The proto definition will be updated to add a `ReportEventBatch` unary RPC as an alternative, or `ReportEvent` (already unary) will be used per-event.

**Key facts**:
- `StreamEvents` (client-streaming): UNIMPLEMENTED in HeartbeatServiceImpl
- `SubscribeFleetStatus` (server-streaming): UNIMPLEMENTED in HeartbeatServiceImpl
- `ReportEvent` (unary): UNIMPLEMENTED but proto-defined
- All currently implemented RPCs are unary (Heartbeat, EnrollNode, etc.)

**Impact**: Minimal — no streaming RPCs are implemented yet. The existing `ReportEvent` unary RPC can serve as the repeated-unary replacement for `StreamEvents`.

## R5: TLS with hyper-based gRPC-Web Client

**Decision**: Use `hyper-rustls` with `ring` crypto backend for TLS on the gRPC-Web client.

**Rationale**: The project already depends on `tonic` with `tls-ring` feature, which uses `rustls` + `ring`. Using `hyper-rustls` with `ring` keeps the crypto stack consistent. The `hyper_util::client::legacy::Client` requires an explicit TLS connector since it doesn't have tonic's built-in TLS.

**New dependencies**:
- `hyper-rustls = { version = "0.27", features = ["ring", "http1"] }`
- Or use `rustls-connector-hyper` depending on version compatibility

**CA certificate loading**: Must construct a `rustls::ClientConfig` with the control plane's CA certificate, similar to how `tonic::transport::ClientTlsConfig` currently works but using rustls APIs directly.
