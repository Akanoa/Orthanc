# Research: E2E Test Docker Image

## R1: GitLab CI Docker image building

**Decision**: Use `docker` executor with Docker-in-Docker (DinD) service for building the image in CI.

**Rationale**: GitLab CI shared runners support DinD natively via the `docker:dind` service. This is the simplest approach and works out of the box on gitlab.com shared runners.

**Alternatives considered**:
- **Kaniko**: No privileged mode needed, but requires different build syntax and doesn't support all Dockerfile features. Unnecessary complexity for this use case.
- **Manual builds**: Requires developer to build and push locally. Doesn't satisfy FR-005 (automated rebuild).
- **Buildah**: Rootless alternative, but less mature GitLab CI integration than DinD.

## R2: Image tagging strategy

**Decision**: Tag with `latest` for simplicity. The CI jobs reference `$CI_REGISTRY_IMAGE/e2e:latest`. The rebuild job overwrites `latest` on each build. Additionally tag with `$CI_COMMIT_SHORT_SHA` for traceability.

**Rationale**: Since the image is rebuilt only when the Dockerfile changes (FR-006), and both e2e jobs always want the newest image, a `latest` tag is sufficient. The commit SHA tag provides an audit trail of which commit produced the image.

**Alternatives considered**:
- **Semver tagging**: Requires manual version bumps. Overkill for an internal CI image.
- **Content hash only (no `latest`)**: Would require updating the CI config every time the image is rebuilt, defeating the purpose of automation.

## R3: What to bake in vs. install at runtime

**Decision**: Bake in all system-level tools and browser binaries. Continue installing npm packages and resolving sbt/cargo dependencies at runtime.

**Rationale**:
- **Bake in** (slow to install, rarely change): JDK 21 (from base image), Node.js, npm, sbt binary, Playwright + Chromium + OS deps, postgresql-client, curl, git, Rust toolchain, protobuf-compiler
- **Runtime** (fast with cache, change frequently): `npm install` in e2e/, sbt dependency resolution (coursier), `cargo build` of node-agent

npm install is fast (~5s with cache hit). sbt dependency resolution is cached via the existing `sbt-deps` cache key. Cargo build is cached via `rust-cargo` cache key. Baking these in would make the image enormous and stale quickly.

## R4: Playwright browser binary compatibility

**Decision**: Install a specific Playwright version's Chromium in the Dockerfile. The e2e `package.json` must pin the same Playwright version.

**Rationale**: Playwright checks browser compatibility on startup — if the installed browser binary doesn't match the Playwright npm package version, it fails with a clear error. This provides a natural safeguard: if someone bumps the Playwright version in `package.json` without rebuilding the image, the tests fail immediately with a descriptive error rather than silently misbehaving.

**Mitigation**: When updating Playwright version, update both `e2e/package.json` and `ci/e2e.Dockerfile` in the same commit, which triggers the image rebuild.

## R5: Build stage configuration

**Decision**: Use a dedicated `build` stage that runs before `test` and `e2e` stages, but only triggers when `ci/e2e.Dockerfile` changes (via `rules: changes`).

**Rationale**: Placing the build in an early stage ensures the image is available before e2e jobs need it. The `changes` rule ensures it doesn't waste CI minutes on normal code pushes.

**Note**: On the first push of this feature, the image must be built before the e2e jobs can use it. The pipeline ordering (`build` → `test` → `e2e`) handles this naturally.
