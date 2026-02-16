# Data Model: WebAuthn Feasibility PoC

**Date**: 2026-02-16
**Feature**: 021-webauthn-multitenancy

> **Note**: This is a temporary PoC data model. The production identity model (Tenant/User/Role/Credential) will be designed in a dedicated ADR and will replace this table entirely.

## Entity Diagram

```text
┌──────────────────────┐
│     identities       │
├──────────────────────┤
│ id              (PK) │
│ credential_id        │  ← WebAuthn credential ID (from authenticator)
│ public_key_cose      │  ← public key in COSE format
│ sign_count           │  ← signature counter (cloning detection)
│ user_handle          │  ← WebAuthn userHandle (opaque, sent to authenticator)
│ display_name         │  ← ceremony display name
│ is_discoverable      │  ← supports discoverable login
│ created_at           │
└──────────────────────┘
```

## Table

### identities

A single row per passkey registration. Each passkey creates a separate identity. No linking of multiple passkeys to a single person (out of scope for PoC).

| Column | Type | Constraints | Description |
|--------|------|-------------|-------------|
| `id` | `UUID` | PK, DEFAULT gen_random_uuid() | Internal identifier |
| `credential_id` | `BYTEA` | NOT NULL, UNIQUE | WebAuthn credential ID (from authenticator) |
| `public_key_cose` | `BYTEA` | NOT NULL | Public key in COSE format |
| `sign_count` | `BIGINT` | NOT NULL, DEFAULT 0 | Signature counter for cloning detection |
| `user_handle` | `BYTEA` | NOT NULL, UNIQUE | Random 64-byte value used as WebAuthn userHandle. Opaque identifier sent to authenticators. |
| `display_name` | `VARCHAR(255)` | NOT NULL | Human-readable name for WebAuthn ceremonies (auto-generated, e.g., "Orthanc User 2026-02-16T10:30") |
| `is_discoverable` | `BOOLEAN` | NOT NULL, DEFAULT true | Whether the credential supports discoverable login |
| `created_at` | `TIMESTAMPTZ` | NOT NULL, DEFAULT now() | Registration timestamp |

**Indexes**:
- `UNIQUE(credential_id)` — WebAuthn lookup by credentialId
- `UNIQUE(user_handle)` — WebAuthn lookup by userHandle

**Notes**:
- `credential_id` and `public_key_cose` are binary (BYTEA) because WebAuthn uses raw byte arrays. The Yubico library's `ByteArray` type handles base64url encoding for JSON transport.
- `sign_count` is updated on every successful authentication to detect credential cloning.
- `user_handle` is a random opaque value (not the identity UUID) per WebAuthn spec recommendation. This prevents leaking internal IDs to authenticators.

## In-Memory Structures (not persisted)

### Sessions

Stored in `ConcurrentHashMap[String, SessionData]`. Lost on server restart.

| Field | Type | Description |
|-------|------|-------------|
| `token` | `String` | 256-bit random, base64url-encoded. Map key. |
| `identityId` | `UUID` | FK → identities(id) |
| `createdAt` | `Instant` | Session creation time |
| `expiresAt` | `Instant` | createdAt + 24 hours |

### Challenges

Stored in `ConcurrentHashMap[String, ChallengeData]`. Transient, 5-minute TTL.

| Field | Type | Description |
|-------|------|-------------|
| `challengeId` | `String` | Random ID, map key |
| `challenge` | `ByteArray` | The WebAuthn challenge value |
| `userHandle` | `Option[ByteArray]` | Present for registration (links to identity being registered) |
| `requestOptions` | `Either[PublicKeyCredentialCreationOptions, AssertionRequest]` | Full options object needed to finish the ceremony |
| `createdAt` | `Instant` | For TTL enforcement |

## Flyway Migration: V001__create_identities.sql

```sql
-- Temporary PoC table. Will be replaced by a proper identity model
-- designed in a dedicated ADR (Tenant/User/Role/Credential).
CREATE TABLE identities (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    credential_id    BYTEA        NOT NULL UNIQUE,
    public_key_cose  BYTEA        NOT NULL,
    sign_count       BIGINT       NOT NULL DEFAULT 0,
    user_handle      BYTEA        NOT NULL UNIQUE,
    display_name     VARCHAR(255) NOT NULL,
    is_discoverable  BOOLEAN      NOT NULL DEFAULT true,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
```

## Validation Rules

| Entity | Rule | Source |
|--------|------|--------|
| Identity | `user_handle` must be exactly 64 random bytes | WebAuthn spec recommendation |
| Identity | `display_name` must be non-empty, max 255 chars | FR-011 |
| Identity | `credential_id` must be unique across all identities | WebAuthn spec (DB unique constraint) |
| Identity | `sign_count` must monotonically increase on each authentication | WebAuthn spec (cloning detection) |
| Identity | `public_key_cose` must be valid COSE key | Validated by Yubico library at registration |
| Session | `token` must be 256-bit cryptographically random | FR-007 |
| Session | Must expire after 24 hours | Clarification 2026-02-15 |
| Challenge | Must expire after 5 minutes | PoC decision |

## Session Lifecycle

```text
  (registration or authentication succeeds)
                    │
                    ▼
               ┌─────────┐
               │  ACTIVE  │
               └────┬─────┘
                    │
          ┌─────────┼──────────┐
          │         │          │
     cookie cleared expiry  server restart
          │         │          │
          ▼         ▼          ▼
       ┌──────────────────────────┐
       │       INVALIDATED       │
       │  (removed from map)     │
       └──────────────────────────┘
```
