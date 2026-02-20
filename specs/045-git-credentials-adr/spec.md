# Feature Specification: ADR — Git Credential Sharing Between Control-Plane and Uruks

**Feature Branch**: `045-git-credentials-adr`
**Created**: 2026-02-20
**Status**: Draft
**Input**: User description: "We need to write an ADR regarding the git repository credentials sharing between Uruks and control-plane."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Credential Delivery Protocol Decision (Priority: P1)

As the architecture team, we need a formal ADR that decides how git repository credentials (stored encrypted in the control-plane) are securely delivered to node agents so that Uruks (child processes carrying AI requests) can clone, fetch, and push to project repositories without credentials leaking to logs, environment, or AI working memory.

**Why this priority**: This is the core decision — without a ratified credential delivery protocol, no Uruk can interact with git repositories. Every downstream feature (task execution, code review, PR creation) depends on this.

**Independent Test**: Can be validated by reviewing the ADR against the existing security invariants (mTLS project isolation, fencing token validation, no-credential-in-logs policy) and confirming the chosen approach satisfies all constraints.

**Acceptance Scenarios**:

1. **Given** the existing mTLS per-project transport and encrypted credential storage, **When** the ADR is written, **Then** it describes a credential delivery mechanism that never exposes plaintext credentials in proto messages that are logged or checkpointed.
2. **Given** the dual-path directive delivery (direct RPC + heartbeat fallback), **When** the ADR evaluates delivery options, **Then** it considers at least three alternatives (e.g., dedicated gRPC service, heartbeat-embedded credentials, on-demand askpass) and scores them.
3. **Given** the existing GIT_ASKPASS broker design from ADR-0021, **When** the ADR is written, **Then** it either ratifies, refines, or replaces that design with explicit rationale.

---

### User Story 2 - Credential Lifecycle and Renewal (Priority: P2)

As the architecture team, we need the ADR to address credential lifecycle — how credentials are provisioned before task assignment, renewed when tokens expire during long-running tasks, and revoked when a task completes or an Uruk is unenrolled.

**Why this priority**: Without lifecycle management, credentials would be provisioned once and never rotated, creating a security window. Renewal is essential for tasks that run longer than the git token's TTL.

**Independent Test**: Can be validated by tracing a credential through its full lifecycle (provision → use → renew → revoke) in the ADR's sequence diagrams and confirming no state is left behind after revocation.

**Acceptance Scenarios**:

1. **Given** a long-running Uruk task, **When** the git token expires mid-task, **Then** the ADR describes a renewal mechanism that does not interrupt the task or require re-assignment.
2. **Given** an Uruk that is unenrolled or its task is cancelled, **When** the drain directive is received, **Then** the ADR specifies that credentials are wiped from node-agent memory as part of the drain lifecycle (no separate revocation mechanism).
3. **Given** SSH key credentials with a passphrase, **When** the ADR describes provisioning, **Then** it addresses how the passphrase is delivered alongside the key without exposing either to the AI agent.

---

### User Story 3 - Cross-Platform Credential Broker (Priority: P3)

As the architecture team, we need the ADR to address how the credential broker operates on both Linux (Unix domain sockets) and Windows (named pipes), since Uruks may run on either platform.

**Why this priority**: The initial deployment targets Linux, but Windows support is a stated goal. The ADR should not paint us into a Unix-only corner.

**Independent Test**: Can be validated by confirming the ADR's broker design specifies platform abstractions and does not hard-code Unix-only primitives.

**Acceptance Scenarios**:

1. **Given** the GIT_ASKPASS broker approach, **When** the ADR specifies the IPC mechanism, **Then** it defines both a Unix domain socket path and a Windows named pipe path.
2. **Given** the security requirement that only the Uruk process can access the broker, **When** the ADR describes access control, **Then** it specifies permission models for both platforms (Unix: file permissions 0600; Windows: ACL restricted to process owner).

---

### Edge Cases

- What happens when the control-plane is unreachable during credential renewal? (Broker continues using cached credentials until the next successful heartbeat confirms connectivity; if credentials are expired AND control-plane is unreachable, the git operation fails with a clear error)
- What happens when multiple repositories are configured for the same project? (Broker must serve different credentials based on the repository URL being accessed)
- What happens when credentials are rotated in the control-plane UI while an Uruk is actively using them? (In-flight operations should complete; next git operation gets new credentials)
- What happens when the node agent crashes while holding decrypted credentials in memory? (Credentials are stored using zeroize-on-drop semantics via the `secrecy` crate; no credential material is persisted to disk at any point. On process crash, OS reclaims memory pages.)

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The ADR MUST describe how the control-plane decrypts and transmits git credentials to a specific node agent for use by a specific Uruk
- **FR-002**: The ADR MUST ensure that plaintext credentials never appear in logged proto messages, checkpointed state, or AI agent working memory
- **FR-003**: The ADR MUST define a credential provisioning step that occurs before task assignment, correlated by fencing token
- **FR-004**: The ADR MUST define a credential renewal mechanism for long-running tasks where tokens expire
- **FR-005**: The ADR MUST define credential revocation as part of the existing drain lifecycle — when an Uruk drains (task completion, cancellation, or unenrollment), credentials are wiped during the drain operation
- **FR-006**: The ADR MUST evaluate at least three alternative approaches and score them against security, complexity, and reliability criteria
- **FR-007**: The ADR MUST specify how the credential broker (running in the node-agent process) serves credentials to git processes invoked by Uruks, without exposing them to the Uruk's AI working memory
- **FR-008**: The ADR MUST address multi-repository scenarios where a project has multiple configured repositories with different credentials
- **FR-009**: The ADR MUST specify that credential delivery uses the existing mTLS per-project channel (no new transport)
- **FR-010**: The ADR MUST follow the project's ADR template format (context, decision, consequences)

### Key Entities

- **Git Credential**: A set of authentication material (HTTPS username+token or SSH private key+passphrase) bound to a project repository, stored encrypted at rest
- **Node Agent**: The parent process on a node that spawns and manages Uruks, maintains the mTLS connection to the control-plane, and hosts the credential broker
- **Uruk**: A child process spawned by the node agent that carries requests to AI providers; it invokes git operations but never holds credentials directly
- **Credential Broker**: A service within the node-agent process that holds decrypted credentials in memory and serves them to git processes (invoked by Uruks) via IPC (Unix socket or Windows named pipe)
- **Credential Lease**: A time-bounded authorization for an Uruk to use a specific set of git credentials, tied to a task assignment and fencing token

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The ADR document is complete, follows the project ADR template, and is ratified (merged to main)
- **SC-002**: The ADR evaluates at least 3 alternative credential delivery approaches with a scoring matrix
- **SC-003**: The ADR's chosen approach satisfies all 5 security invariants: no-log, no-checkpoint, no-env, no-working-memory, encrypted-in-transit
- **SC-004**: The ADR includes sequence diagrams covering provision, use, renew, and revoke lifecycle phases
- **SC-005**: The ADR addresses both Linux and Windows platform support for the credential broker

## Security Considerations

Security is the primary concern of this ADR. The five invariants the chosen approach MUST satisfy:

1. **No-log**: Plaintext credentials MUST NOT appear in any logged proto message, application log, or observability event
2. **No-checkpoint**: Credentials MUST NOT be included in task checkpoint/state persistence
3. **No-env**: Credentials MUST NOT be passed via environment variables (visible in `/proc/<pid>/environ`)
4. **No-working-memory**: Credentials MUST NOT enter the Uruk's AI prompt context or working memory (ADR-0014)
5. **Encrypted-in-transit**: Credential delivery MUST use the existing mTLS per-project channel

**New attack surface**: The credential broker introduces an IPC endpoint (Unix socket / Windows named pipe) on each node. Access MUST be restricted to the owning Uruk process only (Unix: `0600` file permissions; Windows: process-owner ACL). The broker socket path MUST be unpredictable per-Uruk to prevent pre-creation attacks.

## Clarifications

### Session 2026-02-20

- Q: What is the credential revocation time bound? → A: Credentials are wiped as part of the existing draining operation — no separate time-bound mechanism. When an Uruk drains (via DIRECTIVE_DRAIN_NODE or DIRECTIVE_UNENROLL_PROJECT), credential cleanup is part of the drain lifecycle.
- Q: Terminology — Uruk vs node-agent? → A: An Uruk is a child process (agent) that carries requests to AI providers. The node-agent is the parent process that spawns Uruks. Credentials flow: control-plane → node-agent → credential broker → git process (invoked by Uruk). The Uruk itself never holds credentials.

## Assumptions

- The existing AES-256-GCM encryption service from feature 044 is the source of truth for credential storage
- The existing mTLS per-project gRPC channel is the transport for credential delivery (no new ports or protocols)
- ADR-0021 (Git Credential Injection) is the starting point; this ADR may ratify, refine, or supersede it
- The ADR does not implement any code — it is a design document only
- Uruks are short-lived processes that do not persist credentials to disk
