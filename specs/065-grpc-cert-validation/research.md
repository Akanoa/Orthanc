# Research: gRPC mTLS Certificate Identity Validation

## Decision 1: How to access the peer certificate in pekko-grpc handlers

**Decision**: Enable `pekko.http.parsing.ssl-session-attribute = on` in application.conf, then extract the `SslSessionInfo` attribute from the `HttpRequest` before it reaches the gRPC handler. Inject the parsed CN/OU as custom HTTP headers (`x-peer-node-id`, `x-peer-project-id`) so they are visible in the Power API `Metadata`.

**Rationale**: pekko-grpc's Power API `Metadata` only contains HTTP headers — it does not expose `HttpRequest` attributes. The `ssl-session-attribute` setting causes pekko-http to populate an `SslSessionInfo` attribute on each request, which wraps the `javax.net.ssl.SSLSession`. By intercepting the request in `GrpcRoutes.nativeHandler` before delegation to the service handler, we can extract the peer certificate and inject identity headers.

**Alternatives considered**:
- **Direct `Metadata` access**: Not possible in pekko-grpc 1.1.1. The roadmap mentions future attribute-to-metadata bridging but it doesn't exist yet.
- **`tls-session-info-header = on`**: Puts TLS info as a `Tls-Session-Info` HTTP header. Rejected because of known TLSv1.3 issues where `SSL_NULL_WITH_NULL_NULL` cipher can appear intermittently (pekko-http issue #485). The attribute approach is more reliable.
- **pekko-http routing DSL (`extractRequestContext`)**: Would work but requires restructuring the handler from function-style to Route-style. Unnecessarily invasive for this fix.

## Decision 2: Certificate DN parsing approach

**Decision**: Use `javax.security.auth.x500.X500Principal.getName(RFC2253)` to get the DN string, then parse CN and OU fields. The cert format is `CN=node-<uuid>, OU=project-<uuid>, O=orthanc`.

**Rationale**: The `X500Principal` is a JDK built-in class. RFC 2253 format produces a predictable `CN=...,OU=...,O=...` string. Alternatively, BouncyCastle's `X500Name` could be used (already a dependency), but the JDK approach has no external dependencies.

**Alternatives considered**:
- **BouncyCastle `X500Name` parser**: More robust for complex DNs with escaping, but overkill for our simple `CN=node-<uuid>` format. Would add an unnecessary dependency on BC in the grpc package.
- **Regex parsing**: Fragile for general DNs but our format is fixed. The RFC2253 parse-then-split approach is more standard.

## Decision 3: Where to inject identity validation

**Decision**: Inject identity as custom headers in `GrpcRoutes.nativeHandler` (centralized), then validate in each service implementation against self-reported fields. Services that don't need validation (e.g., enrollment) simply ignore the headers.

**Rationale**: Centralizing extraction in `GrpcRoutes` ensures every gRPC request gets the cert info without per-service boilerplate. Each service then performs its own validation because the self-reported identity field names differ (NodeReady vs HeartbeatRequest). The enrollment service (`enrollNode`) is correctly excluded — it uses token-based auth because nodes don't have certificates yet during enrollment.

**Alternatives considered**:
- **Validate in GrpcRoutes for all services**: Rejected because enrollment RPCs don't use client certs (nodes enroll to get their cert). A blanket check would break enrollment.
- **Validate in a separate interceptor class**: Would work but adds indirection. The handler wrapper in GrpcRoutes is simpler and follows the existing `GrpcSessionInterceptor` pattern.

## Decision 4: Error handling for identity mismatches

**Decision**: Return gRPC `PERMISSION_DENIED` status for identity mismatches. Log at WARN level with claimed and actual identities (but never log API keys or other secrets).

**Rationale**: `PERMISSION_DENIED` (code 7) is the correct gRPC status for "the caller does not have permission to execute the specified operation." `UNAUTHENTICATED` (code 16) would be wrong because the client IS authenticated (valid mTLS cert) — the issue is that it claims a different identity than what the cert says.

**Alternatives considered**:
- `UNAUTHENTICATED`: Semantically incorrect per gRPC spec. The node is authenticated; it's impersonating.
- `INVALID_ARGUMENT`: Too generic. This is a security violation, not a malformed request.
