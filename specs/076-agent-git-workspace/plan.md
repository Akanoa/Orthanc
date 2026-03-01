# Implementation Plan: Agent Git Workspace Provisioning

**Branch**: `076-agent-git-workspace` | **Date**: 2026-03-01 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/076-agent-git-workspace/spec.md`

## Summary

Materialize agent git repository access by implementing: (1) a credential broker on the node agent that securely caches HTTPS credentials in memory and serves them to git processes via a `GIT_ASKPASS` IPC helper, (2) a workspace manager that lazily clones repositories into isolated per-Uruk directories, (3) a `git_read` capability using git2-rs for type-safe file reads, and (4) `GitOperationEvent` emission for clone/read operations. The control plane extends `CredentialService` with a pull-direction `FetchProjectCredentials` RPC and populates `WorkspaceConfig` in `ChatTaskAssignment`.

## Technical Context

**Language/Version**: Rust stable (node agent), Scala 3.5+/JVM 21 (control plane)
**Primary Dependencies**: git2 (new), secrecy (new), tokio (existing), tonic 0.14 (existing), git CLI >= 2.30 (runtime), ScalikeJDBC (existing), pekko-grpc 1.1.1 (existing)
**Storage**: No schema changes. Existing `project_repositories` table (V019) provides encrypted git credentials.
**Testing**: `cargo test` (Rust unit/integration), `sbt test` (Scala), Playwright e2e
**Target Platform**: Linux server (primary), Windows (credential broker cross-platform)
**Project Type**: Multi-component (node-agent Rust + control-plane Scala)
**Performance Goals**: First `git_read` invocation < 5s for small repos (including lazy clone)
**Constraints**: Credentials never in logs, env, disk, or AI working memory. HTTPS only (SSH deferred).
**Scale/Scope**: Single repository per project (multi-repo supported but primary use case is single-repo)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Pre-Design | Post-Design | Evidence |
|-----------|-----------|-------------|----------|
| **I. Incremental Complexity** | PASS | PASS | Feature is self-contained: workspace + broker + git_read. No dependency on unimplemented features. git_commit/merge deferred. Lazy provisioning avoids cost for agents that don't use git. |
| **II. Contract-First Design** | PASS | PASS | Proto contracts defined before implementation: `FetchProjectCredentials` RPC, `WorkspaceConfig` extension to `ChatTaskAssignment`, IPC protocol spec. Existing `git_operations.proto` extended, not replaced. |
| **III. Security by Default** | PASS | PASS | Core security feature. Credentials in-memory only, zeroized on drop (secrecy crate). GIT_ASKPASS broker with OS-level access control (0600/ACL). GIT_TRACE=0. No credentials in task messages. |
| **IV. Technology Agnosticism** | PASS | PASS | Git operations use standard protocols (HTTPS). Provider-agnostic — works with GitHub, GitLab, Gitea. Hybrid git2-rs + git CLI follows industry patterns. |
| **V. Distributed Resilience** | PASS | PASS | Workspaces are reconstructible from remote. Exponential backoff on network errors. Credential renewal handles expiry. Workspace cleanup on Uruk exit. |
| **VI. Formal Verification** | PASS (de minimis) | PASS (de minimis) | No new distributed protocol state transitions. Credential lease state machine is local broker concern (3 states). No TLA+ needed. |

## Project Structure

### Documentation (this feature)

```text
specs/076-agent-git-workspace/
├── plan.md                                # This file
├── research.md                            # Phase 0: architectural decisions
├── data-model.md                          # Phase 1: entity definitions
├── quickstart.md                          # Phase 1: integration scenarios
├── contracts/
│   ├── credential-service-extension.md    # FetchProjectCredentials RPC
│   ├── chat-extension.md                  # WorkspaceConfig in ChatTaskAssignment
│   ├── observability-extension.md         # EVENT_TYPE_GIT_OPERATION
│   └── ipc-protocol.md                    # Askpass IPC protocol
└── tasks.md                               # Phase 2 (via /speckit.tasks)
```

### Source Code (repository root)

```text
# Node Agent (Rust) — new/modified files
node-agent/
├── Cargo.toml                      # Add git2, secrecy dependencies
├── build.rs                        # Add git_operations.proto compilation
├── src/
│   ├── lib.rs                      # Add git module export
│   ├── chat.rs                     # Handle workspace_config from ChatTaskAssignment
│   ├── credential_broker/
│   │   ├── mod.rs                  # CredentialBroker struct, lease management
│   │   ├── transport.rs            # CredentialBrokerTransport trait + Unix/Windows impls
│   │   ├── lease.rs                # CredentialLease, LeaseState, SecretString fields
│   │   └── renewal.rs              # Proactive TTL + reactive 401 renewal logic
│   ├── workspace/
│   │   ├── mod.rs                  # WorkspaceManager, GitWorkspace, clone/fetch/checkout
│   │   └── git_cli.rs              # Git CLI wrapper (clone, fetch, checkout with env vars)
│   └── capability/
│       └── builtin.rs              # Replace git_read stub with real implementation
│
# Askpass Helper Binary — new
├── orthanc-askpass/
│   ├── Cargo.toml                  # Minimal deps (no async runtime)
│   └── src/
│       └── main.rs                 # Parse git prompt, connect to broker, print credential

# Control Plane (Scala) — new/modified files
control-plane/
├── build.sbt                       # Add git_operations.proto to PB.targets
└── src/main/scala/com/orthanc/controlplane/
    ├── grpc/
    │   ├── GrpcRoutes.scala        # Register CredentialServiceHandler
    │   └── CredentialServiceImpl.scala  # FetchProjectCredentials handler
    └── service/
        └── ProjectRepositoryService.scala  # Add getDecryptedCredentials for RPC

# Proto — modified files
proto/orthanc/
├── git/v1/
│   └── git_operations.proto        # Add FetchProjectCredentials RPC + messages
└── uruk/v1/
    ├── uruk_chat.proto             # Add workspace_config field to ChatTaskAssignment
    └── uruk_observability.proto    # Add EVENT_TYPE_GIT_OPERATION = 24
```

**Structure Decision**: This feature touches two existing projects (node-agent, control-plane) and adds one new binary (orthanc-askpass). The new binary is a separate crate in the Cargo workspace. No new Scala subprojects.

## Complexity Tracking

No constitution violations requiring justification. All complexity is within the bounds of the existing architecture patterns.
