# Data Model: Node-to-Control-Plane Communication

**Feature**: 005-node-comms
**Date**: 2026-02-10

## Entities

*(summarized in spec.md Key Entities; full schema below)*

### Node Routing Table

The authoritative record of active Uruks on a node. Lives in node-agent memory only (not persisted to disk or database).

| Field | Type | Description | Constraints |
|-------|------|-------------|-------------|
| project_id | string (UUID) | Project that owns this Uruk | Must match an active enrollment on this node |
| task_id | string (UUID) | Task assigned to this Uruk | Unique within the node (composite with project_id) |
| signal_channel_handle | opaque handle | Reference to the Uruk's signal channel for message dispatch | Set on creation, cleared on termination. Runtime-only (not serializable -- absent from node_routing.proto). |
| fencing_token | uint64 | Current fencing token for this assignment | Updated on reassignment; validated on inbound messages |
| capability_grade | enum | EXECUTOR or ORGANIZER | Set at assignment time, immutable |
| created_at | timestamp | When this entry was added | Set once on AssignTask |

**Primary key**: (project_id, task_id)
**Lifecycle**: Entry added on `AssignTask` → removed on Uruk termination (normal, failed, or cancelled)

### Project Connection

Represents a live gRPC channel to the control plane for a specific project enrollment.

| Field | Type | Description | Constraints |
|-------|------|-------------|-------------|
| project_id | string (UUID) | Project this connection serves | One connection per active enrollment |
| node_id | string (UUID) | This node's identity | Same across all connections on this node |
| channel | opaque handle | The gRPC channel handle | Established with project mTLS certificate |
| heartbeat_stream | opaque handle | The bidirectional heartbeat stream | Opened immediately on connection |
| status | enum | CONNECTED, RECONNECTING, DRAINING, DISCONNECTED | Lifecycle state |
| connected_at | timestamp | When the connection was established | Updated on reconnection |
| last_heartbeat_sent | timestamp | Last outbound heartbeat | Used for self-monitoring |
| last_heartbeat_received | timestamp | Last inbound heartbeat response | Used for connection health detection |
| applied_directives | set of string | Directive IDs already processed | In-memory only (lost on restart -- safe because directives are inherently idempotent). Bounded at configurable limit (default 10,000). Entries cleared when connection transitions to DISCONNECTED. If capacity reached, oldest entries evicted (LRU). (FR-011) |

**Primary key**: project_id
**Lifecycle**: Created after enrollment → persists through reconnections → removed on unenrollment/revocation

### Message Envelope (conceptual)

Not a wire-format type. Describes the routing fields that the node extracts from every inbound gRPC call for dispatch.

| Field | Source | Description |
|-------|--------|-------------|
| project_id | mTLS certificate (connection-level) | Identifies which project this message belongs to |
| task_id | Proto message field | Identifies which Uruk should receive this message |
| fencing_token | Proto message field | Validated against routing table entry |
| message_type | gRPC method name | Determines dispatch behavior (assign, cancel, deliver result, etc.) |

### Signal Channel

Per-Uruk async queue for external events. Defined in ADR-0013; extended here with project-awareness. Channel capacity is implementation-defined (bounded). When full, dispatch returns `DISPATCH_RESULT_CHANNEL_FULL` (see `node_routing.proto`).

**Note**: AssignTask is NOT a signal -- it creates a new routing table entry and spawns a new Uruk. The signals below are delivered to an *already-running* Uruk via its signal channel handle.

| Signal Type | Source | Fields | Effect on Uruk | Scope |
|-------------|--------|--------|----------------|-------|
| Cancel | Control plane via dispatch pipeline or heartbeat directive | task_id, reason | Uruk enters graceful shutdown | This feature (FR-009, FR-017) |
| ChildCompleted | Control plane via dispatch pipeline | parent_task_id, child_task_id, outcome, payload | Parent Uruk processes child result | This feature (FR-012, FR-017) |
| ProviderResponse | AI provider callback | payload | Uruk resumes from waiting state | This feature (FR-017) |
| Pause | Heartbeat directive (DIRECTIVE_UPDATE_PRIORITY) | -- | Uruk suspends after current step | Defined in ADR-0013 |
| Resume | Heartbeat directive | -- | Uruk resumes from paused state | Defined in ADR-0013 |

### Directive

Commands carried in heartbeat responses. Tracked for idempotency.

| Field | Type | Description |
|-------|------|-------------|
| type | enum | DIRECTIVE_CANCEL_TASK, DIRECTIVE_DRAIN_NODE, DIRECTIVE_UPDATE_PRIORITY, DIRECTIVE_UNENROLL_PROJECT |
| target_task_id | string (optional) | For CANCEL_TASK: which task to cancel |
| reason | string | Human-readable explanation |
| directive_id | string | Unique identifier for idempotency tracking |

**Idempotency rule**: Node maintains a set of applied directive_ids per project connection. A directive is ignored if its ID is already in the set.

## State Machines

### Project Connection State Machine

```
                 EnrollNode succeeds
                        │
                        ▼
                   CONNECTED
                   │       │
    connection     │       │  DIRECTIVE_UNENROLL_PROJECT
    lost           │       │  or credential revoked
                   ▼       ▼
              RECONNECTING  DRAINING
                   │           │
    reconnect      │           │  all in-flight Uruks
    succeeds       │           │  completed/checkpointed
                   │           ▼
                   │      DISCONNECTED
                   │
                   └──► CONNECTED (on success)
                   └──► DISCONNECTED (on max retries exceeded)
```

### Routing Table Entry Lifecycle

```
    AssignTask received
           │
           ▼
    Entry CREATED ──────────► Entry REMOVED
    (project_id, task_id,       │
     uruk_handle, fencing_token) │
           │                     │
           │ Uruk terminates     │
           │ (completed/failed/  │
           │  cancelled)         │
           └─────────────────────┘
```

## Relationships

```
Node (1) ──── has many ──── Project Connections (N)
                                    │
                              authenticated by
                                    │
                           mTLS Certificate (1:1)
                                    │
Project Connection (1) ── has many ── Routing Table Entries (M)
                                           │
                                      routes to
                                           │
                                    Uruk + Signal Channel (1:1)
```

## Cross-References

| Entity | Defined In | Extended Here |
|--------|-----------|---------------|
| Uruk execution model | ADR-0013 | Signal channel extended with project-aware dispatch |
| Task state machine | ADR-0014 | Fencing token validation at node routing layer |
| Node enrollment | ADR-0017 | Connection lifecycle mirrors enrollment lifecycle |
| Agent tiers | ADR-0010 | capability_grade in routing table for organizer-only spawn validation |
| Communication channels | ADR-0012 | Text/git channels route through the same signal channel mechanism |
