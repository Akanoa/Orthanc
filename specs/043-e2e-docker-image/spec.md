# Feature Specification: E2E Test Docker Image

**Feature Branch**: `043-e2e-docker-image`
**Created**: 2026-02-20
**Status**: Draft
**Input**: User description: "e2e test takes a while because of dependency downloading and installing. Maybe we could create a Dockerfile image dedicated and push it to Gitlab registry to speed up testing"

## Clarifications

### Session 2026-02-20

- Q: Should the enrollment image extend a base image, be independent, or should there be a single unified image? → A: A single image containing everything (JDK, Node.js, sbt, Playwright+Chromium, Rust, protobuf-compiler). Both e2e jobs use the same image.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Pre-built E2E Image for All Tests (Priority: P1)

As a developer pushing changes to the repository, e2e test jobs should start running tests faster by using a single container image that already has all required system packages, build tools, browser binaries, and language toolchains pre-installed, instead of downloading and installing them every run.

**Why this priority**: The e2e jobs run on every push that touches control-plane, node-agent, or e2e files. Eliminating repeated dependency installation on every run directly reduces feedback time for the most common CI workflow.

**Independent Test**: Can be fully tested by running both the e2e:webauthn and e2e:enrollment CI jobs using the pre-built image and confirming all tests pass without any system package installation, sbt download, Rust toolchain installation, or browser binary installation steps during the job itself.

**Acceptance Scenarios**:

1. **Given** the pre-built image exists in the project's container registry, **When** the e2e:webauthn job runs, **Then** it does not download or install system packages (nodejs, npm, postgresql-client, curl, git), sbt, or browser binaries at job runtime.
2. **Given** the pre-built image exists in the project's container registry, **When** the e2e:enrollment job runs, **Then** it does not download or install system packages, sbt, browser binaries, or the Rust toolchain at job runtime.
3. **Given** the pre-built image exists, **When** either e2e job runs, **Then** all existing e2e tests pass with the same results as before.
4. **Given** a developer pushes code changes, **When** the e2e:webauthn job uses the pre-built image, **Then** the total job duration is reduced by at least 60 seconds compared to the current baseline.
5. **Given** a developer pushes code changes, **When** the e2e:enrollment job uses the pre-built image, **Then** the total job duration is reduced by at least 90 seconds compared to the current baseline.

---

### User Story 2 - Automated Image Rebuild (Priority: P2)

As a maintainer, when the image definition changes (e.g., a new browser version or a new system dependency is needed), a CI job should automatically rebuild and push the updated image to the registry so that downstream e2e jobs always use the latest image.

**Why this priority**: Without automated rebuilds, the image becomes stale and developers must manually rebuild it. This is lower priority than the core speed improvement but essential for long-term maintainability.

**Independent Test**: Can be tested by modifying the image definition file, pushing the change, and confirming a CI job automatically rebuilds and pushes the updated image to the registry.

**Acceptance Scenarios**:

1. **Given** a developer modifies the image definition file, **When** the change is pushed, **Then** a CI job rebuilds and publishes the updated image to the project's container registry.
2. **Given** no changes to the image definition, **When** unrelated code changes are pushed, **Then** the image rebuild job does not run (to avoid wasting CI minutes).

---

### Edge Cases

- What happens when the container registry is unavailable or the image pull fails? The e2e jobs should fail with a clear error message rather than silently falling back to runtime installation.
- What happens when the image becomes outdated (e.g., browser version mismatch with the test code)? The automated rebuild triggered by image definition changes (US2) addresses this; a version mismatch should cause visible test failures that signal the image needs updating.
- What happens on the first run before any image has been published? The initial image must be built and pushed manually or via a one-time CI trigger before the optimized e2e jobs can use it.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The project MUST provide a single image definition file that produces a container image with all system-level dependencies required by all e2e tests: JDK 21, Node.js, npm, sbt, browser testing tool with browser binaries, postgresql-client, curl, git, Rust stable toolchain, and protobuf-compiler.
- **FR-002**: The pre-built image MUST be published to the project's own container registry.
- **FR-003**: The e2e:webauthn CI job MUST be updated to use the pre-built image instead of the generic JDK image, removing all dependency installation steps from its before_script.
- **FR-004**: The e2e:enrollment CI job MUST be updated to use the same pre-built image, removing all dependency installation steps from its before_script.
- **FR-005**: A CI job MUST exist that automatically rebuilds and pushes the image when the image definition file changes.
- **FR-006**: The image rebuild CI job MUST NOT run when the image definition file has not changed.
- **FR-007**: The pre-built image MUST be tagged with a version or content hash so that CI jobs reference a specific, reproducible image version.

### Key Entities

- **E2E Image**: Single container image with all tools for both browser-based and enrollment e2e testing (JDK 21, Node.js, npm, sbt, Playwright + Chromium, postgresql-client, Rust stable, protobuf-compiler, curl, git). Used by both the WebAuthn and enrollment e2e jobs.
- **Image Definition File**: The source file that defines how the image is built. Stored in the repository.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The e2e:webauthn job total duration is reduced by at least 60 seconds compared to the current average.
- **SC-002**: The e2e:enrollment job total duration is reduced by at least 90 seconds compared to the current average.
- **SC-003**: All existing e2e tests continue to pass without modification after switching to the pre-built image.
- **SC-004**: When the image definition file changes, the rebuilt image is available in the registry within one CI pipeline completion.

## Assumptions

- The project's container registry is enabled and accessible (standard on GitLab.com).
- The current CI runner has permissions to build and push images to the project's container registry.
- Build-tool dependency resolution (library downloads for the application build) still happens at job runtime since those depend on build files which change frequently; only system-level tools and browser binaries are pre-installed.
- The npm packages for e2e tests are still installed at job runtime (fast with cache), since package.json may change; alternatively, they could be baked into the image if the lockfile is stable.
- A single unified image serves both e2e jobs, containing all tools for both WebAuthn and enrollment tests.
