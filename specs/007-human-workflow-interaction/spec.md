# Feature Specification: Human-Workflow Interaction

**Feature Branch**: `007-human-workflow-interaction`
**Created**: 2026-02-11
**Status**: Draft
**Input**: User description: "Although the workflow tends to an automatisation, the system maybe need to prompt user about precision or verify authorization on some restricted operations. I'd like to write ADRs about human / workflow interactions."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Agent Requests Human Authorization for Restricted Operation (Priority: P1)

An agent (Architect or Merge Master) reaches a point in a workflow where a restricted operation requires human approval before proceeding. The agent constructs a structured approval request describing the operation, its context, and its impact. The request is routed to the appropriate human via the text channel. The human reviews the request and responds with approval or rejection. The agent receives the decision and either proceeds or aborts, logging the decision as part of the task's working memory.

**Why this priority**: Authorization gates are the most critical human-in-the-loop pattern. Without them, agents could perform irreversible or high-impact actions without oversight, violating the Security by Default constitutional principle.

**Independent Test**: Can be fully tested by simulating an agent that reaches a restricted operation (e.g., merge to a protected branch), sends an approval request, and verifies that the workflow blocks until a human responds, then resumes correctly based on the decision.

**Acceptance Scenarios**:

1. **Given** an Architect agent encounters a restricted operation during task execution, **When** the agent sends an authorization request to the designated human, **Then** the task pauses and waits for a human decision without consuming additional resources.
2. **Given** a pending authorization request, **When** the human approves, **Then** the agent resumes the workflow from the exact checkpoint where it paused and the approval is recorded in the task's audit trail.
3. **Given** a pending authorization request, **When** the human rejects, **Then** the agent aborts the restricted operation, logs the rejection reason, and continues with an alternative path or escalates.

---

### User Story 2 - Agent Requests Human Clarification on Ambiguous Input (Priority: P2)

During task execution, an agent (typically an Architect processing a feature request, or a Developer encountering an ambiguous requirement) determines that it lacks sufficient information to proceed confidently. The agent constructs a structured clarification request with specific questions and suggested options. The human provides answers, which the agent incorporates into its working memory and uses to continue the task.

**Why this priority**: Clarification requests prevent agents from making incorrect assumptions that would lead to rework. This directly improves output quality and reduces wasted computation.

**Independent Test**: Can be fully tested by simulating an Architect agent receiving an underspecified feature request, generating clarification questions, receiving answers, and verifying the answers are incorporated into the task context before proceeding.

**Acceptance Scenarios**:

1. **Given** an agent encounters ambiguity during task execution, **When** the agent sends a clarification request with structured questions and suggested options, **Then** the request is delivered to the human with enough context for them to make an informed decision.
2. **Given** a pending clarification request, **When** the human responds with answers, **Then** the agent incorporates the answers into its working memory and resumes execution using the clarified information.
3. **Given** a pending clarification request with multiple questions, **When** the human answers only some questions, **Then** the agent proceeds with the answered questions and uses reasonable defaults for unanswered ones, noting the assumptions made.

---

### User Story 3 - Human Reviews Agent Output Before Commit (Priority: P3)

Before an agent commits a significant deliverable (an architectural decision, a specification, or a critical code change), the system presents the output to a human for review. The human can approve the output as-is, request modifications with specific feedback, or reject it entirely. This creates a quality gate that ensures important artifacts meet human standards before becoming part of the project record.

**Why this priority**: Review gates improve output quality for high-stakes deliverables. While less urgent than authorization (P1) and clarification (P2), they provide the quality assurance layer that builds trust in the system over time.

**Independent Test**: Can be fully tested by simulating an Architect agent producing a draft ADR, presenting it for human review, receiving feedback, and verifying the agent incorporates the feedback before committing.

**Acceptance Scenarios**:

1. **Given** an agent produces a deliverable marked for human review, **When** the review request is sent, **Then** the human receives the full deliverable content along with a summary of what changed and why.
2. **Given** a pending review, **When** the human approves, **Then** the agent proceeds to commit the deliverable and records the approval in the audit trail.
3. **Given** a pending review, **When** the human requests modifications with specific feedback, **Then** the agent incorporates the feedback, produces an updated deliverable, and resubmits for review.

---

### User Story 4 - Human Monitors and Intervenes in Running Workflow (Priority: P4)

A human observes a running workflow via the control plane and notices that a task is heading in the wrong direction (e.g., the agent is making incorrect design choices or consuming excessive resources). The human sends an intervention signal that pauses the task and provides corrective guidance. The agent acknowledges the intervention, incorporates the guidance, and resumes.

**Why this priority**: Intervention is a safety net for when automated workflows go off track. It is lower priority because well-designed authorization and clarification gates (P1, P2) should catch most issues proactively.

**Independent Test**: Can be fully tested by simulating a running task, sending an intervention signal, and verifying the task pauses, receives the corrective guidance, and resumes with the updated direction.

**Acceptance Scenarios**:

1. **Given** a running workflow, **When** a human sends an intervention signal with corrective guidance, **Then** the task pauses at its next checkpoint and the agent receives the guidance.
2. **Given** a paused task with intervention guidance, **When** the agent acknowledges and incorporates the guidance, **Then** the task resumes from the checkpoint with the corrective context added to working memory.

---

### Edge Cases

- What happens when a human does not respond to an authorization request within the configured timeout period? The system must handle stale requests gracefully, either escalating to an alternate approver or placing the task in a suspended state.
- What happens when the designated human approver is unavailable? The system must support fallback routing to alternate approvers or escalation chains.
- What happens when a human approves a request but the task's fencing token has been invalidated (e.g., the task was reassigned to another node)? The approval must be validated against the current fencing token before the agent proceeds.
- How does the system handle conflicting human decisions (e.g., two humans respond to the same approval request)? Only the first valid response must be accepted; subsequent responses must be rejected with a notification.
- What happens when an agent sends a clarification request but the human's answer contradicts the project's constitution or existing ADRs? The agent must flag the contradiction and request resolution.
- What happens when network partition occurs between the control plane and the human's interface while an approval is pending? The system must preserve the pending state and deliver the request once connectivity is restored.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST support structured approval requests that include: the requesting agent's role, the operation requiring approval, the context and impact description, and a unique correlation identifier.
- **FR-002**: The system MUST route approval requests to the appropriate human based on the operation type and the project's authorization policy.
- **FR-003**: The system MUST pause the requesting task's execution at a checkpoint while awaiting a human decision, without consuming compute resources for the paused task.
- **FR-004**: The system MUST support three categories of human interaction: authorization (approve/reject), clarification (question/answer), and review (approve/modify/reject).
- **FR-005**: The system MUST record every human decision in the task's audit trail, including the decision, the human's identity, the timestamp, and the context provided.
- **FR-006**: The system MUST support configurable timeout policies for pending human interactions, with actions including escalation, suspension, or automatic fallback.
- **FR-007**: The system MUST validate that a human decision is still applicable (fencing token check) before allowing the agent to resume execution.
- **FR-008**: The system MUST support structured clarification requests that include specific questions, suggested options with implications, and the context needed for the human to make an informed decision.
- **FR-009**: The system MUST incorporate human responses into the agent's working memory so that the clarification or decision becomes part of the task's persistent context.
- **FR-010**: The system MUST support escalation chains so that if the primary approver is unavailable, the request is routed to alternate approvers according to a configurable policy.
- **FR-011**: The system MUST prevent duplicate responses to the same interaction request, accepting only the first valid response.
- **FR-012**: The system MUST allow humans to intervene in running workflows by sending corrective guidance that pauses the task at its next checkpoint.
- **FR-013**: The system MUST define which operations are restricted and require authorization, configurable per project through an authorization policy.
- **FR-014**: The system MUST track Interaction Request lifecycle state transitions (Pending → Acknowledged → Resolved/Escalated → Expired), recording each transition with a timestamp in the audit trail.

### Key Entities

- **Interaction Request**: A structured message from an agent to a human, containing the interaction type (authorization, clarification, review), the context, the available response options, and a correlation identifier linking it to a specific task and checkpoint. Follows a defined lifecycle: **Pending** (created, awaiting human attention) → **Acknowledged** (human has seen the request but not yet decided) → **Resolved** (human provided a decision: approved, rejected, or answered) or **Escalated** (timeout or explicit escalation to next approver in chain, returns to Pending for new approver) → **Resolved** or **Expired** (all approvers in escalation chain exhausted without resolution).
- **Interaction Response**: A human's decision or answer in response to an interaction request, containing the chosen option, optional free-text feedback, the responder's identity, and a timestamp.
- **Authorization Policy**: A per-project configuration that defines which operations require human authorization, which roles can request authorization, and which humans or groups are designated approvers.
- **Escalation Chain**: An ordered list of approvers for a given operation type, with timeout thresholds that trigger progression to the next approver in the chain.
- **Interaction Audit Entry**: An immutable record of a human-workflow interaction, capturing the full request-response lifecycle for traceability and compliance.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: All restricted operations are blocked until human authorization is received, with zero unauthorized executions of restricted operations.
- **SC-002**: Agents requesting clarification receive a human response and resume execution without loss of task context or working memory.
- **SC-003**: 100% of human-workflow interactions are recorded in the audit trail with complete request-response lifecycle data.
- **SC-004**: Pending interaction requests that exceed the configured timeout are escalated or suspended within the defined time threshold.
- **SC-005**: Agents resume from the correct checkpoint after receiving a human decision, with no duplicate or out-of-order execution of task steps.
- **SC-006**: The system handles approver unavailability by routing to alternate approvers, with no interaction requests left permanently unresolved.
- **SC-007**: Human review gates catch and enable correction of deliverable issues before they are committed to the project record.

## Clarifications

### Session 2026-02-11

- Q: What lifecycle states should an Interaction Request follow? → A: Full lifecycle: Pending → Acknowledged → Resolved (approved/rejected/answered) or Escalated → Resolved or Expired.

## Assumptions

- The existing dual-channel communication system (text + git) provides the transport layer for human-workflow interactions. This feature defines the interaction protocols on top of existing channels.
- The existing checkpoint and working memory mechanisms (ADR-0014, ADR-0019) support pausing and resuming tasks around human decision points.
- Fencing tokens (ADR-0014) are already enforced for task execution, and this feature extends their validation to cover human decision application.
- The human interacts with the system through an interface provided by the control plane (details of the UI are out of scope for this feature).
- Authorization policies are configured per project by a project administrator (the policy management interface is out of scope for this feature).
- The system already has identity and authentication for human users through the control plane.
