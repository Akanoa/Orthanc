# Tasks: Dafny Toolchain Setup with Ad-Hoc Example

**Input**: Design documents from `/specs/017-dafny-toolchain-setup/`
**Prerequisites**: plan.md, spec.md, research.md, quickstart.md

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., US1, US2, US3)
- Include exact file paths in descriptions

## Phase 1: Setup

**Purpose**: Create directory structure for Dafny verification artifacts

- [x] T001 Create directory structure `docs/verification/dafny/src/` per ADR-0022 layout
- [x] T002 Verify Java 21+ is available on the workstation (`java --version`)

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Download script that all stories depend on for toolchain availability

- [x] T003 Write download script `docs/verification/download-dafny.sh` that downloads Dafny 4.11.0 release archive for the contributor's platform (Linux/macOS/Windows), extracts it, and verifies `dafny --version` works. Pin version to 4.11.0. Follow the same pattern as `docs/verification/download-tla2tools.sh` (curl/wget fallback, error messages, verification step).
- [x] T004 Write PowerShell download script `docs/verification/download-dafny.ps1` for Windows contributors, mirroring the bash script functionality (same pattern as `docs/verification/download-tla2tools.ps1`).

**Checkpoint**: Dafny toolchain is installable. User story implementation can begin.

---

## Phase 3: User Story 1 - First Dafny Verification (Priority: P1)

**Goal**: A contributor can verify a sample Dafny module and observe both success and contract violation.

**Independent Test**: Run `dafny verify docs/verification/dafny/src/MonotonicCounter.dfy` and observe "N verified, 0 errors" (exit 0). Run `dafny verify docs/verification/dafny/src/MonotonicCounterBuggy.dfy` and observe "a postcondition could not be proved" (exit 4).

### Implementation

- [x] T005 [US1] Write correct sample module `docs/verification/dafny/src/MonotonicCounter.dfy` implementing a `MonotonicCounter` class with:
  - Header comment: purpose, ADR reference ("ad-hoc sample for ADR-0022"), contracts verified
  - `var value: nat` field
  - `constructor()` with `ensures value == 0`
  - `method Increment(amount: nat)` with `requires amount > 0`, `modifies this`, `ensures value == old(value) + amount`, `ensures value > old(value)` (monotonicity)
  - `method IncrementBy(steps: nat)` with `requires steps > 0`, `modifies this`, `ensures value == old(value) + steps`, a `while` loop with `invariant value == old(value) + i`, `invariant i <= steps`, and `decreases steps - i`

- [x] T006 [US1] Write buggy variant `docs/verification/dafny/src/MonotonicCounterBuggy.dfy` as a copy of MonotonicCounter.dfy with:
  - Header comment explaining the intentional bug and expected verifier output
  - Weakened precondition in `Increment`: `requires amount >= 0` instead of `requires amount > 0`
  - Postcondition `ensures value > old(value)` kept unchanged (strict monotonicity)
  - Verifier must report: "a postcondition could not be proved" for `ensures value > old(value)` (because `amount == 0` is now allowed)

- [x] T007 [US1] Run `dafny verify` on `MonotonicCounter.dfy` inside the Docker container `xtrm0/dafny:4.11.0`. Confirm output shows "N verified, 0 errors" and exit code 0. Use `MSYS_NO_PATHCONV=1` prefix on Windows.

- [x] T008 [US1] Run `dafny verify` on `MonotonicCounterBuggy.dfy` inside the Docker container. Confirm output shows "a postcondition could not be proved" for `ensures value > old(value)` and exit code 4.

- [x] T009 [US1] Run `dafny translate java` on `MonotonicCounter.dfy` inside the Docker container. Confirm it produces a `-java/` directory containing generated `.java` files. Then compile the generated Java files with `javac` using the JDK image (`eclipse-temurin:21-jdk-alpine`) with Dafny runtime on the classpath.

**Checkpoint**: Correct module verifies (0 errors), buggy variant fails (postcondition violation), Java translation produces compilable output.

---

## Phase 4: User Story 2 - Repository Integration and Conventions (Priority: P2)

**Goal**: Dafny modules are stored with clear conventions; contributors can find, understand, and verify them.

**Independent Test**: Navigate to `docs/verification/dafny/src/`, confirm files follow naming conventions and have header comments. Follow QUICKSTART.md instructions to verify and compile.

### Implementation

- [x] T010 [US2] Update `docs/verification/QUICKSTART.md` to add a Dafny section covering:
  - Dafny toolchain installation via `download-dafny.sh` (or manual download from GitHub releases)
  - Running `dafny verify` on the sample module (expected output: "N verified, 0 errors")
  - Running `dafny verify` on the buggy variant (expected output: contract violation)
  - Running `dafny translate java` and compiling with `javac` (Java compilation step)
  - Explanation of Dafny verification concepts: `requires`, `ensures`, `invariant`, `decreases`
  - Edge case: Z3 solver timeout troubleshooting (add ghost code, lemmas, or restructure proofs)
  - Edge case: verification vs compilation prerequisites (Dafny verifier does NOT require Java; Java only for compilation)
  - Edge case: version pinning and upgrade procedure
  - Windows note: `MSYS_NO_PATHCONV=1` for Docker commands

- [x] T011 [US2] Verify all `.dfy` files have correct header comments per FR-007: purpose, ADR reference, contracts verified. Verify directory structure matches ADR-0022 layout (`docs/verification/dafny/src/`).

**Checkpoint**: A new contributor can locate Dafny modules, understand conventions, and run verification by following QUICKSTART.md.

---

## Phase 5: User Story 3 - CI Verification Gate (Priority: P3)

**Goal**: Dafny verification runs automatically in CI; contract violations block merge.

**Independent Test**: Review `.gitlab-ci.yml` for 3 Dafny jobs. Verify correct module job would pass (exit 0), buggy job uses inverted exit code, compile job translates and compiles to Java.

### Implementation

- [x] T012 [P] [US3] Add `.dafny-verify-base` hidden job template to `.gitlab-ci.yml` with:
  - `stage: verify`
  - `image: xtrm0/dafny:4.11.0`
  - `variables: DAFNY_DIR: docs/verification/dafny/src`
  - `rules: changes: docs/verification/dafny/**/*` (only trigger on Dafny file changes)

- [x] T013 [P] [US3] Add `.dafny-compile-base` hidden job template to `.gitlab-ci.yml` with:
  - `stage: verify`
  - `image: eclipse-temurin:21-jdk-alpine`
  - `variables: DAFNY_DIR: docs/verification/dafny/src`
  - `rules: changes: docs/verification/dafny/**/*`
  - `before_script`: install `curl`, download Dafny 4.11.0 release for Linux, extract to a temp directory

- [x] T014 [US3] Add `dafny:verify` job to `.gitlab-ci.yml` extending `.dafny-verify-base`:
  - `script`: Run `dafny verify` on all non-buggy `.dfy` files under `$DAFNY_DIR` (exclude `*Buggy.dfy`)
  - Expected: exit code 0 (all contracts satisfied)

- [x] T015 [US3] Add `dafny:verify-buggy` job to `.gitlab-ci.yml` extending `.dafny-verify-base`:
  - `script`: Run `dafny verify` on `MonotonicCounterBuggy.dfy` with inverted exit code (same pattern as `tlc:task-lifecycle-buggy`). If Dafny exits 0 (no violation found), fail the job. If Dafny exits non-zero (violation detected), pass the job.
  - Expected: Dafny exits 4 (contract violation), job passes

- [x] T016 [US3] Add `dafny:compile-java` job to `.gitlab-ci.yml` extending `.dafny-compile-base`:
  - `script`: Download Dafny, run `dafny translate java` on all non-buggy `.dfy` files, then compile the generated `.java` files with `javac` (Dafny runtime JAR on classpath)
  - Expected: exit code 0 (Java compilation succeeds)

- [x] T017 [US3] Validate `.gitlab-ci.yml` YAML syntax (e.g., `ruby -ryaml -e "YAML.safe_load(File.read('.gitlab-ci.yml'))"` or `python -c "import yaml; yaml.safe_load(open('.gitlab-ci.yml'))"`).

**Checkpoint**: CI pipeline has 3 Dafny jobs (verify, verify-buggy, compile-java). All triggered only by Dafny file changes.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Final validation against quickstart checklist and spec requirements

- [x] T018 Run quickstart.md validation: walk through all 10 sections of `specs/017-dafny-toolchain-setup/quickstart.md` and confirm each checkbox passes.
- [x] T019 Verify cross-reference integrity: file paths in CI jobs match actual locations, Docker image versions match research.md, Dafny version 4.11.0 is consistent across download script, CI configuration, and QUICKSTART.md.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies -- can start immediately
- **Foundational (Phase 2)**: Depends on Phase 1 (directory exists)
- **US1 (Phase 3)**: Depends on Phase 1 (directory exists). Download script (Phase 2) is needed for local contributor workflow but not for Docker-based verification.
- **US2 (Phase 4)**: Depends on Phase 3 (modules exist to document)
- **US3 (Phase 5)**: Depends on Phase 3 (modules exist to verify in CI). Independent of US2.
- **Polish (Phase 6)**: Depends on all prior phases

### User Story Dependencies

- **US1 (P1)**: No dependencies on other stories. Produces the `.dfy` files all other stories need.
- **US2 (P2)**: Depends on US1 (needs `.dfy` files and verified results to document in QUICKSTART.md).
- **US3 (P3)**: Depends on US1 (needs `.dfy` files to reference in CI jobs). Independent of US2.

### Within Each User Story

- Write correct module before buggy variant (US1)
- Verify correct module before verifying buggy variant (US1)
- Write base templates before concrete jobs (US3: T012/T013 before T014-T016)

### Parallel Opportunities

- T005 and T006 can be written in parallel (different files, same directory)
- T012 and T013 can be written in parallel (different CI templates)
- T014, T015, T016 can be written in parallel after T012/T013 (different CI jobs)
- US2 (T010-T011) and US3 (T012-T017) can proceed in parallel after US1 completes

---

## Parallel Example: User Story 3 (CI Jobs)

```
# Write both base templates in parallel:
Task: T012 "Add .dafny-verify-base template to .gitlab-ci.yml"
Task: T013 "Add .dafny-compile-base template to .gitlab-ci.yml"

# Then write all 3 jobs in parallel:
Task: T014 "Add dafny:verify job"
Task: T015 "Add dafny:verify-buggy job"
Task: T016 "Add dafny:compile-java job"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (directory structure)
2. Complete Phase 2: Download script
3. Complete Phase 3: US1 (write + verify + translate modules)
4. **STOP and VALIDATE**: Verify correct module passes, buggy variant fails, Java translation works
5. This alone proves the Dafny toolchain is functional

### Incremental Delivery

1. Setup + Foundational → Directory + download script ready
2. Add US1 → Modules written and verified → **MVP!**
3. Add US2 → QUICKSTART.md updated with Dafny section
4. Add US3 → CI pipeline gates Dafny verification on merge
5. Polish → Cross-reference validation

---

## Notes

- [P] tasks = different files, no dependencies
- [Story] label maps task to specific user story for traceability
- Docker image `xtrm0/dafny:4.11.0` for verification (no official image exists)
- Docker image `eclipse-temurin:21-jdk-alpine` for Java compilation (reused from TLC jobs)
- `MSYS_NO_PATHCONV=1` required on Windows for Docker volume mount paths
- Dafny exit codes: 0 = success, 4 = verification error
- Buggy variant pattern: same inverted exit code approach as TLA+ buggy jobs
- Commit after each task or logical group; `--no-gpg-sign` for commits on this machine
