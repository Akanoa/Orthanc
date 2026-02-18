# Implementation Plan: gRPC-Web Transport

**Branch**: `034-grpc-web-transport` | **Date**: 2026-02-18 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/034-grpc-web-transport/spec.md`

## Summary

Enable gRPC-Web transport so gRPC calls between the Rust node agent and Scala control plane work through HTTP/1.1 reverse proxies (e.g., Clever Cloud). The control plane replaces `ServiceHandler.concatOrNotFound` with `WebHandler.grpcWebHandler` to accept both native gRPC (HTTP/2) and gRPC-Web (HTTP/1.1) requests. The Rust node agent replaces `tonic::transport::Channel` with a `hyper_util` HTTP/1.1 client wrapped in `tonic-web`'s `GrpcWebClientLayer`.

## Technical Context

**Language/Version**: Scala 3.3.4 / JVM 21 (control plane) + Rust 1.85+ / edition 2021 (node agent)
**Primary Dependencies**:
- Control plane: pekko-grpc 1.1.1, pekko-http 1.1.0, pekko-http-cors (already present), Tapir 1.11.11
- Node agent: tonic 0.14, prost 0.14, tonic-web 0.14 (NEW), hyper-util 0.1, tower 0.5 (NEW), hyper-rustls (NEW)
**Storage**: N/A (transport-layer change, no database modifications)
**Testing**: sbt test (Scala), cargo test (Rust), Playwright e2e tests
**Target Platform**: Linux server (Clever Cloud deployment), Windows dev (local)
**Project Type**: Hybrid — Scala control plane + Rust node agent
**Performance Goals**: Enrollment < 5s through proxy, server-streaming < 1s additional latency
**Constraints**: Must work through HTTP/1.1-only reverse proxies; single port (8080) for REST + gRPC-Web
**Scale/Scope**: 2 components modified (Main.scala handler, node-agent connection module)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### I. Incremental Complexity
- **PASS**: Feature is self-contained — replaces transport handler on control plane and connection builder on node agent. No dependency on unimplemented features. MVP: enrollment works through HTTP/1.1 proxy.

### II. Contract-First Design
- **PASS**: No new proto services or RPCs. Existing contracts are preserved. The gRPC-Web wire format is a protocol-level concern, not a contract change. Contract tests defined in `contracts/grpc-web-transport.md` verify gRPC-Web behavior.
- **OpenAPI**: No REST endpoint changes. Existing OpenAPI documentation remains valid.

### III. Security by Default
- **PASS**: Session token authentication (`session-token` header) works identically over gRPC-Web — metadata becomes HTTP headers. mTLS for heartbeat requires TLS configuration via `hyper-rustls` (replacing tonic's built-in TLS). CORS is configured with sensible defaults.
- **Security consideration**: CORS `allowed-origins` defaults to `*`. Acceptable because the primary gRPC-Web client is the Rust node agent (not a browser). Can be tightened when browser clients are added.

### IV. Technology Agnosticism
- **PASS**: gRPC-Web is a standard protocol (grpc/grpc-web spec). Both pekko-grpc and tonic-web implement the same spec. No vendor-specific code.

### V. Distributed Resilience
- **PASS**: Transport change does not affect resilience. Reconnection, exponential backoff, and credential cleanup logic in the node agent remain unchanged — they operate above the transport layer.

### VI. Formal Verification
- **PASS (de minimis)**: This change does not alter protocol state transitions or algorithm invariants. It modifies only the wire encoding layer. Existing heartbeat/enrollment logic is unchanged.

### Post-Design Re-check
- All gates remain PASS after Phase 1 design. No new violations introduced.

## Project Structure

### Documentation (this feature)

```text
specs/034-grpc-web-transport/
├── plan.md                          # This file
├── research.md                      # Phase 0: technology research
├── data-model.md                    # Phase 1: entity documentation (minimal — transport only)
├── quickstart.md                    # Phase 1: integration scenarios
├── contracts/
│   └── grpc-web-transport.md        # Phase 1: wire protocol contract
├── checklists/
│   └── requirements.md              # Spec quality checklist
└── tasks.md                         # Phase 2 output (via /speckit.tasks)
```

### Source Code (files to modify)

```text
control-plane/
├── build.sbt                                    # Verify pekko-http-cors dependency
└── src/main/scala/com/orthanc/controlplane/
    ├── Main.scala                               # Update log message (handler unchanged)
    └── grpc/GrpcRoutes.scala                    # Replace ServiceHandler with WebHandler

node-agent/
├── Cargo.toml                                   # Add tonic-web, tower, hyper-rustls
└── src/
    ├── connection.rs                            # Replace Channel with hyper + GrpcWebClientLayer
    ├── enrollment.rs                            # Update to use new connection builder
    └── heartbeat.rs                             # Update to use new connection builder
```

**Structure Decision**: Existing hybrid project structure (Scala control plane + Rust node agent). No new directories or modules needed. Changes are limited to the transport/connection layer in both components.

## Key Technical Decisions

### 1. Control Plane: WebHandler replaces ServiceHandler

**Current** (`Main.scala`):
```scala
val grpcHandler = GrpcRoutes.handler(enrollmentGrpcImpl, heartbeatGrpcImpl)
// Uses ServiceHandler.concatOrNotFound internally
```

**New**:
```scala
import org.apache.pekko.grpc.scaladsl.WebHandler

val grpcWebHandler = WebHandler.grpcWebHandler(
  NodeEnrollmentServicePowerApiHandler.partial(enrollmentGrpcImpl),
  ObservabilityServicePowerApiHandler.partial(heartbeatGrpcImpl),
  ServerReflection.partial(List(NodeEnrollmentService, ObservabilityService))
)
```

**Impact on GrpcRoutes.scala**: The `handler` method currently wraps services in `ServiceHandler.concatOrNotFound`. Update it to use `WebHandler.grpcWebHandler` internally instead. The method signature (`HttpRequest => Future[HttpResponse]`) remains the same, so `Main.scala` needs no changes beyond the log message.

### 2. Node Agent: hyper + GrpcWebClientLayer replaces Channel

**Current** (`connection.rs`):
```rust
let channel = Channel::from_shared(url)?
    .tls_config(tls)?
    .connect_timeout(Duration::from_secs(10))
    .connect()
    .await?;
```

**New**:
```rust
use tonic_web::GrpcWebClientLayer;
use hyper_util::client::legacy::Client;
use hyper_util::rt::TokioExecutor;

let https_connector = /* hyper-rustls connector with CA cert */;
let client = Client::builder(TokioExecutor::new())
    .build(https_connector);
let svc = tower::ServiceBuilder::new()
    .layer(GrpcWebClientLayer::new())
    .service(client);
```

**TLS**: `hyper-rustls` with `ring` backend replaces tonic's built-in `tls-ring`. CA certificate loading uses `rustls::ClientConfig` directly.

### 3. Fallback Pattern (REST + gRPC-Web on single port)

The existing fallback pattern is preserved:
```scala
val combinedHandler: HttpRequest => Future[HttpResponse] = { request =>
  grpcWebHandler(request).flatMap { response =>
    if response.status == StatusCodes.NotFound then restHandler(request)
    else Future.successful(response)
  }
}
```

`WebHandler.grpcWebHandler` returns 404 for non-gRPC paths, which triggers the REST fallback. Both native gRPC (HTTP/2) and gRPC-Web (HTTP/1.1) are handled by the same `WebHandler`.

## Complexity Tracking

No constitution violations. No complexity justifications needed.
