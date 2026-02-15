# Implementation Plan: Scala Control-Plane Bootstrap

**Branch**: `019-scala-control-plane-bootstrap` | **Date**: 2026-02-15 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/019-scala-control-plane-bootstrap/spec.md`

## Summary

Bootstrap the Scala 3.5+ / JVM 21 control-plane project with sbt, Pekko HTTP + Tapir for REST API, structured logging via SLF4J/Logback, and HOCON-based configuration. Delivers a buildable, runnable skeleton with health check and version endpoints, auto-generated OpenAPI documentation, and a test suite. No database, authentication, gRPC, or clustering — those are follow-up features.

## Technical Context

**Language/Version**: Scala 3.5+ on JVM 21 LTS (Eclipse Temurin) — per ADR-0002  
**Build Tool**: sbt 1.10+ — per ADR-0002  
**Primary Dependencies**:
- Apache Pekko HTTP (HTTP server, native actor integration) — per ADR-0004
- Tapir (typed endpoint definitions, OpenAPI generation) — per ADR-0004
- Apache Pekko Actor Typed (actor system lifecycle) — per ADR-0002
- sttp-tapir-pekko-http (Tapir interpreter for Pekko HTTP)

**Storage**: N/A for this bootstrap (PostgreSQL + ScalikeJDBC deferred to follow-up — per ADR-0005)  
**Testing**: ScalaTest + Pekko HTTP TestKit — per ADR-0002  
**Target Platform**: Linux server (JVM 21), local development on any OS  
**Project Type**: Single Scala project (control-plane module; Rust node agents are separate)  
**Performance Goals**: Health/version endpoints respond in <100ms under no load; startup <5s  
**Constraints**: No external service dependencies for this bootstrap; self-contained  
**Scale/Scope**: 2 REST endpoints, 1 OpenAPI doc page, structured logging, HOCON config

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### Principle I: Incremental Complexity — PASS

This feature is a self-contained increment: a buildable, runnable, testable control-plane skeleton. It delivers user value (developer can build and run, operator can health-check) without depending on unimplemented features. Database, auth, gRPC, and clustering are explicitly deferred to follow-up specs.

### Principle II: Contract-First Design — PASS

This bootstrap defines the first REST API contract (health + version endpoints). The OpenAPI spec is auto-generated from Tapir endpoint definitions, ensuring the contract is always in sync. No cross-boundary interaction exists yet (gRPC to Rust agents is deferred), so no contract tests are required at this stage.

### Principle III: Security by Default — PASS

Health and version endpoints expose no sensitive data (service name, version, status). Authentication is explicitly out of scope and documented as a follow-up. No secrets are handled. The spec explicitly states error responses must not leak internal details. Security consideration: these endpoints will need auth protection when the auth layer is added.

### Principle IV: Technology Agnosticism — PASS

Technology choices are documented in ADRs (0002, 0004) and referenced explicitly. The domain logic (health status, build info) is expressed as plain data types, not coupled to Pekko or Tapir. AI provider integrations are not part of this bootstrap.

### Principle V: Distributed Resilience — PASS (N/A)

This bootstrap runs as a single process with no distributed state. Cluster formation and node management are deferred. Graceful shutdown (FR-009) is included to establish the pattern early.

### Principle VI: Formal Verification — PASS (N/A)

No safety-critical protocols or correctness-critical algorithms are introduced. This is a REST API skeleton. De minimis exception applies.

## Project Structure

### Documentation (this feature)

```text
specs/019-scala-control-plane-bootstrap/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output (OpenAPI spec)
└── tasks.md             # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
control-plane/
├── build.sbt                          # Main build definition
├── project/
│   ├── build.properties               # sbt version pin (1.10.x)
│   └── plugins.sbt                    # sbt-native-packager, sbt-buildinfo
├── src/
│   ├── main/
│   │   ├── resources/
│   │   │   ├── application.conf       # HOCON default config
│   │   │   └── logback.xml            # Structured logging config
│   │   └── scala/com/orthanc/controlplane/
│   │       ├── Main.scala             # Application entry point
│   │       ├── config/
│   │       │   └── AppConfig.scala    # Typed configuration case class
│   │       ├── api/
│   │       │   ├── HealthEndpoint.scala    # Tapir health endpoint definition
│   │       │   ├── VersionEndpoint.scala   # Tapir version endpoint definition
│   │       │   └── ApiRoutes.scala         # Route aggregation + OpenAPI docs
│   │       └── model/
│   │           ├── ServiceHealth.scala     # Health status model
│   │           └── AppBuildInfo.scala      # Version/build metadata model
│   └── test/
│       └── scala/com/orthanc/controlplane/
│           └── api/
│               ├── HealthEndpointSpec.scala
│               └── VersionEndpointSpec.scala
```

**Structure Decision**: The control-plane code lives in a dedicated `control-plane/` directory at the repository root. This keeps it separate from the existing Rust node agent code and verification artifacts. The directory is a standalone sbt project. The package namespace is `com.orthanc.controlplane`. Standard sbt/Maven layout with `src/main/scala` and `src/test/scala`.

## Complexity Tracking

No constitution violations. No complexity justifications needed.
