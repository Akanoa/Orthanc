# Quickstart: Node-to-Control-Plane Communication

**Feature**: 005-node-comms
**ADR**: `docs/ADR/0018-node-comms.md`

## What This Feature Does

Defines how the Scala/JVM control plane and Rust node agents communicate. A single node can serve multiple projects, each with multiple Uruks (worker processes). This feature specifies:

1. **How messages flow** from the control plane to a specific Uruk on a specific node
2. **How the node routes** inbound messages to the correct Uruk using a local routing table
3. **How Uruks report back** to the control plane with correct project and task attribution
4. **How heartbeats carry directives** independently per project

## Key Concepts

### Glossary

- **Node Routing Table**: In-memory hash map on each node, keyed by (project_id, task_id), mapping to signal channel handles. The single source of truth for which Uruks are active.
- **Project Connection**: A persistent gRPC channel between the node and control plane, authenticated with a per-project mTLS certificate (from ADR-0017). One connection per enrolled project.
- **Signal Channel**: Per-Uruk async queue that receives external events (cancellations, child results, provider responses). Part of the Uruk's multiplexed execution loop (ADR-0013).
- **Directive**: Command carried in a heartbeat response. Types: cancel task, drain node, update priority, unenroll project. All directives are idempotent.
- **Message Envelope**: Conceptual model (not a wire type) for the routing fields the node extracts from every inbound message: project_id (from mTLS cert), task_id (from proto field), fencing_token (from proto field).
- **Dual-Path Delivery**: Directives are delivered via primary RPC (immediate) and heartbeat fallback (reliable). Both paths are idempotent.

### Message Flow (simplified — see ADR-0018 for full 6-step pipeline)

```
Control Plane (Scala/Pekko)
       │
       │  Per-project gRPC channel (mTLS)
       │
       ▼
  Node Agent (Rust)
       │
       ├─ 1. Authenticate: extract project_id from TLS cert
       ├─ 2. Route: lookup (project_id, task_id) in routing table
       ├─ 3. Validate: check fencing_token matches
       └─ 4. Dispatch: send to Uruk's signal channel
              │
              ├──► Uruk-A (Project X, Task 1)
              ├──► Uruk-B (Project X, Task 2)
              ├──► Uruk-C (Project Y, Task 3)
              └──► Uruk-D (Project Y, Task 4)
```

### Connection Lifecycle

```
EnrollNode succeeds → CONNECTED → (connection lost) → RECONNECTING → CONNECTED
                          │
                  DIRECTIVE_UNENROLL_PROJECT
                          │
                          ▼
                      DRAINING → (all Uruks done) → DISCONNECTED
```

## Requirements Summary

**Requirements**: 18 functional requirements (FR-001 through FR-018)

| Category | Count | Key Requirements |
|----------|-------|------------------|
| Authentication & Isolation | 4 | FR-001, FR-003, FR-013, FR-016 |
| Routing & Dispatch | 5 | FR-002, FR-004, FR-005, FR-008, FR-014 |
| Outbound Attribution | 2 | FR-006, FR-007 |
| Signal Delivery | 3 | FR-009, FR-012, FR-017 |
| Heartbeat & Directives | 2 | FR-010, FR-011 |
| Lifecycle | 2 | FR-015, FR-018 |

## Contracts Overview

| File | Purpose | Package |
|------|---------|---------|
| `node_comms_ext.proto` | Backward-compatible field extensions to `uruk.v1` protos | Documentation only (not compilable) |
| `node_routing.proto` | Node-internal routing table and dispatch contract | `orthanc.node.v1` |

### Proto Extensions (applied to existing `uruk.v1` messages)

| Message | Field | Number | Purpose |
|---------|-------|--------|---------|
| `AssignTaskRequest` | `project_id` | 17 | Node routing key |
| `SpawnRequest` | `project_id` | 5 | Quota validation context |
| `ChildResultDelivery` | `parent_project_id` | 7 | Cross-node result routing |
| `HeartbeatRequest` | `project_id` | 8 | Per-project heartbeat identity |
| `ResourceUsage` | `project_id` | 8 | Per-project resource attribution |
| `Directive` | `directive_id` | 3 | Idempotency tracking |
| `Directive` | `target_task_id` | 4 | Task-specific directive targeting |
| `DirectiveType` | `DIRECTIVE_UNENROLL_PROJECT` | 4 | Per-project drain |

## Dependencies

| Dependency | ADR | Status |
|-----------|-----|--------|
| Uruk execution model (signal channels, semaphore) | ADR-0013 | Accepted |
| Task state machine (fencing tokens, checkpoints) | ADR-0014 | Accepted |
| Capability model (executor/organizer grades) | ADR-0015 | Accepted |
| Task tree quotas (spawn validation) | ADR-0016 | Accepted |
| Node enrollment (mTLS certificates, per-project) | ADR-0017 | Accepted |
| Agent tiers (executor vs organizer) | ADR-0010 | Accepted |
| Communication channels (text/git) | ADR-0012 | Accepted |

## Success Criteria

| ID | Criterion | Metric |
|----|-----------|--------|
| SC-001 | Task assignment delivery latency | <1s under normal load |
| SC-002 | No head-of-line blocking | <500ms inter-Uruk routing delay |
| SC-003 | Heartbeat isolation | Zero cross-project impact |
| SC-004 | Credential mismatch rejection | 100% before routing layer |
| SC-005 | Stale fencing token rejection | 100% at validation layer |
| SC-006 | Outbound message attribution | 100% correct project/task |
| SC-007 | Cross-node child result delivery | <2s from completion |
| SC-008 | Drain directive effectiveness | No new tasks within 1 heartbeat cycle |

## Success Criteria Traceability

| SC | ADR-0018 Section | Evidence |
|----|-------------------|----------|
| SC-001 | Section 1: Inbound Message Dispatch Pipeline | O(1) routing table lookup, bounded signal channel dispatch |
| SC-002 | Section 11: Concurrent Dispatch Guarantees | Per-Uruk signal channels, no shared queue |
| SC-003 | Section 8: Per-Project Heartbeat Multiplexing | Independent streams per project connection |
| SC-004 | Section 1: Inbound Message Dispatch Pipeline (Step 1) | mTLS project_id extraction and validation before routing |
| SC-005 | Section 1: Inbound Message Dispatch Pipeline (Step 4) | Fencing token comparison against routing table entry |
| SC-006 | Section 5: Outbound Message Attribution | Node injects project_id from connection context |
| SC-007 | Section 7: Child Result Delivery Routing | Cross-node flow via parent_project_id and parent_task_id |
| SC-008 | Section 10: Per-Project Graceful Draining | DIRECTIVE_UNENROLL_PROJECT stops new task acceptance |
