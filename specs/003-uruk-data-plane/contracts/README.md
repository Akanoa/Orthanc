# Uruk Data-Plane Contracts

**Feature Branch**: `003-uruk-data-plane`
**Date**: 2026-02-10
**Version**: v1 (initial design)

## Overview

These Protobuf contract definitions specify the gRPC interfaces between the control plane (Scala/Pekko) and node agents (Rust/Tokio) for Uruk data-plane operations. They extend the existing transport layer (ADR-0006) with task execution, checkpointing, and observability contracts.

## Contract Files

| File | Scope | Services |
|------|-------|----------|
| `uruk_task.proto` | Task lifecycle, assignment, working memory, checkpoints | `TaskService` |
| `uruk_execution.proto` | Capability invocation, spawn requests, quotas | `ExecutionService` |
| `uruk_observability.proto` | Heartbeat, status, trace correlation | `ObservabilityService` |

## Versioning

- Package: `orthanc.uruk.v1`
- Breaking changes require a new package version (`v2`) per ADR-0003
- These contracts are the source of truth — ScalaPB generates Scala types, tonic/prost generates Rust types

## Implementation Note

These proto files are part of the design phase. When implementation begins, they will be moved to `proto/orthanc/uruk/v1/` at the repository root and compiled as part of the build.
