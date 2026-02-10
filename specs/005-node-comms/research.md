# Research: Node-to-Control-Plane Communication

**Feature**: 005-node-comms
**Date**: 2026-02-10

## R1: Connection Model — Per-Project vs Multiplexed

### Question
Should each project on a node use a separate gRPC connection (authenticated with its own mTLS certificate), or should a single connection multiplex traffic for all projects?

### Decision
**Per-project gRPC connections**. Each project enrollment establishes its own gRPC channel authenticated with the project-specific mTLS client certificate.

### Rationale
- **mTLS certificate binding**: ADR-0017 issues per-project X.509 client certificates. TLS operates at the connection level -- a single connection can only present one client certificate. Multiplexing projects over one connection would require a different authentication mechanism.
- **Isolation**: A compromised or revoked project credential kills only that project's connection. Other projects on the same node continue unaffected.
- **Heartbeat independence**: Per-project heartbeat streams (FR-010) naturally map to per-project connections. A heartbeat timeout on one connection does not affect others.
- **Simplicity**: The control plane identifies the project from the TLS peer certificate on each connection. No project_id in the message envelope needed for authentication (only for routing within the node).

### Alternatives Considered
1. **Single multiplexed connection with metadata-based project selection**: Would require a node-level certificate (not project-scoped) and project_id in gRPC metadata. Breaks the mTLS isolation model from ADR-0017. Rejected.
2. **HTTP/2 connection pooling per project**: Technically possible but overcomplicates the transport layer for marginal throughput gains. Rejected -- single connection per project is sufficient for expected message volumes.

---

## R2: Node-Side Routing Architecture

### Question
How should the node route inbound messages from the control plane to the correct Uruk?

### Decision
**Hash-map routing table with per-Uruk signal channels**. The node maintains a concurrent hash map keyed by `(project_id, task_id)` mapping to Uruk signal channel handles. Inbound messages are dispatched by:
1. Extracting `project_id` from the connection's mTLS certificate (authentication)
2. Extracting `task_id` from the message envelope (routing)
3. Looking up `(project_id, task_id)` in the routing table
4. Sending the message to the Uruk's signal channel

### Rationale
- **O(1) dispatch**: Hash map lookup is constant-time regardless of the number of active Uruks.
- **No head-of-line blocking**: Each Uruk has its own signal channel (as defined in ADR-0013). Sending to one channel does not block sending to another.
- **Lifecycle management**: Entries are added atomically when `AssignTask` creates a new Uruk and removed when the Uruk terminates. The routing table IS the authoritative record of active Uruks.
- **Project isolation**: The composite key `(project_id, task_id)` means even if task_ids collide across projects (unlikely with UUIDs but possible in theory), the project_id prefix prevents cross-project routing.

### Alternatives Considered
1. **Actor-based routing (one actor per Uruk)**: Natural fit for Pekko on the control plane side, but unnecessary complexity for the Rust node agent. The signal channel pattern from ADR-0013 already provides mailbox semantics. Rejected.
2. **Per-project routing tables**: Separate hash maps per project. Marginal isolation benefit at the cost of more complex lifecycle management. The composite key achieves the same isolation. Rejected.
3. **Linear scan of active Uruks**: Simple but O(n) per message. Unacceptable for nodes with 8+ concurrent Uruks under burst load. Rejected.

---

## R3: Project ID Propagation Strategy

### Question
How should project_id be added to existing proto messages that currently lack it?

### Decision
**Backward-compatible field extensions to existing protos**, matching the approach already documented in `node_enrollment_ext.proto`. Specific extensions:

| Proto File | Message | Field | Number | Notes |
|---|---|---|---|---|
| `uruk_task.proto` | `AssignTaskRequest` | `project_id` | 17 | Already planned in ext.proto |
| `uruk_execution.proto` | `SpawnRequest` | `project_id` | 5 | New -- organizer spawn must carry project context |
| `uruk_execution.proto` | `ChildResultDelivery` | `parent_project_id` | 7 | New -- cross-node result routing needs project |
| `uruk_observability.proto` | `HeartbeatRequest` | `project_id` | 8 | Already planned in ext.proto |
| `uruk_observability.proto` | `ResourceUsage` | `project_id` | 8 | Already planned in ext.proto |

### Rationale
- **Backward compatibility**: Adding new fields with unused field numbers preserves wire compatibility with older clients/servers.
- **Extension pattern already established**: `node_enrollment_ext.proto` documents this exact approach. Consistency with prior decisions.
- **Minimal contract churn**: No new services or RPCs needed. The existing service topology covers all communication patterns.

### Alternatives Considered
1. **New versioned service package (`uruk.v2`)**: Full version bump. Maximally clean but forces migration of all existing proto consumers. Overkill for adding a single field per message. Rejected.
2. **gRPC metadata instead of proto fields**: Project ID in call metadata rather than message body. Works for request routing but loses type safety and isn't captured in proto contracts. Rejected.

---

## R4: Directive Delivery Semantics

### Question
How should the control plane deliver directives (cancel task, drain project, unenroll) to nodes?

### Decision
**Dual-path delivery: primary RPC + heartbeat fallback**. Directives are delivered via two complementary paths:

1. **Primary**: Direct RPC call (e.g., `CancelTask`, `RevokeAssignment`) for immediate delivery.
2. **Fallback**: Heartbeat response `Directive[]` for cases where the direct RPC fails (network issue, node temporarily unreachable).

Directives MUST be idempotent (FR-011). The node tracks which directives have been applied and ignores duplicates.

### Rationale
- **Low latency**: Direct RPCs deliver directives immediately without waiting for the next heartbeat cycle.
- **Reliability**: If the direct RPC fails, the heartbeat fallback ensures the directive is eventually delivered. The heartbeat is a persistent bidirectional stream, making it resilient to transient connectivity issues.
- **Idempotency simplifies recovery**: Both paths may deliver the same directive. Since directives are idempotent, duplicate delivery is harmless and simplifies the recovery logic.

### Alternatives Considered
1. **Heartbeat-only delivery**: All directives carried in heartbeat responses. Simpler but introduces latency equal to the heartbeat interval (potentially seconds). Unacceptable for cancellation. Rejected.
2. **Separate directive stream**: A dedicated bidirectional stream just for directives. Adds another connection per project with marginal benefit over using the existing heartbeat stream as fallback. Rejected.

---

## R5: Message Envelope Design

### Question
Should there be an explicit "Message Envelope" wrapper type in the proto contracts, or should routing fields be carried directly on each message type?

### Decision
**No explicit envelope proto type**. Routing fields (`project_id`, `task_id`, `fencing_token`) are carried directly on each message as they already are. The "Message Envelope" described in the spec is a conceptual model for the node's routing logic, not a wire-format wrapper.

### Rationale
- **Proto messages already carry routing fields**: `AssignTaskRequest` has `task_id` (field 1), `fencing_token` (field 3), and the planned `project_id` (field 17). Adding a wrapper would duplicate these fields.
- **gRPC semantics**: Each RPC has its own request/response type. Wrapping them in an envelope would break the natural gRPC service contract model.
- **Authentication is transport-level**: `project_id` for authentication comes from the mTLS certificate, not the message body. The message-level `project_id` is for routing and audit only.

### Alternatives Considered
1. **Explicit `MessageEnvelope` wrapper containing `oneof` payloads**: Type-safe but requires unwrapping at every handler. Also prevents gRPC from enforcing per-RPC typing. Rejected.
2. **gRPC interceptor extracting common fields**: Works for the control plane (Pekko gRPC supports interceptors) but adds complexity on the Rust side for marginal benefit. The direct-field approach is simpler and already established. Rejected.

---

## R6: Node-to-Control-Plane Connection Lifecycle

### Question
When does the node establish and tear down gRPC connections to the control plane for each project?

### Decision
**Connection established at enrollment, torn down at unenrollment or credential revocation**. The lifecycle mirrors the enrollment registration lifecycle from ADR-0017:

1. **Establish**: After `EnrollNode` RPC succeeds and the node receives its mTLS certificate, the node opens a gRPC channel to the control plane using that certificate.
2. **Heartbeat stream**: Opened immediately on the new channel. This is the first message on the connection.
3. **Steady state**: The connection persists as long as the enrollment is ACTIVE. All RPCs for this project use this channel.
4. **Reconnection**: On transient connection loss, the node reconnects using the same certificate. The heartbeat stream is re-established.
5. **Teardown**: On `DIRECTIVE_UNENROLL_PROJECT`, credential revocation, or explicit `UnenrollNode`, the node drains in-flight Uruks for this project, then closes the channel.

### Rationale
- **Long-lived connections**: gRPC/HTTP2 is designed for persistent connections. Establishing a new connection per RPC would add TLS handshake overhead (~50-100ms each).
- **Enrollment = connection**: The mTLS certificate defines the connection identity. The connection lifecycle naturally matches the enrollment lifecycle.
- **Heartbeat as keepalive**: The heartbeat stream serves double duty as application-level liveness detection and transport-level keepalive.

### Alternatives Considered
1. **On-demand connections**: Connect only when the control plane needs to send a message. Requires the control plane to initiate connections TO nodes (complicates firewall/NAT traversal). Rejected.
2. **Connection pool with multiple channels per project**: Useful for high-throughput scenarios but premature optimization for the expected message volumes. Can be added later if needed. Rejected.
