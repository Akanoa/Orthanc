# Quickstart Checklist: TLA+ Verification Setup

**Feature**: 012-tlaplus-verification-setup
**Date**: 2026-02-14

This checklist validates that the TLA+ verification setup is complete
and functional. A contributor with no prior TLA+ experience should be
able to work through this checklist in under 2 hours.

## 1. Prerequisites

- [ ] Java 11+ is installed (`java --version` outputs 11 or higher)
- [ ] Git repository is cloned and on the correct branch

## 2. Toolchain Installation

- [ ] `tla2tools.jar` is downloaded from GitHub releases
- [ ] Running `java -jar tla2tools.jar` produces TLC help output
      (not a Java error)
- [ ] VS Code TLA+ extension is installed (optional but recommended)

## 3. Repository Structure

- [ ] `docs/verification/tlaplus/` directory exists
- [ ] `docs/verification/tlaplus/README.md` documents conventions
- [ ] `docs/verification/tlaplus/TokenRing.tla` exists (correct spec)
- [ ] `docs/verification/tlaplus/TokenRing.cfg` exists (TLC config)
- [ ] `docs/verification/tlaplus/TokenRingBuggy.tla` exists (buggy variant)
- [ ] `docs/verification/tlaplus/TokenRingBuggy.cfg` exists (TLC config)
- [ ] `docs/verification/QUICKSTART.md` exists (contributor guide)

## 4. Correct Specification Verification

- [ ] Running TLC on `TokenRing.tla` completes without errors
- [ ] TLC reports all invariants satisfied
- [ ] TLC reports all temporal properties satisfied
- [ ] Verification completes in under 60 seconds
- [ ] TLC output shows number of distinct states explored

## 5. Buggy Specification Verification

- [ ] Running TLC on `TokenRingBuggy.tla` produces an error
- [ ] TLC produces a counterexample trace (sequence of states)
- [ ] The counterexample shows the exact step where the safety
      invariant (at most one token holder) is violated
- [ ] The trace is understandable: state variable values are readable

## 6. Quickstart Guide Content

- [ ] Guide covers JVM prerequisite check
- [ ] Guide covers `tla2tools.jar` download and verification
- [ ] Guide covers VS Code extension installation (optional)
- [ ] Guide walks through running TLC on the correct spec
- [ ] Guide walks through running TLC on the buggy spec
- [ ] Guide explains how to read TLC output (pass case)
- [ ] Guide explains how to read a counterexample trace
- [ ] Guide explains the token ring protocol briefly
- [ ] Guide points to learning resources for next steps

## 7. File Header Conventions

- [ ] Each `.tla` file has a header comment identifying its purpose
- [ ] Each `.tla` file documents bounded model checking parameters
- [ ] Each `.tla` file lists properties checked (invariants, temporals)

## 8. Cross-Reference Integrity

- [ ] `docs/verification/tlaplus/README.md` references ADR-0022
- [ ] `docs/verification/QUICKSTART.md` references ADR-0022
- [ ] File paths in QUICKSTART.md match actual file locations
