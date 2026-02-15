# Research: Scala Control-Plane Bootstrap

**Date**: 2026-02-15

## R1: Tapir + Pekko HTTP Integration

**Decision**: Use `tapir-pekko-http-server` as the Tapir interpreter for Pekko HTTP.

**Rationale**: Tapir provides typed endpoint definitions with compile-time validation and auto-generated OpenAPI specs. The Pekko HTTP interpreter integrates natively without requiring an effect system bridge (no cats-effect, no ZIO).

**Key artifacts** (all at Tapir 1.13.x):
- `"com.softwaremill.sttp.tapir" %% "tapir-pekko-http-server"` — server interpreter
- `"com.softwaremill.sttp.tapir" %% "tapir-json-circe"` — JSON serialization via circe
- `"com.softwaremill.sttp.tapir" %% "tapir-swagger-ui-bundle"` — all-in-one OpenAPI + Swagger UI

**Alternatives considered**:
- Raw Pekko HTTP directives without Tapir: No auto-generated docs, manual JSON handling.
- http4s + smithy4s: Requires paradigm shift to cats-effect, breaks Pekko integration (ADR-0004).
- Play Framework: Overkill for API-first architecture (ADR-0004).

## R2: Pekko HTTP and Core Versions

**Decision**: Pekko HTTP 1.3.0 + Pekko Core 1.1.x.

**Rationale**: Pekko HTTP 1.3.0 is the latest stable release (October 2025), built against Pekko Core 1.1.x. While Pekko Core 1.4.0 exists (December 2025), the HTTP module has not yet caught up. Using 1.1.x for all Pekko artifacts ensures binary compatibility.

**Key artifacts**:
- `"org.apache.pekko" %% "pekko-actor-typed"` — actor system lifecycle
- `"org.apache.pekko" %% "pekko-stream"` — required by Pekko HTTP (provided scope)
- `"org.apache.pekko" %% "pekko-http"` — HTTP server

## R3: JSON Serialization

**Decision**: Circe via `tapir-json-circe`.

**Rationale**: Circe is the most widely used JSON library in the Tapir ecosystem. It has first-class Scala 3 support with `derives` syntax for automatic codec derivation. Using circe keeps the dependency graph simple since Tapir already integrates with it tightly.

**Alternatives considered**:
- spray-json: Legacy Akka ecosystem, weaker Scala 3 support.
- play-json: Heavyweight, Play Framework dependency.
- zio-json: Would pull in ZIO; ecosystem mismatch with Pekko.

## R4: Build Tool and Scala Version

**Decision**: sbt 1.12.x with Scala 3.3.x LTS.

**Rationale**: sbt 1.12.x is the latest stable release. Scala 3.3.x is the current LTS line (3.3.7 as of October 2025). Using LTS provides stability and library compatibility. The "Next" line (3.8.1) is available but not LTS, risking library incompatibilities.

**Key sbt plugins**:
- `sbt-buildinfo` (0.13.x): Injects version, build timestamp, Scala version at compile time.
- `sbt-native-packager` (1.11.x): Produces distribution packages (tar.gz, Docker). For a single fat JAR, sbt-assembly is an alternative, but sbt-native-packager's `JavaAppPackaging` is sufficient for this bootstrap.

**Scala 3 compiler flags**:
- `-explain` — detailed error explanations
- `-Wunused:all` — unused import/param warnings
- `-Xmax-inlines 64` — increased inline depth for circe derivation

## R5: Logging

**Decision**: SLF4J 2.0 + Logback 1.5.x + scala-logging.

**Rationale**: Logback is the standard logging backend for JVM applications. SLF4J 2.0.x is pulled transitively. `scala-logging` provides idiomatic Scala traits (`LazyLogging`, `StrictLogging`) wrapping SLF4J loggers. Structured JSON output is configured via Logback's `logback.xml` using a JSON encoder (logstash-logback-encoder or logback-contrib).

**Key artifacts**:
- `"ch.qos.logback" % "logback-classic"` (single `%`, Java library)
- `"com.typesafe.scala-logging" %% "scala-logging"` (Scala wrapper)

## R6: Configuration

**Decision**: HOCON via Typesafe Config (standard Pekko configuration mechanism).

**Rationale**: Pekko uses HOCON/Typesafe Config natively. It supports hierarchical config, environment variable substitution (`${?ENV_VAR}`), and file/classpath resolution. No additional dependency needed — Pekko pulls it transitively.

**Configuration layering**:
1. `reference.conf` — library defaults (in JARs)
2. `application.conf` — application defaults (in resources)
3. Environment variables — override via `${?VAR}` substitutions
4. System properties — `-Dkey=value` on JVM startup

## R7: Testing

**Decision**: ScalaTest 3.2.x + Pekko HTTP TestKit.

**Rationale**: ScalaTest is the standard Scala testing framework. Pekko HTTP TestKit provides `ScalatestRouteTest` for testing routes without starting a real server.

**Key test artifacts**:
- `"org.apache.pekko" %% "pekko-http-testkit"` — route testing
- `"org.apache.pekko" %% "pekko-stream-testkit"` — stream testing (required by HTTP testkit)
- `"org.apache.pekko" %% "pekko-testkit"` — actor testing
- `"org.scalatest" %% "scalatest"` — test framework

## R8: Packaging

**Decision**: sbt-native-packager with `JavaAppPackaging` plugin.

**Rationale**: Produces a runnable distribution with start scripts and dependency JARs. Simpler than sbt-assembly (no shade/merge conflicts). Can later be extended with `DockerPlugin` for container images. Satisfies FR-012 (runnable artifact).

**Alternatives considered**:
- sbt-assembly: Fat JAR, but merge strategy conflicts with Pekko's `reference.conf` files require manual configuration.
- Coursier bootstrap: Less standardized, less control over packaging.
