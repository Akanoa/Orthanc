# Feature Specification: Formal Verification Tooling RFCs

**Feature Branch**: `010-formal-verification-rfc`
**Created**: 2026-02-14
**Status**: Draft
**Input**: User description: "Because we are using highly distributed tasks, we need something that proves the working of the system. I've heard about TLA+ and Coq to make proof of that kind of complex system. Can we create an RFC about these two and maybe more technologies with pros and cons of them?"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Evaluate Each Tool Independently (Priority: P1)

As a system architect, I want one dedicated RFC per formal verification tool so that each document is focused, self-contained, and easy to review without needing to read the entire comparison at once.

**Why this priority**: A single monolithic RFC covering 7 tools would be overwhelming. Individual RFCs let reviewers focus on tools they're interested in and facilitate parallel review by different team members.

**Independent Test**: Each tool RFC can be read in isolation and provides enough context for a reader to understand the tool's strengths, weaknesses, and applicability to Orthanc without reading the other RFCs.

**Acceptance Scenarios**:

1. **Given** the individual tool RFCs exist, **When** a reader opens any single RFC, **Then** they find a complete evaluation: description, verification approach, strengths, weaknesses, learning curve, industry adoption, and applicability to Orthanc protocols
2. **Given** the individual tool RFCs exist, **When** a reader wants to compare two tools, **Then** each RFC uses the same section structure and evaluation dimensions, enabling side-by-side comparison
3. **Given** the individual tool RFCs exist, **When** a reader checks the industry adoption section of any RFC, **Then** they find at least one real-world deployment with organization name and system verified

---

### User Story 2 - Compare Tools and Recommend (Priority: P1)

As a system architect, I want a summary RFC that aggregates findings from all tool RFCs into a scored comparison matrix and provides a clear recommendation so that the team can make a final decision without re-reading every individual RFC.

**Why this priority**: Individual tool RFCs provide depth; the summary RFC provides breadth and decision support. Both are needed for an informed choice.

**Independent Test**: The summary RFC can be read after skimming the individual RFCs and provides a comparison matrix, protocol-to-tool mapping, and a clear primary recommendation with rationale.

**Acceptance Scenarios**:

1. **Given** the summary RFC exists, **When** a reader reaches the comparison matrix, **Then** they find all 7 tools scored on at least 5 dimensions with a clear scoring methodology
2. **Given** the summary RFC exists, **When** a reader checks the protocol mapping, **Then** at least 5 Orthanc protocols are mapped to applicable tools with concrete property descriptions
3. **Given** the summary RFC exists, **When** a reader reaches the recommendation, **Then** they find a primary tool with at least 3 supporting arguments and optionally a secondary/complementary recommendation

---

### User Story 3 - Adoption Strategy and Costs (Priority: P2)

As a project leader, I want the summary RFC to include a realistic assessment of adoption costs (learning curve, team skill requirements, ongoing maintenance) so that I can budget time and resources appropriately.

**Why this priority**: Formal verification tools vary dramatically in investment required — from weeks (TLA+, Alloy) to months (Dafny) to years (Coq, Isabelle). An honest assessment prevents overcommitting to a tool the team cannot sustain.

**Independent Test**: The summary RFC includes a cost/effort section with time-to-productivity estimates, team size recommendations, and ongoing maintenance considerations for each recommended tool.

**Acceptance Scenarios**:

1. **Given** the summary RFC includes adoption costs, **When** a reader checks any recommended tool, **Then** they find a time-to-first-useful-spec estimate and team skill prerequisites
2. **Given** the summary RFC includes adoption costs, **When** a reader compares the top 3 tools, **Then** they can distinguish which requires specialist hires vs. existing team upskilling

### Edge Cases

- What if no single tool covers all Orthanc protocols? The summary RFC should consider a multi-tool strategy (e.g., TLA+ for protocols + Dafny for algorithms)
- What if the recommended tool has poor Scala or Rust ecosystem integration? Each tool RFC should address the spec-to-implementation gap
- What if the state space of a critical protocol exceeds the tool's capacity? Each tool RFC should discuss abstraction techniques and bounded vs. unbounded verification

## Requirements *(mandatory)*

### Functional Requirements

#### Per-Tool RFCs (7 documents)

- **FR-001**: One RFC MUST be created for each of the 7 tools: TLA+, Coq, Alloy, Isabelle/HOL, P (Microsoft), Spin/Promela, and Dafny
- **FR-002**: Each tool RFC MUST use an identical section structure covering: description, verification approach, strengths, weaknesses, learning curve assessment, industry adoption examples, and applicability to Orthanc protocols
- **FR-003**: Each tool RFC MUST map the tool's applicability to Orthanc protocols: task lifecycle state machine, fencing token validation, checkpoint-based crash recovery, human interaction workflow, and escalation chains
- **FR-004**: Each tool RFC MUST cite at least one real-world deployment with the organization name and the system that was verified
- **FR-005**: Each tool RFC MUST address the specification-to-implementation gap: how the tool's output relates to production Scala/Rust code
- **FR-006**: Each tool RFC MUST include adoption cost estimates: time-to-productivity, team prerequisites, and ongoing maintenance burden

#### Summary RFC (1 document)

- **FR-007**: A summary RFC MUST aggregate findings from all 7 tool RFCs into a single comparison document
- **FR-008**: The summary RFC MUST include a comparison matrix scoring each tool on at least 5 dimensions relevant to Orthanc (e.g., distributed systems fit, learning curve, industry adoption, spec-code gap, expressiveness)
- **FR-009**: The summary RFC MUST provide a clear primary recommendation and optionally a secondary/complementary recommendation, with rationale tied to Orthanc's architecture
- **FR-010**: The summary RFC MUST consider multi-tool strategies if no single tool covers all verification needs
- **FR-011**: The summary RFC MUST cross-reference each individual tool RFC for detailed analysis

#### Document Structure

- **FR-012**: All RFCs MUST be placed in `docs/RFC/` following existing conventions
- **FR-013**: RFC numbering MUST continue from the highest existing RFC number (currently 0008), assigning sequential numbers to each tool RFC and the summary RFC

### Key Entities

- **Verification Tool**: Name, approach (model checking / theorem proving / verification-aware language), input language, output artifacts
- **Orthanc Protocol**: Name, relevant ADR(s), key properties to verify (safety, liveness, invariants), estimated state space complexity
- **Comparison Dimension**: Name, weight, scoring criteria (used in the summary comparison matrix)

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: All 8 RFC documents exist (7 tool RFCs + 1 summary RFC) with consistent structure
- **SC-002**: Each tool RFC contains all 6 evaluation dimensions from FR-002
- **SC-003**: The summary comparison matrix includes at least 5 scored dimensions with a clear scoring methodology
- **SC-004**: At least 5 Orthanc protocols are mapped to applicable tools with concrete property descriptions (across the tool RFCs and summarized in the summary RFC)
- **SC-005**: The summary recommendation section identifies a primary tool with at least 3 supporting arguments drawn from the individual evaluations
- **SC-006**: Adoption cost estimates include time-to-productivity ranges (in weeks/months) for each recommended tool
- **SC-007**: Each RFC is self-contained: a reader with no prior formal methods knowledge can understand the tool's trade-offs from a single document

## Clarifications

### Session 2026-02-14

- Q: Should the RFC be the binding decision or inform a future ADR? → A: RFC is research/evaluation; a separate ADR ratifies the chosen tool if adopted
- Q: Should all tools be in one RFC or separate documents? → A: One RFC per tool for easier human comprehension, plus a summary RFC for comparison and recommendation

## Assumptions

- The RFCs are research/evaluation deliverables, not binding decisions. If the team decides to adopt a tool, a separate ADR will ratify that decision
- The team currently has no formal verification expertise; each RFC must account for learning curve as a first-class concern
- The primary goal is protocol-level verification (proving the design is correct), not code-level verification (proving the implementation matches the design). Code-level verification is a secondary consideration
- Standard industry scoring approaches (weighted matrix) are appropriate for tool comparison in the summary RFC
- The RFCs will follow the existing document conventions in `docs/RFC/`
- RFC numbering: 0009 through 0015 for the 7 tool RFCs, 0016 for the summary RFC (sequential after existing RFC-0008)
