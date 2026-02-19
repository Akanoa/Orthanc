# Implementation Plan: Node Heartbeat Expiry

**Branch**: `036-node-heartbeat-expiry` | **Date**: 2026-02-18 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/036-node-heartbeat-expiry/spec.md`

## Summary

Nodes currently remain ACTIVE forever regardless of heartbeat freshness. This feature adds a periodic staleness sweep (Pekko Cluster Singleton) that transitions ACTIVE nodes to STALE when their last heartbeat exceeds a configurable threshold (default 5 min). Heartbeat processing is extended so that a STALE node automatically recovers to ACTIVE on the next valid heartbeat. The STALE status is surfaced through both REST and gRPC APIs.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21 (control plane); Rust stable (node agent — no changes needed for this feature)
**Primary Dependencies**: Pekko 1.1.3 (actor-typed, stream, http, **cluster-typed** [new]), ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1
**Storage**: PostgreSQL (existing `node_registrations` table; Flyway migration V013)
**Testing**: ScalaTest + PostgresSpec (integration tests against real PostgreSQL)
**Target Platform**: Linux server (Clever Cloud JVM); Windows dev (local)
**Project Type**: Distributed system — Scala control plane + Rust node agents
**Performance Goals**: Sweep handles 10,000+ nodes without degrading other operations (SC-004); STALE→ACTIVE recovery <2s (SC-002)
**Constraints**: Sweep must be cluster-safe (exactly-once via Cluster Singleton); global sweep (not per-project)
**Scale/Scope**: Thousands of nodes across multiple projects; single global sweep query

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Evidence |
|-----------|--------|----------|
| **I. Incremental Complexity** | PASS | Self-contained feature; no dependency on unimplemented features. STALE status is additive. Out-of-scope items (auto-decommission, alerting) properly deferred. |
| **II. Contract-First Design** | PASS | Proto enum extended with `REGISTRATION_STATUS_STALE = 4`. REST API returns `"STALE"` string. No breaking changes — additive enum value. Contract in `contracts/` below. |
| **III. Security by Default** | PASS | No new endpoints or attack surface. Heartbeat already uses mTLS. Sweep is internal-only (no external trigger). Security consideration: sweep cannot be triggered by an external actor. |
| **IV. Technology Agnosticism** | PASS | Uses existing Pekko + PostgreSQL stack. Staleness logic is pure domain logic (threshold comparison). Infrastructure choice (Cluster Singleton) documented as explicit decision in research.md. |
| **V. Distributed Resilience** | PASS | This feature *implements* Constitution V — detecting unresponsive nodes. Cluster Singleton ensures sweep survives node failures. Persisted state survives restarts. |
| **VI. Formal Verification** | EXEMPT (de minimis) | State transitions are simple (ACTIVE→STALE, STALE→ACTIVE). No concurrent protocol complexity — single-writer sweep + single-writer heartbeat. No fencing tokens or distributed consensus. Sweep is idempotent. |

**Gate result**: PASS — proceed to Phase 0.

**Post-Phase 1 re-check**: All principles remain PASS. The design introduces Pekko Cluster (justified in Complexity Tracking), an additive proto enum value (non-breaking contract change documented in `contracts/`), and no new security surface. The Formal Verification exemption holds — sweep is idempotent, single-writer, no distributed consensus.

## Project Structure

### Documentation (this feature)

```text
specs/036-node-heartbeat-expiry/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   └── registration-status.yaml
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── build.sbt                                          # Add pekko-cluster-typed dep
├── src/main/resources/
│   ├── application.conf                               # Add staleness config + cluster config
│   └── db/migration/
│       └── V013__add_stale_status.sql                 # ALTER CHECK constraint
├── src/main/scala/com/orthanc/controlplane/
│   ├── config/
│   │   └── AppConfig.scala                            # Add StalenessConfig case class
│   ├── model/
│   │   └── NodeRegistration.scala                     # Add RegistrationStatus.Stale
│   ├── repository/
│   │   └── NodeRegistrationRepository.scala           # Add markStaleNodes, updateStatusAndHeartbeat
│   ├── service/
│   │   ├── HeartbeatService.scala                     # Handle STALE→ACTIVE recovery
│   │   └── StalenessService.scala                     # NEW: sweep logic
│   ├── actor/
│   │   └── StalenessSweepActor.scala                  # NEW: Cluster Singleton actor with timer
│   ├── grpc/
│   │   └── NodeEnrollmentServiceImpl.scala            # Map STALE enum in proto responses
│   └── Main.scala                                     # Wire Cluster Singleton + StalenessService
└── src/test/scala/com/orthanc/controlplane/
    ├── service/
    │   ├── HeartbeatServiceSpec.scala                 # Add STALE recovery tests
    │   └── StalenessServiceSpec.scala                 # NEW: sweep logic tests
    └── actor/
        └── StalenessSweepActorSpec.scala              # NEW: actor scheduling tests

proto/orthanc/enrollment/v1/
└── node_enrollment.proto                              # Add REGISTRATION_STATUS_STALE = 4
```

**Structure Decision**: Follows existing control-plane service/repository pattern. New `actor/` package for the Cluster Singleton actor (first actor in the project beyond the empty root). `StalenessService` holds pure domain logic; `StalenessSweepActor` handles scheduling via Pekko timers.

## Complexity Tracking

| Violation | Why Needed | Simpler Alternative Rejected Because |
|-----------|------------|-------------------------------------|
| Pekko Cluster dependency | Cluster Singleton for exactly-once sweep (FR-008, clarification) | Simple `system.scheduler.scheduleAtFixedRate` would run on every node in a multi-instance deployment, causing redundant DB writes and race conditions. Cluster Singleton is the standard Pekko pattern for this. |
| New `actor/` package | First typed actor in the control plane | The sweep needs periodic scheduling with supervision. A raw `ScheduledExecutorService` would bypass Pekko's lifecycle management and make testing harder. |
