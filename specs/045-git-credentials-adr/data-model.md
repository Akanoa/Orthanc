# Data Model: Git Credential Sharing

**Feature**: 045-git-credentials-adr
**Date**: 2026-02-20

## Overview

This ADR introduces no new database tables or proto messages. It refines the semantics of existing entities from ADR-0021 and feature 044. This document captures the logical model for the credential lease lifecycle.

## Entities

### Credential Lease (Logical — In-Memory Only)

A credential lease is a runtime concept held in the node-agent's credential broker. It is never persisted to disk or database.

| Field | Type | Description |
|-------|------|-------------|
| uruk_id | string | The Uruk this lease is bound to |
| task_id | string | The task assignment this lease correlates with |
| fencing_token | uint64 | Validates lease is for current assignment (prevents stale leases) |
| repository_url | string | The git repository URL these credentials authenticate |
| credential_type | enum (HTTPS, SSH) | Type of authentication material |
| https_username | string (optional) | HTTPS username (if HTTPS type) |
| https_token | secret string | HTTPS token/PAT (if HTTPS type) — zeroized on drop |
| ssh_private_key | secret bytes | SSH private key PEM (if SSH type) — zeroized on drop |
| ssh_passphrase | secret string (optional) | SSH key passphrase (if SSH type) — zeroized on drop |
| provisioned_at | timestamp | When credentials were received from control-plane |
| expires_at | timestamp (optional) | When the credential becomes invalid (for proactive renewal) |

### State Transitions

```
                    ProvisionCredentials RPC
                           │
                           ▼
                     ┌──────────┐
                     │ ACTIVE   │◄──── RenewCredentials (refreshes token/key)
                     └────┬─────┘
                          │
              ┌───────────┼───────────┐
              │           │           │
         drain       task complete   401/403
         directive    (normal end)   (reactive)
              │           │           │
              ▼           ▼           ▼
         ┌─────────┐ ┌─────────┐ ┌──────────┐
         │ WIPED   │ │ WIPED   │ │ RENEWING │
         └─────────┘ └─────────┘ └────┬─────┘
                                      │
                                      ▼
                                ┌──────────┐
                                │ ACTIVE   │ (new credentials)
                                └──────────┘
```

- **ACTIVE**: Credentials are in broker memory, available to GIT_ASKPASS
- **RENEWING**: Old credentials expired or rejected; RenewCredentials RPC in flight
- **WIPED**: Credentials zeroized and removed from broker; lease terminated

### Existing Entities Referenced (No Changes)

- **project_repositories** (table, V019): Source of encrypted credentials — control-plane decrypts before sending via ProvisionCredentials RPC
- **CredentialService** (proto, ADR-0021): `ProvisionCredentials`, `RenewCredentials`, `RevokeCredentials` RPCs — semantics refined by this ADR but wire format unchanged

## Relationships

```
Control-Plane                    Node Agent                     Uruk Process
─────────────                    ──────────                     ────────────
project_repositories             credential_broker              GIT_ASKPASS helper
  (encrypted at rest)  ───RPC──►   (decrypted in memory)  ──IPC──► git process
                                   keyed by (uruk_id, url)       (never sees creds)
```

## Validation Rules

- Fencing token on `ProvisionCredentials` MUST match the task's current fencing token (prevents stale Uruk from requesting credentials)
- Credential lease MUST be wiped when drain directive is received, regardless of whether the Uruk has completed
- Broker MUST NOT serve credentials for a uruk_id whose fencing token has been superseded
- Broker MUST NOT persist any credential material to disk, even temporarily
