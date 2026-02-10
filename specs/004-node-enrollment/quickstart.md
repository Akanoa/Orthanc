# Quickstart: Node Enrollment

**Feature Branch**: `004-node-enrollment`
**Date**: 2026-02-10

## What This Feature Covers

This feature defines how data-plane nodes securely join Orthanc
projects. It introduces the **Project** entity, a **token-based
enrollment protocol** (modeled after GitLab CI runners), and
**per-project node credentials** with resource quota partitioning.

- **Enrollment tokens**: Project owners generate short-lived
  tokens carrying resource requirements
- **Node enrollment**: Nodes present tokens to receive per-project
  mTLS credentials
- **Multi-project support**: One node can serve multiple projects
  with resource quota deduction
- **Credential rotation**: Per-project credential lifecycle with
  grace periods
- **Automatic decommissioning**: Heartbeat-based failure detection
  per project

## Reading Order

### 1. Specification (start here)
**[spec.md](spec.md)** — 5 user stories (enrollment token
generation, node enrollment, multi-project, unenrollment,
credential rotation), 20 functional requirements, 8 success
criteria, edge cases, and clarifications from the review session.

### 2. Research
**[research.md](research.md)** — Technical investigation of 5
topics:
- Enrollment token model (opaque random + DB lookup)
- Node credential model (per-project mTLS certificates)
- Multi-project resource partitioning (control-plane ledger)
- Heartbeat extension for per-project reporting
- Project entity minimal definition

### 3. Data Model
**[data-model.md](data-model.md)** — Entity definitions, field
types, relationships, state machines (EnrollmentToken,
NodeRegistration, NodeCredential), validation rules, and
enrollment sequence diagram.

### 4. Contracts
**[contracts/](contracts/)** — Protobuf schemas:
- `node_enrollment.proto` — NodeEnrollmentService (8 RPCs)
- `node_enrollment_ext.proto` — Documented extensions to existing
  `orthanc.uruk.v1` contracts (project_id fields, new directive)

### 5. Implementation Plan
**[plan.md](plan.md)** — Technical context, constitution
compliance, project structure, and ADR mapping.

## Target ADR

This feature produces one Architecture Decision Record:

| ADR | Title | File | Key Decision |
|-----|-------|------|-------------|
| **0017** | Node Enrollment and Project Identity | [0017](../../docs/ADR/0017-node-enrollment.md) | Token-based enrollment, per-project mTLS credentials, resource quota partitioning, heartbeat-based decommissioning |

## Key Design Decisions

1. **Opaque tokens, not JWTs** — Enrollment tokens are random
   secrets validated via database lookup. Immediate revocation,
   atomic consumption, no signing key management.

2. **Per-project mTLS credentials** — Each enrollment produces a
   unique X.509 client certificate. Native gRPC integration,
   per-project isolation, rotation via certificate overlap.

3. **Resource allocation in token** — Project owners specify
   desired resources when creating the enrollment token. The
   node validates capacity at enrollment time.

4. **No self-unenrollment** — Nodes don't explicitly leave.
   Heartbeat cessation triggers per-project decommissioning.

5. **Tenant-transparent nodes** — Nodes know about project
   partitions but not tenants. The control plane maps projects
   to tenants internally.

## How This Connects to Existing Architecture

```
┌──────────────────────────────────────────────────────┐
│                  Control Plane (Scala/Pekko)          │
│  ADR 0001-0012: Cluster, auth, channels              │
│  ADR 0013-0016: Uruk execution, tasks, capabilities  │
│                                                      │
│  NEW: Project entity, enrollment token lifecycle,    │
│       node registration ledger, credential CA,       │
│       per-project heartbeat monitoring               │
└────────────────┬─────────────────────────────────────┘
                 │ gRPC + mTLS (per-project credential)
                 │ NEW: NodeEnrollmentService
                 │ EXTENDED: project_id on existing RPCs
                 │
┌────────────────▼─────────────────────────────────────┐
│                  Node Agent (Rust/Tokio)              │
│  ADR 0001-0002: Static binary, zero dependencies     │
│  ADR 0013: Uruk runtime, heartbeat                   │
│                                                      │
│  NEW: Enrollment client, per-project credential      │
│       storage, partitioned resource Semaphores,      │
│       per-project heartbeat streams                  │
└──────────────────────────────────────────────────────┘
```

## Glossary

| Term | Definition |
|------|-----------|
| **Project** | A workspace representing a "virtual company." Owns nodes, tokens, and task trees. Maps to a tenant (control-plane internal) |
| **Enrollment Token** | Short-lived opaque secret for bootstrapping node registration. Carries resource requirements. Single-use or multi-use |
| **Node Registration** | The association between a node and a project. Records reserved resources and credential |
| **Node Credential** | Per-project mTLS client certificate issued at enrollment. Authenticates all post-enrollment communication |
| **Resource Envelope** *(requested)* | The resource dimensions (CPU, RAM, disk I/O) that a project owner specifies in an enrollment token — what the project *wants* from the node |
| **Resource Reservation** *(allocated)* | The portion of a node's capacity that is committed to a specific project after successful enrollment — what the node *grants* |
| **Node Capacity** *(total)* | The full physical resources of the node as self-reported at enrollment time. The sum of all reservations must not exceed this value |
| **Tenant** | Control-plane-internal grouping of projects. Nodes are not aware of tenants |
| **Decommissioning** | Automatic removal of a node from a project after heartbeat timeout. Releases reserved resources |
| **Credential Rotation** | Replacing a node's per-project mTLS certificate with a new one. Grace period allows overlap |
| **Drain** | Graceful shutdown of a node's Uruks for a specific project. Checkpoints in-flight work before releasing resources |

## Success Criteria Traceability

| SC | Measurable Outcome | ADR-0017 Section(s) | How Design Enables It |
|----|-------------------|--------------------|-----------------------|
| **SC-001** | Enrollment in under 30 seconds | Section 2 (Token Model), Section 3 (Enrollment Flow) | Single `EnrollNode` RPC with synchronous validation in one atomic DB transaction. No multi-step negotiations. |
| **SC-002** | Per-project resource usage within 5% of actual | Section 6 (Per-Project Heartbeat Extension) | Per-project heartbeat streams with `project_id` on `ResourceUsage`. Node partitions resources via Semaphore permits. |
| **SC-003** | Released quota available within 10s | Section 7 (Unenrollment), Section 9 (Resource Release) | DECOMMISSIONED registration releases reserved resources immediately. Capacity check includes freed capacity in next transaction. |
| **SC-004** | Credential rotation without dropping heartbeats | Section 10 (Credential Rotation) | Grace period overlap: both old and new certificates valid until `grace_deadline`. TLS layer accepts either during overlap. |
| **SC-005** | Single-use token: exactly one enrollment | Section 2 (Token Model), Section 3 (Enrollment Flow) | Atomic `UPDATE ... WHERE status = 'active' AND usage_count < max_uses`. PostgreSQL serialization prevents concurrent success. |
| **SC-006** | 100% audit trail capture | Section 12 (Audit Trail) | Seven event types with actor, timestamp, and event-specific data. FR-015 mandates completeness. |
| **SC-007** | Revoked token rejected within 1s | Section 2 (Token Model) | Opaque DB lookup (not JWT). Revocation is immediate `UPDATE`. No TTL caching or revocation list propagation. |
| **SC-008** | Revoked credential detected via heartbeat timeout | Section 11 (Forcible Revocation), Section 8 (Auto-Decommissioning) | Zero-grace revocation -> TLS handshake rejection -> heartbeat timeout -> task redistribution per ADR-0014. |
