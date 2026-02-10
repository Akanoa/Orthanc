# 0017: Node Enrollment and Project Identity

**Status**: Accepted
**Date**: 2026-02-10

## Context

ADRs 0001 through 0016 establish the Orthanc architecture: a
Scala/Pekko Cluster control plane
([ADR-0001](0001-hybrid-architecture.md)) coordinating Rust node
agents ([ADR-0002](0002-primary-languages.md)), with Uruk execution
([ADR-0013](0013-uruk-execution-model.md)), task state management
([ADR-0014](0014-task-state-and-working-memory.md)), capability
model ([ADR-0015](0015-capability-model.md)), and task tree quotas
([ADR-0016](0016-task-tree-and-quotas.md)). What is missing is the
**node enrollment model**: how data-plane instances securely join
the orchestrator and how work is scoped to organizational units.

Currently, nodes are assumed to be pre-configured members of the
cluster. There is no mechanism for:
- **Dynamic node registration**: Nodes joining at runtime without
  manual cluster configuration.
- **Project isolation**: Scoping which tasks a node can receive
  based on organizational ownership.
- **Resource partitioning**: Allocating a node's physical capacity
  across multiple organizational units.
- **Credential lifecycle**: Issuing, rotating, and revoking
  per-node authentication credentials.

This ADR fills that gap by introducing the **Project** entity as a
first-class organizational unit, and defining a **token-based
enrollment protocol** modeled after GitLab CI runner registration.
The protocol satisfies Constitution Principle III (Security by
Default) through short-lived enrollment tokens and per-project
mTLS credentials, and Principle V (Distributed Resilience) through
heartbeat-based automatic decommissioning.

## Decision

### 1. Project Entity

A **Project** is the organizational unit that owns nodes, enrollment
tokens, task trees, and quotas. It represents a "virtual company"
in Orthanc's domain model.

#### Minimal Definition

| Field                | Type      | Constraints                                      |
|----------------------|-----------|--------------------------------------------------|
| `id`                 | UUID      | PK                                               |
| `name`               | string    | unique per tenant                                |
| `tenant_id`          | UUID      | FK -> Tenant (control-plane internal)            |
| `owner_id`           | UUID      | FK -> User (passkey-authenticated, ADR-0007)     |
| `max_enrolled_nodes` | uint32    | configurable cap per FR-019                      |
| `created_at`         | timestamp |                                                  |
| `updated_at`         | timestamp |                                                  |

The Project is deliberately minimal. Team membership, RBAC, and
billing are deferred to future features per Constitution Principle I
(Incremental Complexity). A single owner (the creator) is
sufficient for enrollment authorization checks (FR-017: reject if
the requesting user does not own the project).

**Tenant transparency**: Nodes are never aware of `tenant_id`. They
receive only `project_id` in their enrollment credential and task
assignments. The control plane maps projects to tenants internally,
enabling future multi-tenancy features without node-side changes.

#### Per-Tenant Enrollment Caps

System administrators configure per-tenant limits via a
`TenantConfig` record:

| Field                    | Type   | Default                            |
|--------------------------|--------|------------------------------------|
| `max_nodes_per_project`  | uint32 | unlimited (very high sentinel)     |
| `max_projects_per_node`  | uint32 | unlimited (very high sentinel)     |

These caps are enforced at enrollment time (FR-019). No hard
architectural ceiling exists — the control plane and PostgreSQL
database scale horizontally.

### 2. Enrollment Token Model

Enrollment tokens are the **bootstrap mechanism** for node
registration. A project owner generates a token; a node operator
uses it to join the project. The token is a short-lived,
project-scoped bearer secret — not a long-lived credential.

#### Token Format and Storage

Tokens are **opaque random secrets**: 256-bit cryptographically
random values, base64url-encoded. The raw token is shown **once**
at creation and never stored in the database — only a SHA-256 hash
is persisted. Validation is a database lookup against the hash,
not self-validation (no JWT).

This design provides:
- **Immediate revocation**: Revoking a token is a database `UPDATE`.
  No revocation list, no expiration wait. Satisfies FR-004 and
  SC-007 (rejected within 1 second of revocation).
- **Atomic consumption**: Single-use tokens are consumed via
  `UPDATE ... WHERE status = 'active' AND usage_count < max_uses`.
  The database serializes concurrent attempts (SC-005).
- **No signing key management**: No key rotation, no JWT parsing
  vulnerabilities. The token is a lookup key, nothing more.
- **Resource envelope in DB**: The desired resource envelope is
  stored in the token's database row, not encoded in the token
  string. The project owner can adjust requirements after creation
  (before use) without reissuing.

#### Token Lifecycle

| Field                    | Type      | Description                                    |
|--------------------------|-----------|------------------------------------------------|
| `id`                     | UUID      | PK                                             |
| `project_id`             | UUID      | FK -> Project                                  |
| `token_hash`             | bytes     | SHA-256 of the opaque token secret             |
| `usage_mode`             | enum      | SINGLE_USE or MULTI_USE                        |
| `max_uses`               | uint32    | meaningful only for MULTI_USE                  |
| `usage_count`            | uint32    | atomically incremented on each enrollment      |
| `status`                 | enum      | ACTIVE, EXPIRED, REVOKED, EXHAUSTED            |
| `requested_cpu_cores`    | uint32    | resource envelope: CPU cores requested         |
| `requested_ram_mb`       | uint64    | resource envelope: RAM in MB requested         |
| `requested_disk_io_mbps` | uint32    | resource envelope: disk I/O in MB/s requested  |
| `expires_at`             | timestamp | default: created_at + 24h, max: 7 days         |
| `created_by`             | UUID      | FK -> User (project owner who created the token)|
| `created_at`             | timestamp |                                                |

**State Machine**:

```
             expires_at reached
  ACTIVE ─────────────────────────► EXPIRED  (terminal)
    │
    │  owner revokes
    ├─────────────────────────────► REVOKED  (terminal)
    │
    │  usage_count >= max_uses
    │  (MULTI_USE) or
    │  usage_count >= 1
    │  (SINGLE_USE)
    └─────────────────────────────► EXHAUSTED (terminal)
```

Tokens are managed via the `NodeEnrollmentService` contract
(`orthanc.enrollment.v1`):
- `CreateEnrollmentToken` — returns the raw token secret (shown
  once) plus the control plane URL.
- `ListEnrollmentTokens` — lists tokens for a project, filterable
  by status.
- `RevokeEnrollmentToken` — immediately invalidates a token; nodes
  already enrolled via that token are unaffected.

#### Token Security

- **Bearer secrets**: Tokens are shown once at creation and never
  retrievable thereafter. The database stores only the SHA-256
  hash (FR-020: secrets must not appear in logs).
- **TLS-only transport**: Tokens are transmitted exclusively over
  TLS-encrypted gRPC channels.
- **Enrollment-only scope**: A token grants access to the
  `EnrollNode` RPC and nothing else. It cannot be used for
  heartbeat, task assignment, or any other operational RPC
  (FR-014). This separation ensures that a compromised enrollment
  token cannot access running workloads.
- **Configurable expiration**: Default 24 hours, maximum 7 days
  (FR-002). Short lifetimes limit the window of exposure.

### 3. Node Enrollment Flow

Enrollment is a **three-party exchange**: the project owner
generates a token, delivers it out-of-band to a node operator, and
the node presents it to the control plane to receive a credential.

#### Sequence

```
Project Owner                Control Plane                 Node Agent
     |                            |                            |
     |-- CreateEnrollmentToken -->|                            |
     |    (project_id, resource   |                            |
     |     envelope, expiration,  |                            |
     |     usage_mode)            |                            |
     |<-- token_secret + URL -----|                            |
     |                            |                            |
     |  (out of band: owner gives token + URL to operator)     |
     |                            |                            |
     |                            |<-- EnrollNode -------------|
     |                            |    (token_secret,          |
     |                            |     node_capacity)         |
     |                            |                            |
     |                            |-- validate:                |
     |                            |   1. token active?         |
     |                            |   2. project exists,       |
     |                            |      owner matches?        |
     |                            |      (FR-017)              |
     |                            |   3. capacity sufficient?  |
     |                            |      (FR-005/FR-009)       |
     |                            |   4. tenant caps met?      |
     |                            |      (FR-019)              |
     |                            |                            |
     |                            |-- atomic transaction:      |
     |                            |   insert registration +    |
     |                            |   increment token usage +  |
     |                            |   issue X.509 certificate  |
     |                            |                            |
     |                            |-- EnrollNodeResponse ----->|
     |                            |   (node_id, project_id,    |
     |                            |    client_certificate,     |
     |                            |    client_private_key,     |
     |                            |    ca_certificate,         |
     |                            |    reserved_resources)     |
     |                            |                            |
     |                            |<-- Heartbeat (per-project) |
     |                            |    (project credential)    |
```

The `EnrollNode` RPC (in `node_enrollment.proto`) accepts:
- `token_secret` — the opaque enrollment token.
- `node_capacity` — the node's total physical resources (CPU,
  RAM, disk I/O) as a `NodeCapacityDeclaration`.
- `node_hostname`, `node_os`, `node_agent_version` — metadata.

The control plane validates the token (hash lookup, status check,
expiration, usage count), verifies the project exists and the token
owner matches (FR-017), checks resource capacity (FR-005/FR-009),
enforces per-tenant caps (FR-019), and executes an atomic
transaction (FR-007) that:
1. Inserts a `NodeRegistration` record.
2. Increments the token's `usage_count`.
3. Issues an X.509 client certificate.

If any validation fails, the entire transaction rolls back. The
token is not consumed on failure. The response includes a
`rejection_reason` with a comprehensive error message detailing
the shortfall (e.g., "requested 12 GB RAM but only 8 GB available
after existing reservations").

#### Capacity Validation

At enrollment time, the control plane enforces:

```
sum(reserved_cpu_cores   for ACTIVE registrations on this node)
  + requested_cpu_cores  <= node.total_cpu_cores

sum(reserved_ram_mb      for ACTIVE registrations on this node)
  + requested_ram_mb     <= node.total_ram_mb

sum(reserved_disk_io_mbps for ACTIVE registrations on this node)
  + requested_disk_io_mbps <= node.total_disk_io_mbps
```

All three dimensions (CPU, RAM, disk I/O) must pass independently.
The capacity check runs within the enrollment transaction to
prevent race conditions on concurrent enrollments for the same node.

### 4. Node Credential Model

Each enrollment produces a unique **X.509 client certificate**
scoped to a single node-project pair. This is the node's long-lived
credential for all post-enrollment communication.

#### Why mTLS

| Criterion | mTLS Client Cert | Bearer Token |
|-----------|-----------------|--------------|
| gRPC integration | Native TLS handshake | Custom interceptor required |
| Private key exposure | Never leaves node | Sent with every RPC |
| Per-project isolation | Distinct certificate per project | Distinct token per project |
| Rotation | Certificate overlap (grace period) | Token swap (application logic) |
| Revocation | CRL / short-lived + no-renewal | Revocation list or DB check |

mTLS was chosen because:
- **Native gRPC integration**: The TLS handshake validates the
  credential before any RPC reaches application code. No custom
  authentication interceptor is needed.
- **Private key never leaves the node**: Unlike bearer tokens,
  the credential cannot be replayed if network traffic is
  intercepted (despite TLS).
- **Per-project isolation**: Each project enrollment generates a
  distinct certificate. Revoking one does not affect others.
- **Rotation via overlap**: During rotation, both old and new
  certificates are valid. No application-level dual-credential
  logic needed.

#### Credential Lifecycle

| Field                    | Type      | Description                              |
|--------------------------|-----------|------------------------------------------|
| `id`                     | UUID      | PK                                       |
| `node_registration_id`   | UUID      | FK -> NodeRegistration                   |
| `certificate_serial`     | string    | X.509 serial number, unique              |
| `certificate_fingerprint`| bytes     | SHA-256 of DER-encoded cert              |
| `status`                 | enum      | ACTIVE, GRACE_PERIOD, REVOKED            |
| `issued_at`              | timestamp |                                          |
| `grace_deadline`         | timestamp | nullable; set during rotation            |
| `revoked_at`             | timestamp | nullable                                 |
| `replaced_by`            | UUID      | FK -> NodeCredential; successor on rotation |

**State Machine**:

```
              rotation initiated
  ACTIVE ──────────────────────────► GRACE_PERIOD
    │                                    │
    │  forcible revocation               │  grace_deadline reached
    │                                    │
    ▼                                    ▼
  REVOKED (terminal) ◄──────────── REVOKED (terminal)
```

#### Reconnection After Restart

The node persists its per-project mTLS certificate on disk. On
restart, it establishes gRPC channels using the stored credential
— no re-enrollment is needed unless the credential has been
revoked. The control plane recognizes the existing `node_id` from
the certificate's subject and resumes the enrollment relationship.

### 5. Multi-Project Resource Partitioning

A single node can enroll in multiple projects. Each project
reserves a portion of the node's declared physical capacity.

#### Control-Plane Reservation Ledger

Resource reservations are tracked in the `node_registrations` table
in PostgreSQL. Each row records:
- `node_id` + `project_id` (composite unique constraint)
- `reserved_cpu_cores`, `reserved_ram_mb`, `reserved_disk_io_mbps`
- `status` (ACTIVE, DRAINING, DECOMMISSIONED)

The control plane is the authoritative source of truth for resource
allocation. The enrollment transaction reads existing reservations
and the requested envelope in a single atomic transaction,
preventing race conditions on concurrent enrollments.

#### Node-Side Enforcement

The node partitions its local resources across enrolled projects
using per-project Semaphore permits and memory limits. This is a
local enforcement mechanism — the control-plane ledger remains the
authority. If the node's self-reported capacity changes (e.g., RAM
upgrade), the node reports updated capacity on restart. Existing
reservations are unaffected; additional capacity becomes available
for new enrollments.

### 6. Per-Project Heartbeat Extension

The existing heartbeat mechanism (ADR-0013, `ObservabilityService`)
is extended for per-project reporting.

#### Extensions to Existing Contracts

These are backward-compatible field additions to existing
`orthanc.uruk.v1` messages (documented in
`node_enrollment_ext.proto`):

| Message | New Field | Number | Purpose |
|---------|-----------|--------|---------|
| `HeartbeatRequest` | `project_id` | 8 | Scope heartbeat to a project enrollment |
| `ResourceUsage` | `project_id` | 8 | Per-project resource usage reporting |
| `AssignTaskRequest` | `project_id` | 17 | Scope task assignment to a project |
| `DirectiveType` | `DIRECTIVE_UNENROLL_PROJECT` | 4 | Instruct node to drain a project |

**Backward compatibility**: Existing nodes that do not send
`project_id` continue to work. The control plane interprets an
empty `project_id` as "legacy single-project mode" during
migration.

#### Per-Project Heartbeat Streams

Each node-project enrollment maintains its own heartbeat stream
authenticated by the project-scoped mTLS credential. This provides:
- **Independent failure detection**: If a node loses connectivity
  to one project's control plane endpoint but not another, only
  the affected project detects a heartbeat timeout.
- **Per-project resource reporting**: Each heartbeat reports only
  that project's resource usage (allocated Uruks, consumed memory
  within that project's reservation), satisfying FR-016.
- **Natural credential scoping**: Since each project has its own
  mTLS certificate, each heartbeat stream is automatically
  authenticated to a specific project.

Reporting frequency follows the heartbeat interval defined in
ADR-0013.

#### Per-Project Task Assignment

The `project_id` field on `AssignTaskRequest` scopes which tasks
the node can receive. The node verifies that it holds a valid
credential for the specified project before accepting the task.
Tasks for unknown projects are rejected immediately.

### 7. Owner-Initiated Unenrollment

A project owner removes a node from their project via the
`UnenrollNode` RPC.

#### Flow

1. Project owner calls `UnenrollNode(node_id, project_id, reason)`.
2. Control plane transitions the registration from ACTIVE to
   DRAINING.
3. Node receives the drain directive via one of two paths:
   - **HeartbeatResponse**: The next heartbeat response includes
     `DIRECTIVE_UNENROLL_PROJECT` with the `project_id`.
   - **Direct RPC**: If the node is reachable, the control plane
     sends the directive immediately.
4. Node checkpoints in-flight Uruks for that project and
   redistributes tasks per ADR-0014's redistribution model.
5. Once all Uruks are drained, the control plane transitions the
   registration to DECOMMISSIONED.
6. Reserved resources (CPU, RAM, disk I/O) are released and become
   available for new enrollments (SC-003: within 10 seconds
   excluding drain time).

If the node is enrolled in other projects, those enrollments are
unaffected. The node continues serving other projects without
interruption.

#### Node Registration State Machine

```
              unenrollment initiated
              or heartbeat timeout
  ACTIVE ──────────────────────────► DRAINING
                                        │
                                        │  drain complete:
                                        │  all Uruks checkpointed /
                                        │  redistributed
                                        ▼
                                    DECOMMISSIONED (terminal)
```

### 8. Heartbeat-Based Automatic Decommissioning

When a node's heartbeat ceases (hardware shutdown, network failure,
crash), the control plane automatically decommissions the node from
each project independently (FR-018).

#### Per-Project Independence

Each project enrollment has its own heartbeat stream. The control
plane tracks `last_heartbeat_at` per registration. When the
heartbeat timeout (defined in ADR-0013) elapses for a specific
project's stream:

1. The registration transitions from ACTIVE to DRAINING.
2. In-flight tasks are treated as node failures and redistributed
   per ADR-0014.
3. The registration transitions to DECOMMISSIONED.
4. Reserved resources are released.

Crucially, one project's timeout does not affect other projects on
the same node. If the node loses connectivity to Project A but
maintains connectivity to Project B, only Project A decommissions
the node.

No explicit self-unenrollment RPC is provided to nodes. Heartbeat
cessation is the universal signal for "this node is no longer
available for this project."

### 9. Resource Release

When a registration transitions to DECOMMISSIONED (whether by
owner-initiated unenrollment or heartbeat timeout), the reserved
resources are released:

- The `reserved_cpu_cores`, `reserved_ram_mb`, and
  `reserved_disk_io_mbps` from the decommissioned registration
  become available for new enrollments immediately.
- The capacity check (Section 3) will include this freed capacity
  in subsequent enrollment transactions.
- SC-003 target: released quota is available within 10 seconds
  (excluding Uruk drain time).

### 10. Credential Rotation

Credential rotation replaces a node's per-project certificate with
a new one. Rotation is **operator-initiated** (by project owner or
node agent) — the system does not auto-rotate on a time schedule.

#### Rotation Flow

1. Caller invokes `RotateCredential(node_id, project_id,
   grace_period_seconds)`.
2. Control plane issues a new X.509 certificate.
3. The old certificate transitions to GRACE_PERIOD. Both
   certificates are valid until `grace_deadline` (default: 1 hour,
   configurable via `grace_period_seconds`).
4. The node receives the new certificate and private key in the
   `RotateCredentialResponse`, along with the `grace_deadline` and
   both certificate serials (`old_certificate_serial`,
   `new_certificate_serial`) for audit and logging.
5. The node transitions to the new certificate. During the grace
   period, the TLS layer accepts either certificate.
6. At `grace_deadline`, the old certificate transitions to REVOKED
   and is rejected on subsequent TLS handshakes.

**Per-project isolation**: Rotating one project's credential does
not affect other project credentials on the same node (FR-012).
SC-004 guarantees rotation completes without dropping heartbeats
or interrupting in-flight tasks.

### 11. Forcible Credential Revocation

For security incidents, a project owner can revoke a credential
with zero grace period via the `RevokeCredential` RPC (FR-013).

#### Flow

1. Caller invokes `RevokeCredential(node_id, project_id, reason)`.
2. The credential transitions directly to REVOKED — no grace
   period.
3. The node's next heartbeat or RPC attempt is rejected at the TLS
   handshake.
4. The control plane detects missed heartbeats within the standard
   heartbeat timeout window (SC-008) and redistributes tasks per
   ADR-0014.
5. The node must re-enroll using a new enrollment token to regain
   access.

Revocation is per-project — other project enrollments on the same
node are unaffected.

### 12. Audit Trail

The system records an audit trail of all enrollment lifecycle
events (FR-015):

| Event | Actor | Data Recorded |
|-------|-------|---------------|
| Token created | Project owner | token_id, project_id, resource envelope, expiration, usage_mode |
| Token revoked | Project owner | token_id, reason, timestamp |
| Node enrolled | Node agent (via token) | node_id, project_id, token_id, reserved resources |
| Node unenrolled | Project owner | node_id, project_id, reason, timestamp |
| Credential rotated | Project owner or node | node_id, project_id, old_serial, new_serial, grace_deadline |
| Credential revoked | Project owner | node_id, project_id, reason, timestamp |
| Node decommissioned | System (heartbeat timeout) | node_id, project_id, last_heartbeat_at, timestamp |

SC-006 requires 100% capture of these events with timestamps and
actor identity.

### 13. Log Sanitization

Enrollment token secrets and node credential private keys MUST NOT
appear in any log output — neither control-plane nor node-agent
logs (FR-020). Log entries referencing tokens or credentials use
only opaque identifiers:
- **Tokens**: `token_id` (UUID)
- **Credentials**: `certificate_serial` (X.509 serial number)

This satisfies Constitution Principle III (Security by Default):
secrets never appear in logs, error messages, or version control.

## Consequences

### What Becomes Easier

- **Secure node onboarding**: New nodes join projects via a
  self-service token flow — no manual cluster configuration.
- **Multi-project resource sharing**: One physical node serves
  multiple projects with guaranteed resource isolation.
- **Per-project credential isolation**: Compromising one project's
  credential does not affect other projects on the same node.
- **Credential lifecycle management**: Rotation with grace periods
  and forcible revocation for security incidents.
- **Audit trail**: Complete lifecycle tracking for compliance and
  debugging.
- **Dynamic scaling**: Nodes can be added to or removed from
  projects at runtime without cluster restarts.

### What Becomes Harder

- **mTLS CA management**: The control plane must operate a
  certificate authority (or delegate to an external CA) to issue
  per-project certificates. Key management, CRL distribution, and
  certificate storage add operational complexity.
- **Per-project heartbeat overhead**: A node enrolled in N projects
  maintains N heartbeat streams. For nodes serving many projects,
  this increases network and CPU overhead on both the node and the
  control plane.
- **Enrollment token operational workflows**: Project owners must
  manage token lifecycle (creation, distribution, expiration
  monitoring). Self-service UX for token management is out of
  scope for this ADR.

### Contracts Affected

| Contract | Change |
|----------|--------|
| `orthanc.enrollment.v1.NodeEnrollmentService` | **New**: 8 RPCs for enrollment lifecycle |
| `orthanc.uruk.v1.AssignTaskRequest` | **Extended**: `project_id` field (number 17) |
| `orthanc.uruk.v1.HeartbeatRequest` | **Extended**: `project_id` field (number 8) |
| `orthanc.uruk.v1.ResourceUsage` | **Extended**: `project_id` field (number 8) |
| `orthanc.uruk.v1.DirectiveType` | **Extended**: `DIRECTIVE_UNENROLL_PROJECT = 4` |

## Alternatives Considered

### JWT Enrollment Tokens

**Rejected**. JWTs encode claims in the token itself, enabling
self-validation without a database lookup. However:
- **No immediate revocation**: A JWT remains valid until expiration
  unless a revocation list is maintained — adding the same database
  dependency we aimed to avoid.
- **Resource envelope changes require reissuing**: If the project
  owner adjusts the resource envelope after token creation, the
  JWT must be regenerated and redistributed.
- **Parsing attack surface**: JWT libraries have a history of
  algorithm confusion and signature bypass vulnerabilities.
- The opaque-token-plus-DB-lookup model is simpler and satisfies
  all requirements without these drawbacks.

### Bearer Token Credentials (Post-Enrollment)

**Rejected**. A random bearer token sent in gRPC metadata could
replace mTLS certificates. However:
- **No native TLS integration**: Requires a custom gRPC
  interceptor to validate tokens on every RPC.
- **Replay risk**: Despite TLS encryption, a bearer token sent
  with every request has higher exposure than a private key that
  never leaves the node.
- **No standard rotation semantics**: Certificate rotation via
  overlap is a well-understood TLS mechanism. Bearer token
  rotation requires custom application logic.

### Single Shared Credential Per Node

**Rejected**. A node could receive one credential at first
enrollment and reuse it across all projects. However:
- **No per-project isolation**: Revoking the credential removes
  the node from all projects simultaneously.
- **No per-project heartbeat scoping**: All heartbeats would be
  authenticated with the same credential, preventing per-project
  failure detection.
- **Blast radius**: A compromised credential exposes all projects
  on the node.

### OAuth2 Client Credentials

**Rejected**. An OAuth2 authorization server could issue
project-scoped access tokens. However:
- **Overengineered**: Orthanc is a closed system. The control
  plane is both the token issuer and the resource server. An
  external authorization server adds infrastructure complexity
  for no benefit.
- **Token refresh overhead**: Short-lived OAuth2 tokens require
  periodic refresh. mTLS certificates are long-lived with
  explicit rotation.

### Temporal for Enrollment Workflow

**Rejected**. The enrollment flow (token validation, capacity
check, certificate issuance) could be modeled as a Temporal
workflow. However:
- **Duplicate infrastructure**: Pekko Cluster already provides
  durable state and cluster coordination. Adding Temporal
  introduces a second orchestration system.
- **Enrollment is a single transaction**: The flow is atomic, not
  a long-running saga. A database transaction suffices.

## Constitution Compliance

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Self-contained feature: introduces Project + enrollment without requiring unimplemented features. MVP checkpoint = US1 (token lifecycle) + US2 (enrollment flow). Multi-project (US3), unenrollment (US4), and credential rotation (US5) are additive increments. No premature abstraction — each subsection addresses a concrete requirement. |
| **II. Contract-First Design** | PASS | `NodeEnrollmentService` proto contract defined before implementation. All 8 RPCs specified with message types. Extensions to existing `orthanc.uruk.v1` contracts documented with exact field numbers. Contract versioned in `orthanc.enrollment.v1` package. |
| **III. Security by Default** | PASS | Enrollment tokens: SHA-256 hashed, shown once, TLS-only, enrollment-scoped (FR-014). Node credentials: per-project mTLS certificates, rotation with grace period, forcible revocation. Log sanitization: secrets never in logs (FR-020). Audit trail: 100% lifecycle event capture (FR-015, SC-006). All communication over encrypted transport. No unauthenticated endpoints. |
| **IV. Technology Agnosticism** | PASS | Enrollment protocol defined in language-agnostic Protobuf. No provider-specific types. Node credential format (X.509) is a standard, not vendor-locked. Domain logic (token validation, capacity check, state machines) is expressed in technology-neutral terms. |
| **V. Distributed Resilience** | PASS | Heartbeat-based automatic decommissioning (FR-018) detects unresponsive nodes per-project. Atomic enrollment prevents partial state (FR-007). Per-project credential isolation prevents cascading failures. Unenrollment triggers graceful drain via `DIRECTIVE_UNENROLL_PROJECT`. Resource release on decommissioning ensures capacity is never permanently lost. |
