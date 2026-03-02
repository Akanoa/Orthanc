# Feature Specification: Agent Git Workspace Provisioning

**Feature Branch**: `076-agent-git-workspace`
**Created**: 2026-03-01
**Status**: Draft
**Input**: User description: "To be able to implement a feature the agent needs an access to git repositories. We have planned the working process with ADRs: ADR-0021 (Agent-Git Interaction) and ADR-0024 (Git Credential Sharing). But not materialized the ability to work with git."

## Overview

Agents in Orthanc need to read, modify, and commit code in git repositories to perform their work (writing code, specs, configs, etc.). ADR-0021 designed the full git interaction model (workspace provisioning, git capabilities, credential injection, FileScope enforcement, branch protection, merge coordination) and ADR-0024 refined the credential delivery protocol (hybrid push+pull, lease model, multi-repo dispatch, cross-platform broker, drain-based revocation).

This feature materializes the foundational layer: giving a node agent the ability to clone a git repository into an isolated workspace for a Uruk, and securely inject credentials so that git operations (clone, fetch, push) authenticate without exposing secrets to the AI agent's working memory.

**Scope boundary**: This feature covers workspace provisioning (ADR-0021 ~1), the credential broker (ADR-0021 ~5, ADR-0024 ~1-6), the basic `git_read` capability (ADR-0021 ~11), and `GitOperationEvent` emission for clone/fetch and read operations (ADR-0021 ~12). Advanced capabilities (`git_commit`, `git_merge`, `git_branch`), divergence handling, FileScope enforcement, branch protection, merge coordination, and SSH key injection are deferred to subsequent features.

## Clarifications

### Session 2026-03-01

- Q: What should happen when a long-lived Uruk receives a new task on a different branch of the same repository? → A: Fetch + checkout in the existing workspace. The workspace lifecycle is tied to the agent — it is cleaned up when the agent dies.
- Q: Should this feature include emitting observable events (GitOperationEvent) for git operations? → A: Yes, emit GitOperationEvent to the control plane for clone (as FETCH type) and READ operations. Other operation types (COMMIT, MERGE, BRANCH_CREATE, etc.) deferred to their respective features. Local debug-level logging also included.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Clone a Project Repository for an Agent Task (Priority: P1)

When the control plane assigns a task to an agent (Uruk), the node agent must be able to clone the project's git repository into an isolated workspace so the agent can read source code files. The workspace is provisioned lazily on the first git operation and reused for subsequent operations within the same Uruk lifecycle.

**Why this priority**: Without a git workspace, agents cannot access any project source code. This is the absolute foundation for all git-based agent work.

**Independent Test**: Can be fully tested by assigning a task with a `WorkspaceConfig` to a Uruk, triggering a git clone, and verifying the repository files are present in the workspace directory. Delivers the ability for agents to read project code.

**Acceptance Scenarios**:

1. **Given** a node agent with a registered project that has a configured git repository, **When** a Uruk is assigned a task with a `WorkspaceConfig` specifying the repository URL and branch, **Then** the node agent clones the repository into an isolated directory dedicated to that Uruk.
2. **Given** a Uruk with an already-provisioned workspace, **When** the same Uruk receives a subsequent task on the same repository, **Then** the existing workspace is reused (no re-clone).
3. **Given** a `WorkspaceConfig` with `clone_depth=1`, **When** the workspace is provisioned, **Then** a shallow clone is performed (only the latest commit on the specified branch).
4. **Given** a `WorkspaceConfig` with `clone_depth=0`, **When** the workspace is provisioned, **Then** a full clone is performed (complete history).
5. **Given** a Uruk with an already-provisioned workspace on branch `feature-a`, **When** a new task arrives targeting branch `feature-b` on the same repository, **Then** the workspace runs `git fetch` followed by `git checkout feature-b` instead of re-cloning.

---

### User Story 2 - Securely Deliver Git Credentials to the Node Agent (Priority: P1)

Before assigning a task that requires git access, the control plane must deliver git credentials (HTTPS tokens or SSH keys) to the node agent via the `ProvisionCredentials` gRPC RPC. The credentials are held in an in-memory credential broker on the node agent and are never written to disk, logged, or exposed to the AI agent's prompt context.

**Why this priority**: Without credentials, the clone operation fails on any private repository. Credential security is a non-negotiable requirement per ADR-0021 ~5 and ADR-0024 ~6.

**Independent Test**: Can be tested by calling `ProvisionCredentials` with test credentials, then verifying the broker holds them in memory keyed by `(uruk_id, repository_url)`, and that they are served to a `GIT_ASKPASS` helper process. Credentials must not appear in logs or on disk.

**Acceptance Scenarios**:

1. **Given** a project with a configured HTTPS git repository credential, **When** the control plane calls `ProvisionCredentials` with the credential and a fencing token, **Then** the node agent's credential broker stores the credential in memory keyed by `(uruk_id, repository_url)`.
2. **Given** credentials stored in the broker, **When** a git process spawned by the Uruk invokes `GIT_ASKPASS`, **Then** the askpass helper connects to the broker's IPC endpoint and retrieves the matching credential by repository URL.
3. **Given** credentials stored in the broker, **When** the Uruk's task completes or the node receives a drain directive, **Then** all credential material for that Uruk is zeroized from memory.
4. **Given** a `ProvisionCredentials` request with a fencing token, **When** a subsequent `AssignTask` arrives with a different fencing token, **Then** the broker rejects the stale credentials.

---

### User Story 3 - Read Files from the Git Workspace (Priority: P1)

An agent must be able to read files from its provisioned git workspace. The `git_read` capability allows reading file contents at the current branch HEAD, at a specific commit, or at a tag. Read operations are unscoped (any agent can read any file in the repository).

**Why this priority**: Reading source code is the most basic operation an agent performs. Without it, agents cannot analyze, understand, or plan modifications to the codebase.

**Independent Test**: Can be tested by provisioning a workspace, then invoking `git_read` with various file paths and refs, verifying correct file contents are returned.

**Acceptance Scenarios**:

1. **Given** a Uruk with a provisioned workspace on branch `main`, **When** the agent invokes `git_read` for a file path, **Then** the contents of that file at the branch HEAD are returned.
2. **Given** a Uruk with a provisioned workspace, **When** the agent invokes `git_read` with a specific commit SHA, **Then** the file contents at that commit are returned.
3. **Given** a Uruk with a provisioned workspace, **When** the agent invokes `git_read` for a file that does not exist, **Then** a clear error is returned indicating the file was not found.
4. **Given** a Uruk whose workspace has not been provisioned yet, **When** the agent invokes `git_read`, **Then** the workspace is lazily provisioned (cloned) before the read is performed.

---

### User Story 4 - Credential Renewal for Long-Running Tasks (Priority: P2)

For long-running agent tasks where credentials may expire (e.g., GitHub App installation tokens with 1-hour TTL), the credential broker must proactively renew credentials before expiry and reactively renew on authentication failure (HTTP 401/403).

**Why this priority**: Without renewal, long-running tasks fail mid-execution when tokens expire. This is critical for organizer agents (Architects) that run for extended periods, but can be deferred after the basic provision+use flow works.

**Independent Test**: Can be tested by provisioning a credential with a short TTL, waiting past the 80% renewal threshold, and verifying the broker initiates `RenewCredentials` RPC and updates the cached credential.

**Acceptance Scenarios**:

1. **Given** a credential with a 60-second TTL stored in the broker, **When** 48 seconds have elapsed (80% of TTL), **Then** the broker initiates a `RenewCredentials` RPC to the control plane.
2. **Given** a credential that has been renewed, **When** a git process invokes `GIT_ASKPASS`, **Then** the fresh credential is served.
3. **Given** a git operation that fails with HTTP 401, **When** the askpass helper reports the failure to the broker, **Then** the broker initiates reactive renewal and retries serving the credential.
4. **Given** the control plane is unreachable during renewal, **When** the broker's retry attempts are exhausted, **Then** the broker continues serving the cached credential (which may be rejected by the git server, causing a clear authentication error).

---

### User Story 5 - Multi-Repository Credential Dispatch (Priority: P3)

A project may have multiple configured git repositories (e.g., application code + infrastructure config). The credential broker must dispatch the correct credential based on the repository URL being accessed, using longest-prefix matching.

**Why this priority**: Most initial deployments will use a single repository per project. Multi-repo support is important for production readiness but not required for an MVP.

**Independent Test**: Can be tested by provisioning credentials for two different repository URLs, then invoking `GIT_ASKPASS` for each URL and verifying the correct credential is returned for each.

**Acceptance Scenarios**:

1. **Given** credentials provisioned for `https://gitlab.com/org/app.git` and `https://gitlab.com/org/infra.git`, **When** a git operation targets `https://gitlab.com/org/app.git`, **Then** the broker serves the credential for `app.git`.
2. **Given** credentials provisioned for `https://gitlab.com/org/app.git`, **When** a git operation targets `https://gitlab.com/org/other.git`, **Then** the broker returns a "no credentials configured" error.

---

### Edge Cases

- What happens when the git clone fails due to network issues? The node agent retries with exponential backoff (1s, 2s, 4s, 8s, 16s, max 5 retries). If all retries fail, the workspace provisioning fails and the task reports an error.
- What happens when the repository URL is invalid or the repository does not exist? The clone fails with a clear error message (repository not found / access denied) and the task cannot proceed.
- What happens when disk space is insufficient for a clone? The clone fails and the error is reported. The node agent does not attempt to free space automatically.
- What happens when a Uruk exits (task-scoped executor)? The workspace directory is cleaned up along with the Uruk process teardown.
- What happens when the `GIT_ASKPASS` broker socket/pipe is not available? The git operation fails with a credential error. The broker's IPC endpoint is created before any git operation is attempted.
- What happens when two Uruks on the same node need workspaces for the same repository? Each Uruk gets its own isolated clone. Workspaces are never shared between Uruks.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The node agent MUST clone a git repository into an isolated directory when a Uruk first needs git access (lazy provisioning).
- **FR-002**: The node agent MUST support both shallow clones (`--depth 1`) and full clones based on the `clone_depth` field in `WorkspaceConfig`.
- **FR-002a**: When a Uruk with an existing workspace receives a new task on a different branch of the same repository, the node agent MUST fetch and checkout the new branch instead of re-cloning. The workspace lifecycle is tied to the agent — it is destroyed when the agent exits.
- **FR-003**: The control plane MUST deliver git credentials to the node agent via the `ProvisionCredentials` gRPC RPC before sending `AssignTask`.
- **FR-004**: The node agent MUST hold credentials exclusively in memory, never writing them to disk, logs, environment variables, or checkpoint state.
- **FR-005**: The node agent MUST provide credentials to git processes via a `GIT_ASKPASS` helper that communicates with an in-memory credential broker over a local IPC channel (Unix domain socket on Linux, named pipe on Windows).
- **FR-006**: The credential broker MUST restrict IPC endpoint access to the node agent's OS user (Unix socket `0600` permissions, Windows ACL restricted to process owner SID).
- **FR-007**: The credential broker MUST support credential renewal via the `RenewCredentials` gRPC RPC, both proactively (at 80% of TTL) and reactively (on HTTP 401/403 from the git server).
- **FR-008**: The credential broker MUST dispatch credentials by repository URL using longest-prefix matching to support multi-repository projects.
- **FR-009**: The credential broker MUST zeroize all credential material from memory when a Uruk's task completes, when a drain directive is received, or when credentials are replaced by renewal.
- **FR-010**: The `git_read` capability MUST allow agents to read file contents from the workspace at branch HEAD, at a specific commit SHA, or at a tag.
- **FR-011**: The `git_read` capability MUST lazily provision the workspace if it has not been provisioned yet.
- **FR-012**: The node agent MUST validate fencing token correlation between `ProvisionCredentials` and `AssignTask` to prevent stale credential usage.
- **FR-013**: The node agent MUST retry failed git network operations (clone, fetch) with exponential backoff (1s, 2s, 4s, 8s, 16s, max 5 retries with ~25% jitter).
- **FR-014**: The `GIT_ASKPASS` helper MUST be set only on individual git process commands (via process-level environment), never in the Uruk's global environment.
- **FR-015**: The node agent MUST set `GIT_TRACE=0` on all git process commands to prevent git from logging credential exchanges.
- **FR-016**: The node agent MUST log workspace provisioning events (clone start, clone complete, branch switch, cleanup) and credential broker events (provision, renewal, wipe) at debug level.
- **FR-017**: The node agent MUST emit a `GitOperationEvent` (type FETCH) to the control plane via the existing `ObservabilityService` after each workspace clone or fetch operation, recording outcome, timing, branch, and uruk/task/correlation IDs.
- **FR-018**: The node agent MUST emit a `GitOperationEvent` (type READ) to the control plane after each `git_read` invocation, recording the ref and file paths accessed. Read events MAY be sampled under high volume.

### Key Entities

- **GitWorkspace**: An isolated clone of a git repository on a node, bound to a specific Uruk. States: UNPROVISIONED, CLONING, READY. Contains the repository path, branch, clone depth, and workspace directory path.
- **CredentialLease**: An in-memory record in the credential broker holding credentials for a specific `(uruk_id, repository_url)` pair. States: ACTIVE, RENEWING, WIPED. Contains credential material (HTTPS token or SSH key), fencing token, TTL, and timestamps. Uses `secrecy` crate for zeroize-on-drop.
- **CredentialBrokerTransport**: Platform abstraction for the IPC channel between the askpass helper and the credential broker. Implementations: Unix domain socket (Linux), named pipe (Windows).
- **WorkspaceConfig**: Configuration delivered with task assignment specifying repository URL, branch, commit ref, clone depth, and file scope.

## Assumptions

- `git >= 2.30` is available on PATH on every node agent (reasonable for Linux servers and containers).
- The `project_repositories` table (migration V019, feature 044) already stores encrypted git credentials for projects.
- The existing mTLS gRPC channel between control plane and node agent (ADR-0017/0018) is available for `CredentialService` RPCs.
- The `secrecy` crate is available for Rust credential handling (zeroize-on-drop memory safety).
- For this feature, only HTTPS credential injection is implemented. SSH key injection (per-Uruk `ssh-agent` with `memfd_create`) is deferred to a follow-up feature.
- The `GIT_ASKPASS` helper is a separate minimal binary compiled alongside the node agent.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An agent can read any file from its project's git repository within 5 seconds of the first `git_read` invocation (including lazy clone time for small repositories).
- **SC-002**: Credential material never appears in application logs, git trace output, process environment listings, or serialized task state (verifiable via log/memory audit).
- **SC-003**: The credential broker correctly dispatches credentials for 2+ repository URLs configured on the same project, with zero cross-contamination.
- **SC-004**: Credentials are zeroized from memory within 1 second of Uruk task completion or drain directive.
- **SC-005**: Long-running tasks (>1 hour) continue operating without interruption when credential renewal succeeds transparently.
- **SC-006**: Failed git network operations are retried with backoff, and workspace provisioning succeeds on transient network errors that resolve within the retry window.
- **SC-007**: The credential broker's IPC endpoint is accessible only to the node agent's OS user (verified via permission checks on Unix and ACL on Windows).
