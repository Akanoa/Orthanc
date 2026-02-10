# Feature Specification: Node Enrollment

**Feature Branch**: `004-node-enrollment`
**Created**: 2026-02-10
**Status**: Draft
**Input**: User description: "Node enrollment for projects — secure registration of data-plane instances into projects using token-based enrollment (GitLab CI runner model), with multi-project support and resource quota deduction."
**Requirements**: 20 functional requirements (FR-001 through FR-020)

## Clarifications

### Session 2026-02-10

- Q: Is the node credential per-node (shared) or per-node-per-project? → A: One credential per node-per-project. The node is not aware of tenants — only of project partitions. The control plane maps projects to tenants.
- Q: Can a node self-unenroll, or is unenrollment project-owner only? → A: No explicit self-unenrollment. When a node shuts down, heartbeats cease and each project independently decommissions the node via heartbeat timeout detection.
- Q: Are there upper-bound limits on nodes per project or projects per node? → A: No hard architectural limits — the control plane and database scale. But configurable per-tenant caps must be supported (e.g., max nodes per project, max projects per node).
- Q: Who decides the resource allocation per project — project owner or node operator? → A: The project owner specifies desired resources in the enrollment token. At enrollment time, the node validates that the requested resources do not exceed its available capacity. If they do, enrollment fails with a comprehensive error message.

## User Scenarios & Testing

### User Story 1 — Generate Enrollment Token (Priority: P1)

A project owner creates a time-limited enrollment token from the
control plane. This token, paired with the control plane URL,
is all that a node operator needs to register a data-plane
instance into the project. The token encodes which project it
belongs to and the resource envelope the project requests from
the node (CPU cores, RAM, disk I/O). At enrollment time, the
node validates that the requested resources do not exceed its
available capacity.

**Why this priority**: Without an enrollment token, no node can
join any project. This is the entry point for the entire
enrollment flow.

**Independent Test**: A project owner can generate, list, and
revoke enrollment tokens through the control plane API without
any node being present.

**Acceptance Scenarios**:

1. **Given** a project owner is authenticated (passkey), **When**
   they request a new enrollment token for their project
   specifying the desired resource envelope (CPU, RAM, disk I/O),
   **Then** the system returns a single-use or multi-use token
   with a configurable expiration (default: 24 hours) and the
   control plane URL to use for registration.

2. **Given** a project owner has generated tokens, **When** they
   list tokens for their project, **Then** they see each token's
   creation date, expiration, usage count, and status (active,
   expired, revoked).

3. **Given** a project owner wants to revoke a token, **When**
   they revoke it, **Then** the token is immediately unusable for
   new enrollments — but nodes already enrolled via that token
   remain enrolled.

---

### User Story 2 — Enroll a Node into a Project (Priority: P1)

A node operator starts a data-plane instance with an enrollment
token and the control plane URL. The node presents the token to
the control plane, which validates it, registers the node,
and returns a long-lived node credential. From that point on, the
node uses the credential (not the enrollment token) for all
subsequent communication (heartbeats, task assignment, checkpoint
persistence).

This follows the GitLab CI runner registration model: a
short-lived registration token bootstraps a long-lived machine
identity.

**Why this priority**: This is the core enrollment flow. Without
it, nodes cannot join projects and no work can be dispatched.

**Independent Test**: A node operator can enroll a fresh
data-plane instance into a project using only a valid enrollment
token and the control plane URL.

**Acceptance Scenarios**:

1. **Given** a valid, non-expired enrollment token, **When** a
   node presents it to the control plane's enrollment endpoint,
   **Then** the control plane registers the node, returns a
   unique node credential, and the node appears in the project's
   enrolled node list.

2. **Given** an expired or revoked enrollment token, **When** a
   node attempts enrollment, **Then** the request is rejected
   with a clear error and no node record is created.

3. **Given** a single-use enrollment token that has already been
   used, **When** another node attempts enrollment with the same
   token, **Then** the request is rejected.

4. **Given** a successfully enrolled node, **When** the node
   restarts, **Then** it reconnects using its node credential
   (not the enrollment token) without re-enrollment.

---

### User Story 3 — Multi-Project Node Enrollment (Priority: P2)

A node operator enrolls the same data-plane instance into
multiple projects. Each project receives a share of the node's
physical resources (CPU, RAM, I/O). When a node is already
enrolled in one project with a declared resource envelope, the
remaining capacity is what's available for subsequent project
enrollments. If a project disbands (unenrolls) the node, its
reserved quota is released and becomes available for other
projects.

**Why this priority**: Multi-project support enables shared
infrastructure and cost efficiency, but the system is functional
with single-project enrollment first.

**Independent Test**: A node operator can enroll one node into
two projects, and the combined resource reservations do not
exceed the node's physical capacity.

**Acceptance Scenarios**:

1. **Given** a node enrolled in Project A with 8 GB RAM reserved
   (out of 16 GB total), **When** the node enrolls in Project B
   requesting 8 GB RAM, **Then** enrollment succeeds (8 + 8 =
   16 <= 16 total).

2. **Given** a node enrolled in Project A (8 GB) and Project B
   (8 GB), **When** a third project attempts to enroll the node
   requesting any RAM, **Then** enrollment is rejected because
   the node's capacity is fully allocated.

3. **Given** a node enrolled in Project A (8 GB) and Project B
   (8 GB), **When** Project A unenrolls the node, **Then** 8 GB
   becomes available and Project C can enroll the node with up to
   8 GB.

4. **Given** a node enrolled in multiple projects, **When** the
   node sends heartbeats, **Then** each project's control plane
   view reflects only that project's allocated resources and
   active Uruks.

---

### User Story 4 — Unenroll a Node (Priority: P2)

A project owner removes a node from their project. The node
gracefully drains its Uruks for that project, releases the
reserved resource quota, and stops accepting new tasks for that
project. If the node is enrolled in other projects, those
enrollments are unaffected.

**Why this priority**: Clean unenrollment is essential for
resource lifecycle management but depends on enrollment being
functional first.

**Independent Test**: A project owner can unenroll a node, and
the node's reserved resources are released for reallocation.

**Acceptance Scenarios**:

1. **Given** a node enrolled in a project with running Uruks,
   **When** the project owner unenrolls the node, **Then** the
   node receives a drain directive, finishes in-flight Uruks
   (checkpoint and complete or redistribute), and stops accepting
   new tasks for that project.

2. **Given** a node enrolled in Projects A and B, **When**
   Project A unenrolls the node, **Then** the node continues
   serving Project B without interruption.

3. **Given** a node enrolled in only one project, **When** that
   project unenrolls the node, **Then** that project's credential
   is invalidated, the node enters an idle state, and can be
   enrolled into new projects later using new enrollment tokens.

---

### User Story 5 — Node Credential Rotation (Priority: P3)

A project owner or node operator triggers rotation of a node's
credential for a specific project. Since credentials are scoped
per node-per-project, rotation affects only that project's
credential — other projects on the same node are unaffected.
The old credential is invalidated after a grace period, during
which both old and new credentials are accepted. This supports
security hygiene without service disruption.

**Why this priority**: Credential rotation is a security best
practice but not required for the system to function. It can be
added after the core enrollment flow is stable.

**Independent Test**: A credential rotation can be initiated and
the node transitions to the new credential without dropping
heartbeats or in-flight tasks.

**Acceptance Scenarios**:

1. **Given** an enrolled node with an active credential, **When**
   a credential rotation is initiated, **Then** the system issues
   a new credential and accepts both old and new for a grace
   period (default: 1 hour).

2. **Given** a node in the credential rotation grace period,
   **When** the grace period expires, **Then** the old credential
   is permanently invalidated and only the new credential is
   accepted.

3. **Given** a node whose credential has been forcibly revoked
   (no grace period), **When** the node attempts to heartbeat,
   **Then** the request is rejected and the node must re-enroll
   using a new enrollment token.

---

### Failure Modes and Recovery

- What happens when a node loses connectivity during enrollment?
  The enrollment is atomic — either the node receives its
  credential or it doesn't. A partial enrollment is never
  persisted. The node retries with the same enrollment token.

- What happens when a node's physical resources change (e.g.,
  RAM upgrade)? The node reports updated capacity on restart.
  Projects with existing reservations are unaffected. The
  additional capacity becomes available for new enrollments.

- What happens when two nodes attempt enrollment with the same
  single-use token concurrently? Only one succeeds. The token
  is consumed atomically; the second request is rejected.

- What happens when the control plane is unreachable during
  unenrollment? The project owner's unenrollment request is
  queued. The node continues operating until the directive is
  delivered (via next heartbeat response or explicit RPC).

- What happens to in-flight tasks when a node credential is
  forcibly revoked? Tasks on the node are treated as node
  failures — the control plane detects missed heartbeats and
  redistributes tasks per ADR-0014's redistribution model.

- What happens when a node operator shuts down or decommissions
  the hardware? No explicit self-unenrollment exists. Heartbeats
  cease, and each project independently detects the timeout and
  decommissions the node — releasing its reserved resource quota
  and redistributing in-flight tasks per ADR-0014.

- What happens when the enrollment token requests more resources
  than the node has available? Enrollment fails with a
  comprehensive error message detailing the shortfall (e.g.,
  "requested 12 GB RAM but only 8 GB available after existing
  reservations"). The token is not consumed on failure.

## Requirements

### Functional Requirements

- **FR-001**: The system MUST allow project owners to generate
  enrollment tokens scoped to a specific project, including the
  desired resource envelope (CPU cores, RAM, disk I/O capacity)
  that the project requests from the enrolling node.

- **FR-002**: Enrollment tokens MUST have a configurable
  expiration time (default: 24 hours, maximum: 7 days).

- **FR-003**: Enrollment tokens MUST support both single-use and
  multi-use modes. Multi-use tokens MUST have a configurable
  maximum usage count.

- **FR-004**: Project owners MUST be able to list and revoke
  enrollment tokens for their project.

- **FR-005**: A data-plane node MUST be able to enroll into a
  project by presenting a valid enrollment token to the control
  plane. The node MUST validate that the resource envelope
  specified in the token does not exceed the node's available
  capacity (total capacity minus existing reservations). If the
  requested resources exceed availability, enrollment MUST fail
  with a comprehensive error message detailing the shortfall.
  *(See also FR-009 for the multi-project capacity check.)*

- **FR-006**: Upon successful enrollment, the control plane MUST
  issue a long-lived node credential scoped to that specific
  node-project pair. The node uses this credential for all
  subsequent authenticated communication with that project
  (heartbeats, task RPCs, checkpoint persistence). A node
  enrolled in multiple projects holds one credential per project.

- **FR-007**: The enrollment transaction MUST be atomic — either
  the node is fully registered and receives its credential, or
  nothing is persisted.

- **FR-008**: A single data-plane node MUST be able to enroll in
  multiple projects simultaneously.

- **FR-009**: When a node enrolls in an additional project, the
  system MUST verify that the requested resource reservation
  plus existing reservations does not exceed the node's declared
  physical capacity. *(This generalizes the single-project
  capacity check in FR-005 to the multi-project case.)*

- **FR-010**: When a project unenrolls a node, the reserved
  resource quota MUST be released and become available for other
  project enrollments.

- **FR-011**: Unenrollment MUST trigger a graceful drain: the
  node finishes or redistributes in-flight Uruks for that project
  before releasing resources.

- **FR-012**: Node credentials MUST support per-project rotation
  with a configurable grace period during which both old and new
  credentials are accepted. Rotation is operator-initiated (by
  project owner or node agent); the system does not auto-rotate
  on a time schedule. Rotating one project's credential MUST NOT
  affect other project credentials on the same node.

- **FR-013**: Forcible credential revocation (zero grace period)
  MUST be supported for security incidents. Revocation is
  per-project — other project enrollments on the same node are
  unaffected.

- **FR-014**: The enrollment token MUST NOT be usable for any
  purpose other than initial enrollment — it MUST NOT grant
  access to task assignment, heartbeat, or any other operational
  RPC.

- **FR-015**: The system MUST record an audit trail of enrollment
  events: token creation, token revocation, node enrollment, node
  unenrollment, credential rotation, credential revocation.

- **FR-016**: The node's heartbeat MUST report per-project
  resource usage so the control plane can track allocation
  accuracy. Reporting frequency follows the heartbeat interval
  defined in ADR-0013.

- **FR-017**: The system MUST reject enrollment if the project
  does not exist or the requesting user does not own the project.

- **FR-018**: When a node's heartbeat ceases (heartbeat timeout),
  the control plane MUST automatically decommission the node from
  each project independently — releasing reserved resource quotas
  and redistributing in-flight tasks. No explicit
  self-unenrollment RPC is provided to nodes.

- **FR-019**: The system MUST support configurable per-tenant
  enrollment caps: maximum nodes per project and maximum projects
  per node. These limits are enforced at enrollment time and
  are configurable by system administrators. There is no hard
  architectural ceiling — the control plane and database scale
  horizontally.

- **FR-020**: The system MUST NOT log enrollment token secrets
  or node credential private keys in any log output. Log entries
  referencing tokens or credentials MUST use only opaque
  identifiers (token_id, certificate serial). This applies to
  both control-plane and node-agent log pipelines.

### Key Entities

- **Project**: A workspace created by a user representing a
  "virtual company." Owns enrollment tokens, enrolled nodes,
  task trees, and quotas. A user can own multiple projects.

- **EnrollmentToken**: A short-lived, project-scoped secret used
  to bootstrap node registration. Carries the desired resource
  envelope (CPU, RAM, disk I/O) that the project requests from
  the node. Has an expiration, a usage mode (single-use or
  multi-use with max count), and a status (active, expired,
  revoked, exhausted).

- **NodeRegistration**: The association between a data-plane node
  and a project. Records the resource envelope reserved for that
  project, the node credential, enrollment timestamp, and the
  enrollment token that was used.

- **NodeCredential**: A long-lived secret issued at enrollment
  time, scoped to a specific node-project pair. Each enrollment
  produces its own credential. Used for all post-enrollment
  authenticated communication with that project. Supports
  rotation with grace periods. Revoking one project's credential
  does not affect other projects on the same node.

- **ResourceEnvelope**: A triple of resource dimensions (CPU
  cores, RAM in MB, disk I/O capacity) used in two contexts:
  (1) as the *requested* resources a project owner specifies in
  an enrollment token, and (2) as the *reserved* resources
  committed to a project after successful enrollment. The node's
  total physical capacity is declared separately via
  `NodeCapacityDeclaration`.

## Success Criteria

### Measurable Outcomes

- **SC-001**: A project owner can generate an enrollment token
  and a node operator can complete enrollment in under 30
  seconds (end-to-end, excluding network setup).

- **SC-002**: A node enrolled in multiple projects reports
  per-project resource usage with less than 5% discrepancy from
  actual consumption.

- **SC-003**: When a project unenrolls a node, the released
  resource quota is available for new enrollments within 10
  seconds (excluding Uruk drain time).

- **SC-004**: Credential rotation completes without dropping any
  heartbeats or interrupting in-flight tasks.

- **SC-005**: Concurrent enrollment attempts with the same
  single-use token result in exactly one successful enrollment
  and zero data corruption.

- **SC-006**: Enrollment audit trail captures 100% of enrollment
  lifecycle events (creation, enrollment, unenrollment,
  rotation, revocation) with timestamps and actor identity.

- **SC-007**: A revoked enrollment token is rejected within 1
  second of revocation, regardless of caching.

- **SC-008**: A node with a forcibly revoked credential is
  detected via missed heartbeat within the standard heartbeat
  timeout window and its tasks are redistributed per the
  existing failure recovery model.

## Assumptions

- The "Project" entity does not yet exist in the system. This
  feature introduces it as a first-class entity. Its full
  definition (team membership, RBAC, billing) is out of scope
  for this feature — only the minimal structure needed for node
  enrollment is defined here.

- Node authentication for operational RPCs (heartbeat, task
  assignment, checkpointing) currently relies on gRPC/TLS
  channel identity (ADR-0006). This feature replaces that with
  an explicit node credential model tied to project enrollment.

- The resource envelope declared by a node at enrollment time is
  trusted (the node self-reports its capacity). Verification of
  actual hardware capacity is out of scope.

- Enrollment tokens are opaque bearer tokens. Their internal
  structure (e.g., JWT, random bytes + DB lookup) is an
  implementation concern, not specified here.

- Unenrollment drain signaling uses a new
  `DIRECTIVE_UNENROLL_PROJECT` heartbeat directive (defined in
  `node_enrollment_ext.proto`) for per-project drain. The
  existing `DIRECTIVE_DRAIN_NODE` (ADR-0013) remains available
  for full-node drain scenarios.

## Dependencies

- **ADR-0006** (Pekko gRPC + Pekko Cluster): Enrollment and
  credential exchange happen over the existing gRPC transport.
- **ADR-0007** (Passkey/WebAuthn): Project owners authenticate
  via passkey before generating enrollment tokens.
- **ADR-0013** (Uruk Execution Model): The heartbeat mechanism
  and drain directive are reused for enrollment lifecycle.
- **ADR-0014** (Task State and Working Memory): Task
  redistribution on credential revocation follows the existing
  redistribution model.

## Scope Boundaries

**In scope**:
- Enrollment token lifecycle (create, list, revoke)
- Node enrollment and unenrollment
- Multi-project enrollment with resource quota deduction
- Node credential issuance and rotation
- Per-project resource usage reporting via heartbeat
- Audit trail for enrollment events
- Minimal Project entity (name, owner, enrolled nodes)

**Out of scope**:
- Project team membership and RBAC (future feature)
- Billing and usage metering
- Node hardware verification
- Auto-scaling or auto-enrollment
- Project-level task quota management (covered by ADR-0016 at
  the task-tree level)
- UI/frontend for enrollment management

## Security Considerations

This section satisfies Constitution Principle III (Security by
Default). The enrollment feature introduces the following security
surfaces:

- **Token secrecy**: Enrollment tokens are opaque bearer secrets.
  The raw token is shown once at creation and never stored — only
  a SHA-256 hash is persisted (FR-001, FR-020). Tokens are
  transmitted exclusively over TLS.
- **Token-credential separation**: Enrollment tokens grant access
  only to the `EnrollNode` RPC. They cannot be used for
  heartbeat, task assignment, or any operational RPC (FR-014).
- **Per-project mTLS credentials**: Each enrollment produces a
  unique X.509 client certificate scoped to a single
  node-project pair. Revoking one project's credential does not
  affect others (FR-006, FR-013).
- **Credential rotation**: Operator-initiated rotation with a
  configurable grace period ensures zero-downtime credential
  renewal (FR-012). Forcible revocation with zero grace period
  is available for security incidents (FR-013).
- **Log sanitization**: Token secrets and credential private keys
  MUST NOT appear in any log output. Only opaque identifiers
  (token_id, certificate serial) are permitted (FR-020).
- **Audit trail**: All enrollment lifecycle events (token
  creation, revocation, enrollment, unenrollment, credential
  rotation, credential revocation) are recorded with timestamps
  and actor identity (FR-015, SC-006).
- **Encrypted transport**: All enrollment and post-enrollment
  communication uses TLS (via gRPC/mTLS). No unauthenticated
  endpoints are introduced.
