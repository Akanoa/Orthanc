# Feature Specification: WebAuthn Feasibility PoC

**Feature Branch**: `021-webauthn-multitenancy`
**Created**: 2026-02-15
**Status**: Draft
**Input**: Verify WebAuthn/passkey feasibility on the Scala/Pekko stack with Yubico java-webauthn-server. Pure technical PoC -- no account management, no tenant isolation, no multi-user modeling.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Register a New Identity via Passkey (Priority: P1)

A user visits the PoC page and clicks "Register". Their browser/OS prompts them to create a passkey (fingerprint, face, security key, or platform authenticator). Once the ceremony completes, a new row is inserted in the `identities` table and the user receives a session cookie. No username, email, or password is involved.

**Why this priority**: This is the core feasibility question: does the Yubico library integrate cleanly with Pekko HTTP + Tapir, and can a passkey registration ceremony complete end-to-end?

**Independent Test**: Open the PoC page in a browser, complete the WebAuthn registration ceremony, verify a session cookie is set and the identity exists in the database.

**Acceptance Scenarios**:

1. **Given** a user with no existing identity, **When** they initiate registration and complete the WebAuthn ceremony, **Then** a new identity row is created and they receive a session cookie.
2. **Given** a user completing registration, **When** the ceremony succeeds, **Then** no username, email, or password was requested at any point.
3. **Given** a user whose authenticator rejects the ceremony (e.g., biometric failure), **When** the registration attempt fails, **Then** no identity row is created and the user sees a clear error message.

---

### User Story 2 - Authenticate with an Existing Passkey (Priority: P1)

A returning user visits the PoC page and clicks "Sign in". Their browser/OS prompts them to use an existing passkey. Once verified, they receive a session cookie bound to their existing identity.

**Why this priority**: Proves the round-trip: register once, authenticate repeatedly. Both ceremonies must work for feasibility.

**Independent Test**: Register (US1), clear the session cookie, authenticate again. Verify the session is bound to the same identity.

**Acceptance Scenarios**:

1. **Given** a user who previously registered a passkey, **When** they initiate authentication and complete the WebAuthn ceremony, **Then** they receive a session cookie bound to their existing identity.
2. **Given** an authentication attempt with an unrecognized credential, **When** the ceremony completes, **Then** authentication is rejected with a clear error (not a server crash or generic 500).

---

### Edge Cases

- Browser/OS does not support WebAuthn: the PoC page displays a clear error. No fallback authentication.
- Database unavailable during registration: the ceremony fails with an appropriate error; no partial state persisted.
- Two concurrent registrations from the same authenticator: each produces a unique credential ID; both succeed as separate identities.
- Session cookie expires: the user must re-authenticate.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST implement the WebAuthn registration ceremony (`navigator.credentials.create`) to create new identities without requiring any traditional account fields (no username, email, or password).
- **FR-002**: System MUST implement the WebAuthn authentication ceremony (`navigator.credentials.get`) to verify returning users against stored credentials.
- **FR-003**: System MUST store the public key, credential ID, sign count, and a display name in a single `identities` table in PostgreSQL.
- **FR-004**: System MUST bind each authenticated session to exactly one identity via a session cookie.
- **FR-005**: Private keys MUST never leave the authenticator. Only public keys are stored server-side.
- **FR-006**: System MUST validate the WebAuthn ceremony server-side: origin verification, challenge verification, and signature validation.
- **FR-007**: System MUST generate cryptographically random challenges for each ceremony and ensure they are single-use.
- **FR-008**: System MUST expose the registration and authentication ceremonies as REST endpoints via Pekko HTTP + Tapir (consistent with ADR-0004/0006).
- **FR-009**: System MUST serve a minimal static HTML page (vanilla JS, no framework) that invokes the WebAuthn browser APIs and calls the REST endpoints. This page is a throwaway feasibility artifact, not a production UI.
- **FR-010**: System MUST reject authentication attempts with unrecognized credentials with an appropriate error response.
- **FR-011**: System MUST provide a display name during the WebAuthn ceremony. Since there is no username, the system generates a default (e.g., "Orthanc User" or a timestamp-based identifier).

### Key Entities

- **Identity**: A single row combining the passkey-authenticated identity and its credential. Attributes: unique ID, credential ID, public key (COSE), sign count, user handle (WebAuthn opaque identifier), display name, creation timestamp. One identity = one passkey.
- **Session**: In-memory only. A time-limited cookie binding a browser to an identity. Attributes: session token, identity reference, creation and expiration timestamps. Default expiration: 24 hours.
- **Challenge**: In-memory only. A transient WebAuthn challenge with 5-minute TTL.

### Explicitly Out of Scope

- **Tenant/User/Role modeling**: Deferred to a dedicated ADR on identity architecture. The `identities` table is a temporary PoC artifact that will be replaced.
- **Multi-passkey per identity**: Each passkey creates a separate identity row. No linking of multiple passkeys to a single person.
- **Tenant isolation / multi-tenancy**: No tenant concept in this PoC.
- **Account recovery**: Lost passkey = lost identity. Acceptable for PoC.
- **User profile management**: No editing display name, no deleting identity.
- **Authorization / RBAC**: No roles, no permissions.
- **Session persistence**: In-memory only; lost on server restart.
- **Production UI**: The HTML page is throwaway.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user can complete passkey registration and receive a session cookie in under 10 seconds (excluding authenticator interaction time).
- **SC-002**: A returning user can complete passkey authentication and receive a session cookie in under 5 seconds (excluding authenticator interaction time).
- **SC-003**: The Yubico java-webauthn-server library integrates with Pekko HTTP + Tapir without blocking issues (no thread-pool starvation, no serialization incompatibilities).
- **SC-004**: WebAuthn ceremonies work in Chrome, Firefox, and Safari on desktop.
- **SC-005**: No traditional account fields (username, email, password) are required or stored at any point.

## Assumptions

- All client devices used for testing support WebAuthn/FIDO2.
- The Yubico java-webauthn-server library (ADR-0007) provides the server-side WebAuthn implementation. A thin Scala wrapper will provide idiomatic access.
- PostgreSQL (ADR-0005) is the persistence layer for identities.
- Session management uses server-side sessions (in-memory `ConcurrentHashMap`) with cookie-based token transport.
- The `identities` table is a **temporary PoC artifact**. The production identity model (Tenant/User/Role/Credential) will be designed in a dedicated ADR and will replace this table entirely.
- The REST API is sufficient for this feature; no gRPC endpoints are needed for human-facing WebAuthn flows (ADR-0004).

## Clarifications

### Session 2026-02-15

- Q: What should the default session expiration duration be? → A: 24 hours.
- Q: What is the delivery surface for testing WebAuthn ceremonies? → A: Minimal static HTML page (vanilla JS, no framework) served by the control plane. Throwaway artifact.
- Q: Should the data model include Tenant/User/Credential separation? → A: No. The Tenant/User/Role architecture has unresolved design questions (multi-user tenants, intra-tenant visibility, RBAC) that warrant a dedicated ADR. This PoC uses a single `identities` table as a temporary artifact.

### Session 2026-02-16

- Q: Should the data model collapse User into Tenant or keep them separate? → A: Deferred to a dedicated ADR on identity architecture. The current ADR-0017 model has a gap: `tenant_id` on Project is never used for access control, and there is no mechanism for users within the same tenant to see each other's projects. This requires careful architectural design, not a feasibility-spec patch.
- Q: How far should the feasibility proof go beyond the raw WebAuthn ceremony? → A: Pure WebAuthn PoC only. Single `identities` table, session cookie, no tenant logic. Goal: prove Yubico java-webauthn-server works with Pekko HTTP + Tapir.

## Security Considerations

- **No new unauthenticated surfaces beyond the registration and authentication ceremony endpoints**. All other endpoints require an active session.
- **Challenge replay protection**: Each WebAuthn challenge is cryptographically random, single-use, and time-limited (5-minute TTL). Used challenges are discarded.
- **Origin verification**: The server validates that the WebAuthn response originates from the expected origin.
- **Credential storage**: Only public keys are stored. Private keys never leave the authenticator device.
- **Session security**: Session tokens are cryptographically random, transmitted via secure cookies, and expire after 24 hours.
- **No secrets in logs**: Credential IDs and session tokens are logged only as opaque identifiers (per Constitution Principle III).
