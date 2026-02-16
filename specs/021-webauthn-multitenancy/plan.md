# Implementation Plan: WebAuthn Feasibility PoC

**Branch**: `021-webauthn-multitenancy` | **Date**: 2026-02-16 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/021-webauthn-multitenancy/spec.md`

## Summary

Prove that the Yubico java-webauthn-server library integrates cleanly with the existing Scala 3 / Pekko HTTP + Tapir control plane. Implement passkey registration and authentication ceremonies against a single `identities` table in PostgreSQL. No tenant modeling, no multi-user logic — pure WebAuthn round-trip validation.

## Technical Context

**Language/Version**: Scala 3.3.4 / JVM 21 (existing control-plane stack)
**Primary Dependencies**: Pekko HTTP 1.1.0, Tapir 1.11.11, Yubico webauthn-server-core 2.8.1, ScalikeJDBC 4.3.2, Flyway 11.3.0
**Storage**: PostgreSQL 16+ (single `identities` table)
**Testing**: ScalaTest + Pekko HTTP TestKit (existing), manual browser testing for WebAuthn ceremonies
**Target Platform**: JVM server, localhost development
**Project Type**: Single project (control-plane sbt project)
**Performance Goals**: Registration <10s, authentication <5s (excluding authenticator interaction)
**Constraints**: WebAuthn requires browser context; automated end-to-end testing of ceremonies is not feasible without a virtual authenticator
**Scale/Scope**: Single developer, single instance, PoC validation only

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Self-contained PoC: single table, 4 REST endpoints, throwaway HTML page. No dependency on unimplemented features. MVP = register + authenticate round-trip. |
| **II. Contract-First Design** | PASS | REST API contract defined in `contracts/webauthn-api.yaml` (OpenAPI 3.1). Tapir endpoints generate Swagger docs. `CredentialRepositoryV2` interface is the boundary between Yubico lib and persistence. |
| **III. Security by Default** | PASS | Passkey-only auth (no passwords). Challenge replay protection. Origin verification. No secrets in logs. Session cookies: HttpOnly, Secure, SameSite=Strict. Security Considerations section in spec. |
| **IV. Technology Agnosticism** | PASS | WebAuthn is a W3C standard. Yubico library is a JVM dependency, not a vendor lock-in. Persistence via SQL (portable). Domain logic does not leak provider-specific types. |
| **V. Distributed Resilience** | N/A | Single-instance PoC. No distributed state. Sessions are in-memory and lost on restart (documented as acceptable). |
| **VI. Formal Verification** | N/A | No distributed protocols or safety-critical algorithms introduced. The WebAuthn ceremony is validated by the Yubico library (externally verified). No custom state machines requiring TLA+ or Dafny. |

## Project Structure

### Documentation (this feature)

```text
specs/021-webauthn-multitenancy/
├── spec.md              # Feature specification
├── plan.md              # This file
├── research.md          # Phase 0 output (Yubico API, DB layer, session mgmt)
├── data-model.md        # Phase 1 output (single identities table)
├── quickstart.md        # Phase 1 output (how to run the PoC)
├── contracts/
│   └── webauthn-api.yaml  # OpenAPI 3.1 contract
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── build.sbt                          # Add: webauthn-server-core, scalikejdbc, flyway, postgresql
├── src/main/
│   ├── resources/
│   │   ├── application.conf           # Add: db, webauthn config sections
│   │   ├── db/migration/
│   │   │   └── V001__create_identities.sql
│   │   └── static/
│   │       └── index.html             # Throwaway WebAuthn test page
│   └── scala/com/orthanc/controlplane/
│       ├── Main.scala                 # Add: DB init, Flyway migration, WebAuthn routes
│       ├── api/
│       │   ├── ApiRoutes.scala        # Add: WebAuthn + session endpoints
│       │   ├── WebAuthnEndpoints.scala  # Tapir endpoint definitions
│       │   └── SessionEndpoints.scala   # Tapir endpoint definitions
│       ├── auth/
│       │   ├── WebAuthnService.scala  # RelyingParty wrapper, ceremony orchestration
│       │   ├── SessionManager.scala   # ConcurrentHashMap session store
│       │   ├── ChallengeStore.scala   # ConcurrentHashMap challenge store
│       │   └── IdentityRepository.scala # CredentialRepositoryV2 impl + ScalikeJDBC
│       ├── config/
│       │   └── AppConfig.scala        # Add: DbConfig, WebAuthnConfig
│       └── model/
│           └── ...                    # Existing models (unchanged)
└── src/test/
    └── scala/com/orthanc/controlplane/
        ├── api/                       # Existing tests (unchanged)
        ├── auth/
        │   ├── SessionManagerSpec.scala
        │   ├── ChallengeStoreSpec.scala
        │   └── IdentityRepositorySpec.scala  # Requires test DB
        └── integration/
            └── WebAuthnFlowSpec.scala  # End-to-end HTTP test (mocked authenticator)
```

**Structure Decision**: All new code goes into the existing `control-plane` sbt project under an `auth/` package. No new subprojects. This is the simplest structure for a PoC that extends the existing HTTP server.

## Key Design Decisions

### 1. CredentialRepositoryV2 Implementation

The Yubico library delegates all persistence via the `CredentialRepositoryV2[CredentialRecord]` interface. Our `IdentityRepository` implements this interface backed by ScalikeJDBC queries against the `identities` table.

Required methods:
- `getCredentialDescriptorsForUserHandle(ByteArray)` → lookup by `user_handle`
- `lookup(ByteArray, ByteArray)` → lookup by `credential_id` + `user_handle`
- `lookupAll(ByteArray)` → all credentials for a `credential_id`
- `credentialIdExists(ByteArray)` → existence check

Since identity = credential (1:1) in this PoC, these map directly to single-row queries.

### 2. Ceremony Flow

```
Browser                    Server (Pekko HTTP)              Yubico Library
  │                              │                              │
  │── POST /register/begin ─────►│                              │
  │                              │── startRegistration() ──────►│
  │                              │◄── CreationOptions ──────────│
  │                              │  (store challenge in map)    │
  │◄── {challengeId, options} ───│                              │
  │                              │                              │
  │── navigator.credentials      │                              │
  │   .create(options)           │                              │
  │                              │                              │
  │── POST /register/finish ────►│                              │
  │   {challengeId, credential}  │── finishRegistration() ─────►│
  │                              │◄── RegistrationResult ───────│
  │                              │  (insert identity row)       │
  │                              │  (create session)            │
  │◄── {identityId} + cookie ────│                              │
```

Authentication follows the same pattern with `startAssertion()` / `finishAssertion()`.

### 3. JSON Handling

The Yubico library provides built-in JSON serialization:
- `PublicKeyCredentialCreationOptions.toCredentialsCreateJson()` → JSON for browser
- `PublicKeyCredential.parseRegistrationResponseJson(String)` → parse browser response

The REST endpoints pass these JSON strings through as opaque objects. Tapir handles the outer request/response envelope with Circe. No need to model WebAuthn internals in Scala case classes.

### 4. Database Initialization

Flyway runs migrations on application startup (before HTTP server binds). ScalikeJDBC connection pool initialized from `application.conf`. Both are wired in `Main.scala`.

### 5. Static File Serving

The throwaway `index.html` is served via Pekko HTTP's `getFromResourceDirectory("static")` directive, mounted at `/`. This coexists with the Tapir API routes and Swagger UI.

## Complexity Tracking

No constitution violations. No complexity justification needed.
