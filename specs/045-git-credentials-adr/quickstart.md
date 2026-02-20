# Quickstart: ADR-0024 Git Credential Sharing

**Feature**: 045-git-credentials-adr
**Date**: 2026-02-20

## What This Feature Produces

A single Architecture Decision Record (ADR-0024) at `docs/ADR/0024-git-credential-sharing.md`.

No code, no migrations, no proto changes.

## ADR Writing Guide

### Template Structure

Follow the existing ADR format (see `docs/ADR/README.md`):

1. **Title**: `# 0024: Git Credential Sharing Between Control-Plane and Node Agents`
2. **Metadata**:
   - Status: Proposed
   - Date: 2026-02-20
   - Feature: 045-git-credentials-adr
   - Depends on: ADR-0017, ADR-0018, ADR-0021
3. **Context**: Why the existing ADR-0021 §5 needs refinement (gaps identified in research.md)
4. **Decision**: Structured sections (§1–§N) covering:
   - §1 — Credential Delivery Protocol (Hybrid: push + on-demand renewal)
   - §2 — Credential Lease Model (in-memory, fencing-token-bound)
   - §3 — Multi-Repository Dispatch (URL-based routing)
   - §4 — Credential Lifecycle (provision → use → renew → drain-wipe)
   - §5 — Cross-Platform Broker (Unix sockets + Windows named pipes)
   - §6 — Security Invariants (5 invariants, each with enforcement mechanism)
5. **Consequences**: What becomes easier / harder
6. **Alternatives Considered**: The 4 alternatives from research.md with scoring matrix
7. **Constitution Compliance**: Map to Principles I–VI

### Sequence Diagrams to Include

The ADR MUST include diagrams for these scenarios:

1. **Happy path — Provision + Use**:
   - Control-plane → ProvisionCredentials → Node Agent → Broker stores
   - AssignTask → Uruk starts → git clone → GIT_ASKPASS → Broker serves → git succeeds

2. **Renewal — Token Expiry**:
   - Uruk git push → GIT_ASKPASS → Broker serves expired token → git 401
   - Broker → RenewCredentials RPC → Control-plane decrypts fresh → Broker updates
   - Retry git push → succeeds

3. **Drain — Credential Wipe**:
   - DIRECTIVE_UNENROLL_PROJECT via heartbeat → Node agent enters draining
   - Uruk completes current step → Broker wipes all credentials for uruk_id
   - Subsequent git operations fail (expected)

4. **Multi-Repo**:
   - ProvisionCredentials carries credentials[] for repos A and B
   - Uruk git clone repoA → Broker matches URL → serves repo A credentials
   - Uruk git push repoB → Broker matches URL → serves repo B credentials

### Validation Checklist

Before marking the ADR as complete:

- [ ] ADR follows project template format
- [ ] At least 3 alternatives evaluated with scoring matrix
- [ ] 5 security invariants explicitly listed with enforcement mechanisms
- [ ] Sequence diagrams for provision, use, renew, drain-wipe
- [ ] Cross-platform broker design (Linux + Windows)
- [ ] Multi-repository dispatch mechanism specified
- [ ] Constitution compliance section (Principles I–VI)
- [ ] Dependencies on ADR-0017, ADR-0018, ADR-0021 declared
- [ ] No implementation details beyond protocol semantics (no code)
