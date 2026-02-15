# Feature Specification: Dafny Toolchain Setup with Ad-Hoc Example

**Feature Branch**: `017-dafny-toolchain-setup`
**Created**: 2026-02-15
**Status**: Clarified
**Input**: User description: "We will setup the dafny toolchain with an ad-hoc example."

## Clarifications

### Session 2026-02-15

- Q: What topic should the ad-hoc sample Dafny module use? → A: Monotonic counter. Directly relevant to fencing tokens (the first mandatory Dafny target per ADR-0022), demonstrates `requires`/`ensures` (counter only increases), `invariant` (monotonicity preserved), and `decreases` (termination).
- Q: What CI Docker image strategy for Dafny jobs? → A: Multiple specialized images -- one Dafny-oriented image (community image `xtrm0/dafny`, no official image exists) for verification, one JDK image for Java compilation. Each job uses the image best suited to its task rather than a single monolithic image.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - First Dafny Verification (Priority: P1)

As a project contributor, I want to install the Dafny toolchain and run an ad-hoc sample verified module so that I can confirm the verification-to-compilation workflow works end-to-end before applying it to real Orthanc algorithms (fencing token validation, checkpoint consistency).

**Why this priority**: This is the foundational capability for ADR-0022 Phase 3 (Dafny adoption). Nothing else in the algorithmic verification workflow can proceed until a contributor can write a Dafny module with `requires`/`ensures` contracts, verify it with the Dafny verifier (Z3 solver), and compile it to Java bytecode.

**Independent Test**: A contributor follows a quickstart guide, writes or adapts a provided sample Dafny module with preconditions and postconditions, runs the Dafny verifier, observes "0 errors", and compiles to a Java class file -- all within a single work session.

**Acceptance Scenarios**:

1. **Given** a contributor has installed the Dafny toolchain on their workstation, **When** they run the Dafny verifier against a provided sample module, **Then** the verifier reports zero errors and confirms all contracts are satisfied within 60 seconds.

2. **Given** a sample module with an intentionally weakened postcondition (buggy variant), **When** the contributor runs the Dafny verifier, **Then** the verifier reports a specific contract violation identifying the failing `ensures` clause and the counterexample.

3. **Given** a verified sample module, **When** the contributor compiles it targeting Java, **Then** a Java class file is produced that can be invoked from a JVM program and returns correct results matching the verified contracts.

---

### User Story 2 - Repository Integration and Conventions (Priority: P2)

As a project maintainer, I want Dafny source modules stored in the repository with clear conventions so that verification artifacts are versioned, discoverable, and reviewable alongside the protocol ADRs they verify.

**Why this priority**: Without repository conventions, Dafny modules become ad-hoc files that are hard to find, review, or maintain. ADR-0022 specifies `verification/dafny/src/` as the canonical location. This story establishes the directory structure and naming conventions.

**Independent Test**: A new contributor can locate all Dafny modules in the repository, understand the directory structure, and run verification locally by following documented instructions.

**Acceptance Scenarios**:

1. **Given** Dafny source modules exist in the repository, **When** a contributor navigates to the verification directory, **Then** the directory structure follows the ADR-0022 layout (`verification/dafny/src/`) with clear file naming conventions.

2. **Given** a contributor wants to verify a Dafny module, **When** they follow the documented instructions, **Then** they can run the verifier and obtain results without additional guidance.

3. **Given** a contributor wants to compile Dafny to Java, **When** they follow the documented instructions, **Then** they can produce Java bytecode from the verified module.

---

### User Story 3 - CI Verification Gate (Priority: P3)

As a project maintainer, I want Dafny verification to run automatically in CI so that contract violations are caught before merge, consistent with how TLA+ model checking already operates as a merge gate.

**Why this priority**: ADR-0022 mandates CI integration for mandatory verification targets. While fencing token validation (the first mandatory Dafny target) is a follow-up feature, the CI infrastructure must be established now so that future Dafny modules are automatically verified.

**Independent Test**: Push a change to a Dafny source file and observe the CI pipeline running the Dafny verifier. The pipeline passes for correct modules and fails for modules with contract violations.

**Acceptance Scenarios**:

1. **Given** a correct Dafny module is pushed, **When** the CI pipeline runs, **Then** the Dafny verifier job passes (exit code 0).

2. **Given** a Dafny module with a contract violation is pushed, **When** the CI pipeline runs, **Then** the Dafny verifier job fails (exit code non-zero) with a clear error message.

3. **Given** no Dafny files are changed in a push, **When** the CI pipeline runs, **Then** the Dafny verification job is skipped (not triggered).

---

### Edge Cases

- What happens when the Z3 solver times out during verification? The quickstart guide must document how to add ghost code, lemmas, or restructure proofs to help the solver converge.
- What happens when a Dafny module verifies but the compiled Java bytecode has a runtime error? This should not occur by design (Dafny's soundness guarantee), but the quickstart guide should explain why and how to test the compiled output.
- What happens when a contributor runs verification on a machine without Java installed? The Dafny verifier itself does not require Java, but compilation to Java does. The quickstart guide should clearly separate verification from compilation prerequisites.
- What happens when Dafny is upgraded to a new version? The quickstart guide should document version pinning and the upgrade procedure.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Contributors MUST be able to install the Dafny toolchain (verifier, compiler, Z3 solver) on their workstation by following documented instructions.

- **FR-002**: The project MUST include an ad-hoc sample Dafny module implementing a monotonic counter that demonstrates core verification concepts: method with `requires` preconditions and `ensures` postconditions (counter only increases), a loop with a `loop invariant` (monotonicity preserved), and a `decreases` termination measure.

- **FR-003**: The sample module MUST verify successfully (zero errors) with the Dafny verifier within 60 seconds.

- **FR-004**: The sample module MUST include an intentionally buggy variant (weakened or removed postcondition) so that contributors can observe the verifier producing a contract violation.

- **FR-005**: The sample module MUST be translatable to Java source via `dafny translate java` and the generated source MUST compile to Java bytecode using `javac` with the Dafny runtime on the classpath.

- **FR-006**: All Dafny source modules MUST be stored under `verification/dafny/src/` as defined by ADR-0022's repository layout.

- **FR-007**: Each Dafny source file MUST include a header comment identifying its purpose, the ADR it verifies (or "ad-hoc sample" for this feature), and the contracts verified.

- **FR-008**: The project MUST include a quickstart guide that enables a contributor with no prior Dafny experience to install the toolchain, verify the sample module, observe a contract violation in the buggy variant, and compile to Java -- all within one work session.

- **FR-009**: The CI pipeline MUST include a Dafny verification job using a Dafny-oriented image (community Dafny Docker image `xtrm0/dafny`) that runs the verifier on all modules under `verification/dafny/src/` when files in that directory change.

- **FR-010**: The CI pipeline MUST include a buggy variant job that verifies the Dafny verifier detects the intentional contract violation (inverted exit code, same pattern as TLA+ buggy jobs).

- **FR-012**: The CI pipeline MUST include a Java compilation job using a JDK image that compiles verified Dafny modules to Java bytecode, confirming the compilation step succeeds.

- **FR-011**: A download script MUST be provided to obtain the Dafny release (verifier + compiler + Z3) for the contributor's platform, similar to the existing TLA+ `tla2tools.jar` download script.

### Key Entities

- **Dafny Module**: A source file (.dfy) containing verified algorithms with `requires`/`ensures` contracts, loop invariants, and termination measures. What the verifier proves is what compiles to executable code.
- **Dafny Verifier**: The verification engine that uses the Z3 SMT solver to prove or disprove contracts. Reports zero errors on success or specific contract violations on failure.
- **Compiled Output**: Java bytecode (.class or .jar) produced by the Dafny compiler targeting Java. Consumed as a standard JVM library by the Scala control plane.
- **Buggy Variant**: A copy of a correct module with an intentionally weakened contract, used as a mutation test to validate that the verifier catches real bugs.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A contributor with no prior Dafny experience can install the toolchain and verify the sample module successfully within 2 hours, following only the provided quickstart guide.

- **SC-002**: The sample module passes Dafny verification (zero errors) within 60 seconds.

- **SC-003**: When the buggy variant is verified, the Dafny verifier detects and reports the contract violation with a specific failing clause within 60 seconds.

- **SC-004**: The sample module compiles to Java bytecode that can be executed on a JVM and produces correct results matching the verified contracts.

- **SC-005**: All Dafny artifacts are stored in the documented repository location (`verification/dafny/src/`) with clear file naming conventions and header metadata.

- **SC-006**: The CI pipeline Dafny verification job passes for correct modules and fails for the buggy variant.

## Security Considerations

No new attack surface. Dafny modules are plain text verification artifacts checked into version control. This feature introduces no endpoints, no agent interactions, no secrets, and no runtime code.

## Assumptions

- Contributors have access to a workstation with a supported OS (Windows, macOS, or Linux). Dafny supports all three platforms.
- Java 21+ is available on contributor workstations (already required for TLC; shared prerequisite).
- The ad-hoc sample module is a monotonic counter -- a standalone algorithmic example that is directly relevant to fencing tokens (the first mandatory Dafny target per ADR-0022). It demonstrates `requires`/`ensures`/`invariant`/`decreases` without being an Orthanc-specific protocol. Real algorithm verification (fencing token validation) is deferred to a follow-up feature.
- Dafny compilation targets Java bytecode only (not C#, Go, Python, or JavaScript). This aligns with ADR-0022's decision that Dafny integrates with the Scala/JVM control plane.
- The Dafny version is pinned to a specific release (documented in the download script) to ensure reproducible verification across contributor workstations and CI.
- sbt build chain integration is out of scope for this feature. This feature establishes the toolchain, conventions, and CI verification gate. Build integration (adding Dafny-compiled JARs as sbt dependencies) is a follow-up when the first real Dafny module is implemented.
