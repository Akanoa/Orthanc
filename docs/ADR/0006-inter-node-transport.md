# 0006: Inter-Node Transport -- Pekko gRPC + Pekko Cluster Remoting

**Status**: Accepted
**Date**: 2026-02-09

## Context

Orthanc requires two levels of inter-node communication:

1. **Control plane internal**: Communication between control plane
   nodes in the Pekko Cluster (node membership, shard coordination,
   heartbeat, actor messaging).

2. **Control plane to node agents**: Communication between the Scala
   control plane and Rust node agents (registration, task assignment,
   status reporting, health checks).

Candidates evaluated:
- **Pekko Cluster Remoting + Pekko gRPC**: Native cluster transport +
  gRPC for cross-language communication
- **NATS**: No mature Scala-native client; unnecessary overhead when
  Pekko Cluster already handles internal messaging
- **Raw HTTP**: Loses contract-first benefits
- **Kafka**: Overkill for orchestration RPC; adds operational burden

## Decision

- **Internal (control plane cluster)**: Pekko Cluster Remoting with
  TLS. Handles node-to-node actor messaging, shard rebalancing,
  heartbeat, and failure detection natively.

- **External (control plane to Rust agents)**: Pekko gRPC via ScalaPB
  on the control plane side, tonic/prost on the Rust side. Uses the
  shared `.proto` contracts defined in ADR-0003.

## Consequences

**What becomes easier:**
- Pekko Cluster handles failure detection, heartbeat, and node
  membership automatically -- no custom implementation needed
- gRPC provides typed, versioned contracts for cross-language
  communication
- TLS is built into Pekko Remoting -- encrypted by default
- Protobuf schemas enforce contract versioning (Principle II)

**What becomes harder:**
- Pekko Cluster networking has its own learning curve
- Debugging distributed actor messages requires Pekko-specific tooling
- Two transport mechanisms (Pekko Remoting + gRPC) add conceptual
  complexity

**Constitution compliance:**
- Principle II: Protobuf schemas are versioned contracts
- Principle III: TLS built into Pekko Remoting; gRPC supports mTLS
- Principle V: Pekko Cluster handles failure detection and recovery
