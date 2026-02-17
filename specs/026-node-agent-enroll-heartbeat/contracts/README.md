# Contracts: Node Enrollment & Heartbeat gRPC

This feature implements gRPC handlers for **existing** proto contracts. No new proto files are created.

## Proto Contracts (already defined)

### `proto/orthanc/enrollment/v1/node_enrollment.proto`

**Service**: `NodeEnrollmentService` (8 RPCs defined, 6 implemented in this feature)

| RPC | Implemented | Notes |
|-----|-------------|-------|
| `CreateEnrollmentToken` | Yes | Returns raw secret (shown once), stores SHA-256 hash |
| `ListEnrollmentTokens` | Yes | Returns token metadata, never the secret |
| `RevokeEnrollmentToken` | Yes | Immediate status transition to REVOKED |
| `EnrollNode` | Yes | Atomic: validate token + insert registration + issue X.509 cert |
| `UnenrollNode` | Yes | Transitions registration to DRAINING |
| `ListEnrolledNodes` | Yes | Returns node metadata with status and resources |
| `RotateCredential` | No (deferred) | Future feature: credential rotation |
| `RevokeCredential` | No (deferred) | Future feature: forcible credential revocation |

### `proto/orthanc/uruk/v1/uruk_observability.proto`

**Service**: `ObservabilityService` (6 RPCs defined, 1 implemented in this feature)

| RPC | Implemented | Notes |
|-----|-------------|-------|
| `Heartbeat` | Yes | Updates `last_heartbeat_at`, returns directives for DRAINING nodes |
| `ReportEvent` | No (deferred) | Future feature: Uruk lifecycle events |
| `StreamEvents` | No (deferred) | Future feature: event streaming |
| `GetNodeStatus` | No (deferred) | Future feature: node status query |
| `GetFleetStatus` | No (deferred) | Future feature: fleet status |
| `SubscribeFleetStatus` | No (deferred) | Future feature: real-time fleet updates |

## Contract Versioning

Both proto files are in `v1` packages. No breaking changes are made. The implementation handles a subset of the defined RPCs; unimplemented RPCs return `UNIMPLEMENTED` status per gRPC convention.

## Authentication Model

| RPC | Auth Mechanism | Notes |
|-----|---------------|-------|
| `CreateEnrollmentToken` | Session token (metadata) | Project owner, authenticated via passkey session |
| `ListEnrollmentTokens` | Session token (metadata) | Project owner |
| `RevokeEnrollmentToken` | Session token (metadata) | Project owner |
| `EnrollNode` | Enrollment token (in request body) | Unauthenticated connection, token is the credential |
| `UnenrollNode` | Session token (metadata) | Project owner |
| `ListEnrolledNodes` | Session token (metadata) | Project owner |
| `Heartbeat` | mTLS client certificate | Node agent, post-enrollment |
