# Feature Specification: ADR — Account Management, Tenancy & RBAC

**Feature Branch**: `022-account-tenancy-rbac`
**Created**: 2026-02-16
**Status**: Draft
**Type**: ADR (Architecture Decision Record — no implementation)
**Input**: User description: "We need to write an ADR about account management, project linking and role base linking. The tenancy works as a logical delimitation. Nodes are enrolled either at tenancy level or at project level."

## Scope

This feature produces **ADR-0023** (`docs/ADR/0023-account-tenancy-rbac.md`) — an architectural decision record defining the organizational model for Orthanc. No code is implemented; the deliverable is the ADR document and its entry in the ADR README index.

## Deliverables

1. `docs/ADR/0023-account-tenancy-rbac.md` — the ADR covering:
   - Account entity (decoupled from passkey credentials, 1:N)
   - Tenant as logical isolation boundary
   - Tenant membership and 4-role RBAC (Owner > Admin > Member > Viewer)
   - Invitation system design
   - Project linking to tenants
   - Two-tier node enrollment scoping (tenant-level vs. project-level)
   - Audit trail
2. `docs/ADR/README.md` — updated index entry and summary section

## Dependencies

- ADR-0005 (PostgreSQL + Flyway) — storage decisions referenced
- ADR-0007 (Passkey/WebAuthn) — account model extends the identity PoC
- ADR-0017 (Node Enrollment) — enrollment scoping extends existing model

## Follow-Up

Implementation of this ADR is tracked separately in `specs/023-account-tenancy-rbac/`.
