# Research: Node Enrollment

**Feature**: `004-node-enrollment`
**Date**: 2026-02-10

## Topic 1: Enrollment Token Model

### Context

The spec requires short-lived enrollment tokens that project
owners generate and node operators use to register data-plane
instances. The token carries: project identity, desired resource
envelope, expiration, and usage mode (single/multi-use). The key
design questions are: (a) token format, (b) validation strategy,
and (c) how to prevent replay and concurrent-use races.

### Decision: Opaque Random Token + Database Lookup

The enrollment token is a cryptographically random opaque string
(256-bit, base64url-encoded) stored in PostgreSQL. Validation
is a database lookup, not token self-validation (no JWT).

### Rationale

- **Immediate revocation**: Revoking a token is a database UPDATE.
  No need to wait for expiration or maintain a revocation list.
  Satisfies FR-004 (revocation) and SC-007 (<1s rejection).
- **Atomic consumption**: Single-use tokens are consumed via
  `UPDATE ... WHERE status = 'active' AND usage_count < max_uses`
  — the database serializes concurrent attempts (SC-005).
- **Simplicity**: No signing keys, no key rotation, no JWT
  parsing vulnerabilities. The token is a lookup key, nothing
  more.
- **Resource envelope in DB, not token**: The desired resource
  envelope is stored in the database row, not encoded in the
  token string. This means the project owner can adjust resource
  requirements after token creation (before use) without
  reissuing the token.

### Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| JWT with embedded claims | Rejected | Cannot be revoked without a revocation list. Resource envelope changes require reissuing. JWT parsing adds attack surface (algorithm confusion, signature bypass). |
| HMAC-signed token with DB backup | Rejected | Adds signing key management complexity for no benefit — we need a DB lookup anyway for usage counting and revocation. |
| mTLS client certificate | Rejected | Too heavyweight for one-time enrollment. Certificates are better suited for long-lived credentials (which we use post-enrollment). |

---

## Topic 2: Node Credential Model

### Context

After enrollment, the node receives a long-lived credential scoped
to a specific node-project pair. This credential authenticates all
subsequent RPCs (heartbeat, task assignment, checkpoint). The spec
requires rotation with grace periods (FR-012) and forcible
revocation (FR-013). Per-project isolation means revoking one
credential doesn't affect other projects on the same node.

### Decision: Per-Project mTLS Client Certificate

Each enrollment produces a unique X.509 client certificate signed
by a project-scoped intermediate CA. The node presents this
certificate on the gRPC/TLS channel for all RPCs to that project.

### Rationale

- **Native gRPC integration**: gRPC/TLS supports mTLS natively.
  No custom authentication interceptor needed — the TLS handshake
  validates the credential before any RPC reaches application
  code.
- **Per-project isolation**: Each project enrollment generates a
  distinct certificate. Revoking one certificate (via CRL or
  short-lived certs + no-renewal) doesn't affect others.
- **Rotation via overlap**: During rotation, both old and new
  certificates are valid (the CA accepts both serial numbers).
  The grace period is the overlap window. No application-level
  dual-credential logic needed.
- **Forcible revocation**: Add the certificate serial to a CRL
  pushed to the control plane's TLS configuration. Immediate
  rejection on next TLS handshake.
- **No bearer token in memory**: Unlike bearer tokens, the
  private key never leaves the node. The control plane validates
  the certificate, not a shared secret.

### Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Bearer token (random string) | Rejected | Must be sent with every RPC (replay risk if intercepted despite TLS). Requires custom gRPC interceptor. No native TLS integration. |
| Bearer token + HMAC signature | Rejected | Adds per-request signing overhead. Still requires custom interceptor. Key management complexity approaches mTLS without the benefits. |
| OAuth2 client credentials | Rejected | Overengineered for machine-to-machine auth in a closed system. Adds an authorization server dependency. |
| API key in gRPC metadata | Rejected | Functionally a bearer token. Same replay risk and custom interceptor issues. No rotation semantics. |

---

## Topic 3: Multi-Project Resource Partitioning

### Context

A node can enroll in multiple projects. Each project reserves a
portion of the node's physical resources (CPU, RAM, I/O). The
spec requires that reservations don't exceed the node's declared
capacity (FR-009) and that released quotas are immediately
available (FR-010, SC-003).

### Decision: Control-Plane-Enforced Reservation Ledger

Resource reservations are tracked in a `node_registrations` table
in PostgreSQL. The control plane validates capacity at enrollment
time via an atomic read-check-update pattern. The node enforces
per-project limits locally using partitioned Semaphores.

### Rationale

- **Centralized source of truth**: The control plane's database
  is the authoritative record of which resources are reserved
  for which projects. This prevents disagreements between nodes
  and the control plane.
- **Atomic enrollment check**: The enrollment RPC reads the
  node's total capacity and sum of existing reservations in a
  single transaction, rejects if insufficient, and inserts the
  new registration atomically. No race conditions.
- **Node-local enforcement**: The node partitions its Semaphore
  permits and memory limits across enrolled projects based on
  the reservations. This is a local enforcement mechanism — the
  control plane's ledger is the authority.
- **Release on unenrollment**: Deleting (or deactivating) a
  `node_registrations` row immediately frees the reserved
  capacity for new enrollments. SC-003 (10s availability) is
  easily met.

### Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Node-side-only enforcement | Rejected | The node could over-promise resources to multiple projects without centralized validation. The control plane cannot verify reservations without a ledger. |
| Redis reservation cache | Rejected | Adds infrastructure dependency. PostgreSQL is sufficient for enrollment-time capacity checks (not on the hot path). Same reasoning as ADR-0016's Redis rejection. |
| Soft quotas (over-commit) | Deferred | May be useful for elastic workloads but complicates the initial model. Hard reservations are simpler and satisfy the spec. Can be revisited when usage patterns are observed. |

---

## Topic 4: Heartbeat Extension for Per-Project Reporting

### Context

The existing heartbeat (ADR-0013) is per-Uruk: each heartbeat
carries a `task_id` and reports resource usage globally. The spec
requires per-project resource reporting (FR-016) and heartbeat-
based decommissioning per project (FR-018).

### Decision: Per-Project Heartbeat Stream

Each node-project enrollment maintains its own heartbeat stream
using the project-scoped mTLS credential. The control plane
receives per-project heartbeats independently, enabling
per-project failure detection and decommissioning.

### Rationale

- **Natural credential scoping**: Since each project has its own
  mTLS certificate, each heartbeat stream is automatically
  authenticated to a specific project. No multiplexing needed.
- **Independent failure detection**: If a node loses connectivity
  to one project's control plane endpoint but not another, only
  the affected project detects a heartbeat timeout. This matches
  FR-018 (per-project decommissioning).
- **Per-project resource reporting**: Each heartbeat reports only
  that project's resource usage (allocated Uruks, consumed memory
  within that project's reservation). FR-016 is satisfied
  directly.
- **Backward compatible**: The existing `HeartbeatRequest` message
  structure works — we add a `project_id` field and the node
  sends separate heartbeats per project.

### Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Single heartbeat with per-project breakdown | Rejected | Requires multiplexing project data into one message. Credential scoping becomes ambiguous — which project's credential authenticates the combined heartbeat? Failure detection granularity is lost. |
| Node-level heartbeat + project-level status RPC | Rejected | Splits health into two mechanisms. The control plane must correlate node-level liveness with project-level status. More complex than per-project streams. |

---

## Topic 5: Project Entity — Minimal Definition

### Context

The "Project" entity does not yet exist in Orthanc. This feature
introduces it minimally — only what's needed for node enrollment.
The spec explicitly scopes out RBAC, team membership, and billing.

### Decision: Single-Owner Project with Tenant Association

A Project is identified by a UUID, has a human-readable name, is
owned by exactly one user (the creator), and is associated with a
tenant. The tenant concept is control-plane-internal — nodes are
not aware of tenants, only of project partitions.

### Rationale

- **Minimal viable entity**: UUID + name + owner_id + tenant_id
  is the minimum needed. Owner_id links to the passkey-
  authenticated user (ADR-0007). Tenant_id enables future multi-
  tenancy features without schema changes.
- **Single owner for now**: RBAC is out of scope. One owner
  simplifies authorization checks (FR-017: "requesting user does
  not own the project"). Team membership can be added later
  without changing the enrollment protocol.
- **Tenant is control-plane-internal**: The node never sees
  tenant_id. It only receives project_id in its enrollment
  credential and task assignments. This satisfies the
  clarification that "the node is not aware of tenants."

### Alternatives Considered

| Alternative | Verdict | Reason |
|---|---|---|
| Full RBAC from day one | Rejected | Violates Constitution Principle I (Incremental Complexity). Owner-only is sufficient for enrollment. RBAC is a separate feature. |
| Project without tenant | Rejected | Adding tenant later requires a schema migration and backfill. Adding it now (even unused) is low-cost and prevents future rework. |
| Implicit project (one per user) | Rejected | Users explicitly want multiple "virtual companies" (spec requirement). Implicit projects prevent this. |
