# Feature Specification: Formal Verification Tooling ADR

**Feature Branch**: `011-formal-verification-adr`
**Created**: 2026-02-14
**Status**: Draft
**Input**: User description: "Based on RFC-0016, write ADR-0022 ratifying the hybrid TLA+ and Dafny formal verification tooling decision for Orthanc's distributed protocols"

## User Scenarios & Testing

### User Story 1 - Ratify Formal Verification Tooling Decision (Priority: P1)

As an Orthanc architect or contributor, I want a ratified ADR that formally adopts TLA+ as the primary formal verification tool and Dafny as the secondary verification-aware implementation tool, so that the team has a binding architectural commitment with clear policies for when and how to apply formal verification.

**Why this priority**: Without a ratified ADR, the RFC series (RFC-0009 through RFC-0016) remains advisory. The ADR converts the recommendation into a project commitment, establishing verification requirements for protocol changes and integration policies for Dafny-verified modules.

**Independent Test**: ADR-0022 exists in `docs/ADR/`, follows the established ADR format, references the RFC evaluation series, and states the decision with clear rationale.

**Acceptance Scenarios**:

1. **Given** the RFC-0016 recommendation for hybrid TLA+/Dafny adoption, **When** an architect reads ADR-0022, **Then** they understand which tool to use for which purpose (TLA+ for protocol design, Dafny for critical algorithm implementation).
2. **Given** ADR-0022 is ratified, **When** a contributor proposes a change to one of the five verified protocols, **Then** they know from the ADR that the corresponding TLA+ specification must be updated and re-verified.
3. **Given** ADR-0022 is ratified, **When** a contributor implements a critical algorithm (fencing tokens, checkpoint consistency), **Then** they know from the ADR whether Dafny verification is required or recommended for that module.

---

### User Story 2 - Establish Verification Policies (Priority: P1)

As a contributor modifying a verified protocol, I want clear policies in the ADR about when formal verification is mandatory vs. recommended, so that I know what is expected before my changes can be merged.

**Why this priority**: Tool selection alone is insufficient. The ADR must define the verification discipline: which protocols require TLA+ specs, when Dafny is mandatory vs. optional, where verification artifacts live in the repository, and how verification integrates with CI.

**Independent Test**: The ADR contains a policy section that maps each protocol to its verification requirements (mandatory/recommended) and specifies repository conventions for verification artifacts.

**Acceptance Scenarios**:

1. **Given** ADR-0022 defines verification policies, **When** a contributor modifies the task lifecycle state machine, **Then** the ADR states that updating the TLA+ specification is mandatory before merge.
2. **Given** ADR-0022 defines artifact locations, **When** a contributor looks for TLA+ specs, **Then** they find them at the path specified in the ADR (e.g., `docs/verification/tlaplus/`).
3. **Given** ADR-0022 defines Dafny integration policy, **When** a contributor implements fencing token logic, **Then** the ADR specifies whether the module must be written in Dafny or whether Scala/Rust implementation with property-based testing is acceptable.

---

### User Story 3 - Document Integration Architecture (Priority: P2)

As a developer integrating Dafny-verified modules, I want the ADR to document how verified code integrates with the Scala/JVM control plane and how Rust node agents interact with verified logic, so that I have a clear implementation path.

**Why this priority**: The integration path (Dafny → Java → JVM interop for Scala; gRPC delegation for Rust) is an architectural decision that belongs in the ADR, not just in the RFC.

**Independent Test**: The ADR contains an integration section describing the Dafny compilation target, JVM interop pattern, and Rust delegation strategy.

**Acceptance Scenarios**:

1. **Given** ADR-0022 documents integration architecture, **When** a developer needs to add a new Dafny-verified module, **Then** they know from the ADR that it compiles to Java and integrates via standard JVM calls.
2. **Given** ADR-0022 documents the Rust strategy, **When** a Rust node agent needs verified logic, **Then** the ADR specifies delegation to the control plane via gRPC rather than FFI.

---

### Edge Cases

- What happens when a protocol change is too small to warrant updating the TLA+ spec (e.g., renaming an enum variant)?
- How are verification artifacts versioned when the ADR they verify is amended?
- What if TLC hits a state space explosion for a specific protocol extension?
- How does the team handle Dafny Z3 solver timeouts on complex proofs?

## Requirements

### Functional Requirements

- **FR-001**: The ADR MUST state the decision to adopt TLA+ as the primary formal verification tool for Orthanc's distributed protocol designs.
- **FR-002**: The ADR MUST state the decision to adopt Dafny as the secondary tool for implementing critical algorithm modules with embedded correctness proofs.
- **FR-003**: The ADR MUST reference the RFC evaluation series (RFC-0009 through RFC-0016) as the basis for the decision.
- **FR-004**: The ADR MUST define which of the five target protocols (task lifecycle, fencing tokens, checkpoint recovery, human interaction, escalation chains) require mandatory TLA+ specifications.
- **FR-005**: The ADR MUST define which algorithm modules require or recommend Dafny verification.
- **FR-006**: The ADR MUST specify repository paths for TLA+ specifications and Dafny source files.
- **FR-007**: The ADR MUST describe the Dafny-to-JVM integration path (compile to Java, call from Scala).
- **FR-008**: The ADR MUST describe the Rust node agent strategy (delegate critical logic to control plane via gRPC).
- **FR-009**: The ADR MUST define a verification update policy: when protocol ADRs are amended, their corresponding TLA+ specs must be updated and re-verified.
- **FR-010**: The ADR MUST follow the established ADR format (Status, Date, Feature, Depends on, Context, Decision, Consequences).

### Key Entities

- **TLA+ Specification**: A formal model of a protocol's state machine, invariants, and temporal properties, verified by the TLC model checker.
- **Dafny Module**: A verification-aware source file containing both specification (requires/ensures) and implementation, compiled to Java bytecode.
- **Verification Policy**: A rule defining whether formal verification is mandatory or recommended for a given protocol or module.

## Success Criteria

### Measurable Outcomes

- **SC-001**: ADR-0022 exists at `docs/ADR/0022-formal-verification-tooling.md` and follows the established ADR format.
- **SC-002**: The ADR references all relevant prior ADRs (0013, 0014, 0020) and the RFC series (0009-0016).
- **SC-003**: The ADR contains a verification policy table mapping each protocol to its verification requirements (mandatory/recommended).
- **SC-004**: The ADR specifies repository paths for verification artifacts.
- **SC-005**: The ADR is self-contained — a reader can understand the decision and its implications without reading the full RFC series.

## Assumptions

- The team has reviewed and agrees with the RFC-0016 recommendation. This ADR ratifies a decision that has already been evaluated.
- TLA+ and Dafny tooling will be installed as development dependencies, not production dependencies.
- Dafny-compiled Java modules are treated as regular JVM library dependencies in the sbt build.
- TLA+ specs are documentation artifacts maintained alongside ADRs, not part of the production build.
- Alloy (complementary tool from RFC-0016) is left as optional and not mandated by this ADR — teams may use it for design exploration at their discretion.
