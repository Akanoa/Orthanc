# Implementation Plan: CA Credentials via Environment Variables

**Branch**: `029-ca-env-vars` | **Date**: 2026-02-17 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/029-ca-env-vars/spec.md`

## Summary

Replace file-path-based CA configuration (`ORTHANC_CA_KEY_PATH`, `ORTHANC_CA_CERT_PATH`) with inline PEM content environment variables (`ORTHANC_CA_KEY`, `ORTHANC_CA_CERT`). This enables fully environment-variable-driven deployment to PaaS/container platforms without file mounts. Backward compatibility with file paths is preserved.

## Technical Context

**Language/Version**: Scala 3.5+ / JVM 21
**Primary Dependencies**: BouncyCastle (PEM parsing), Typesafe Config (HOCON), Pekko HTTP
**Storage**: N/A (configuration-only change)
**Testing**: ScalaTest (unit tests), CertificateServiceSpec
**Target Platform**: Linux server (containers, PaaS)
**Project Type**: Web (control plane)
**Performance Goals**: N/A (startup-time configuration only)
**Constraints**: Must not break existing file-path deployments
**Scale/Scope**: 3 files modified, 1 test updated

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained config change, no new dependencies, no scope creep |
| II. Contract-First Design | PASS | No new API endpoints or boundaries. Existing REST/gRPC contracts unchanged. No OpenAPI changes needed. |
| III. Security by Default | PASS | Secrets (CA key) remain in-memory only; never logged. Env var approach is standard for container secrets. No new attack surface. |
| IV. Technology Agnosticism | PASS | Uses standard PEM format and env vars -- platform-agnostic |
| V. Distributed Resilience | PASS | No distributed protocol changes |
| VI. Formal Verification | PASS | De minimis exception: no protocol state transitions or algorithm invariants changed |

**Security Considerations**: The CA private key in an environment variable is equivalent to a file on disk from a security standpoint. Container orchestrators (Docker, Kubernetes) and PaaS platforms provide secure secret injection via env vars. The key is parsed at startup and held in memory -- same as the current file-based approach. PEM content must never be logged.

## Project Structure

### Documentation (this feature)

```text
specs/029-ca-env-vars/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output (config model only)
├── quickstart.md        # Phase 1 output
└── tasks.md             # Phase 2 output (/speckit.tasks command)
```

### Source Code (affected files)

```text
control-plane/
├── src/main/
│   ├── resources/
│   │   └── application.conf              # Add ORTHANC_CA_KEY, ORTHANC_CA_CERT bindings
│   └── scala/com/orthanc/controlplane/
│       ├── config/
│       │   └── AppConfig.scala           # Extend CaConfig with optional inline PEM fields
│       └── service/
│           └── CertificateService.scala  # Accept PEM strings as alternative to file paths
└── src/test/
    └── scala/com/orthanc/controlplane/
        └── service/
            └── CertificateServiceSpec.scala  # Add inline PEM loading tests
```

## Complexity Tracking

> No violations. Feature is minimal config-layer change.
