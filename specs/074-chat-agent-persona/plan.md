# Implementation Plan: Chat Agent Personas

**Branch**: `074-chat-agent-persona` | **Date**: 2026-03-01 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/074-chat-agent-persona/spec.md`

## Summary

Refactor the chat UI to present agent roles as personas with human firstnames (e.g., "Alice (Analyst)") instead of bare role labels. Add a `persona_name` column to `project_agent_roles`, seed defaults, expose via existing API, and update the frontend dropdown/message display. Additionally, add a provider selector for roles with multiple linked providers.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane backend), vanilla JavaScript ES2020+ (frontend)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Circe (JSON), ScalikeJDBC 4.3.2
**Storage**: PostgreSQL (existing `project_agent_roles` table, Flyway migration)
**Testing**: sbt test (Scala), Playwright (e2e)
**Target Platform**: Web application (control plane)
**Project Type**: Web (Scala backend + vanilla JS frontend)
**Performance Goals**: N/A — lightweight UI change, no new hot paths
**Constraints**: Persona names unique per project, max 50 characters
**Scale/Scope**: 5 seed roles per project, pool of 20+ predefined firstnames

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained UI+schema change. Adds one column, modifies existing API/views. No new abstractions needed. |
| II. Contract-First Design | PASS | Extends existing REST API (AgentRoleResponse) with one new field. Contracts defined below. No breaking change — new field is additive. |
| III. Security by Default | PASS | Persona name is a display-only field with no auth/authz impact. No new attack surface. Existing auth checks apply to all endpoints. |
| IV. Technology Agnosticism | PASS | No new provider-specific logic. Provider selector uses existing adapter infrastructure. |
| V. Distributed Resilience | PASS | No distributed protocol changes. Persona name is stored in PostgreSQL alongside existing role data. |
| VI. Formal Verification | EXEMPT | De minimis: no protocol state transitions or algorithm invariants affected. Cosmetic + query routing change only. |

## Project Structure

### Documentation (this feature)

```text
specs/074-chat-agent-persona/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   ├── agent-role-api.md
│   └── provider-selector.md
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── src/main/resources/
│   ├── db/migration/
│   │   └── V029__agent_role_persona_name.sql    # New migration
│   └── static/js/
│       ├── views/chat.js                         # Modified (dropdown, messages, provider selector)
│       └── api.js                                # Modified (new API function for providers by role)
├── src/main/scala/com/orthanc/controlplane/
│   ├── model/AgentRole.scala                     # Modified (add persona_name field)
│   ├── repository/AgentRoleRepository.scala      # Modified (persona_name in queries)
│   ├── repository/AiProviderRepository.scala     # Modified (new findAllByRoleId method)
│   ├── service/AgentRoleService.scala            # Modified (persona assignment, uniqueness validation)
│   ├── service/RoleSeedDefinitions.scala          # Modified (add persona names to seeds)
│   ├── service/ChatService.scala                 # Modified (use persona in sender_name, accept provider override)
│   └── api/AgentRoleEndpoints.scala              # Modified (persona_name in request/response)
│   └── api/ChatEndpoints.scala                   # Modified (accept optional provider_id param)
└── src/test/scala/com/orthanc/controlplane/
    └── service/AgentRoleServiceSpec.scala         # Modified (persona uniqueness tests)
```

**Structure Decision**: Extends existing web application structure. No new modules — changes are additive to existing files across backend (Scala) and frontend (JavaScript).

## Complexity Tracking

No violations to justify — all changes fit within existing patterns.
