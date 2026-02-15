# Feature Specification: Project Skeleton

**Feature Branch**: `013-project-skeleton`
**Created**: 2026-02-15
**Status**: Draft
**Input**: User description: "The project is specified enough to start the project skeleton including a comprehensive Readme.md a BSD license file and some docs/architecture/* files in markdown explaining the underlying architecture and philosophy"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Discover the Project via README (Priority: P1)

A new contributor or evaluator visits the Orthanc repository for the first time. They need to quickly understand what the project is, what it does, how it is structured, and how to get started. The README serves as the front door to the entire project.

**Why this priority**: The README is the single most important artifact for project discoverability and onboarding. Without it, no external contributor can engage with the project, and even the core team lacks a canonical reference for the project's purpose and structure.

**Independent Test**: Can be fully tested by reading the README in isolation and verifying that a newcomer can answer: "What is Orthanc?", "What problem does it solve?", "How is the project organized?", and "How do I get started?"

**Acceptance Scenarios**:

1. **Given** a new visitor with no prior context, **When** they read the README, **Then** they understand that Orthanc is a distributed orchestrator for AI agents that enables users to build "virtual companies" of collaborating agents.
2. **Given** a potential contributor, **When** they read the README, **Then** they find a clear description of the project structure, key directories, and pointers to architecture documentation.
3. **Given** a developer evaluating the project, **When** they read the README, **Then** they find the current project status (design phase, no implementation yet), active technology decisions, and links to ADRs.

---

### User Story 2 - Understand Licensing Terms (Priority: P1)

A developer, organization, or legal team evaluating Orthanc needs to determine whether the license is compatible with their intended use. A BSD license file at the repository root makes this instantly clear.

**Why this priority**: Licensing is a prerequisite for any external adoption or contribution. Without a license, the code is legally "all rights reserved" by default and cannot be used by others.

**Independent Test**: Can be fully tested by verifying the LICENSE file exists at the repository root, contains a valid BSD license text, and includes the correct copyright holder and year.

**Acceptance Scenarios**:

1. **Given** a developer evaluating the project, **When** they look for a LICENSE file in the repository root, **Then** they find a BSD license with the correct copyright year and holder.
2. **Given** a legal review process, **When** they parse the LICENSE file, **Then** it conforms to the standard BSD 3-Clause license text recognized by OSI.

---

### User Story 3 - Understand the Architecture and Philosophy (Priority: P1)

An architect, senior developer, or technical decision-maker wants to understand the underlying design philosophy and architectural structure of Orthanc before diving into ADRs or code. Architecture documentation provides the high-level narrative that ties individual decisions together.

**Why this priority**: The 22 ADRs document individual decisions but lack a cohesive narrative. Architecture documentation bridges the gap between "what we decided" and "why the system looks the way it does," making the project approachable for anyone who wants to understand the big picture.

**Independent Test**: Can be fully tested by reading the architecture documents and verifying they explain the system's decomposition, key design principles, and how components interact, without requiring prior knowledge of the ADRs.

**Acceptance Scenarios**:

1. **Given** a technical reader, **When** they read the architecture overview document, **Then** they understand Orthanc's hybrid architecture (control plane + node agents), the role of each major component, and how they communicate.
2. **Given** a reader familiar with distributed systems, **When** they read the architecture documents, **Then** they find explanations of the agent model, collaboration workflows, and security model.
3. **Given** a reader, **When** they read any architecture document, **Then** they find cross-references to the relevant ADRs for deeper rationale.

---

### User Story 4 - Navigate the Repository Structure (Priority: P2)

A contributor familiar with the project's goals needs to navigate the repository efficiently. The directory layout and naming conventions must be self-explanatory and consistent with the architecture described in the documentation.

**Why this priority**: Clear navigation reduces onboarding friction and prevents contributors from placing files in the wrong location or duplicating existing work.

**Independent Test**: Can be fully tested by verifying the repository structure matches what the README describes and that each major directory has a clear, documented purpose.

**Acceptance Scenarios**:

1. **Given** a contributor reading the README, **When** they look at the repository, **Then** the actual directory structure matches the documented structure.
2. **Given** a contributor looking for architecture docs, **When** they navigate to `docs/architecture/`, **Then** they find well-organized markdown files covering the system's design.

### Edge Cases

- What happens when the project eventually transitions from design phase to implementation? The README and architecture docs must be written in a way that remains accurate during the transition, clearly separating "designed" from "implemented" status.
- What if a reader only has time to read one document? The README must be self-contained enough to convey the essential project identity, with architecture documents providing depth rather than prerequisite context.
- How do architecture docs stay in sync with ADRs as new decisions are made? Each architecture document must reference specific ADRs so that updates to ADRs can be traced to documents that may need revision.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The repository MUST contain a `README.md` at the root that describes the project's purpose, vision, current status, directory structure, links to architecture documentation, and links to ADRs.
- **FR-002**: The repository MUST contain a `LICENSE` file at the root containing a valid BSD 3-Clause license with the correct copyright holder and year (2026).
- **FR-003**: The repository MUST contain a `docs/architecture/` directory with markdown files explaining the system's architecture and design philosophy.
- **FR-004**: The architecture documentation MUST include an overview document explaining the hybrid architecture (Scala/JVM control plane + Rust node agents), the major components, and how they interact.
- **FR-005**: The architecture documentation MUST include a document explaining the agent model, role taxonomy, capability tiers, and collaboration workflows.
- **FR-006**: The architecture documentation MUST include a document explaining the project's design philosophy and guiding principles (incremental complexity, contract-first design, security by default, technology agnosticism, distributed resilience, formal verification).
- **FR-007**: All architecture documents MUST cross-reference the relevant ADRs (by number and title) so readers can trace high-level descriptions to their detailed rationale.
- **FR-008**: The README MUST clearly communicate the project's current status (design/specification phase with no implementation code yet) so contributors have accurate expectations.
- **FR-009**: The README MUST include a section describing the repository directory layout with brief explanations for each top-level directory (`docs/`, `proto/`, `specs/`, etc.) and notable subdirectories (`docs/ADR/`, `docs/architecture/`, `docs/verification/`, etc.).
- **FR-010**: Architecture documents MUST be written for a technical audience familiar with distributed systems concepts but not necessarily familiar with the specific technology choices.

### Key Entities

- **README**: The primary entry point for the repository. Describes project identity, status, structure, and onboarding paths.
- **LICENSE**: The legal terms under which the project is distributed. BSD 3-Clause.
- **Architecture Document**: A narrative markdown file in `docs/architecture/` that explains a specific aspect of the system's design, referencing ADRs for detailed rationale.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A new visitor can determine Orthanc's purpose, status, and structure within 5 minutes of reading the README.
- **SC-002**: 100% of architecture documents reference at least one ADR by number and title.
- **SC-003**: The LICENSE file passes automated OSI license detection tools (e.g., GitHub/GitLab license detection correctly identifies BSD 3-Clause).
- **SC-004**: The README accurately describes every top-level directory in the repository (no missing or incorrect entries).
- **SC-005**: A reader can understand the system's high-level architecture (components, communication, agent model) from the architecture documents alone, without needing to read individual ADRs first.

## Security Considerations

This feature introduces no new attack surface. All deliverables are static documentation (Markdown and plain text files) with no executable code, endpoints, or credential handling. Architecture documents describe the security model at the design level (passkey authentication, encrypted transport, secrets management) but MUST NOT expose internal credential formats, API keys, or authentication implementation details beyond what is already public in the ratified ADRs.

## Assumptions

- The copyright holder for the BSD license is the project owner (Noa). The year is 2026.
- The "design philosophy" document draws from the constitution's six core principles (Incremental Complexity, Contract-First Design, Security by Default, Technology Agnosticism, Distributed Resilience, Formal Verification) and presents them in narrative form for external audiences.
- Architecture documents describe the designed system, not implemented code, since the project is currently in the specification phase.
- The existing `docs/ADR/`, `docs/RFC/`, `docs/verification/`, `proto/`, `specs/`, and `.specify/` directories are preserved and referenced, not restructured.
- The `docs/architecture/` directory is new and does not conflict with existing `docs/` subdirectories.
