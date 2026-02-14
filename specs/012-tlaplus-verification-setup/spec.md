# Feature Specification: TLA+ Verification Setup

**Feature Branch**: `012-tlaplus-verification-setup`
**Created**: 2026-02-14
**Status**: Draft
**Input**: User description: "Before starting any implementation I'd like to experiment with formal verification, what the path to achieve a TLA+ verification?"

## Clarifications

### Session 2026-02-14

- Q: Should the task lifecycle pilot (US2) be included in this feature or deferred? → A: Keep US1 (tooling + ad-hoc example) and US3 (repo conventions); defer US2 (task lifecycle) to a follow-up feature.
- Q: Which ad-hoc example should the sample TLA+ specification use? → A: Simple token ring (token passing between nodes).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - First TLA+ Specification (Priority: P1)

As a project contributor, I want to install the TLA+ toolchain and
run an ad-hoc sample specification so that I can confirm the
verification workflow works end-to-end before applying it to real
Orthanc protocols.

**Why this priority**: This is the foundational capability. Nothing
else in the formal verification workflow can proceed until a
contributor can write a TLA+ spec, run TLC, and interpret results.

**Independent Test**: A contributor with no prior TLA+ experience
follows a quickstart guide, writes or adapts a provided specification,
runs the TLC model checker, and observes either "all properties
verified" or a counterexample trace — all within a single work session.

**Acceptance Scenarios**:

1. **Given** a contributor has installed the TLA+ toolchain on their
   workstation, **When** they run the model checker against a provided
   sample specification, **Then** TLC reports verification results
   (properties checked, states explored, pass/fail) within 60 seconds.

2. **Given** a sample specification with an intentionally introduced
   bug, **When** the contributor runs TLC, **Then** TLC produces a
   counterexample trace showing the exact sequence of states that
   violates the property.

3. **Given** the contributor fixes the bug in the specification,
   **When** they re-run TLC, **Then** all properties pass.

---

### User Story 2 - Repository Integration (Priority: P2)

As a project maintainer, I want TLA+ specifications stored in the
repository with clear conventions so that verification artifacts are
versioned, discoverable, and reviewable alongside the protocol ADRs
they verify.

**Why this priority**: Without repository conventions, verification
artifacts become ad-hoc files that are hard to find, review, or
maintain. This story establishes the infrastructure for ongoing
verification work.

**Independent Test**: A new contributor can locate all TLA+ specs
in the repository, understand the directory structure, and run
verification locally by following documented instructions.

**Acceptance Scenarios**:

1. **Given** TLA+ specifications exist in the repository, **When** a
   contributor navigates to the verification directory, **Then** the
   directory structure and file naming conventions are self-evident.

2. **Given** a contributor wants to verify a specification, **When**
   they follow the documented instructions, **Then** they can run
   TLC and obtain results without additional guidance.

---

### Edge Cases

- What happens when TLC exhausts available memory before completing
  verification? The quickstart guide must document how to adjust
  bounded model checking parameters.
- What happens when a specification has no temporal properties defined?
  TLC should still verify safety invariants (type correctness,
  state invariants) and report meaningful results.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Contributors MUST be able to install the TLA+ toolchain
  (editor integration and TLC model checker) on their workstation by
  following documented instructions.

- **FR-002**: The project MUST include an ad-hoc sample TLA+
  specification modeling a simple token ring protocol (token passing
  between nodes) that demonstrates core concepts (state variables,
  actions, invariants, temporal properties).

- **FR-003**: The sample specification MUST include at least one
  safety invariant and one liveness property that TLC can verify.

- **FR-004**: The sample specification MUST include an intentionally
  buggy variant (or a documented way to introduce a bug) so that
  contributors can observe TLC producing a counterexample trace.

- **FR-005**: All TLA+ specifications MUST be stored under
  `docs/verification/tlaplus/` as defined by ADR-0022's repository
  layout.

- **FR-006**: Each TLA+ specification file MUST include a header
  comment identifying its purpose and the bounded model checking
  parameters used.

- **FR-007**: The project MUST include a quickstart guide that enables
  a contributor with no prior TLA+ experience to install the toolchain,
  run the sample specification, and interpret TLC output within one
  work session.

### Key Entities

- **TLA+ Module**: A specification file (.tla) containing the formal
  model of a protocol, including state variables, initial state,
  transition actions, and properties to verify.
- **TLC Configuration**: A configuration file (.cfg) specifying which
  properties to check, model constants, and verification parameters.
- **Counterexample Trace**: A sequence of states produced by TLC when
  a property violation is found, showing the exact execution path
  that leads to the bug.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A contributor with no prior TLA+ experience can install
  the toolchain and run the sample specification successfully within
  2 hours, following only the provided quickstart guide.

- **SC-002**: The sample specification passes all properties under
  TLC verification within 60 seconds.

- **SC-003**: When a known bug is introduced into the sample
  specification, TLC detects and reports the violation with a
  counterexample trace within 60 seconds.

- **SC-004**: All TLA+ artifacts are stored in the documented
  repository location with clear file naming conventions and header
  metadata.

- **SC-005**: The quickstart guide covers toolchain installation,
  running the sample spec, interpreting TLC output (pass and
  counterexample), and the path to writing a first specification.

## Assumptions

- Contributors have access to a workstation with Java installed (TLC
  requires a JVM).
- The sample specification uses a simple token ring protocol (token
  passing between nodes) rather than an Orthanc-specific protocol.
  Real protocol verification (task lifecycle, fencing tokens) is
  deferred to a follow-up feature.
- The initial verification scope is limited to TLA+ only. Dafny
  setup is a separate future feature (Phase 3 of ADR-0022's adoption
  strategy).
- PlusCal (the imperative-style layer on top of TLA+) is the
  recommended entry point for engineers new to formal methods.
