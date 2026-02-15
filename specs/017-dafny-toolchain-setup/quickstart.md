# Quickstart Checklist: Dafny Toolchain Setup

**Feature**: 017-dafny-toolchain-setup
**Date**: 2026-02-15

This checklist validates that the Dafny verification setup is complete
and functional. A contributor with no prior Dafny experience should be
able to work through this checklist in under 2 hours.

## 1. Prerequisites

- [ ] Java 21+ is installed (`java --version` outputs 21 or higher)
      -- only needed for Java compilation, not for verification
- [ ] Git repository is cloned and on the correct branch

## 2. Toolchain Installation

- [ ] Dafny 4.11.0 is installed via the download script or manual
      download from GitHub releases
- [ ] Running `dafny --version` outputs `4.11.0`
- [ ] Running `dafny verify --help` produces usage information
      (not an error)

## 3. Repository Structure

- [ ] `docs/verification/dafny/src/` directory exists
- [ ] `docs/verification/dafny/src/MonotonicCounter.dfy` exists
      (correct module)
- [ ] `docs/verification/dafny/src/MonotonicCounterBuggy.dfy` exists
      (buggy variant)
- [ ] `docs/verification/dafny/download-dafny.sh` exists
      (download script)

## 4. Correct Module Verification

- [ ] Running `dafny verify MonotonicCounter.dfy` completes without
      errors
- [ ] Verifier reports "N verified, 0 errors" (exit code 0)
- [ ] Verification completes in under 60 seconds
- [ ] Output shows specific count of verified proof obligations

## 5. Buggy Variant Verification

- [ ] Running `dafny verify MonotonicCounterBuggy.dfy` produces an
      error (exit code 4)
- [ ] Verifier reports "a postcondition could not be proved" for the
      `ensures value > old(value)` clause
- [ ] The error message identifies the specific file, line, and column
      of the failing contract
- [ ] The relationship between the weakened precondition and the
      unprovable postcondition is clear from the source code comments

## 6. Java Translation and Compilation

- [ ] Running `dafny translate java MonotonicCounter.dfy --output:<dir>`
      produces a `<dir>-java/` directory
- [ ] The output directory contains generated `.java` files
- [ ] The generated Java files compile with `javac` (when Dafny runtime
      JAR is on the classpath)

## 7. File Header Conventions

- [ ] Each `.dfy` file has a header comment identifying its purpose
- [ ] Each `.dfy` file documents the ADR it verifies (or "ad-hoc sample")
- [ ] Each `.dfy` file lists the contracts verified (`requires`/`ensures`)

## 8. CI Pipeline Jobs

- [ ] `.gitlab-ci.yml` contains a `dafny:verify` job using the Dafny
      Docker image
- [ ] `.gitlab-ci.yml` contains a `dafny:verify-buggy` job with
      inverted exit code logic
- [ ] `.gitlab-ci.yml` contains a `dafny:compile-java` job using the
      JDK Docker image
- [ ] All Dafny jobs are triggered only by changes under
      `docs/verification/dafny/**/*`
- [ ] The `dafny:verify` job passes for the correct module
- [ ] The `dafny:verify-buggy` job passes (verifier detects the bug)
- [ ] The `dafny:compile-java` job passes (Java compilation succeeds)

## 9. Download Script

- [ ] `download-dafny.sh` downloads Dafny 4.11.0 release archive
- [ ] Script detects the contributor's platform (Linux, macOS, Windows)
- [ ] Script extracts the archive to a documented location
- [ ] After running the script, `dafny --version` works

## 10. Cross-Reference Integrity

- [ ] File paths in CI jobs match actual file locations
- [ ] Docker image versions match those documented in research.md
- [ ] Dafny version (4.11.0) is consistent across download script,
      CI configuration, and documentation
