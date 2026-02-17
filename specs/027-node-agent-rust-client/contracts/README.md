# Contracts: 027 — Node Agent Rust Client

## No new contracts

This feature consumes existing gRPC contracts as a **client only**.
No new proto definitions, REST endpoints, or API contracts are introduced.

## Consumed contracts

| Contract | Location | RPCs used |
|----------|----------|-----------|
| `NodeEnrollmentService` | `proto/orthanc/enrollment/v1/node_enrollment.proto` | `EnrollNode` |
| `ObservabilityService` | `proto/orthanc/uruk/v1/uruk_observability.proto` | `Heartbeat` |

Both contracts are already implemented server-side in the Scala control plane
(feature 026). The Rust agent generates client stubs from these protos via
`tonic-build` at compile time.
