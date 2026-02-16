# Tasks: Account Management, Tenancy & RBAC

**Input**: Design documents from `/specs/023-account-tenancy-rbac/`
**Prerequisites**: plan.md, spec.md, data-model.md, contracts/, research.md, quickstart.md

**Tests**: Not explicitly requested in the spec. Test tasks are excluded from this task list. Per Constitution II, contract tests MUST exist for all defined boundaries before integration. A follow-up `/speckit.checklist` or dedicated testing pass MUST be run to generate contract test tasks for the 3 proto service boundaries (AccountService, TenantService/MembershipService/ProjectService) and the REST API layer before merging to main.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Path Conventions

- **Control plane**: `control-plane/src/main/scala/com/orthanc/controlplane/`
- **Migrations**: `control-plane/src/main/resources/db/migration/`
- **Proto contracts**: `proto/orthanc/`

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Proto contract installation and build configuration

- [x] T001 Copy `account-service.proto` to `proto/orthanc/account/v1/account_service.proto` and `tenancy-service.proto` to `proto/orthanc/tenancy/v1/tenancy_service.proto`
- [x] T002 Add ScalaPB plugin and configuration to `control-plane/project/plugins.sbt` and `control-plane/build.sbt` for proto codegen from `proto/` directory

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Database schema, domain model, auth infrastructure, and RBAC framework that ALL user stories depend on

**CRITICAL**: No user story work can begin until this phase is complete.

### Database Migrations

- [ ] T003 Create `control-plane/src/main/resources/db/migration/V002__create_accounts_and_credentials.sql` — `accounts` table (id, user_handle, is_active, created_at, updated_at) and `credentials` table (id, account_id FK, credential_id, public_key_cose, sign_count, nickname, is_discoverable, created_at, last_used_at) per data-model.md
- [ ] T004 Create `control-plane/src/main/resources/db/migration/V003__migrate_identities_data.sql` — migrate rows from `identities` into `accounts` + `credentials` (1 identity → 1 account + 1 credential, reuse identity.id as account.id)
- [ ] T005 [P] Create `control-plane/src/main/resources/db/migration/V004__create_tenants.sql` — `tenants` table (id, name UQ, created_by FK, created_at, updated_at)
- [ ] T006 [P] Create `control-plane/src/main/resources/db/migration/V008__create_audit_trail.sql` — `audit_entries` table (id, actor_id FK, tenant_id FK nullable, action, resource_type, resource_id, details JSONB, created_at) with indexes per data-model.md

### Domain Models

- [ ] T007 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/Account.scala` — Account case class (id: UUID, userHandle: Array[Byte], isActive: Boolean, createdAt, updatedAt)
- [ ] T008 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/Credential.scala` — Credential case class matching data-model.md schema
- [ ] T009 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/TenantRole.scala` — enum (Owner, Admin, Member, Viewer) with permission sets and `hasPermission(role, permission): Boolean` per research.md §4
- [ ] T010 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/AuditEntry.scala` — AuditEntry case class and AuditAction enum (ACCOUNT_CREATED, TENANT_CREATED, MEMBER_ROLE_CHANGED, etc.)

### Repositories

- [ ] T011 Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/AccountRepository.scala` — ScalikeJDBC queries: findById, findByUserHandle, insert, updateIsActive, updateTimestamp
- [ ] T012 Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/CredentialRepository.scala` — ScalikeJDBC queries: findByAccountId, findByCredentialId, insert, updateSignCount, updateNickname, delete, countByAccountId (for last-credential guard)
- [ ] T013 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/AuditRepository.scala` — ScalikeJDBC queries: insert, findByTenantId (paginated with filters)

### Auth Infrastructure Refactoring

- [ ] T014 Refactor `control-plane/src/main/scala/com/orthanc/controlplane/auth/IdentityRepository.scala` — rename to `WebAuthnCredentialStore.scala`, update Yubico CredentialRepository implementation to query `accounts` + `credentials` tables instead of `identities`, use `accounts.id::text` as Yubico "username" per research.md §1
- [ ] T015 Update `control-plane/src/main/scala/com/orthanc/controlplane/auth/SessionManager.scala` — change `SessionData.identityId` to `accountId: UUID`, remove `displayName` field (display names are per-membership, not global)
- [ ] T016 Update `control-plane/src/main/scala/com/orthanc/controlplane/auth/WebAuthnService.scala` — adapt registration to create Account + Credential (not identity row); handle two flows: (a) first-time registration creates new Account + first Credential, (b) authenticated user adding a second passkey creates only a new Credential linked to existing Account (FR-002); adapt authentication to query by account/credential tables
- [ ] T017 Update `control-plane/src/main/scala/com/orthanc/controlplane/api/WebAuthnEndpoints.scala` — adapt registration/auth endpoints to work with refactored auth layer (Account + Credential instead of identity)
- [ ] T018 Update `control-plane/src/main/scala/com/orthanc/controlplane/api/SessionEndpoints.scala` — adapt session info response to return accountId instead of identityId, remove displayName from session response

### Authorization Service

- [ ] T019 Create `control-plane/src/main/scala/com/orthanc/controlplane/auth/AuthorizationService.scala` — `authorize(accountId, tenantId, permission): Either[Forbidden, TenantMembership]` that looks up membership, checks permission, emits structured WARN log on denial per FR-020a and research.md §4

### Session Auth Directive

- [ ] T020 Create a reusable Pekko HTTP directive (or Tapir security input) in `control-plane/src/main/scala/com/orthanc/controlplane/api/AuthDirectives.scala` — extract session cookie, validate via SessionManager, return accountId; compose with tenant-scoped authorization (extract tenant_id from path, call AuthorizationService)

**Checkpoint**: Foundation ready — account/credential tables migrated, auth refactored, RBAC framework in place. User story implementation can now begin.

---

## Phase 3: User Story 1 — Account Creation and Tenant Establishment (Priority: P1) MVP

**Goal**: A user registers a passkey, an account is created, and they can create/list tenants (becoming Owner automatically).

**Independent Test**: Register a passkey → verify account exists → create a tenant → confirm user is listed as Owner.

### Migrations

- [ ] T021 Create `control-plane/src/main/resources/db/migration/V005__create_memberships_and_invitations.sql` — `tenant_memberships` table (id, account_id FK, tenant_id FK, role CHECK, display_name nullable, joined_at, role_changed_at) with UNIQUE(account_id, tenant_id); `invitations` table (id, tenant_id FK, inviter_id FK, invitee_id FK, state CHECK, created_at, expires_at, responded_at, revoked_by FK nullable, revoked_at nullable) with partial unique index per data-model.md

### Models

- [ ] T022 [P] [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/Tenant.scala` — Tenant case class (id, name, createdBy, createdAt, updatedAt)
- [ ] T023 [P] [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/TenantMembership.scala` — TenantMembership case class (id, accountId, tenantId, role: TenantRole, displayName: Option[String], joinedAt, roleChangedAt)

### Repositories

- [ ] T024 [P] [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/TenantRepository.scala` — ScalikeJDBC queries: findById, findByName, insert, update, delete, listByAccountId (via JOIN on tenant_memberships)
- [ ] T025 [P] [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/MembershipRepository.scala` — ScalikeJDBC queries: findByAccountAndTenant, findByTenantId, insert, updateRole, updateDisplayName, delete, countOwnersByTenantId

### Service Layer

- [ ] T026 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/AccountService.scala` — getAccount(accountId), deactivateAccount(accountId) with sole-owner check (FR-004, 409 if sole owner), reactivateAccount(accountId); each operation records audit entry
- [ ] T027 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/TenantService.scala` — createTenant(accountId, name) that inserts tenant + Owner membership atomically (FR-007), getTenant, listTenantsForAccount, updateTenant (Owner only), deleteTenant (Owner only, guard: no active projects/nodes per FR-010); each operation records audit entry

### REST Endpoints

- [ ] T028 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/AccountEndpoints.scala` — Tapir endpoints: `GET /api/v1/account`, `POST /api/v1/account/deactivate`, `GET /api/v1/account/credentials`, `PUT /api/v1/account/credentials/{credential_id}`, `DELETE /api/v1/account/credentials/{credential_id}` — all require session auth via AuthDirectives
- [ ] T029 [US1] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/TenantEndpoints.scala` — Tapir endpoints: `POST /api/v1/tenants`, `GET /api/v1/tenants`, `GET /api/v1/tenants/{tenant_id}` (membership required), `PUT /api/v1/tenants/{tenant_id}` (Owner), `DELETE /api/v1/tenants/{tenant_id}` (Owner)

### Wiring

- [ ] T030 [US1] Update `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — instantiate AccountService, TenantService, AccountEndpoints, TenantEndpoints; register new endpoints and routes with ApiRoutes; replace IdentityRepository with WebAuthnCredentialStore

**Checkpoint**: User Story 1 complete. A user can register, view their account, create tenants, and is automatically Owner. Tenant isolation enforced (cross-tenant returns 404).

---

## Phase 4: User Story 2 — Inviting Users and Assigning Tenant Roles (Priority: P2)

**Goal**: A tenant Owner invites users by account UUID. Invited users accept/decline. Owner can assign/change roles. RBAC enforced on all operations.

**Independent Test**: Owner invites User B → User B accepts → Owner promotes to Admin → Admin can manage members but cannot promote to Owner.

### Models

- [ ] T031 [P] [US2] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/Invitation.scala` — Invitation case class (id, tenantId, inviterId, inviteeId, state: InvitationState, createdAt, expiresAt, respondedAt, revokedBy, revokedAt) and InvitationState enum (Pending, Accepted, Declined, Expired, Revoked)

### Repositories

- [ ] T032 [P] [US2] Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/InvitationRepository.scala` — ScalikeJDBC queries: insert, findById, findPendingByInvitee, findByTenantId (with state filter), updateState, hasPendingInvitation(tenantId, inviteeId)

### Service Layer

- [ ] T033 [US2] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/MembershipService.scala` — inviteUser(actorId, tenantId, inviteeAccountId) with guards: invitee exists (404), not already member (409), no pending invite (409); acceptInvitation(accountId, invitationId) creates TenantMembership(role=MEMBER, displayName=null) atomically, rejects if expired (check expires_at < now() per FR-013); declineInvitation; revokeInvitation (Owner/Admin); listPendingInvitations must filter out expired (WHERE expires_at > now()); changeMemberRole with FR-018 constraints (Admin cannot promote to Owner, cannot change other Admins); removeMember (cannot remove sole Owner FR-019); leaveTenant (cannot leave as sole Owner); updateMemberDisplayName(accountId, tenantId, displayName); all operations record audit entries

### REST Endpoints

- [ ] T034 [US2] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/InvitationEndpoints.scala` — Tapir endpoints: `POST /api/v1/tenants/{tenant_id}/invitations` (Owner/Admin), `GET /api/v1/tenants/{tenant_id}/invitations` (Owner/Admin), `DELETE /api/v1/tenants/{tenant_id}/invitations/{invitation_id}` (Owner/Admin), `GET /api/v1/invitations` (session — invitee's view), `POST /api/v1/invitations/{invitation_id}/accept` (invitee), `POST /api/v1/invitations/{invitation_id}/decline` (invitee)
- [ ] T035 [US2] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/MembershipEndpoints.scala` — Tapir endpoints: `GET /api/v1/tenants/{tenant_id}/members` (membership), `PUT /api/v1/tenants/{tenant_id}/members/{account_id}/role` (Owner/Admin), `PUT /api/v1/tenants/{tenant_id}/members/me/display-name` (membership), `DELETE /api/v1/tenants/{tenant_id}/members/{account_id}` (Owner/Admin), `POST /api/v1/tenants/{tenant_id}/leave` (membership)

### Wiring

- [ ] T036 [US2] Update `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — instantiate MembershipService, InvitationEndpoints, MembershipEndpoints; register routes

**Checkpoint**: User Story 2 complete. Multi-user tenants with invitation flow and role-based access control. Admins can manage members with proper constraints.

---

## Phase 5: User Story 3 — Project Creation and Tenant Scoping (Priority: P2)

**Goal**: Tenant members (Member+) can create projects within a tenant. Projects are isolated to their tenant. Viewers can see but not modify.

**Independent Test**: Member creates project → project appears in tenant list → user from different tenant cannot see it → Viewer can see but not edit.

### Migrations

- [ ] T037 [US3] Create `control-plane/src/main/resources/db/migration/V006__create_projects.sql` — `projects` table (id, tenant_id FK ON DELETE RESTRICT, name, owner_id FK, created_at, updated_at) with UNIQUE(tenant_id, name) per data-model.md

### Models

- [ ] T038 [P] [US3] Create `control-plane/src/main/scala/com/orthanc/controlplane/model/Project.scala` — Project case class (id, tenantId, name, ownerId, createdAt, updatedAt)

### Repositories

- [ ] T039 [P] [US3] Create `control-plane/src/main/scala/com/orthanc/controlplane/repository/ProjectRepository.scala` — ScalikeJDBC queries: findById, findByTenantId, insert, update, delete, countByTenantId (for tenant deletion guard)

### Service Layer

- [ ] T040 [US3] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala` — createProject(accountId, tenantId, name) requires CreateProject permission (Member+), sets accountId as owner; getProject with tenant membership check; listProjects(tenantId) requires ViewProjects; updateProject requires project owner OR ManageAnyProject (Admin/Owner); deleteProject same auth; audit entries for all ops

### REST Endpoints

- [ ] T041 [US3] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/ProjectEndpoints.scala` — Tapir endpoints: `POST /api/v1/tenants/{tenant_id}/projects` (Member+), `GET /api/v1/tenants/{tenant_id}/projects` (membership), `GET /api/v1/projects/{project_id}` (membership in project's tenant), `PUT /api/v1/projects/{project_id}` (project owner or Admin/Owner), `DELETE /api/v1/projects/{project_id}` (project owner or Admin/Owner)

### Wiring

- [ ] T042 [US3] Update `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — instantiate ProjectService, ProjectEndpoints; register routes

### Tenant Deletion Guard

- [ ] T043 [US3] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/TenantService.scala` — implement deleteTenant guard: query ProjectRepository.countByTenantId, reject with 409 if > 0 (FR-010)

**Checkpoint**: User Story 3 complete. Projects are scoped to tenants. RBAC enforced on project operations. Tenant deletion blocked while projects exist.

---

## Phase 6: User Story 4 — Node Enrollment at Tenancy vs. Project Level (Priority: P3)

**Goal**: Admins generate tenant-scoped enrollment tokens; project owners generate project-scoped tokens. Nodes enroll at the appropriate scope. Tenant-level nodes can be narrowed to a project.

**Independent Test**: Generate tenant-scoped token → enroll node → verify node is tenant-level → narrow to project → verify node is project-scoped.

### Migrations

- [ ] T044 [US4] Create `control-plane/src/main/resources/db/migration/V007__extend_enrollment_with_scope.sql` — ALTER `enrollment_tokens` ADD `enrollment_scope` VARCHAR(10) NOT NULL DEFAULT 'PROJECT' CHECK, ADD `tenant_id` UUID FK nullable; ALTER `node_registrations` ADD same columns; ADD CHECK constraints per data-model.md §8-9

### Service Layer

- [ ] T045 [US4] Create `control-plane/src/main/scala/com/orthanc/controlplane/service/EnrollmentScopeService.scala` — createTenantScopedToken(accountId, tenantId, ...) requires CreateTenantEnrollmentToken (Admin/Owner); createProjectScopedToken(accountId, projectId, ...) requires project owner or Admin/Owner; narrowNodeScope(accountId, nodeId, projectId) updates scope from TENANT to PROJECT (reject if already PROJECT-scoped, 409); audit entries

### REST Endpoints

- [ ] T046 [US4] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/EnrollmentEndpoints.scala` — Tapir endpoints: `POST /api/v1/tenants/{tenant_id}/enrollment-tokens` (Admin/Owner), `POST /api/v1/projects/{project_id}/enrollment-tokens` (project owner or Admin/Owner), `POST /api/v1/nodes/{node_id}/narrow-scope` (Admin/Owner in node's tenant)

### Wiring

- [ ] T047 [US4] Update `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — instantiate EnrollmentScopeService, EnrollmentEndpoints; register routes

**Checkpoint**: User Story 4 complete. Two-tier enrollment (tenant/project) working. Scope narrowing operational. Scope widening rejected.

---

## Phase 7: User Story 5 — Role-Based Permissions for Project Operations (Priority: P3)

**Goal**: Verify that all operations enforce correct role-based permissions across different tenant contexts. A user's effective permissions depend on the tenant_id in the URL path.

**Independent Test**: User with Member role in Tenant A and Admin in Tenant B → verify different permission levels when accessing each tenant's endpoints.

### Cross-Cutting Permission Enforcement

- [ ] T048 [US5] Review and harden `control-plane/src/main/scala/com/orthanc/controlplane/auth/AuthorizationService.scala` — verify every endpoint permission mapping matches the permission table in data-model.md §5 (TenantRole); ensure cross-tenant requests return 404 (not 403); ensure Member can only create project-scoped enrollment tokens for projects they own

### Edge Case Handling

- [ ] T049 [US5] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/AccountService.scala` — deactivation edge case: check if account is sole Owner of any tenant, reject with 409 listing affected tenants; suspended memberships preserved for reactivation
- [ ] T050 [US5] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/TenantService.scala` — deleteTenant edge case: also check for enrolled nodes (not just projects) per FR-010; node decommission when tenant deleted via cascade
- [ ] T051 [US5] Update `control-plane/src/main/scala/com/orthanc/controlplane/service/ProjectService.scala` — deleteProject edge case: decommission project-scoped nodes (mark decommissioned), tenant-scoped nodes remain enrolled at tenant level per spec edge cases

**Checkpoint**: User Story 5 complete. Full RBAC enforcement across all operations. All edge cases handled.

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: Audit trail endpoint, structured logging, cleanup

### Audit Trail

- [ ] T052 [P] Create `control-plane/src/main/scala/com/orthanc/controlplane/api/AuditEndpoints.scala` — Tapir endpoint: `GET /api/v1/tenants/{tenant_id}/audit` (Admin/Owner) with query params: resource_type, action, limit (default 50), offset; paginated response
- [ ] T053 Update `control-plane/src/main/scala/com/orthanc/controlplane/Main.scala` — register AuditEndpoints routes

### Structured Logging

- [ ] T054 [P] Configure structured JSON logging in `control-plane/src/main/resources/logback.xml` — ensure WARN-level auth denial logs include fields: actor, tenant, action, reason per FR-020a; use logstash-logback-encoder for JSON output

### Cleanup

- [ ] T055 [P] Update `control-plane/src/main/resources/db/migration/V002__create_accounts_and_credentials.sql` — add COMMENT ON TABLE for accounts and credentials documenting their purpose and relationship to the former identities table
- [ ] T056 Validate RBAC performance per SC-004 — measure p95 overhead of AuthorizationService (membership lookup + permission check) across representative endpoints; confirm < 10ms delta using request timing logs from ApiRoutes
- [ ] T057 Run quickstart.md validation — execute the 8-step verification walkthrough from `specs/023-account-tenancy-rbac/quickstart.md` end-to-end against running application

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 — **BLOCKS all user stories**
- **User Story 1 (Phase 3)**: Depends on Phase 2 — MVP target
- **User Story 2 (Phase 4)**: Depends on Phase 2; optionally integrates with US1 (shares membership tables from T021)
- **User Story 3 (Phase 5)**: Depends on Phase 2; integrates with US1 (tenant must exist)
- **User Story 4 (Phase 6)**: Depends on Phase 2 + US3 (project-scoped tokens need projects)
- **User Story 5 (Phase 7)**: Depends on Phase 2 + US1-US4 (cross-cutting verification)
- **Polish (Phase 8)**: Depends on all user stories being complete

### User Story Dependencies

```
Phase 1 (Setup)
    │
    ▼
Phase 2 (Foundational) ──── BLOCKS ALL ────┐
    │                                       │
    ▼                                       ▼
Phase 3 (US1: Accounts + Tenants)     Can be parallelized:
    │                                  US2 + US3 after US1
    ├──► Phase 4 (US2: Invitations & Roles)
    │
    ├──► Phase 5 (US3: Projects)
    │         │
    │         ▼
    │    Phase 6 (US4: Node Enrollment Scoping)
    │
    └──► Phase 7 (US5: Permission Hardening) ◄── needs US1-US4
              │
              ▼
         Phase 8 (Polish)
```

### Within Each User Story

- Models before repositories
- Repositories before services
- Services before endpoints
- Endpoints before wiring (Main.scala update)
- Core implementation before edge cases

### Parallel Opportunities

- **Phase 2**: T005+T006 (migrations), T007-T010 (models), T011+T012+T013 (repos — different tables)
- **Phase 3**: T022+T023 (models), T024+T025 (repos)
- **Phase 4**: T031 model + T032 repo can run in parallel
- **Phase 5**: T038 model + T039 repo can run in parallel
- **Phase 8**: T052+T054+T055 (independent files)

---

## Parallel Example: Phase 2 (Foundational)

```bash
# Batch 1 — Migrations (T003 must run before T004; T005, T006 parallel with each other)
Task T003: "Create V002 migration for accounts and credentials"
Task T004: "Create V003 migration for data migration from identities"  # depends on T003
Task T005: "Create V004 migration for tenants"                         # parallel with T003/T004
Task T006: "Create V008 migration for audit entries"                   # parallel with T003/T004

# Batch 2 — Models (all parallel, different files)
Task T007: "Create Account model"
Task T008: "Create Credential model"
Task T009: "Create TenantRole enum with permissions"
Task T010: "Create AuditEntry model"

# Batch 3 — Repositories (parallel, different files)
Task T011: "Create AccountRepository"
Task T012: "Create CredentialRepository"
Task T013: "Create AuditRepository"

# Batch 4 — Auth refactoring (sequential: T014 → T015 → T016 → T017 → T018)
Task T014: "Refactor IdentityRepository → WebAuthnCredentialStore"
Task T015: "Update SessionManager for account-based sessions"
Task T016: "Update WebAuthnService for account/credential model"
Task T017: "Update WebAuthnEndpoints"
Task T018: "Update SessionEndpoints"

# Batch 5 — Authorization (sequential: T019 → T020)
Task T019: "Create AuthorizationService"
Task T020: "Create AuthDirectives"
```

---

## Parallel Example: Phase 3 (User Story 1)

```bash
# Batch 1 — Migration
Task T021: "Create V005 migration for memberships and invitations"

# Batch 2 — Models (parallel)
Task T022: "Create Tenant model"
Task T023: "Create TenantMembership model"

# Batch 3 — Repositories (parallel)
Task T024: "Create TenantRepository"
Task T025: "Create MembershipRepository"

# Batch 4 — Services (sequential: T026 then T027)
Task T026: "Create AccountService"
Task T027: "Create TenantService"

# Batch 5 — Endpoints (parallel)
Task T028: "Create AccountEndpoints"
Task T029: "Create TenantEndpoints"

# Batch 6 — Wiring
Task T030: "Update Main.scala with US1 components"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (proto contracts, build config)
2. Complete Phase 2: Foundational (migrations, models, auth refactor, RBAC framework)
3. Complete Phase 3: User Story 1 (accounts, tenants, ownership)
4. **STOP and VALIDATE**: Register passkey → create tenant → verify ownership
5. Deploy/demo if ready — single-user tenants with account management

### Incremental Delivery

1. Setup + Foundational → Foundation ready
2. Add US1 → Test independently → Deploy/Demo (**MVP!**)
3. Add US2 → Multi-user tenants with invitations and roles
4. Add US3 → Projects within tenants
5. Add US4 → Two-tier node enrollment
6. Add US5 → Permission hardening + edge cases
7. Polish → Audit UI, structured logging, validation

### Parallel Team Strategy

With multiple developers after Phase 2:

- Developer A: User Story 1 (accounts + tenants)
- Developer B: User Story 2 (invitations + roles) — can start models/repos in parallel with US1
- Developer C: User Story 3 (projects) — can start migration + model in parallel
- US4 starts after US3 completes (needs projects)
- US5 is a cross-cutting hardening pass after US1-US4

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- Each user story should be independently completable and testable
- Commit after each task or logical group
- Stop at any checkpoint to validate story independently
- T021 (memberships migration) is in US1 because tenants need memberships, but invitations in the same migration are used by US2
- Auth refactoring (T014-T018) is foundational because ALL endpoints depend on the new account-based sessions
- Proto codegen (T001-T002) is setup but proto messages are only used if gRPC services are exposed later — REST endpoints use Tapir/Circe directly
