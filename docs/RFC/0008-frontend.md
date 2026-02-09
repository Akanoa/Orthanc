# RFC-0008: Frontend Technology

**Status**: Proposed
**Date**: 2026-02-09
**Origin**: Downgraded from ADR-0008 (premature decision)

## Problem

Orthanc needs a user interface for building and managing the "virtual
company" of agents. The UI must show which agents are active, what
roles they hold, and what they are working on.

The backend exposes a fully documented REST API via Tapir/OpenAPI
(ADR-0004), so the frontend technology is decoupled from backend
language choices. This decision does not need to be made until UI
work begins.

## Proposal: Scala.js + Laminar (MVP)

Use Scala.js with the Laminar framework for the initial frontend:

- **Shared domain models** between Scala backend and Scala.js
  frontend at compile time
- **Single-language stack** reduces context switching for a small team
- **Laminar** provides a reactive, functional UI model well-suited
  to Scala developers

Migration to TypeScript/React remains non-destructive at any point
thanks to the OpenAPI contract.

## Alternatives

| Option | Pros | Cons |
|--------|------|------|
| **TypeScript/React** | Largest ecosystem, widest hiring pool, mature tooling | No shared models with Scala backend, separate build chain |
| **Scala.js + ScalaJS-React** | Shared models, React ecosystem access | Extra abstraction layer, smaller community than pure React |
| **HTMX + server-rendered** | Minimal JS, fast to prototype | Limited interactivity for complex agent dashboards |

## Open Questions

1. How complex will the agent dashboard UI actually be? A simple
   status view might not justify a full SPA framework.
2. Will the team grow beyond Scala developers? If so, TypeScript/React
   becomes more practical.
3. Is the shared-model advantage significant enough given that
   OpenAPI codegen can generate TypeScript types automatically?

## Acceptance Criteria

This RFC becomes an ADR when:
- UI work is scheduled for a concrete milestone
- The team composition and UI complexity are known
- A lightweight prototype validates the chosen approach

## Constitution Compliance

- Principle IV (Technology Agnosticism): Frontend is decoupled from
  backend via API contracts (Tapir/OpenAPI). No technology choice
  leaks into backend logic regardless of which option is selected.
