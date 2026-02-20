# 0024: Git Credential Sharing Between Control-Plane and Node Agents

**Status**: Proposed
**Date**: 2026-02-20
**Feature**: 045-git-credentials-adr
**Depends on**: ADR-0017 (Node Enrollment), ADR-0018 (Node-to-Control-Plane Communication), ADR-0021 (Agent-Git Interaction)
**Refines**: ADR-0021 §5 (Credential Injection)

## Context

ADR-0021 §5 established the foundational credential injection
architecture: a `GIT_ASKPASS` broker over Unix sockets for HTTPS
tokens, per-Uruk `ssh-agent` with `memfd_create` for SSH keys, and
a `CredentialService` gRPC contract with three RPCs
(`ProvisionCredentials`, `RenewCredentials`, `RevokeCredentials`).
Feature 044 implemented AES-256-GCM encrypted credential storage
in the `project_repositories` table (migration V019).

However, ADR-0021 left five operational gaps that must be resolved
before implementation:

1. **Delivery timing**: ADR-0021 states credentials are provisioned
   "before `AssignTask`" but does not specify whether the control-plane
   pushes them proactively or the node agent pulls on demand. The
   choice affects latency, failure modes, and security exposure window.

2. **Multi-repository dispatch**: A project may have multiple
   configured repositories (e.g., application code + infrastructure
   config). ADR-0021's broker design assumes one credential per Uruk;
   it does not specify how the broker routes credentials when a single
   Uruk accesses multiple repositories.

3. **Drain-based revocation**: ADR-0021 defines `RevokeCredentials`
   as a separate RPC, but the drain lifecycle (ADR-0018:
   `DIRECTIVE_DRAIN_NODE`, `DIRECTIVE_UNENROLL_PROJECT`) already
   provides a natural revocation trigger. The interaction between
   explicit revocation and drain-based cleanup is unspecified.

4. **Cross-platform broker**: ADR-0021's broker uses Unix domain
   sockets (`/tmp/orthanc-cred-{uruk_id}`, permissions `0600`).
   Windows support — a stated project goal — requires named pipes
   with a different access control model. No platform abstraction
   is defined.

5. **Credential lease model**: The relationship between a credential's
   lifetime, the fencing token (ADR-0014), and the task assignment is
   implicit. There is no formal state machine for credential leases,
   no defined renewal triggers, and no specification of what happens
   when a fencing token is superseded while credentials are in use.

This ADR fills these gaps. It refines the protocol semantics of the
existing `CredentialService` contract without changing the wire
format — the three RPCs and their message structures remain as
defined in ADR-0021. The deliverable is a design document; no code,
migrations, or proto changes are introduced.

## Decision

### §1 — Credential Delivery Protocol

The system uses a **hybrid** approach: pre-task provision via
`ProvisionCredentials` RPC combined with on-demand renewal via
`RenewCredentials` RPC.

**Pre-task provision (push)**: The control-plane pushes credentials
for all configured project repositories to the node agent *before*
sending `AssignTask`. This ensures zero latency on the first git
operation — credentials are already cached in the broker when the
Uruk starts work. The `ProvisionCredentials` request carries a
fencing token that must match the subsequent `AssignTask`, binding
the credential lease to the correct task assignment.

**On-demand renewal (pull)**: When a credential expires (TTL-based)
or is rejected by the git server (HTTP 401/403), the broker
initiates a `RenewCredentials` RPC to the control-plane. The
control-plane decrypts a fresh credential from the
`project_repositories` table and returns it. This handles long-running
tasks where tokens expire mid-execution without interrupting the
Uruk's work.

**Why hybrid**: Push-only (Alternative A) lacks renewal for
long-running tasks. Pull-only (Alternative B) adds latency on the
critical path and increases failure risk at git-operation time.
The hybrid approach scores highest on reliability (5/5) while
maintaining acceptable complexity (4/5). See Alternatives Considered
for the full scoring matrix.

**Happy-path sequence — Provision + Use**:

```
Control-Plane              Node Agent                Uruk Process
     │                         │                          │
     │  ProvisionCredentials   │                          │
     │  (uruk_id, task_id,     │                          │
     │   fencing_token,        │                          │
     │   credentials[])        │                          │
     ├────────────────────────►│                          │
     │                         │  Store in broker         │
     │                         │  keyed by (uruk_id, url) │
     │  AssignTask             │                          │
     │  (task_id,              │                          │
     │   fencing_token, ...)   │                          │
     ├────────────────────────►│                          │
     │                         │  Spawn Uruk              │
     │                         ├─────────────────────────►│
     │                         │                          │
     │                         │              git clone   │
     │                         │  GIT_ASKPASS ◄───────────┤
     │                         │  (repo URL)              │
     │                   Broker│                          │
     │                   match │                          │
     │                   URL,  │                          │
     │                   serve │                          │
     │                   token │                          │
     │                         ├─────────────────────────►│
     │                         │  credential via stdout   │
     │                         │                          │
     │                         │         git clone OK     │
     │                         │◄─────────────────────────┤
```

**Fencing token correlation**: The `ProvisionCredentials` request
includes the same fencing token that will appear in the subsequent
`AssignTask`. The broker validates this correlation: if an
`AssignTask` arrives with a fencing token that has no matching
credential provision, the task is rejected. If a stale
`ProvisionCredentials` arrives with a superseded fencing token,
the broker discards it. This prevents credential leaks from
cancelled or reassigned tasks.

### §2 — Credential Lease Model

A credential lease is a runtime concept held exclusively in the
node agent's credential broker memory. It is never persisted to
disk, database, or checkpoint state.

**Lease entity** (in-memory):

| Field | Type | Description |
|-------|------|-------------|
| uruk_id | string | The Uruk this lease is bound to |
| task_id | string | The task assignment this lease correlates with |
| fencing_token | uint64 | Validates lease is for current assignment |
| repository_url | string | The git repository URL these credentials authenticate |
| credential_type | enum (HTTPS, SSH) | Type of authentication material |
| https_username | secret string | HTTPS username (if HTTPS type) |
| https_token | secret string | HTTPS token/PAT (if HTTPS type) — zeroized on drop |
| ssh_private_key | secret bytes | SSH private key PEM (if SSH type) — zeroized on drop |
| ssh_passphrase | secret string | SSH key passphrase (if SSH type) — zeroized on drop |
| provisioned_at | timestamp | When credentials were received from control-plane |
| expires_at | timestamp (optional) | When the credential becomes invalid |

All secret fields use the `secrecy` crate (`SecretString`,
`SecretVec<u8>`) with `Zeroize` on drop, ensuring credential
material is wiped from memory when the lease is released.

**State transitions**:

```
                    ProvisionCredentials RPC
                           │
                           ▼
                     ┌──────────┐
                     │  ACTIVE  │◄──── RenewCredentials (refreshes token/key)
                     └────┬─────┘
                          │
              ┌───────────┼───────────┐
              │           │           │
         drain       task complete   401/403
         directive    (normal end)   (reactive)
              │           │           │
              ▼           ▼           ▼
         ┌─────────┐ ┌─────────┐ ┌──────────┐
         │  WIPED  │ │  WIPED  │ │ RENEWING │
         └─────────┘ └─────────┘ └────┬─────┘
                                      │
                                      ▼
                                ┌──────────┐
                                │  ACTIVE  │ (new credentials)
                                └──────────┘
```

- **ACTIVE**: Credentials are in broker memory, available to
  `GIT_ASKPASS` and `ssh-agent`. The broker serves requests for
  the associated `(uruk_id, repository_url)` pair.
- **RENEWING**: Old credentials expired or rejected. A
  `RenewCredentials` RPC is in flight. During this state, the
  broker queues incoming `GIT_ASKPASS` requests (with a short
  timeout) rather than failing immediately, allowing the renewal
  to complete transparently.
- **WIPED**: Credentials are zeroized via the `secrecy` crate's
  `Zeroize` trait and removed from the broker's map. The lease is
  terminated. Any subsequent `GIT_ASKPASS` request for this
  `(uruk_id, repository_url)` receives a "no credentials available"
  error.

**Fencing token binding**: The broker rejects any credential
operation where the fencing token does not match the currently
active lease. This prevents:
- A stale Uruk (whose task was reassigned) from using credentials
  provisioned for the new assignee.
- A `RenewCredentials` response for an old task from overwriting
  credentials for a new task.

### §3 — Multi-Repository Dispatch

A project may configure multiple git repositories (e.g., application
code at `https://gitlab.com/org/app.git` and infrastructure config
at `https://gitlab.com/org/infra.git`). The `ProvisionCredentials`
RPC delivers credentials for *all* configured repositories in a
single call.

**Broker storage**: Credentials are stored in a map keyed by
`(uruk_id, repository_url_prefix)`. Each entry holds the full
credential lease for that repository.

**URL-based routing**: When `GIT_ASKPASS` is invoked, the helper
passes the repository URL being accessed. The broker matches it
against stored credentials using **longest-prefix match**:

1. Normalize the request URL (strip trailing slashes, lowercase
   the host).
2. For each stored credential whose `repository_url` is a prefix
   of the request URL, select the one with the longest prefix.
3. Serve the matched credential.
4. If no match: return an error to `GIT_ASKPASS`, causing the git
   operation to fail with a clear "no credentials configured for
   this repository" message.

**Why longest-prefix**: Simple, deterministic, and handles cases
where a more specific URL (e.g., a fork) should override a broader
match. No ambiguity — there is always exactly one longest prefix
or no match.

**Multi-repo sequence**:

```
Control-Plane              Node Agent / Broker         Uruk
     │                         │                          │
     │  ProvisionCredentials   │                          │
     │  credentials[           │                          │
     │    {url: repoA, ...},   │                          │
     │    {url: repoB, ...}    │                          │
     │  ]                      │                          │
     ├────────────────────────►│                          │
     │                         │  Store:                  │
     │                         │  (uruk, repoA) -> credA  │
     │                         │  (uruk, repoB) -> credB  │
     │                         │                          │
     │                         │         git clone repoA  │
     │                         │  GIT_ASKPASS ◄───────────┤
     │                         │  match repoA -> credA    │
     │                         ├─────────────────────────►│
     │                         │                          │
     │                         │         git push repoB   │
     │                         │  GIT_ASKPASS ◄───────────┤
     │                         │  match repoB -> credB    │
     │                         ├─────────────────────────►│
```

### §4 — Credential Lifecycle

The credential lifecycle follows four phases: provision, use,
renew, and drain-wipe. Renewal is integrated into the existing
task execution flow without interruption.

**Phase 1 — Provision**: The control-plane calls
`ProvisionCredentials` before `AssignTask` (§1). The broker
creates ACTIVE leases for all provided credentials. If credentials
for the same `(uruk_id, repository_url)` already exist (e.g., from
a previous task), they are wiped before the new ones are stored.

**Phase 2 — Use**: During task execution, the Uruk invokes git
operations. Each git process triggers `GIT_ASKPASS` (HTTPS) or
uses `SSH_AUTH_SOCK` (SSH). The broker serves credentials from
the active lease without the Uruk or its AI agent ever seeing
the credential material.

**Phase 3 — Renewal**: Two renewal triggers exist:

- **Proactive renewal** (TTL-based): A background Tokio task in
  the broker monitors `expires_at` for each active lease. At
  **80% of the credential's TTL** (e.g., 48 minutes for a 60-minute
  GitHub App installation token), the broker initiates a
  `RenewCredentials` RPC. The lease transitions to RENEWING. On
  success, the fresh credential replaces the old one and the lease
  returns to ACTIVE. On failure, the broker retries with exponential
  backoff (1s, 2s, 4s — max 3 retries) before letting the
  credential expire.

- **Reactive renewal** (401/403): If a git operation fails with
  an authentication error, the `GIT_ASKPASS` helper reports the
  failure to the broker. The broker initiates `RenewCredentials`,
  waits for the response (with a 10-second timeout), and retries
  serving the credential. The git process retries the operation
  transparently.

**Renewal sequence (reactive)**:

```
Uruk                   Broker                  Control-Plane
  │                      │                          │
  │  git push            │                          │
  │  GIT_ASKPASS ───────►│                          │
  │                      │  Serve cached token      │
  │◄─────────────────────┤                          │
  │                      │                          │
  │  git: HTTP 401       │                          │
  │  GIT_ASKPASS ───────►│                          │
  │  (with 401 flag)     │                          │
  │                      │  RenewCredentials        │
  │                      │  (uruk_id, task_id,      │
  │                      │   fencing_token, url)    │
  │                      ├─────────────────────────►│
  │                      │                          │
  │                      │  Fresh credential        │
  │                      │◄─────────────────────────┤
  │                      │  Update lease -> ACTIVE  │
  │                      │  Serve fresh token       │
  │◄─────────────────────┤                          │
  │                      │                          │
  │  git push OK         │                          │
```

**Phase 4 — Drain-Wipe**: Credential revocation is tied to the
existing drain lifecycle — there is no separate time-bound
revocation mechanism. When a drain directive is received
(`DIRECTIVE_DRAIN_NODE` or `DIRECTIVE_UNENROLL_PROJECT` via
heartbeat response), the node agent enters draining state
(ADR-0018). As part of the drain operation:

1. The broker marks all leases for the affected Uruk(s) as WIPED.
2. All secret fields are zeroized via the `secrecy` crate's
   `Zeroize` trait.
3. The lease entries are removed from the broker's map.
4. Any in-flight `RenewCredentials` RPCs are cancelled.
5. Subsequent `GIT_ASKPASS` requests receive "no credentials
   available", causing git operations to fail (expected behavior
   during drain).

The `RevokeCredentials` RPC defined in ADR-0021 is retained as a
protocol-level escape hatch for explicit revocation outside the
drain lifecycle (e.g., emergency credential rotation triggered by
the control-plane). In normal operation, drain-based cleanup is
the primary revocation mechanism.

**Drain-wipe sequence**:

```
Control-Plane              Node Agent                Uruk
     │                         │                          │
     │  HeartbeatResponse      │                          │
     │  directive:             │                          │
     │  UNENROLL_PROJECT       │                          │
     ├────────────────────────►│                          │
     │                         │                          │
     │                         │  Enter draining state    │
     │                         │  Signal Uruk to finish   │
     │                         │  current step            │
     │                         ├─────────────────────────►│
     │                         │                          │
     │                         │  Broker: wipe all        │
     │                         │  credentials for         │
     │                         │  affected uruk_id(s)     │
     │                         │  (zeroize + remove)      │
     │                         │                          │
     │                         │         Uruk completes   │
     │                         │◄─────────────────────────┤
     │                         │                          │
     │                         │  Uruk exits              │
```

**Edge case — Control-plane unreachable during renewal**: If the
control-plane is unreachable when `RenewCredentials` is called, the
broker continues serving the cached (potentially expired) credential.
The git server will reject it if it is truly expired, causing the git
operation to fail with a clear authentication error. The broker
retries renewal on subsequent `GIT_ASKPASS` invocations. When
connectivity is restored (confirmed by the next successful heartbeat),
renewal proceeds normally.

**Edge case — Credential rotation in control-plane UI**: If
credentials are rotated in the control-plane while an Uruk is
actively using them, in-flight git operations complete with the old
credential. The next git operation triggers `GIT_ASKPASS`, and if the
old credential is rejected (401/403), reactive renewal fetches the
new credential. No task interruption occurs.

### §5 — Cross-Platform Credential Broker

The credential broker runs inside the node-agent process and serves
credentials to git processes spawned by Uruks via IPC. The IPC
mechanism is platform-specific, abstracted behind a common trait.

**Trait abstraction**:

```
trait CredentialBrokerTransport {
    fn bind(uruk_id: &str) -> Result<Self>
    fn accept() -> Result<Stream>
    fn path() -> String
    fn cleanup()
}
```

Two implementations:

**Linux — Unix Domain Socket**:

- **Path**: `/tmp/orthanc-cred-{uruk_id}` (consistent with ADR-0021 §5)
- **Permissions**: `0600` (owner-only read/write). The socket file is
  created by the node-agent process, which runs as the same OS user
  as the Uruk child process. No other user can connect.
- **Path unpredictability**: The `uruk_id` component is a UUID,
  making the socket path unpredictable. This prevents pre-creation
  attacks where a malicious process creates a socket at a known path
  before the broker.
- **Cleanup**: Socket file is removed when the Uruk exits or when
  the lease is wiped. The broker also removes stale socket files on
  startup (leftover from crashes).

**Windows — Named Pipe**:

- **Path**: `\\.\pipe\orthanc-cred-{uruk_id}`
- **ACL**: Restricted to the process owner's SID. The named pipe is
  created with a security descriptor that grants access only to the
  user account running the node-agent process. The `windows-acl`
  crate (or equivalent) sets the DACL to deny all access except to
  the owner SID.
- **Path unpredictability**: Same UUID-based naming as Unix, preventing
  pipe name squatting.
- **Instance limit**: Single-instance pipe (`FILE_FLAG_FIRST_PIPE_INSTANCE`)
  to prevent another process from creating additional instances of
  the same pipe name.

**GIT_ASKPASS helper binary**:

The `GIT_ASKPASS` helper is a minimal binary (separate from the node
agent) that:

1. Reads the broker IPC path from a command-line argument or a
   well-known per-Uruk file.
2. Connects to the broker's IPC endpoint (Unix socket or named pipe).
3. Sends the repository URL (extracted from git's prompt).
4. Receives the credential (username or password, depending on
   what git is asking for).
5. Prints the credential to stdout and exits.

The helper is set as `GIT_ASKPASS` only on individual git process
commands via `std::process::Command::env()` — never in the Uruk's
global environment. This ensures:
- The helper path is not visible in `/proc/<pid>/environ`.
- Other processes spawned by the Uruk do not inherit the helper.
- The AI agent cannot discover or invoke the helper.

**SSH credential broker**:

For SSH-authenticated repositories, the broker manages a per-Uruk
`ssh-agent` instance (consistent with ADR-0021 §5). On Linux, the
private key is loaded via `memfd_create()` (anonymous in-memory file
descriptor). On Windows, the key is held in process memory and
loaded into the SSH agent via `ssh-add` from a temporary named pipe
that is immediately closed after loading. `SSH_AUTH_SOCK` is set
only on git CLI commands, not in the Uruk's global environment.

### §6 — Security Invariants

Five security invariants govern credential handling throughout the
system. Each invariant has a specific enforcement mechanism.

**Invariant 1 — No-Log**: Plaintext credentials MUST NOT appear in
any logged proto message, application log, or observability event.

- *Enforcement*: `ProvisionCredentials` and `RenewCredentials`
  responses carry credentials in fields marked with
  `[(sensitive) = true]` in the proto definition. The logging
  framework redacts fields with this annotation. Additionally,
  `GIT_TRACE=0` is set on all git process commands to prevent git
  from logging credential exchanges. Credential-embedded URLs
  (e.g., `https://user:token@host/repo`) are never constructed —
  the `GIT_ASKPASS` mechanism ensures credentials flow through the
  broker, not through the URL.

**Invariant 2 — No-Checkpoint**: Credentials MUST NOT be included
in task checkpoint or state persistence.

- *Enforcement*: The credential lease is held in the broker's
  in-memory map, which is separate from the Uruk's task state. The
  `CredentialLease` struct does not implement `Serialize` (and
  cannot, because `SecretString` deliberately does not implement
  `Serialize`). Checkpoint serialization (ADR-0014) operates on
  the task's working memory, which never contains credential
  material.

**Invariant 3 — No-Env**: Credentials MUST NOT be passed via
environment variables.

- *Enforcement*: `GIT_ASKPASS` and `SSH_AUTH_SOCK` are set only on
  individual git process commands via
  `std::process::Command::env()`, not in the Uruk's process
  environment. The credential itself never appears in any
  environment variable — it flows through the IPC broker (Unix
  socket or named pipe). The only environment variables set are
  paths to the helper binary and the SSH agent socket, neither of
  which is a secret.

**Invariant 4 — No-Working-Memory**: Credentials MUST NOT enter
the Uruk's AI prompt context or working memory (ADR-0014).

- *Enforcement*: The credential broker is a component of the
  node-agent process, not the Uruk process. The Uruk invokes git
  operations via capability execution (ADR-0015), which spawns git
  CLI commands with `GIT_ASKPASS` configured. The AI agent's ReAct
  loop (ADR-0019) sees the git operation result (success/failure,
  commit SHA) but never the credential material. The
  `CapabilityContext` struct that bridges capabilities and the AI
  agent does not include credential fields.

**Invariant 5 — Encrypted-in-Transit**: Credential delivery MUST
use the existing mTLS per-project channel.

- *Enforcement*: `ProvisionCredentials` and `RenewCredentials` are
  RPCs on the `CredentialService`, which runs on the per-project
  mTLS gRPC channel established during node enrollment (ADR-0017).
  No new transport, port, or protocol is introduced. The mTLS
  certificate binds the channel to a specific project, ensuring
  credentials cannot be delivered to the wrong project's node
  registration.

**New attack surface — Broker IPC endpoint**: The credential broker
introduces an IPC endpoint (Unix socket or Windows named pipe) on
each node. Mitigations:

- **Access restriction**: Unix `0600` permissions; Windows ACL
  restricted to process owner SID (§5).
- **Path unpredictability**: UUID-based path prevents pre-creation
  attacks.
- **Single-instance pipe** (Windows): `FILE_FLAG_FIRST_PIPE_INSTANCE`
  prevents additional pipe instances.
- **Lifetime scoping**: IPC endpoint exists only for the duration
  of the Uruk's task assignment. It is cleaned up during drain-wipe
  (§4).

## Consequences

### What Becomes Easier

- **Zero-latency git operations**: Pre-task credential provisioning
  eliminates the round-trip delay that a pure pull-on-demand approach
  would introduce on the first git operation.

- **Transparent credential renewal**: Long-running tasks (common for
  organizer Uruks handling multi-step features) benefit from automatic
  proactive and reactive renewal without task interruption.

- **Multi-repository workflows**: URL-based dispatch in the broker
  allows a single Uruk to work with multiple repositories (e.g.,
  application code + infrastructure config) without additional
  configuration per git operation.

- **Clean credential revocation**: Tying revocation to the existing
  drain lifecycle avoids a separate revocation subsystem. When a
  node drains, credentials are cleaned up as part of the same atomic
  operation that cleans up tasks.

- **Cross-platform deployment**: The trait-abstracted broker design
  enables Windows node agents without changing the credential
  delivery protocol or control-plane logic.

### What Becomes Harder

- **Broker complexity**: The credential broker combines multiple
  responsibilities (IPC server, credential cache, renewal scheduler,
  URL routing, platform abstraction). This is the most complex
  component in the node agent's credential path and requires
  thorough testing on both platforms.

- **Dual renewal paths**: Maintaining both proactive (TTL-based) and
  reactive (401/403) renewal paths increases the testing surface.
  Both paths must produce identical broker state transitions and
  handle concurrent renewal attempts gracefully.

- **Over-provisioning**: All project repository credentials are
  delivered at task provisioning time, even if the task only accesses
  one repository. For projects with many repositories, this
  increases the credential exposure window. The trade-off is
  acceptable because the exposure is limited to broker memory
  (never disk) and bounded by the task's lifetime.

## Alternatives Considered

Four alternative approaches were evaluated:

### Alternative A: Push-on-Provision (Pre-Task Delivery Only)

Control-plane pushes all credentials before `AssignTask`. No renewal
mechanism.

- **Pros**: Simplest implementation (one RPC call), zero latency,
  direct alignment with ADR-0021.
- **Cons**: No renewal for long-running tasks where tokens expire.
  Incomplete for production use.
- **Score**: Security 3/5, Complexity 5/5, Reliability 4/5

### Alternative B: Pull-on-Demand (Lazy Credential Fetch)

Broker fetches credentials from control-plane only when a git
operation is first attempted.

- **Pros**: Minimal exposure window, only fetches what is used.
- **Cons**: Added latency on first git operation (RPC round-trip).
  More complex broker (async fetch on critical path). Risk of
  failure at git-operation time if control-plane is unreachable.
- **Score**: Security 4/5, Complexity 2/5, Reliability 3/5

### Alternative C: Hybrid — Pre-Task Provision + On-Demand Renewal (Chosen)

Push all credentials before task assignment; renew on-demand when
tokens expire or are rejected.

- **Pros**: Zero latency on first operation, graceful renewal,
  simpler than pure pull, directly extends ADR-0021 design.
- **Cons**: All repos provisioned upfront (slight over-provisioning),
  two RPC patterns to maintain.
- **Score**: Security 3.5/5, Complexity 4/5, Reliability 5/5

### Alternative D: Heartbeat-Embedded Credentials

Embed encrypted credentials in `HeartbeatResponse.directives`.

- **Pros**: Reuses existing directive infrastructure, no new RPC.
- **Cons**: **Disqualified** — heartbeat messages are logged for
  observability, violating the no-log invariant (FR-002). Heartbeat
  interval introduces 30-60s latency. Credential size inflates
  heartbeat payload. Heartbeat is per-project, not per-Uruk.
- **Score**: Security 1/5 (disqualifying), Complexity 3/5,
  Reliability 2/5

### Scoring Matrix

| Criterion | Weight | A: Push | B: Pull | C: Hybrid | D: Heartbeat |
|-----------|--------|---------|---------|-----------|--------------|
| Security | 35% | 3 | 4 | 3.5 | 1 (DQ) |
| Complexity | 30% | 5 | 2 | 4 | 3 |
| Reliability | 35% | 4 | 3 | 5 | 2 |
| **Weighted** | | **3.95** | **2.95** | **4.13** | **1.95** |

**Decision**: Alternative C (Hybrid) scores highest overall and
provides the best reliability — the most critical attribute for a
credential delivery system that must not fail during task execution.

## Constitution Compliance

| Principle | Status | Evidence |
|-----------|--------|---------|
| **I. Incremental Complexity** | PASS | ADR is self-contained, no code dependencies. Delivers a ratified design document that refines existing ADR-0021 semantics without introducing new infrastructure. The hybrid approach is a minimal extension of the existing push model. |
| **II. Contract-First Design** | PASS | Refines semantics of the existing `CredentialService` gRPC contract from ADR-0021. Wire format unchanged — no breaking change, no version bump needed. No new REST endpoints, proto services, or message types are introduced. |
| **III. Security by Default** | PASS | Core topic of this ADR. Five security invariants (§6) with explicit enforcement mechanisms. Credential broker access restricted by OS-level permissions. `secrecy` crate with `Zeroize` on drop for memory safety. Drain-based revocation ensures no credential material outlives its task. |
| **IV. Technology Agnosticism** | PASS | ADR describes protocol-level design. Platform-specific details (Unix sockets vs Windows named pipes) are abstracted behind a trait. No coupling to a specific git hosting provider — the broker serves credentials regardless of whether the repository is on GitHub, GitLab, or Gitea. |
| **V. Distributed Resilience** | PASS | Addresses failure modes: control-plane unreachable (broker uses cached credentials, fails clearly when expired), node crash (OS reclaims memory, `secrecy`/`Zeroize` ensures no credential material persists), credential expiry (proactive + reactive renewal), drain (atomic wipe). |
| **VI. Formal Verification** | PASS (de minimis) | This ADR does not alter protocol state transitions — it refines credential delivery within the existing dispatch pipeline. The credential lease state machine (§2) is a local broker concern with three states, not a distributed protocol requiring TLA+ specification. |
