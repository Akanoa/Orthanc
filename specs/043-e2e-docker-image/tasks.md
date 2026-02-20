# Tasks: E2E Test Docker Image

**Input**: Design documents from `/specs/043-e2e-docker-image/`
**Prerequisites**: plan.md (required), spec.md (required), research.md

**Tests**: No new tests required. Validation = existing e2e tests pass unchanged.

**Organization**: Tasks grouped by user story (US1: pre-built image for all tests, US2: automated rebuild).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2)
- Include exact file paths in descriptions

---

## Phase 1: Setup

**Purpose**: Create the ci/ directory and Dockerfile

- [X] T001 Create ci/ directory at repository root
- [X] T002 Create the e2e Dockerfile based on eclipse-temurin:21-jdk-noble with all system dependencies (JDK 21, Node.js, npm, sbt 1.10.7, Playwright 1.50 + Chromium with OS deps, postgresql-client, curl, git, Rust stable via rustup, protobuf-compiler) in ci/e2e.Dockerfile

**Checkpoint**: Dockerfile ready for building

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Build and push the image to the registry so e2e jobs can use it

**⚠️ CRITICAL**: The image must exist in the registry before US1 tasks can be validated

- [X] T003 Add a `build` stage to .gitlab-ci.yml (before existing `test` stage) and create the `build-e2e-image` job that uses docker:latest with docker:dind service, logs into $CI_REGISTRY, builds ci/e2e.Dockerfile, and pushes to $CI_REGISTRY_IMAGE/e2e:latest and $CI_REGISTRY_IMAGE/e2e:$CI_COMMIT_SHORT_SHA in .gitlab-ci.yml

**Checkpoint**: Image build pipeline job defined

---

## Phase 3: User Story 1 - Pre-built E2E Image for All Tests (Priority: P1) 🎯 MVP

**Goal**: Both e2e jobs use the pre-built image and skip all dependency installation

**Independent Test**: Push the branch, verify build-e2e-image job succeeds, then verify both e2e:webauthn and e2e:enrollment jobs pass using the new image without any apt-get/sbt/playwright/rustup installation in before_script

### Implementation for User Story 1

- [X] T004 [US1] Update e2e:webauthn job in .gitlab-ci.yml: change image from eclipse-temurin:21-jdk-noble to $CI_REGISTRY_IMAGE/e2e:latest, replace before_script to only run `cd e2e && npm install && cd ..` (remove apt-get install, sbt install, and playwright install steps). Do NOT add `needs` — that is handled by T007.
- [X] T005 [US1] Update e2e:enrollment job in .gitlab-ci.yml: change image from eclipse-temurin:21-jdk-noble to $CI_REGISTRY_IMAGE/e2e:latest, replace before_script to only run `cd e2e && npm install && cd ..` (remove apt-get install, sbt install, playwright install, and rustup install steps). Do NOT add `needs` — that is handled by T007.

**Checkpoint**: Both e2e jobs use the pre-built image. All existing e2e tests pass. Job durations reduced by ≥60s (webauthn) and ≥90s (enrollment).

---

## Phase 4: User Story 2 - Automated Image Rebuild (Priority: P2)

**Goal**: The build-e2e-image job only runs when ci/e2e.Dockerfile changes, and does not run on unrelated pushes

**Independent Test**: Push a change to only control-plane code and verify build-e2e-image does NOT run. Then push a change to ci/e2e.Dockerfile and verify it DOES run and pushes an updated image.

### Implementation for User Story 2

- [X] T006 [US2] Add `rules: changes` to the build-e2e-image job in .gitlab-ci.yml so it only triggers when ci/e2e.Dockerfile is modified
- [X] T007 [US2] Configure e2e:webauthn and e2e:enrollment jobs to conditionally depend on build-e2e-image (use `needs: [{"job": "build-e2e-image", "optional": true}]` or equivalent) so they don't block when the build job is skipped in .gitlab-ci.yml

**Checkpoint**: Image rebuilds automatically on Dockerfile changes only. E2e jobs run without blocking when no Dockerfile change occurred.

---

## Phase 5: Polish & Cross-Cutting Concerns

**Purpose**: Final validation and cleanup

- [ ] T008 Verify the complete pipeline works end-to-end by pushing the branch and confirming: build-e2e-image builds and pushes the image, e2e:webauthn passes, e2e:enrollment passes, and job durations meet SC-001/SC-002 targets
- [X] T009 Add a comment at the top of ci/e2e.Dockerfile documenting the update procedure: when to rebuild (Playwright version bump, new system dep) and how the automated rebuild trigger works

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — create the Dockerfile
- **Foundational (Phase 2)**: Depends on Phase 1 — adds the CI job definition
- **User Story 1 (Phase 3)**: Depends on Phase 2 — updates e2e jobs to use new image
- **User Story 2 (Phase 4)**: Depends on Phase 2 — adds conditional trigger rules
- **Polish (Phase 5)**: Depends on Phase 3 and Phase 4

### User Story Dependencies

- **User Story 1 (P1)**: Depends on Foundational (Phase 2). No dependency on US2.
- **User Story 2 (P2)**: Depends on Foundational (Phase 2). Can be done in parallel with US1 since they modify different parts of the CI config (image reference vs. rules).

### Parallel Opportunities

- T004 and T005 [US1] modify different CI job sections and can be done in the same edit pass
- T006 and T007 [US2] modify different CI job sections and can be done in the same edit pass
- US1 and US2 work on different aspects of .gitlab-ci.yml and can be interleaved

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Create Dockerfile (T001, T002)
2. Complete Phase 2: Add build job to CI (T003)
3. Complete Phase 3: Update e2e jobs to use image (T004, T005)
4. **STOP and VALIDATE**: Push branch, verify image builds and e2e tests pass
5. Proceed to US2 for conditional triggers

### Incremental Delivery

1. T001-T002 → Dockerfile exists
2. T003 → Build job defined
3. T004-T005 → E2e jobs optimized → **MVP complete**
4. T006-T007 → Automated rebuild on changes only
5. T008-T009 → Polish and documentation

---

## Notes

- The Dockerfile must install Playwright Chromium matching the version in e2e/package.json (currently ^1.50.0)
- sbt, coursier, and npm dependencies are NOT baked into the image — they resolve at runtime using CI cache
- The `cargo build` for node-agent still happens at runtime (enrollment job only), also cached
- No `.dockerignore` needed since the Dockerfile doesn't COPY project files
