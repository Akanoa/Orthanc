# 0007: Authentication -- Passkey/WebAuthn via Yubico

**Status**: Accepted
**Date**: 2026-02-09

## Context

The Orthanc constitution mandates passkey-based authentication
exclusively: "Users are identified exclusively via passkey. No
password-based authentication is permitted." (Architectural
Constraints, Identity section).

This requires a WebAuthn/FIDO2 server-side library that handles:
- Registration ceremony (creating new passkeys)
- Authentication ceremony (verifying passkeys)
- Credential storage and management
- Attestation verification

Candidates evaluated:
- **Yubico java-webauthn-server**: Production-grade, BSD-licensed,
  maintained by Yubico (FIDO Alliance member)
- **webauthn4j**: Lower-level, more manual integration work
- **Custom implementation**: Unjustified complexity for a standardized
  protocol

## Decision

**Yubico java-webauthn-server** accessed via Scala's JVM interop.

- The library handles the full passkey lifecycle (registration +
  authentication ceremonies)
- Zero-cost JVM interop from Scala -- no JNI or FFI needed
- A thin Scala wrapper will provide idiomatic Scala API over the
  Java builder patterns

## Consequences

**What becomes easier:**
- Full WebAuthn/FIDO2 compliance out of the box
- Maintained by Yubico, a FIDO Alliance founding member
- No password storage, hashing, or rotation concerns
- Mature library with production track record

**What becomes harder:**
- Java API requires a thin Scala wrapper for ergonomics
- Library updates may change builder patterns, requiring wrapper
  maintenance
- Passkey-only auth means no fallback for devices without WebAuthn
  support (acceptable trade-off per constitution mandate)

**Constitution compliance:**
- Principle III: Passkey-only authentication as mandated. No
  password-based auth. Security by default.
