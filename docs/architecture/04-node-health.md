# Node Health and Staleness Detection

This document describes how Orthanc monitors node health through heartbeats and automatically detects unresponsive nodes. It covers the heartbeat protocol between node agents and the control plane, the periodic staleness sweep that marks silent nodes, and the automatic recovery mechanism when nodes resume communication.

---

## Overview

Every enrolled node agent sends periodic heartbeats to the control plane over gRPC (mTLS). The control plane uses these heartbeats to maintain a real-time picture of which nodes are alive. When a node stops heartbeating, the control plane transitions it from ACTIVE to STALE after a configurable threshold. If the node later resumes heartbeating, it recovers to ACTIVE immediately.

```mermaid
stateDiagram-v2
    [*] --> ACTIVE : enrollNode
    ACTIVE --> STALE : sweep (no heartbeat > threshold)
    STALE --> ACTIVE : heartbeat received
    ACTIVE --> DRAINING : unenrollNode
    STALE --> DRAINING : unenrollNode
    DRAINING --> DECOMMISSIONED : heartbeat (via directive)
    DRAINING --> DECOMMISSIONED : timeout
```

---

## Heartbeat Protocol

Node agents send heartbeats at a fixed interval (default: 10 seconds) to the control plane's `ObservabilityService.Heartbeat` gRPC endpoint. Each heartbeat carries the node ID, project ID, and a timestamp. The control plane responds with an acknowledgement and optional directives (e.g., drain, unenroll).

```mermaid
sequenceDiagram
    participant NA as Node Agent (Rust)
    participant CP as Control Plane (Scala)
    participant DB as PostgreSQL

    loop Every 10 seconds
        NA->>CP: HeartbeatRequest (node_id, project_id, timestamp)
        CP->>DB: UPDATE last_heartbeat_at
        CP-->>NA: HeartbeatResponse (acknowledged, directives)
    end
```

The heartbeat path uses mTLS: the node agent presents the client certificate issued during enrollment, and the control plane verifies it against the project CA. No additional authentication is needed.

### Heartbeat Processing

When a heartbeat arrives, the control plane looks up the node registration and branches on its current status:

| Current Status | Action | Response |
|----------------|--------|----------|
| **ACTIVE** | Update `last_heartbeat_at` | `acknowledged = true`, no directives |
| **STALE** | Atomic update: status → ACTIVE + `last_heartbeat_at` | `acknowledged = true`, no directives |
| **DRAINING** | Update `last_heartbeat_at` | `acknowledged = true`, unenroll directive |
| **DECOMMISSIONED** | Reject | Error: node is decommissioned |
| **Not found** | Reject | Error: node not found |

The STALE → ACTIVE recovery is immediate (within the heartbeat round-trip) and does not wait for the next sweep cycle.

---

## Staleness Sweep

A background process periodically scans for ACTIVE nodes whose last heartbeat (or enrollment time, for nodes that never heartbeated) exceeds the staleness threshold. These nodes are transitioned to STALE in a single database operation.

### Architecture

The sweep runs as a **Pekko Cluster Singleton** -- exactly one instance across all control plane nodes. This guarantees:

- No redundant sweeps when running multiple control plane instances.
- Automatic failover: if the node hosting the singleton fails, another node takes over.
- Integration with Pekko's actor lifecycle and supervision.

```mermaid
flowchart LR
    subgraph CP1["Control Plane Node 1"]
        Sweep["StalenessSweepActor\n(Cluster Singleton)"]
    end
    subgraph CP2["Control Plane Node 2"]
        Standby["(standby)"]
    end

    Sweep -- "UPDATE ... SET status = 'STALE'\nWHERE status = 'ACTIVE'\nAND last_heartbeat < threshold" --> DB[("PostgreSQL")]
```

### Sweep Logic

The sweep executes a single SQL statement that atomically marks all qualifying nodes and returns their details for logging:

```sql
UPDATE node_registrations
SET status = 'STALE'
WHERE status = 'ACTIVE'
  AND (
    (last_heartbeat_at IS NOT NULL AND last_heartbeat_at < :threshold_time)
    OR
    (last_heartbeat_at IS NULL AND enrolled_at < :threshold_time)
  )
RETURNING id, project_id, last_heartbeat_at, enrolled_at
```

Key properties:

- **Global**: sweeps all projects in one pass (not per-project).
- **Idempotent**: only targets ACTIVE nodes; re-running is safe.
- **Selective**: DRAINING, DECOMMISSIONED, and already-STALE nodes are untouched.
- **Handles never-heartbeated nodes**: falls back to `enrolled_at` when `last_heartbeat_at` is NULL.

### Scheduling

The sweep actor uses Pekko `Behaviors.withTimers` to fire a `Tick` message at a fixed delay (default: 1 minute). An initial tick fires on startup for immediate first evaluation. The actor is supervised with `restartWithBackoff(1s, 30s, 0.2)` to recover from transient database failures.

---

## Timing

With default settings:

| Parameter | Default | Environment Variable |
|-----------|---------|---------------------|
| Heartbeat interval (node agent) | 10 seconds | — (compile-time) |
| Staleness threshold | 5 minutes | `ORTHANC_STALENESS_THRESHOLD` |
| Sweep interval | 1 minute | `ORTHANC_STALENESS_SWEEP_INTERVAL` |

**Worst-case detection time**: threshold + sweep interval = 6 minutes. A node that stops heartbeating will be marked STALE within at most 6 minutes.

**Recovery time**: immediate on next heartbeat (sub-second database operation).

The 5-minute threshold tolerates approximately 30 missed heartbeats before declaring a node stale, providing resilience against transient network issues.

---

## Observability

Each state transition produces a structured log line at DEBUG level:

- **ACTIVE → STALE**: `"Node {id} in project {projectId} transitioned ACTIVE → STALE (last heartbeat {duration} ago)"`
- **STALE → ACTIVE**: `"Node {id} in project {projectId} transitioned STALE → ACTIVE (was stale for {duration})"`
- **Sweep summary**: `"Staleness sweep completed: {count} node(s) marked STALE"` (only when count > 0)

---

## Administrative Actions on Stale Nodes

STALE nodes can be managed through the same administrative operations as ACTIVE nodes:

- **Unenroll**: transitions a STALE node to DRAINING, signaling the node agent to disconnect on its next heartbeat.
- **Decommission**: transitions a STALE node to DECOMMISSIONED.

The STALE status does not block any administrative action.

---

## Related Documents

- [System Architecture Overview](00-overview.md) -- high-level system context and component diagram.
- [Environment Variables](../configuration/environment-variables.md) -- staleness and Pekko Cluster configuration reference.
- [ADR-0006: Inter-Node Transport](../ADR/0006-inter-node-transport.md) -- gRPC transport and mTLS.
- [ADR-0017: Node Enrollment](../ADR/0017-node-enrollment.md) -- enrollment lifecycle that precedes heartbeating.
