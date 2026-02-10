# Data Model -- Node Enrollment (spec-004)

This document defines the entities, fields, relationships, state machines, and
validation rules for the node-enrollment feature.

---

## Entities

### Project

| Field                | Type      | Constraints                                      |
|----------------------|-----------|--------------------------------------------------|
| `id`                 | UUID      | PK                                               |
| `name`               | string    | unique per tenant                                |
| `tenant_id`          | UUID      | FK -> Tenant (control-plane internal; nodes never see this) |
| `owner_id`           | UUID      | FK -> User (passkey-authenticated via ADR-0007)  |
| `max_enrolled_nodes` | uint32    | configurable cap, per FR-019                     |
| `created_at`         | timestamp |                                                  |
| `updated_at`         | timestamp |                                                  |

---

### EnrollmentToken

| Field                    | Type   | Constraints                                          |
|--------------------------|--------|------------------------------------------------------|
| `id`                     | UUID   | PK                                                   |
| `project_id`             | UUID   | FK -> Project                                        |
| `token_hash`             | bytes  | SHA-256 of the opaque token; raw token never stored  |
| `usage_mode`             | enum   | SINGLE_USE, MULTI_USE                                |
| `max_uses`               | uint32 | only meaningful for MULTI_USE                        |
| `usage_count`            | uint32 | current usage, atomically incremented                |
| `status`                 | enum   | ACTIVE, EXPIRED, REVOKED, EXHAUSTED                  |
| `requested_cpu_cores`    | uint32 |                                                      |
| `requested_ram_mb`       | uint64 |                                                      |
| `requested_disk_io_mbps` | uint32 |                                                      |
| `expires_at`             | timestamp | default: created_at + 24 h, max: 7 days          |
| `created_by`             | UUID   | FK -> User                                           |
| `created_at`             | timestamp |                                                   |

#### State Machine -- EnrollmentToken

```
             expires_at reached
  ACTIVE ─────────────────────────► EXPIRED  (terminal)
    │
    │  owner revokes
    ├─────────────────────────────► REVOKED  (terminal)
    │
    │  usage_count >= max_uses
    │  (MULTI_USE) or
    │  usage_count >= 1
    │  (SINGLE_USE)
    └─────────────────────────────► EXHAUSTED (terminal)
```

| From   | To        | Trigger                                                                 |
|--------|-----------|-------------------------------------------------------------------------|
| ACTIVE | EXPIRED   | System: `expires_at` reached                                            |
| ACTIVE | REVOKED   | Project owner action                                                    |
| ACTIVE | EXHAUSTED | System: `usage_count >= max_uses` (MULTI_USE) or `usage_count >= 1` (SINGLE_USE) |

Terminal states: **EXPIRED**, **REVOKED**, **EXHAUSTED**.

---

### NodeRegistration

| Field                    | Type      | Constraints                              |
|--------------------------|-----------|------------------------------------------|
| `id`                     | UUID      | PK                                       |
| `node_id`                | UUID      | identifies the physical node; generated client-side at first enrollment |
| `project_id`             | UUID      | FK -> Project                            |
| `enrollment_token_id`    | UUID      | FK -> EnrollmentToken (which token was used) |
| `status`                 | enum      | ACTIVE, DRAINING, DECOMMISSIONED         |
| `reserved_cpu_cores`     | uint32    | copied from enrollment token             |
| `reserved_ram_mb`        | uint64    | copied from enrollment token             |
| `reserved_disk_io_mbps`  | uint32    | copied from enrollment token             |
| `credential_id`          | UUID      | FK -> NodeCredential (current active credential; internal only, not exposed in listing RPCs) |
| `enrolled_at`            | timestamp |                                          |
| `decommissioned_at`      | timestamp | nullable                                 |

**Composite unique constraint:** `(node_id, project_id)` -- a node can only be
enrolled once per project.

#### State Machine -- NodeRegistration

```
              unenrollment initiated
              or heartbeat timeout
  ACTIVE ──────────────────────────► DRAINING
                                        │
                                        │  drain complete:
                                        │  all Uruks checkpointed /
                                        │  redistributed
                                        ▼
                                    DECOMMISSIONED (terminal)
```

| From     | To               | Trigger                                                    |
|----------|------------------|------------------------------------------------------------|
| ACTIVE   | DRAINING         | Unenrollment initiated or heartbeat timeout                |
| DRAINING | DECOMMISSIONED   | Drain complete: all Uruks checkpointed / redistributed     |

Terminal state: **DECOMMISSIONED**.

---

### NodeCredential

| Field                    | Type      | Constraints                                        |
|--------------------------|-----------|----------------------------------------------------|
| `id`                     | UUID      | PK                                                 |
| `node_registration_id`   | UUID      | FK -> NodeRegistration                             |
| `certificate_serial`     | string    | X.509 serial number, unique                        |
| `certificate_fingerprint`| bytes     | SHA-256 of DER-encoded cert                        |
| `status`                 | enum      | ACTIVE, GRACE_PERIOD, REVOKED                      |
| `issued_at`              | timestamp |                                                    |
| `grace_deadline`         | timestamp | nullable; set during rotation                      |
| `revoked_at`             | timestamp | nullable                                           |
| `replaced_by`            | UUID      | FK -> NodeCredential, nullable; points to successor on rotation |

#### State Machine -- NodeCredential

```
              rotation initiated
  ACTIVE ──────────────────────────► GRACE_PERIOD
    │                                    │
    │  forcible revocation               │  grace_deadline reached
    │                                    │
    ▼                                    ▼
  REVOKED (terminal) ◄──────────── REVOKED (terminal)
```

| From         | To           | Trigger                                                         |
|--------------|--------------|-----------------------------------------------------------------|
| ACTIVE       | GRACE_PERIOD | Rotation initiated; new credential issued; both valid until grace_deadline |
| ACTIVE       | REVOKED      | Forcible revocation; immediate invalidation                     |
| GRACE_PERIOD | REVOKED      | `grace_deadline` reached; old credential invalidated            |

Terminal state: **REVOKED**.

---

### ResourceEnvelope (value object, not a separate table)

Used in `HeartbeatRequest` to report per-project resource usage.

| Field          | Type   | Description                          |
|----------------|--------|--------------------------------------|
| `cpu_cores`    | uint32 |                                      |
| `ram_mb`       | uint64 |                                      |
| `disk_io_mbps` | uint32 |                                      |
| `active_uruks` | uint32 |                                      |
| `max_uruks`    | uint32 | derived from reserved resources      |

---

### TenantConfig (optional, for per-tenant caps per FR-019)

| Field                    | Type   | Constraints                                  |
|--------------------------|--------|----------------------------------------------|
| `tenant_id`              | UUID   | PK, FK -> Tenant                             |
| `max_nodes_per_project`  | uint32 | default: unlimited / very high               |
| `max_projects_per_node`  | uint32 | default: unlimited / very high               |

---

## Relationships

```
User    1──*  Project              (owner)
Project 1──*  EnrollmentToken
Project 1──*  NodeRegistration
Node    1──*  NodeRegistration     (multi-project)
NodeRegistration 1──*  NodeCredential   (rotation chain)
EnrollmentToken  1──*  NodeRegistration (which token was used)
Tenant  1──*  Project
Tenant  1──1  TenantConfig
```

---

## Validation Rules

1. **Enrollment token creation** -- the project must exist; the requesting user
   must be the project owner; expiration must be <= 7 days from creation;
   resource envelope values (`requested_cpu_cores`, `requested_ram_mb`,
   `requested_disk_io_mbps`) must all be > 0.

2. **Enrollment** -- the token must have status ACTIVE and must not be expired
   (`expires_at` not reached). For SINGLE_USE tokens `usage_count` must be 0;
   for MULTI_USE tokens `usage_count` must be < `max_uses`. The sum of
   `reserved_ram_mb` across all ACTIVE registrations for the enrolling `node_id`
   plus the token's `requested_ram_mb` must not exceed the node's declared total
   RAM. The same capacity check applies to CPU cores and disk I/O.

3. **Unenrollment** -- the registration must be ACTIVE. It transitions first to
   DRAINING and then to DECOMMISSIONED only after the drain completes (all Uruks
   checkpointed or redistributed).

4. **Credential rotation** -- the registration must be ACTIVE and its current
   credential must be ACTIVE. A new credential is issued, and the old credential
   transitions to GRACE_PERIOD (both valid until `grace_deadline`).

5. **Forcible revocation** -- a credential transitions directly to REVOKED
   regardless of its current state (except when it is already REVOKED).

6. **Per-tenant caps** -- at enrollment time the system must verify that
   `count(ACTIVE registrations for this project) < tenant.max_nodes_per_project`
   **and** `count(ACTIVE registrations for this node) < tenant.max_projects_per_node`.

---

## Enrollment Flow (Sequence)

```
Project Owner                Control Plane                 Node Agent
     |                            |                            |
     |-- CreateEnrollmentToken -->|                            |
     |    (project_id, resource   |                            |
     |     envelope, expiration,  |                            |
     |     usage_mode)            |                            |
     |<-- token_string + URL -----|                            |
     |                            |                            |
     |  (out of band: owner gives token + URL to operator)     |
     |                            |                            |
     |                            |<-- EnrollNode -------------|
     |                            |    (token_string,          |
     |                            |     node_capacity)         |
     |                            |                            |
     |                            |-- validate token           |
     |                            |-- check capacity           |
     |                            |-- atomic: insert           |
     |                            |   registration + increment |
     |                            |   token usage + issue cert |
     |                            |                            |
     |                            |-- EnrollNodeResponse ----->|
     |                            |   (node_id, project_id,    |
     |                            |    credential, reserved    |
     |                            |    envelope)               |
     |                            |                            |
     |                            |<-- Heartbeat (per-project) |
     |                            |    (project credential)    |
```

The enrollment transaction (token validation, registration insert, token
usage-count increment, and certificate issuance) must execute atomically to
prevent race conditions on MULTI_USE tokens and capacity checks.
