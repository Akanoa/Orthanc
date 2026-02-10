# Contracts: Node-to-Control-Plane Communication

**Feature**: 005-node-comms
**Date**: 2026-02-10

## Overview

This feature defines the communication protocol between the control plane and node agents. Rather than introducing new gRPC services, it extends the existing `orthanc.uruk.v1` protos with `project_id` routing fields and documents the node-side routing contract.

## Contract Files

| File | Purpose |
|------|---------|
| `node_comms_ext.proto` | Backward-compatible field extensions to existing `uruk.v1` protos for project-aware routing (documentation only -- not compilable) |
| `node_routing.proto` | Node-side routing table and dispatch contract (new `orthanc.node.v1` package, compilable) |

## Extension Strategy

All extensions use **backward-compatible field additions** to existing proto messages. This follows the pattern established in `node_enrollment_ext.proto` (feature 004). Extensions are documented in `node_comms_ext.proto` and will be applied to the canonical proto files during implementation.

### Extended Services (no new RPCs)

| Service | Package | Extensions |
|---------|---------|------------|
| `TaskService` | `orthanc.uruk.v1` | `project_id` on `AssignTaskRequest` (field 17, already planned) |
| `ExecutionService` | `orthanc.uruk.v1` | `project_id` on `SpawnRequest` (field 5), `parent_project_id` on `ChildResultDelivery` (field 7) |
| `ObservabilityService` | `orthanc.uruk.v1` | `project_id` on `HeartbeatRequest` (field 8, already planned), `directive_id` on `Directive` (field 3), `target_task_id` on `Directive` (field 4), `DIRECTIVE_UNENROLL_PROJECT` enum value (4, already planned) |

### New Package

| Package | Purpose |
|---------|---------|
| `orthanc.node.v1` | Node-internal routing contract -- defines the routing table structure, dispatch behavior, and connection lifecycle |

## Out of Scope

- **Node scheduling / placement**: How the control plane selects which node to assign a task to. This is a separate feature (task scheduler).
- **Inter-node direct communication**: Nodes do not communicate directly with each other. All messages flow through the control plane.
- **AI provider communication**: How Uruks communicate with AI providers (OpenAI, Anthropic, Ollama). This is handled by the capability adapter layer (ADR-0015).
- **Text/Git channel message format**: The message schemas from ADR-0012 are carried as payloads within the existing proto messages. This feature does not redefine those schemas.
