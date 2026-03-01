# Research: Agent Git Workspace Provisioning

**Feature**: 076-agent-git-workspace
**Date**: 2026-03-01

## R-001: Credential Delivery Direction

**Decision**: Pull model — node agent calls control plane to fetch credentials.

**Rationale**: The current architecture has the node agent connecting OUT to the control plane (as gRPC client). The control plane cannot initiate calls to node agents. ADR-0021/0024 describe a "push" model (`ProvisionCredentials` CP→Node) which assumes bidirectional reachability. Since this doesn't exist today, we adapt to a pull model where the node agent requests credentials from the CP when it needs them.

**Alternatives considered**:
- **Push via bidirectional chat stream**: Extend `ControlPlaneChatEvent` with credential delivery. Rejected because it couples credential lifecycle to the chat channel, and not all future task types will use chat.
- **Node agent hosts gRPC server**: Would require the node to listen on a port and the CP to know how to reach it. Rejected — adds significant complexity, firewall/NAT issues, breaks the current "node connects out" model.
- **Embed in ChatTaskAssignment**: `ChatTaskAssignment` already delivers `api_key`. Could add git credentials there. Rejected per ADR-0021 threat model (task assignment messages are logged). However, the `ChatTaskAssignment` is NOT the same as `AssignTaskRequest` — it's a streaming message that isn't checkpointed. Could revisit later.

**Implementation**: Add a new `FetchProjectCredentials` RPC to `CredentialService` (node→CP direction). The existing push-direction RPCs (`ProvisionCredentials`, `RenewCredentials`, `RevokeCredentials`) are retained for future use when bidirectional streaming is available.

## R-002: Proto Contract Adaptation

**Decision**: Extend `git_operations.proto` with pull-direction messages; extend `uruk_chat.proto` with `WorkspaceConfig`.

**Rationale**: The existing `ProvisionCredentialsRequest` sends a single credential push. The pull model needs: (1) a request with `project_id` and (2) a response with ALL repository credentials. Additionally, `ChatTaskAssignment` needs a `WorkspaceConfig` field so the node agent knows which repo/branch to clone.

**Changes**:
1. Add `FetchProjectCredentials` RPC to `CredentialService`
2. Add `RepositoryCredential` message (wraps URL + credential)
3. Add `EVENT_TYPE_GIT_OPERATION = 24` to `UrukEventType` enum in `uruk_observability.proto`
4. Add optional `WorkspaceConfig workspace_config = 10` to `ChatTaskAssignment` in `uruk_chat.proto`

## R-003: Git Library — git2-rs vs git CLI

**Decision**: Hybrid approach per ADR-0021 §2. git2-rs for local reads, git CLI for network operations.

**Rationale**: git2-rs excels at type-safe local operations (read file at ref, status, diff) but cannot do shallow clones and has broken credential handling. git CLI handles clone/fetch/push reliably.

**Dependencies**: Add `git2` crate to node-agent Cargo.toml. Git CLI >= 2.30 required on PATH.

## R-004: IPC Transport for Credential Broker

**Decision**: Tokio Unix domain socket on Linux, Tokio named pipe on Windows.

**Rationale**: Both transports are natively supported by Tokio. The `CredentialBrokerTransport` trait abstracts the platform difference. Unix sockets use `0600` permissions. Windows named pipes use process-owner ACL.

**Dependencies**: `tokio` already has Unix socket support. Windows named pipe support is in `tokio::net::windows::named_pipe`.

## R-005: Askpass Helper Binary

**Decision**: Separate binary target `orthanc-askpass` in the node-agent Cargo workspace.

**Rationale**: The `GIT_ASKPASS` helper must be a standalone executable that git spawns. It's intentionally minimal — connects to broker socket, sends URL, prints credential to stdout, exits. No async runtime needed (synchronous socket I/O is fine for a one-shot binary).

**Protocol**: Simple line-based over IPC:
- Helper sends: `<type>\t<url>\n` (type = "username" or "password", url = extracted from git prompt)
- Broker responds: `<value>\n`
- Helper prints value to stdout

The helper parses git's prompt ("Username for '...': " or "Password for '...': ") to extract the URL and determine whether username or password is requested.

## R-006: Workspace Directory Layout

**Decision**: `{credential_dir}/../workspaces/{uruk_id}/{repo_hash}/`

**Rationale**: Workspaces live alongside credentials in the orthanc data directory. Using `uruk_id` provides per-agent isolation. Using a hash of the repository URL (SHA-256 truncated to 12 hex chars) handles repos with special characters in URLs. The directory is created on first clone and removed when the Uruk exits.

**Alternative**: Temp directory (`/tmp/orthanc-ws-{uruk_id}/`). Rejected — temp directories may be cleaned by the OS, and we want workspaces to survive brief process restarts.

## R-007: GitOperationEvent Emission

**Decision**: Serialize GitOperationEvent as JSON in `UrukEvent.details` field.

**Rationale**: The `UrukEvent` proto has `string details = 9` for JSON payloads. ADR-0021 §12 shows `GitOperationEvent` as a `payload` bytes field, but that field doesn't exist in the current proto. Adding a bytes field would be a proto change. For this MVP, JSON serialization into the existing `details` field is pragmatic and consistent with current event handling.

**Future**: When/if observability is formalized, a `bytes payload` field can be added to `UrukEvent` for typed proto payloads.

## R-008: WorkspaceConfig Population

**Decision**: Control plane populates `WorkspaceConfig` in `ChatTaskAssignment` from the project's primary repository.

**Rationale**: The CP has access to `project_repositories` and knows the project context. It selects the primary repository (first configured) and builds a `WorkspaceConfig` with defaults:
- `repository_url`: from `project_repositories.repository_url`
- `branch`: "main" (default; future: configurable per repository)
- `commit_ref`: empty (use HEAD)
- `clone_depth`: 1 (shallow; future: based on capability grade)
- `file_scope`: empty (no write scope for git_read-only feature)

If the project has no configured repositories, `workspace_config` is `None` and git capabilities return "no repository configured".

## R-009: Credential Renewal via Existing Channel

**Decision**: `RenewCredentials` is called by the node agent as a regular RPC on the control plane.

**Rationale**: Since the node agent already connects to the CP, renewal is just another RPC call. The broker monitors TTL and calls `RenewCredentials` proactively (at 80% of TTL) or reactively (on 401/403). The existing `RenewCredentialsRequest/Response` messages work for this — the node sends `(uruk_id, task_id, fencing_token)` and the CP returns fresh credentials.

**Proto update needed**: `RenewCredentialsResponse` returns a single credential, but for multi-repo projects we need to know WHICH repository's credential was renewed. Add `string repository_url = 5` to the request.
