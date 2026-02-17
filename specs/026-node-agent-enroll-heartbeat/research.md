# Research: Control-Plane gRPC Endpoints for Node Enrollment & Heartbeat

**Date**: 2026-02-17
**Feature**: 026-node-agent-enroll-heartbeat

## R1: Pekko gRPC Plugin and Dependencies

**Decision**: Use `pekko-grpc-sbt-plugin` 1.1.1 (matches Pekko 1.1.x stack).

**Rationale**: Version 1.1.1 targets Pekko 1.1.x, Pekko HTTP 1.1.0, and ScalaPB 0.11.17 — exact matches for our current dependency versions. The plugin bundles sbt-protoc and ScalaPB compiler plugin internally, so it replaces the standalone sbt-protoc setup.

**Alternatives considered**:
- pekko-grpc 1.2.0: Requires Pekko 1.2.x (incompatible with our 1.1.3)
- ScalaPB standalone gRPC codegen (`scalapb.gen(grpc = true)`): Generates grpc-java-style stubs instead of Pekko Streams-based APIs; less idiomatic

**Impact on build**:
- Remove `sbt-protoc` plugin and `compilerplugin` dependency from `plugins.sbt`
- Add `pekko-grpc-sbt-plugin 1.1.1` to `plugins.sbt`
- Enable `PekkoGrpcPlugin` in `build.sbt`
- Remove manual `PB.targets` / `PB.generate := Seq.empty` overrides
- Configure `pekkoGrpcGeneratedSources := Seq(PekkoGrpc.Server)` for server stubs

## R2: ScalaPB + Pekko gRPC Coexistence

**Decision**: Pekko gRPC plugin replaces sbt-protoc entirely.

**Rationale**: The pekko-grpc plugin uses sbt-protoc and ScalaPB internally. Running both side-by-side causes duplicate class generation. The plugin generates both message case classes AND gRPC service handler traits in a single pass.

**Key change**: The current `Compile / PB.generate := Seq.empty` skip (for Windows path issues) must be re-evaluated. If proto codegen fails on Windows during compile, we may need to run it once and check in the generated sources, or fix the underlying path issue.

## R3: gRPC Server Binding Strategy

**Decision**: Run gRPC on a separate port from the REST API.

**Rationale**: Separate ports provide clear operational separation between human-facing REST (port 8080) and machine-facing gRPC (port 9090). Avoids HTTP/2 negotiation complexity. Each server has independent TLS configuration (REST can stay HTTP/1.1, gRPC requires HTTP/2). Simpler firewall and monitoring setup.

**Alternatives considered**:
- Same-port multiplexing via `ServiceHandler.concatOrNotFound`: Elegant but complicates TLS configuration (gRPC needs mTLS for enrolled nodes, REST uses session cookies). Mixed protocol debugging is harder.

**Implementation**: Add `grpcHost` and `grpcPort` to `AppConfig`. Bind a second HTTP server with `enable-http2 = on` for gRPC handlers. Register both bindings with `CoordinatedShutdown`.

## R4: X.509 Certificate Generation

**Decision**: Use Bouncy Castle (`bcpkix-jdk18on` + `bcprov-jdk18on` 1.83).

**Rationale**: The JDK has no public API for generating X.509 certificates. Bouncy Castle's `JcaX509v3CertificateBuilder` is the standard JVM approach, well-documented and widely used.

**Alternatives considered**:
- JDK internal API (`sun.security.x509.*`): Not public API, module-restricted on JDK 21+
- External `keytool` subprocess: Slow, requires file I/O, hard to integrate

**Key classes**: `JcaX509v3CertificateBuilder`, `JcaContentSignerBuilder`, `JcaX509CertificateConverter`, `BasicConstraints`, `KeyUsage`, `ExtendedKeyUsage`

**CA strategy**: Self-signed root CA key pair generated once at startup (or loaded from configured path). Each enrollment generates a client certificate signed by this CA. CA certificate returned to nodes in `EnrollNodeResponse.ca_certificate`.

## R5: gRPC Testing Strategy

**Decision**: Two-layer testing — unit tests for service logic, integration tests with real gRPC server.

**Rationale**: Unit tests call the service implementation directly (no gRPC infrastructure), keeping them fast. Integration tests spin up a real gRPC server on port 0 (random) with an in-process client, testing the full proto serialization path.

**Pattern**:
- Unit tests: Extend `PostgresSpec`, call service methods directly
- Integration tests: Use two `ActorSystem`s (server + client), bind on port 0, use generated gRPC client stubs with `withTls(false)` for h2c

## R6: Database Migration Strategy

**Decision**: Create a new migration (V011) with the complete enrollment schema from ADR-0017.

**Rationale**: The base `enrollment_tokens` and `node_registrations` tables don't exist in production Flyway migrations. V007 only extends them conditionally (adds scope columns if tables already exist). The current test setup creates minimal tables in `PostgresSpec.beforeAll()` for scope service tests, but those lack the columns needed for full enrollment (secret_hash, usage_mode, resource envelope, etc.).

**Tables to create in V011**:
1. `enrollment_tokens` — full schema with `secret_hash`, `usage_mode`, `max_uses`, `usage_count`, `status`, `expires_at`, `requested_cpu_cores`, `requested_ram_mb`, `requested_disk_io_mbps`
2. `node_registrations` — full schema with `node_id`, `reserved_cpu_cores`, `reserved_ram_mb`, `reserved_disk_io_mbps`, `last_heartbeat_at`, `hostname`, `agent_version`, `enrollment_token_id`
3. `node_credentials` — new table with `certificate_serial`, `certificate_fingerprint`, `status`, `issued_at`, `grace_deadline`, `revoked_at`, `replaced_by`

**Note**: V007's conditional ALTER statements will become no-ops since V011 creates the tables with scope columns included.

## R7: Audit Trail Extensions

**Decision**: Extend `AuditAction` and `ResourceType` enums with enrollment lifecycle events.

**New AuditAction values**:
- `EnrollmentTokenRevoked`
- `NodeEnrolled`
- `NodeUnenrolled`
- `NodeDecommissioned`
- `NodeCredentialIssued`

**New ResourceType values**: None needed — existing `EnrollmentToken`, `Node` cover all cases.
