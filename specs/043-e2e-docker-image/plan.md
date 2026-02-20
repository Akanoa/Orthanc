# Implementation Plan: E2E Test Docker Image

**Branch**: `043-e2e-docker-image` | **Date**: 2026-02-20 | **Spec**: [spec.md](./spec.md)
**Input**: Feature specification from `/specs/043-e2e-docker-image/spec.md`

## Summary

Create a single pre-built Docker image containing all system-level dependencies for e2e tests (JDK 21, Node.js, npm, sbt, Playwright + Chromium, postgresql-client, Rust stable, protobuf-compiler, curl, git). Publish it to the GitLab Container Registry and update the CI pipeline to use it, eliminating repeated dependency installation in e2e jobs.

## Technical Context

**Language/Version**: Dockerfile, GitLab CI YAML
**Primary Dependencies**: eclipse-temurin:21-jdk-noble (base), Node.js, sbt 1.10.7, Playwright (Chromium), Rust stable, protobuf-compiler
**Storage**: GitLab Container Registry (`$CI_REGISTRY_IMAGE/e2e`)
**Testing**: Existing e2e test suites (Playwright) — validation is that existing tests pass unchanged
**Target Platform**: GitLab CI runners (Linux amd64)
**Project Type**: CI infrastructure (Dockerfile + CI config changes)
**Performance Goals**: Reduce e2e:webauthn job by ≥60s, e2e:enrollment job by ≥90s
**Constraints**: Image must be compatible with GitLab CI shared runners; Docker-in-Docker for building
**Scale/Scope**: Single Dockerfile, updates to 2 existing CI jobs, 1 new CI job for image building

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Incremental Complexity | PASS | Self-contained CI improvement. No dependency on unimplemented features. Delivers value (faster CI) immediately. |
| II. Contract-First Design | N/A | No new API endpoints or cross-boundary contracts. Infrastructure-only. |
| III. Security by Default | PASS | Image published to project's private registry (authenticated access). No secrets baked into image. CI_REGISTRY credentials are GitLab-managed. |
| IV. Technology Agnosticism | N/A | Infrastructure tooling, not domain logic. |
| V. Distributed Resilience | N/A | No distributed protocol changes. |
| VI. Formal Verification | N/A | No protocol or algorithm changes. De minimis exception applies. |
| Testing Discipline | PASS | Validation = existing e2e tests continue to pass. No new business logic requiring new tests. |
| OpenAPI Documentation | N/A | No new REST endpoints. |

All gates pass. No violations to justify.

**Post-design re-check**: All gates still pass. No new concerns introduced by the design.

## Project Structure

### Documentation (this feature)

```text
specs/043-e2e-docker-image/
├── plan.md              # This file
├── spec.md              # Feature specification
├── research.md          # Phase 0 output
└── checklists/
    └── requirements.md  # Spec quality checklist
```

### Source Code (repository root)

```text
ci/
└── e2e.Dockerfile       # Single Dockerfile for the e2e test image

.gitlab-ci.yml           # Updated: new build-e2e-image job, updated e2e:webauthn and e2e:enrollment jobs
```

**Structure Decision**: The Dockerfile is placed in a `ci/` directory at the repo root to keep CI infrastructure files organized and separate from application code. Only 2 files are modified/created.

## Complexity Tracking

No constitution violations. Table not needed.
