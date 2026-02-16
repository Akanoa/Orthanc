# Research: WebAuthn Feasibility PoC

**Date**: 2026-02-16
**Feature**: 021-webauthn-multitenancy

## 1. Yubico java-webauthn-server Integration

### Decision
Use `com.yubico:webauthn-server-core:2.8.1` as the WebAuthn server-side library, accessed from Scala 3 via standard JVM interop.

### Rationale
- Production-grade, BSD-licensed, maintained by Yubico (FIDO Alliance founding member)
- Full WebAuthn Level 2 compliance
- Handles both registration and authentication ceremonies with built-in validation
- Builder-pattern API works well from Scala (use `.build()` calls)
- Provides JSON serialization methods for protocol messages (`toCredentialsCreateJson()`, `parseRegistrationResponseJson()`)
- Already ratified in ADR-0007

### Alternatives Considered
- **webauthn4j**: Lower-level, requires more manual work. Less documentation. Rejected per ADR-0007.
- **Custom WebAuthn**: Unjustified complexity for a standardized protocol. Rejected per ADR-0007.

### Key API Surface

**Core entry point**: `com.yubico.webauthn.RelyingParty`
- Built via `RelyingParty.builder()` with `RelyingPartyIdentity`, `CredentialRepositoryV2`, and `origins`
- `startRegistration(StartRegistrationOptions)` → `PublicKeyCredentialCreationOptions`
- `finishRegistration(FinishRegistrationOptions)` → `RegistrationResult`
- `startAssertion(StartAssertionOptions)` → `AssertionRequest`
- `finishAssertion(FinishAssertionOptions)` → `AssertionResult`

**Storage interface**: `com.yubico.webauthn.CredentialRepositoryV2[CredentialRecord]`
- Must implement: `getCredentialDescriptorsForUserHandle(ByteArray)`, `lookup(ByteArray, ByteArray)`, `lookupAll(ByteArray)`, `credentialIdExists(ByteArray)`
- The library delegates all persistence to this interface

**JSON handling**: Built-in methods on protocol objects
- `PublicKeyCredentialCreationOptions.toCredentialsCreateJson()` → JSON string for browser
- `AssertionRequest.toCredentialsGetJson()` → JSON string for browser
- `PublicKeyCredential.parseRegistrationResponseJson(String)` → parsed response
- `PublicKeyCredential.parseAssertionResponseJson(String)` → parsed response
- No external JSON library dependency needed for WebAuthn protocol messages

### Scala Interop Notes
- Builder pattern: call `.identity(rp).credentialRepository(repo).origins(origins).build()`
- Java `Optional` → Scala: use `.toScala` from `scala.jdk.OptionConverters`
- Java `Set` → Scala: use `asScala` from `scala.jdk.CollectionConverters`
- `ByteArray` is Yubico's own type for binary data (base64url encoding built-in)

## 2. Database Layer: ScalikeJDBC + Flyway

### Decision
Use ScalikeJDBC for SQL access and Flyway for schema migrations. PostgreSQL as the database engine.

### Rationale
- Ratified in ADR-0005 (ScalikeJDBC + PostgreSQL + Flyway)
- ScalikeJDBC is SQL-first (no ORM magic), maps well to explicit queries
- Flyway provides versioned, repeatable migrations
- PostgreSQL supports `BYTEA` for credential binary data and `UUID` for primary keys natively

### Alternatives Considered
- **Slick**: FRM (Functional Relational Mapping). Heavier, more abstraction than needed for a feasibility proof.
- **Doobie**: Pure FP SQL. Good but adds cats dependency. Overkill for this scope.
- **In-memory only**: Would not prove persistence feasibility. Rejected.

### Dependencies (sbt)
```scala
"org.scalikejdbc" %% "scalikejdbc" % "4.3.2"
"org.scalikejdbc" %% "scalikejdbc-config" % "4.3.2"
"org.postgresql" % "postgresql" % "42.7.5"
"org.flywaydb" % "flyway-core" % "11.3.0"
"org.flywaydb" % "flyway-database-postgresql" % "11.3.0"
```

## 3. Session Management

### Decision
Server-side in-memory session store using a `ConcurrentHashMap[String, SessionData]`. Session tokens are cryptographically random 256-bit values, base64url-encoded.

### Rationale
- Simplest approach for a feasibility proof
- Immediate revocability (delete from map)
- No additional infrastructure (Redis, etc.)
- Clear migration path: swap `ConcurrentHashMap` for a DB-backed or Redis-backed store later
- 24-hour default expiration (per clarification)

### Alternatives Considered
- **JWT**: No immediate revocability without a blocklist. Adds complexity. Rejected for feasibility proof.
- **Database sessions**: More durable but adds DB round-trip per request. Deferred to production hardening.
- **Redis**: External dependency. Overkill for single-instance feasibility proof.

### Session Lifecycle
1. Created on successful registration or authentication ceremony
2. Token set as an HTTP cookie (`Set-Cookie: session=<token>; HttpOnly; Secure; SameSite=Strict; Path=/; Max-Age=86400`)
3. Validated on each authenticated request via a Pekko HTTP directive
4. Expired entries cleaned up by a periodic background task (every 15 minutes)
5. Explicitly invalidated on logout (delete from map + clear cookie)

## 4. Challenge Store

### Decision
In-memory `ConcurrentHashMap[String, ChallengeData]` with 5-minute TTL. Challenges are keyed by a random challenge ID, not by the challenge value itself.

### Rationale
- Challenges are transient (used once, expire quickly)
- No persistence needed -- if the server restarts, in-progress ceremonies simply fail and users retry
- 5-minute TTL prevents accumulation of abandoned challenges

### Flow
1. `/webauthn/register/begin` or `/webauthn/authenticate/begin` → generate challenge, store in map, return to client
2. `/webauthn/register/finish` or `/webauthn/authenticate/finish` → look up challenge, validate, delete from map
3. Background cleanup removes expired challenges every minute

## 5. Static HTML Test Page

### Decision
Single `index.html` file with inline vanilla JS, served from `resources/static/` via Pekko HTTP's `getFromResourceDirectory`.

### Rationale
- WebAuthn ceremonies require `navigator.credentials` API, which only works in a browser context
- A single HTML file with inline JS is the simplest possible approach
- No build tooling, no framework, no npm
- Throwaway artifact (per clarification -- will be replaced by a proper frontend)

### Features
- "Register" button → calls `/webauthn/register/begin`, invokes `navigator.credentials.create()`, calls `/webauthn/register/finish`
- "Sign in" button → calls `/webauthn/authenticate/begin`, invokes `navigator.credentials.get()`, calls `/webauthn/authenticate/finish`
- Session status display (identity ID, or "not authenticated")
- Error display area

## 6. WebAuthn Origin and Relying Party Configuration

### Decision
Configure `RelyingParty` with the control plane's origin (`http://localhost:8080` for local dev, configurable for deployment). The RP ID defaults to the hostname.

### Rationale
- WebAuthn requires origin verification to prevent phishing
- For local development, `http://localhost` is a special case that browsers allow without HTTPS
- Production deployment will require HTTPS with a proper domain
- Configuration via `application.conf` allows environment-specific overrides

### Configuration
```hocon
orthanc {
  webauthn {
    rp-id = "localhost"
    rp-id = ${?ORTHANC_WEBAUTHN_RP_ID}
    rp-name = "Orthanc"
    rp-name = ${?ORTHANC_WEBAUTHN_RP_NAME}
    origin = "http://localhost:8080"
    origin = ${?ORTHANC_WEBAUTHN_ORIGIN}
  }
}
```
