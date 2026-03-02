# Implementation Plan: Agent-Role Separation

**Branch**: `075-agent-role-separation` | **Date**: 2026-03-01 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/075-agent-role-separation/spec.md`

## Summary

Separate the concept of "role" (template with label, system prompt, permissions) from "agent" (instance with persona name, role reference, AI provider). The chat dropdown lists agents instead of roles, with a "+ Create Agent" dialog for on-the-fly creation. Conversations belong to agents, not roles. This requires a new `project_agents` table, migration of existing data, and updates across the entire chat stack (backend services, gRPC layer, SSE streaming, REST endpoints, frontend).

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane), Rust stable (node agent — no changes), vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2, pekko-grpc 1.1.1
**Storage**: PostgreSQL (Flyway V030)
**Testing**: ScalaTest (WordSpec), sbt test
**Target Platform**: Linux server (control plane)
**Project Type**: Web application (Scala backend + vanilla JS frontend)
**Performance Goals**: Agent list loads within 1 second (SC-004)
**Constraints**: Zero data loss during migration (SC-002), 100% backward-compatible REST API evolution
**Scale/Scope**: ~20 backend files modified, ~5 frontend files modified, 1 migration

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Three independent user stories (P1→P2→P3), each deliverable as MVP increment |
| II. Contract-First Design | PASS | REST contracts defined in contracts/agents-api.md; no proto changes needed (chat proto doesn't reference roleId) |
| III. Security by Default | PASS | Agent CRUD uses same session-based auth + project ownership checks as existing role endpoints |
| IV. Technology Agnosticism | PASS | No new technology; uses existing Scala/JS/PostgreSQL stack |
| V. Distributed Resilience | PASS | Node disconnect cleanup unchanged — ActiveTask tracks agentId instead of roleId, same orphan recovery logic |
| VI. Formal Verification | PASS (de minimis) | No protocol state transitions changed; only entity reference substitution (roleId→agentId) |

## Project Structure

### Documentation (this feature)

```text
specs/075-agent-role-separation/
├── spec.md
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/
│   └── agents-api.md    # Phase 1 output
├── checklists/
│   └── requirements.md
└── tasks.md             # Phase 2 output (via /speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/src/main/
├── resources/
│   ├── db/migration/
│   │   └── V030__agent_role_separation.sql        # NEW: migration
│   └── static/js/
│       ├── api.js                                  # MODIFIED: agent API functions
│       └── views/
│           ├── chat.js                             # MODIFIED: agent dropdown, create dialog
│           └── nodes.js                            # MODIFIED: agents section in settings
├── scala/com/orthanc/controlplane/
│   ├── model/
│   │   └── Agent.scala                             # NEW: AgentEntity, AgentResponse, requests
│   ├── repository/
│   │   ├── AgentRepository.scala                   # NEW: CRUD for project_agents
│   │   ├── AgentRoleRepository.scala               # MODIFIED: remove persona_name
│   │   ├── AiProviderRepository.scala              # MODIFIED: remove role-based queries, add agent checks
│   │   └── ConversationRepository.scala            # MODIFIED: roleId → agentId
│   ├── service/
│   │   ├── AgentService.scala                      # NEW: agent CRUD + validation
│   │   ├── AgentRoleService.scala                  # MODIFIED: deleteRole cascade, remove persona
│   │   ├── AiProviderService.scala                 # MODIFIED: deleteProvider agent check
│   │   ├── ChatService.scala                       # MODIFIED: roleId → agentId throughout
│   │   ├── ChatNodeManager.scala                   # MODIFIED: ActiveTask roleId → agentId
│   │   ├── ChatStreamManager.scala                 # MODIFIED: key (projectId, agentId)
│   │   └── RoleSeedDefinitions.scala               # MODIFIED: remove personaName from seeds
│   ├── api/
│   │   ├── AgentEndpoints.scala                    # NEW: CRUD endpoints
│   │   ├── AgentRoleEndpoints.scala                # MODIFIED: remove provider list endpoint, cascade delete
│   │   └── ChatEndpoints.scala                     # MODIFIED: roleId → agentId
│   ├── grpc/
│   │   └── ChatExecutionServiceImpl.scala          # MODIFIED: roleId → agentId in SSE publishing
│   └── Main.scala                                  # MODIFIED: wire AgentEndpoints

control-plane/src/test/scala/com/orthanc/controlplane/
├── service/
│   ├── AgentServiceSpec.scala                      # NEW: agent CRUD tests
│   ├── AgentRoleServiceSpec.scala                  # MODIFIED: cascade delete tests
│   ├── ChatServiceSpec.scala                       # MODIFIED: agentId instead of roleId
│   └── AiProviderServiceSpec.scala                 # MODIFIED: agent dependency check
├── api/
│   ├── AgentEndpointsSpec.scala                    # NEW: endpoint tests
│   └── ChatEndpointsSpec.scala                     # MODIFIED: agentId URLs
├── repository/
│   ├── AgentRepositorySpec.scala                   # NEW: repository tests
│   ├── ConversationRepositorySpec.scala            # MODIFIED: agentId
│   └── ConversationMessageRepositorySpec.scala     # MODIFIED: agentId
└── grpc/
    └── ChatExecutionServiceSpec.scala              # MODIFIED: agentId
```

**Structure Decision**: Follows existing project conventions. New `Agent` entity gets its own model, repository, service, and endpoints files mirroring the `AgentRole` pattern. No new directories needed.

## Complexity Tracking

No constitution violations. All changes follow established patterns.
