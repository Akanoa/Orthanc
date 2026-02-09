# 0004: Control Plane Web Framework -- Pekko HTTP + Tapir

**Status**: Accepted
**Date**: 2026-02-09

## Context

The control plane (Scala) needs an HTTP framework to serve:
- External REST API for the UI and clients
- WebSocket/SSE connections for real-time agent status streaming
- OpenAPI documentation generation

The internal control-plane-to-node communication uses gRPC (ADR-0003),
not HTTP. This ADR covers only the external-facing HTTP layer.

Candidates evaluated:
- **Pekko HTTP + Tapir**: Native Pekko integration, typed endpoints,
  OpenAPI generation
- **http4s + smithy4s**: Strong contract-first story, but requires
  paradigm shift from Pekko actors to cats-effect
- **Play Framework**: Overkill for API-first architecture
- **ZIO HTTP**: No cluster abstraction, ecosystem mismatch

## Decision

**Pekko HTTP + Tapir** for the control plane's external REST API.

- Pekko HTTP provides native integration with the Pekko actor system
  that powers the control plane's distributed orchestration
- Tapir adds typed endpoint definitions and auto-generated OpenAPI
  specifications
- WebSocket and SSE support are built-in for agent streaming

## Consequences

**What becomes easier:**
- Unified runtime: HTTP server and cluster management share the same
  Pekko actor system -- no bridging between effect systems
- Typed endpoints catch contract errors at compile time
- OpenAPI specs are auto-generated from endpoint definitions
- WebSocket/SSE support for real-time agent status updates

**What becomes harder:**
- Pekko HTTP is less ergonomic than http4s or Axum for simple REST
  endpoints
- Tapir adds a layer of abstraction that increases the learning curve
- If smithy4s is adopted later for the external API, it would require
  switching to http4s (viable but a migration)

**Constitution compliance:**
- Principle II: Tapir enables Contract-First Design via typed
  endpoints and auto-generated OpenAPI specs
