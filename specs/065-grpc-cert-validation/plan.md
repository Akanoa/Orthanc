# Implementation Plan: gRPC mTLS Certificate Identity Validation

**Branch**: `065-grpc-cert-validation` | **Date**: 2026-02-25 | **Spec**: [spec.md](./spec.md)
**Input**: Feature specification from `/specs/065-grpc-cert-validation/spec.md`

## Summary

Fix a HIGH-severity authentication bypass where gRPC services trust self-reported node identity instead of validating the mTLS peer certificate. The approach: enable pekko-http's `ssl-session-attribute` to expose the client certificate on each request, create a shared utility to extract CN/OU from the cert, inject peer identity as custom headers before requests reach gRPC handlers, and validate identity in ChatExecutionServiceImpl and HeartbeatServiceImpl.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane only — no Rust changes)
**Primary Dependencies**: Pekko HTTP 1.1.0 (SSL session attribute), pekko-grpc 1.1.1 (Power API with Metadata), BouncyCastle 1.83 (existing — X.509 cert parsing)
**Storage**: N/A (no database changes — purely in-memory identity validation)
**Testing**: sbt test (ScalaTest), existing PostgresSpec base for integration tests
**Target Platform**: Linux server (JVM 21)
**Project Type**: Single project (control plane backend only)
**Performance Goals**: Identity extraction adds <1ms per request (certificate is already in memory from TLS handshake)
**Constraints**: Zero false rejections for legitimate nodes; no changes to node agent code
**Scale/Scope**: 3 modified files, 1 new utility file, 1 config change, ~2 new test files

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained security fix. Compiles and passes all tests independently. No future work required. |
| II. Contract-First Design | PASS | No new contracts or boundary changes. The gRPC proto is unchanged — this adds server-side validation of existing identity fields. No new REST endpoints (OpenAPI rule N/A). |
| III. Security by Default | PASS | This feature directly implements security-by-default: binding node identity to the cryptographic certificate rather than trusting self-reported fields. |
| IV. Technology Agnosticism | PASS | Uses standard X.509 certificate parsing (javax.security, JDK built-in). No new vendor-specific dependencies. |
| V. Distributed Resilience | PASS | Legitimate nodes are unaffected. Malicious nodes are rejected. No impact on node failure/recovery. |
| VI. Formal Verification | EXEMPT | De minimis: this is a validation check on existing fields, not a protocol state transition change. No new distributed protocol logic. |

No violations. Complexity tracking table not needed.

## Project Structure

### Documentation (this feature)

```text
specs/065-grpc-cert-validation/
├── plan.md              # This file
├── research.md          # Phase 0: SSL session attribute research
├── data-model.md        # Phase 1: PeerIdentity entity
├── quickstart.md        # Phase 1: Test scenario
└── tasks.md             # Phase 2: Implementation tasks (via /speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── src/main/resources/
│   └── application.conf                              # MODIFY: enable ssl-session-attribute
├── src/main/scala/com/orthanc/controlplane/
│   ├── grpc/
│   │   ├── PeerCertificateExtractor.scala            # NEW: shared cert identity extraction utility
│   │   ├── GrpcRoutes.scala                          # MODIFY: wrap handler with cert extraction
│   │   ├── ChatExecutionServiceImpl.scala            # MODIFY: validate peer identity on NodeReady
│   │   └── HeartbeatServiceImpl.scala                # MODIFY: validate peer identity on heartbeat
│   └── service/
│       └── (no changes)
└── src/test/scala/com/orthanc/controlplane/
    └── grpc/
        ├── PeerCertificateExtractorSpec.scala         # NEW: unit tests for DN parsing
        ├── ChatExecutionServiceSpec.scala             # MODIFY: add identity mismatch tests
        └── HeartbeatServiceSpec.scala                 # MODIFY: add identity mismatch tests
```

**Structure Decision**: All changes are in the existing control-plane project. One new file (`PeerCertificateExtractor.scala`) in the existing `grpc` package. No new packages or modules.
