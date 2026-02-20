# Research: Git Credential Sharing Alternatives

**Feature**: 045-git-credentials-adr
**Date**: 2026-02-20

## Research Question

How should encrypted git credentials stored in the control-plane be securely delivered to node agents for use by Uruks, given existing constraints (mTLS per-project, fencing tokens, no-credential-in-logs policy)?

## Existing Baseline: ADR-0021 §5

ADR-0021 already defines the credential injection mechanism at the node-agent level:

- **HTTPS**: `GIT_ASKPASS` helper + Unix domain socket broker (`/tmp/orthanc-cred-{uruk_id}`, perms 0600)
- **SSH**: Per-Uruk `ssh-agent` + `memfd_create` (anonymous fd, never touches filesystem)
- **Delivery**: `ProvisionCredentials` RPC before `AssignTask`
- **Rotation**: Proactive at 80% lifetime; reactive on 401/403 via `RenewCredentials`
- **Memory safety**: `secrecy` crate + `Zeroize` on drop; `memfd_secret()` on Linux 5.14+

**What ADR-0021 does NOT cover** (gaps this ADR fills):
1. How the control-plane decides *when* to send credentials (push vs pull)
2. How multi-repository credentials are dispatched (which repo for which git operation?)
3. How credential revocation integrates with the drain lifecycle
4. Cross-platform broker design (Windows named pipes)
5. Credential lease model (duration, renewal triggers, fencing token correlation)

## Alternative Analysis

### Alternative A: Push-on-Provision (Pre-Task Delivery)

**Description**: Control-plane pushes all project repository credentials to the node agent via `ProvisionCredentials` RPC *before* sending `AssignTask`. The node agent's credential broker holds them in memory for the task's lifetime.

**Flow**:
1. Control-plane receives task assignment request
2. Control-plane decrypts credentials from `project_repositories` table
3. Control-plane calls `ProvisionCredentials(uruk_id, task_id, fencing_token, credentials[])` on the mTLS channel
4. Node agent stores credentials in the broker's in-memory map keyed by `(uruk_id, repository_url)`
5. Control-plane calls `AssignTask` — Uruk starts work
6. On drain, broker wipes credentials for that uruk_id

**Pros**:
- Simple: one RPC call provisions everything upfront
- No latency during git operations (credentials already cached)
- Aligns with ADR-0021 §5 design
- Fencing token correlation is straightforward

**Cons**:
- All credentials delivered upfront even if the task never uses git
- Credential exposure window = entire task duration
- Multi-repo: all repos provisioned even if only one is used

**Score**: Security 3/5, Complexity 5/5, Reliability 4/5

### Alternative B: Pull-on-Demand (Lazy Credential Fetch)

**Description**: Node agent fetches credentials from control-plane only when a git operation is first attempted. The broker intercepts the `GIT_ASKPASS` call, checks its cache, and if empty, calls `ProvisionCredentials` on-demand.

**Flow**:
1. Control-plane calls `AssignTask` — Uruk starts work
2. Uruk invokes `git clone` → `GIT_ASKPASS` helper calls broker
3. Broker has no cached credential → broker calls `ProvisionCredentials` RPC to control-plane
4. Control-plane decrypts and returns credentials
5. Broker caches and serves to `GIT_ASKPASS`
6. Subsequent git ops use cache until expiry/drain

**Pros**:
- Minimal exposure window (credentials fetched only when needed)
- Only the actually-used repository's credentials are fetched
- Lower memory footprint for tasks that don't use git

**Cons**:
- Added latency on first git operation (RPC round-trip)
- More complex: broker must handle async credential fetch
- Broker needs its own mTLS context or piggybacks on node-agent's channel
- Risk of failure at git-operation time (control-plane unreachable → git fails)

**Score**: Security 4/5, Complexity 2/5, Reliability 3/5

### Alternative C: Hybrid (Pre-Task Provision + On-Demand Renewal)

**Description**: Control-plane pushes credentials for *all configured repositories* at task provisioning time (like Alternative A), but renewal and re-provisioning (on 401/403 or TTL expiry) happen on-demand via `RenewCredentials` RPC (like Alternative B).

**Flow**:
1. Control-plane decrypts credentials, calls `ProvisionCredentials` with all project repos
2. Control-plane calls `AssignTask` — Uruk starts work
3. Broker serves cached credentials via `GIT_ASKPASS`
4. If credential is rejected (401/403) or TTL expired: broker calls `RenewCredentials`
5. On drain, broker wipes all credentials for that uruk_id

**Pros**:
- Zero latency on first git operation (pre-provisioned)
- Renewal handled gracefully without task interruption
- Simpler than pure pull (no async fetch on critical path)
- Aligns directly with ADR-0021 §5 design

**Cons**:
- All repos provisioned upfront (slight over-provisioning)
- Two RPC patterns to maintain (push + pull)

**Score**: Security 3.5/5, Complexity 4/5, Reliability 5/5

### Alternative D: Heartbeat-Embedded Credentials

**Description**: Embed encrypted credentials in `HeartbeatResponse.directives` using a new directive type `DIRECTIVE_PROVISION_CREDENTIALS`.

**Flow**:
1. Control-plane queues credential provision as a directive
2. Next heartbeat response carries the credentials
3. Node agent extracts and stores in broker

**Pros**:
- Reuses existing directive delivery infrastructure
- No new RPC service needed

**Cons**:
- **REJECTED**: Heartbeat messages are logged for observability (violates FR-002 no-log invariant)
- Heartbeat interval introduces variable latency (30-60s delay)
- Credential size (SSH keys: ~3KB) inflates heartbeat payload
- Heartbeat is per-project, not per-Uruk — cannot target specific task

**Score**: Security 1/5 (disqualifying), Complexity 3/5, Reliability 2/5

## Decision

**Chosen: Alternative C — Hybrid (Pre-Task Provision + On-Demand Renewal)**

**Rationale**:
- Scores highest on reliability (5/5) — no latency on critical path, graceful renewal
- Acceptable security trade-off (credentials in memory for task duration, same as any approach)
- Directly extends the ADR-0021 §5 design without contradicting it
- Alternative D is disqualified on security grounds (logged heartbeat messages)
- Alternative B adds unacceptable complexity and failure risk at git-operation time
- Alternative A lacks renewal, making it incomplete for long-running tasks

## Additional Research: Cross-Platform Broker

### Decision: Platform-Abstracted IPC

- **Linux**: Unix domain socket at `/tmp/orthanc-cred-{uruk_id}` with `0600` permissions
- **Windows**: Named pipe at `\\.\pipe\orthanc-cred-{uruk_id}` with ACL restricted to process owner SID
- **Abstraction**: Rust `trait CredentialBrokerTransport` with `UnixSocketTransport` and `NamedPipeTransport` implementations
- **Rationale**: Both are standard OS-native IPC; no third-party dependencies needed
- **Alternatives considered**: TCP loopback (rejected: no per-process access control), shared memory (rejected: complex lifecycle management)

## Additional Research: Multi-Repository Dispatch

### Decision: URL-Based Credential Routing

- Broker stores credentials keyed by `(uruk_id, repository_url_prefix)`
- `GIT_ASKPASS` helper passes the repository URL to the broker
- Broker matches against stored credentials using longest-prefix match
- If no match found: git operation fails with clear error (not a silent fallback)
- **Rationale**: Simple, deterministic, and supports multiple repos per project without ambiguity
