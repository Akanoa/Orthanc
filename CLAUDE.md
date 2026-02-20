# orthanc Development Guidelines

Auto-generated from all feature plans. Last updated: 2026-02-11

## Active Technologies
- Scala 3.5+ / JVM 21 (control plane); Rust stable (node agent — no changes needed for this feature) + Pekko 1.1.3 (actor-typed, stream, http, **cluster-typed** [new]), ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1 (036-node-heartbeat-expiry)
- PostgreSQL (existing `node_registrations` table; Flyway migration V013) (036-node-heartbeat-expiry)
- Scala 3.5+ / JVM 21 (control plane only — no Rust changes needed) + Pekko 1.1.3 (actor-typed, http), ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1 (041-project-crud)
- PostgreSQL (existing `projects`, `enrollment_tokens`, `node_registrations` tables; new Flyway migration V018) (041-project-crud)
- Dockerfile, GitLab CI YAML + eclipse-temurin:21-jdk-noble (base), Node.js, sbt 1.10.7, Playwright (Chromium), Rust stable, protobuf-compiler (043-e2e-docker-image)
- GitLab Container Registry (`$CI_REGISTRY_IMAGE/e2e`) (043-e2e-docker-image)

- Scala 3.5+/JVM 21 (control plane) + Rust stable (node agent) + sysinfo crate (RAM detection), Flyway V015 (NUMERIC CPU columns), pekko-grpc 1.1.1 (039-enrollment-resource-quota)
- PostgreSQL (ALTER COLUMN INTEGER → NUMERIC(10,2) on enrollment_tokens.requested_cpu_cores, node_registrations.reserved_cpu_cores) (039-enrollment-resource-quota)

- Rust (stable) for node agents (ADR-0002); Scala 3.5+/JVM 21 for control-plane side (ADR-0002) + Tokio (async runtime), tonic/prost (gRPC) on Rust side; Pekko Cluster, ScalaPB, Pekko HTTP + Tapir (REST API for human-facing endpoints) on Scala side (ADR-0002/0004/0006) (007-human-workflow-interaction)
- PostgreSQL (control plane — interaction requests, authorization policies, escalation chains, audit entries via ADR-0005) (007-human-workflow-interaction)

## Project Structure

```text
docs/ADR/
proto/orthanc/
specs/
.specify/
```

## Commands

cargo test; cargo clippy

## Code Style

Rust (stable) for node agents (ADR-0002); Scala 3.5+/JVM 21 for control-plane side (ADR-0002): Follow standard conventions

## Recent Changes
- 043-e2e-docker-image: Added Dockerfile, GitLab CI YAML + eclipse-temurin:21-jdk-noble (base), Node.js, sbt 1.10.7, Playwright (Chromium), Rust stable, protobuf-compiler
- 041-project-crud: Added Scala 3.5+ / JVM 21 (control plane only — no Rust changes needed) + Pekko 1.1.3 (actor-typed, http), ScalikeJDBC, Flyway, Tapir, pekko-grpc 1.1.1
- 039-enrollment-resource-quota: Fractional CPU (INTEGER→NUMERIC), resource aggregation per hostname, node-agent capacity check with sysinfo crate



<!-- MANUAL ADDITIONS START -->
<!-- MANUAL ADDITIONS END -->
