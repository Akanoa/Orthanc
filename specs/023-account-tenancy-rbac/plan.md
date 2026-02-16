# Implementation Plan: Account Management, Tenancy & Role-Based Access Control

**Branch**: `023-account-tenancy-rbac` | **Date**: 2026-02-16 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/023-account-tenancy-rbac/spec.md`
**ADR**: [ADR-0023](../../docs/ADR/0023-account-tenancy-rbac.md) — architectural decisions ratified prior to this plan

## Summary

Implement multi-tenant account management with role-based access control for the Orthanc control plane, as defined in ADR-0023. The Account entity is decoupled from passkey credentials (1:N). Display names are tenant-local aliases stored on TenantMembership (nullable, optional). Tenants are the top-level isolation boundary with invitation-based membership and four hierarchical roles (Owner > Admin > Member > Viewer). Projects are scoped to tenants. Node enrollment (ADR-0017) is extended with tenant-level vs. project-level scoping. All tenant-scoped API requests use `tenant_id` in the URL path (stateless). Authorization denials emit structured WARN logs (not audit entries). Implementation is Scala-only (control plane); no Rust node agent changes required.

## Technical Context

**Language/Version**: Scala 3.3.4 / JVM 21 (Eclipse Temurin)
**Primary Dependencies**: Pekko HTTP 1.1.0, Pekko Cluster 1.1.3, Tapir 1.11.11, ScalikeJDBC 4.3.2, Flyway 11.3.0, Yubico java-webauthn-server 2.8.1, Circe (JSON), ScalaPB (proto codegen)
**Storage**: PostgreSQL 16+ via ScalikeJDBC (SQL-first, no ORM) + Flyway versioned migrations
**Testing**: ScalaTest (existing), contract tests for proto boundaries
**Target Platform**: Linux server (control plane), cross-platform JVM 21
**Project Type**: Web backend (Scala control plane with REST API + gRPC services)
**Performance Goals**: RBAC overhead < 10ms p95 (membership lookup + permission evaluation delta); operations remain responsive
**Constraints**: Tenant isolation absolute (application-level WHERE clauses); passkey-only auth; at least one Owner per tenant; display names nullable and per-membership
**Scale/Scope**: ~100s tenants, ~1000s users, ~10000s nodes; 7 new DB tables, 7 Flyway migrations, ~20 REST endpoints, 3 gRPC service definitions

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### Principle I: Incremental Complexity

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Self-contained increment | PASS | Delivers working account/tenant/RBAC. Depends only on implemented ADRs (0005, 0007, 0017). |
| Compiles, tests, demonstrable | PASS | Each user story (US1-US5) has independent acceptance tests. US1 is foundational; US2-US5 build on it. |
| No dependency on unimplemented features | PASS | Passkey auth, PostgreSQL, node enrollment all implemented. |
| Premature abstraction prohibited | PASS | RBAC is a simple enum hierarchy, not a generic permission framework. Invitation is a state machine, not a workflow engine. |

### Principle II: Contract-First Design

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Explicit contracts before implementation | PASS | Proto contracts for AccountService, TenantService, MembershipService, ProjectService. REST endpoints defined via Tapir. |
| Contracts versioned | PASS | New proto packages `orthanc.account.v1`, `orthanc.tenancy.v1`. |
| Contract tests required | PASS | Spec mandates contract tests for all cross-boundary interactions. |

### Principle III: Security by Default

| Criterion | Status | Evidence |
|-----------|--------|----------|
| No unauthenticated endpoints | PASS | All endpoints require authenticated session. |
| Secrets not in logs | PASS | Enrollment tokens SHA-256 hashed (ADR-0017 pattern). Auth denial logs contain no secrets. |
| Encrypted transport | PASS | Existing TLS (ADR-0006). |
| Security review | PASS | Tenant isolation absolute (FR-008). RBAC on all ops (FR-020). Audit trail (FR-005). Denial logging (FR-020a). Cross-tenant returns 404 not 403. |

### Principle IV: Technology Agnosticism

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Domain logic language-agnostic | PASS | Roles, permissions, states defined in proto contracts. |
| Infrastructure documented | PASS | All choices reference existing ADRs. |

### Principle V: Distributed Resilience

| Criterion | Status | Evidence |
|-----------|--------|----------|
| State persisted | PASS | All state in PostgreSQL with ACID guarantees. |
| Failure modes defined | PASS | Edge cases: orphaned tenants, member deactivation, node decommission on deletion. |
| Core ops without all nodes | PASS | Account/tenant/RBAC is control-plane-only. |

### Principle VI: Formal Verification

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Protocol verification | PASS (de minimis) | No new distributed protocols. CRUD + authorization. De minimis per ADR-0022. |

**GATE RESULT: PASS** — All six principles satisfied. Proceed to Phase 0.

## Project Structure

### Documentation (this feature)

```text
specs/023-account-tenancy-rbac/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   ├── account-service.proto
│   ├── tenancy-service.proto
│   └── rest-endpoints.yaml
└── tasks.md             # Phase 2 output (/speckit.tasks command)
```

### Source Code (repository root)

```text
control-plane/
├── src/
│   ├── main/
│   │   ├── scala/com/orthanc/controlplane/
│   │   │   ├── api/
│   │   │   │   ├── ApiRoutes.scala           # Extended with new routes
│   │   │   │   ├── AccountEndpoints.scala     # NEW
│   │   │   │   ├── TenantEndpoints.scala      # NEW
│   │   │   │   ├── MembershipEndpoints.scala  # NEW
│   │   │   │   ├── ProjectEndpoints.scala     # NEW
│   │   │   │   └── EnrollmentEndpoints.scala  # NEW
│   │   │   ├── auth/
│   │   │   │   ├── WebAuthnService.scala      # Modified: multi-passkey accounts
│   │   │   │   ├── IdentityRepository.scala   # Modified → WebAuthnCredentialStore
│   │   │   │   ├── SessionManager.scala       # Modified: account_id sessions
│   │   │   │   ├── AuthorizationService.scala # NEW: RBAC enforcement + WARN logging
│   │   │   │   └── AuthDirectives.scala       # NEW: session + tenant auth directives
│   │   │   ├── service/
│   │   │   │   ├── AccountService.scala       # NEW
│   │   │   │   ├── TenantService.scala        # NEW
│   │   │   │   ├── MembershipService.scala    # NEW
│   │   │   │   ├── ProjectService.scala       # NEW
│   │   │   │   └── EnrollmentScopeService.scala # NEW
│   │   │   ├── model/
│   │   │   │   ├── Account.scala              # NEW
│   │   │   │   ├── Tenant.scala               # NEW
│   │   │   │   ├── TenantMembership.scala     # NEW (includes display_name)
│   │   │   │   ├── TenantRole.scala           # NEW: enum + permissions
│   │   │   │   ├── Invitation.scala           # NEW
│   │   │   │   ├── Project.scala              # NEW
│   │   │   │   └── AuditEntry.scala           # NEW
│   │   │   └── repository/
│   │   │       ├── AccountRepository.scala    # NEW
│   │   │       ├── TenantRepository.scala     # NEW
│   │   │       ├── MembershipRepository.scala # NEW
│   │   │       ├── InvitationRepository.scala # NEW
│   │   │       ├── ProjectRepository.scala    # NEW
│   │   │       └── AuditRepository.scala      # NEW
│   │   └── resources/
│   │       └── db/migration/
│   │           ├── V001__create_identities.sql           # Existing (PoC)
│   │           ├── V002__create_accounts_and_credentials.sql  # NEW
│   │           ├── V003__migrate_identities_data.sql     # NEW
│   │           ├── V004__create_tenants.sql               # NEW
│   │           ├── V005__create_memberships_and_invitations.sql # NEW
│   │           ├── V006__create_projects.sql              # NEW
│   │           ├── V007__extend_enrollment_with_scope.sql # NEW
│   │           └── V008__create_audit_trail.sql           # NEW
│   └── test/
│       └── scala/com/orthanc/controlplane/
│           ├── auth/
│           │   └── AuthorizationServiceSpec.scala  # NEW
│           ├── repository/
│           │   ├── AccountRepositorySpec.scala     # NEW
│           │   ├── TenantRepositorySpec.scala      # NEW
│           │   └── MembershipRepositorySpec.scala  # NEW
│           └── api/
│               ├── AccountEndpointsSpec.scala      # NEW
│               ├── TenantEndpointsSpec.scala       # NEW
│               └── MembershipEndpointsSpec.scala   # NEW
proto/orthanc/
├── account/v1/
│   └── account_service.proto     # NEW
└── tenancy/v1/
    └── tenancy_service.proto     # NEW
```

**Structure Decision**: Follows existing control-plane layout. New code integrates into `com.orthanc.controlplane`. Repository classes in a `repository/` package (6+ data access classes warrant separation). Proto contracts in new versioned packages (`orthanc.{domain}.v1`).

## Complexity Tracking

> No constitutional violations. All complexity is proportional to requirements.

| Aspect | Justification |
|--------|---------------|
| 7 Flyway migrations | Each handles a distinct domain concern. Monolithic migrations are harder to review/rollback. |
| 6 repository classes | Each entity has distinct query patterns. ScalikeJDBC SQL-first repos are thin (50-100 lines). |
| 3 proto service definitions | Map to distinct domain boundaries (account, tenancy, project). |

## Post-Design Constitution Check

*Re-evaluation after Phase 1 design artifacts (data-model.md, contracts/, quickstart.md).*

### Principle I: Incremental Complexity

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Self-contained increment | PASS | Data model (10 entities) maps 1:1 to spec requirements. No speculative entities or columns. |
| Compiles, tests, demonstrable | PASS | Quickstart provides end-to-end walkthrough (register → create tenant → invite → RBAC → isolation check). |
| No dependency on unimplemented features | PASS | All referenced ADRs (0005, 0007, 0017) are implemented. EnrollmentToken/NodeRegistration extensions are additive columns. |
| Premature abstraction prohibited | PASS | TenantRole is a simple enum with a permission set, not an extensible framework. No plugin architecture or generic policy engine. |

### Principle II: Contract-First Design

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Explicit contracts before implementation | PASS | account-service.proto (6 RPCs), tenancy-service.proto (21 RPCs across 3 services), rest-endpoints.yaml (~22 endpoints) — all defined before any implementation code. |
| Contracts versioned | PASS | Proto packages `orthanc.account.v1`, `orthanc.tenancy.v1`. REST endpoints under `/api/v1/`. |
| Contract tests required | PASS | Test file structure defined in plan (3 spec files). Proto contracts are the source of truth for cross-boundary interactions. |

### Principle III: Security by Default

| Criterion | Status | Evidence |
|-----------|--------|----------|
| No unauthenticated endpoints | PASS | All new endpoints require session auth. REST endpoint table confirms "Session" or role-based auth on every route. |
| Secrets not in logs | PASS | Auth denial WARN logs contain only actor UUID, tenant UUID, action, and role — no tokens or credentials. |
| Encrypted transport | PASS | Inherits TLS from ADR-0006. No new transport introduced. |
| Security review | PASS | Cross-tenant access returns 404 (not 403). Invitation by UUID only (no enumeration via display names). Last-credential guard prevents lockout. Sole-owner guard prevents orphaned tenants. |

### Principle IV: Technology Agnosticism

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Domain logic language-agnostic | PASS | Roles, permissions, invitation states, enrollment scopes defined in .proto contracts. Scala enum mirrors proto enum. |
| Infrastructure documented | PASS | All technology choices reference existing ADRs. No new infrastructure dependencies. |

### Principle V: Distributed Resilience

| Criterion | Status | Evidence |
|-----------|--------|----------|
| State persisted | PASS | All 10 entities persisted to PostgreSQL with ACID guarantees. 6 cross-entity invariants enforced at DB level (CHECK, UNIQUE, FK) and application level. |
| Failure modes defined | PASS | Edge cases documented in spec and data model: orphaned tenants, deactivated accounts, deleted projects with enrolled nodes, expired invitations. |
| Core ops without all nodes | PASS | All account/tenant/RBAC ops are control-plane-only. No dependency on node agent availability. |

### Principle VI: Formal Verification

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Protocol verification | PASS (de minimis) | No new distributed protocols. CRUD + authorization with well-defined state machines (invitation lifecycle). De minimis per ADR-0022. |

**POST-DESIGN GATE RESULT: PASS** — All six principles re-confirmed after design phase. No regressions. Ready for `/speckit.tasks`.
