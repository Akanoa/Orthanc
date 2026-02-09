# 0003: Cross-Language IDL -- Protobuf/gRPC

**Status**: Accepted
**Date**: 2026-02-09

## Context

The hybrid architecture (ADR-0001) requires a shared Interface
Definition Language (IDL) for the contract between the Scala control
plane and Rust node agents. Two candidates were evaluated:

1. **Smithy** (AWS): Richer IDL with traits, resource modeling, and
   built-in validation. Excellent Scala support (smithy4s, 4/5) but
   problematic Rust support (smithy-rs requires JDK + Gradle, unstable
   APIs, no gRPC, 2/5). Protocol alignment issue: smithy4s uses
   `alloy#simpleRestJson`, smithy-rs uses `aws.protocols#restJson1`
   -- different wire formats.

2. **Protobuf/gRPC** (Google): Minimal IDL with messages + services.
   Excellent tooling on both sides: ScalaPB (5/5) and tonic/prost
   (5/5). Identical binary wire format. No JVM dependency in Rust
   build chain.

Three options were evaluated in detail (see `research.md` Section 5):
- Option A: Protobuf/gRPC as single IDL (pragmatic)
- Option B: Smithy-to-Proto bridge (best of both, complex)
- Option C: Smithy for both (blocked by smithy-rs immaturity)

## Decision

**Option A: Protobuf/gRPC** as the single cross-language IDL.

- `.proto` files live in `proto/` at repository root
- ScalaPB generates Scala types for the control plane
- tonic/prost generates Rust types for node agents
- gRPC is the wire protocol for control plane <-> node communication

Smithy remains a viable future upgrade path for the control plane's
external REST API via the smithy-translate bridge (Option B), without
affecting the internal gRPC contracts.

## Consequences

**What becomes easier:**
- Both sides use production-grade, stable tooling (5/5 each)
- Identical binary wire format -- zero interop risk
- No JVM dependency in the Rust build chain
- Massive community, abundant examples and documentation
- Aligns with Pekko gRPC (ADR-0006)
- `.proto` files serve as versioned contracts (Principle II)

**What becomes harder:**
- No built-in validation constraints (use `protoc-gen-validate` or
  validate in application code)
- Weaker REST API modeling (the external REST API uses Tapir
  independently -- see ADR-0004)
- Less expressive than Smithy for resource modeling

**Constitution compliance:**
- Principle II: `.proto` files are versioned, typed contracts
- Principle III: gRPC supports mutual TLS natively
