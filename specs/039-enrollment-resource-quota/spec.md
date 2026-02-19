# Feature Specification: Enrollment Resource Quota

**Feature Branch**: `039-enrollment-resource-quota`
**Created**: 2026-02-19
**Status**: Draft
**Input**: User description: "So far the enrollment is quota-less, we don't and can't define the amount of resources reserved for the project on node enrolled by the Enrollment Token. I'd like to add these parameters encoded in the Enrollment Token. This way the node will be able to know whether it is able to furnish the required amount of disk, CPU and RAM. The CPU can be partial value like 2.5 or 0.75 and so on. The control plane has to register for the node the amount of resource reserved for a project on each node. If the node is exhausted of one kind of resource (disk, RAM, CPU) a clear message must be provided to user to detect the fault and maybe add more resources."

## User Scenarios & Testing

### User Story 1 - Fractional CPU in Resource Quotas (Priority: P1)

As a project administrator creating an enrollment token, I want to specify fractional CPU cores (e.g., 0.75, 2.5) so that I can fine-tune the resources reserved for my project on a node.

Today, the enrollment token carries CPU, RAM, and disk I/O requirements but CPU is limited to whole integers. Many orchestration scenarios need sub-core allocations (e.g., 0.5 cores for a lightweight agent). This story widens the CPU field to accept fractional values across the entire enrollment pipeline: token creation, node enrollment validation, registration storage, and display.

**Why this priority**: Without fractional CPU support, the resource quota system cannot express common allocation patterns. This is the foundational change that every other story depends on.

**Independent Test**: Create an enrollment token with `cpu_cores = 0.75`, enroll a node declaring sufficient capacity, and verify the registration records `reserved_cpu_cores = 0.75`.

**Acceptance Scenarios**:

1. **Given** a project exists, **When** an admin creates an enrollment token with `cpu_cores = 2.5, ram_mb = 4096, disk_io_mbps = 100`, **Then** the token is persisted with `requested_cpu_cores = 2.5`.
2. **Given** a token with `cpu_cores = 0.75`, **When** a node with `total_cpu_cores = 4` enrolls, **Then** enrollment succeeds and the registration stores `reserved_cpu_cores = 0.75`.
3. **Given** a token with `cpu_cores = 2.5`, **When** a node with `total_cpu_cores = 2` enrolls, **Then** enrollment is rejected with a message indicating insufficient CPU capacity.
4. **Given** existing enrollment tokens and registrations with integer CPU values, **When** the system is upgraded, **Then** all existing data is preserved (integer values remain valid as floating-point).

---

### User Story 2 - Node Resource Exhaustion Detection (Priority: P2)

As a project administrator, when I try to enroll a node that has already committed most of its resources to other projects, I want a clear error message telling me exactly which resource is exhausted and by how much, so I can decide whether to add more hardware or choose a different node.

Currently, the enrollment validation only checks if the node's total capacity meets the token's requirements. It does not account for resources already reserved by other enrollments on the same node. A node with 8 CPU cores that already has 7.5 cores reserved should reject a new enrollment requesting 1 core.

The control plane provides the aggregated sum of existing reservations on the node as part of the enrollment response. The node agent — which knows its own physical resources — compares (existing reservations + new request) against its capacity and decides to accept or reject. When the node rejects, it returns a clear error message identifying the exhausted resource(s).

**Why this priority**: This is the core quota enforcement feature. Without it, a node can be over-committed, leading to resource contention and degraded agent performance.

**Independent Test**: Enroll two projects on the same node, where the second enrollment would exceed the node's remaining capacity, and verify a clear rejection message is returned to the user.

**Acceptance Scenarios**:

1. **Given** a node with 8 physical CPU cores and an existing enrollment reserving 7 cores, **When** a new enrollment requests 2 CPU cores, **Then** the node rejects enrollment with a message: "Insufficient CPU: 1.0 cores available, 2.0 requested".
2. **Given** a node with 16384 MB physical RAM and existing enrollments totaling 15000 MB, **When** a new enrollment requests 2048 MB, **Then** the node rejects with a message: "Insufficient RAM: 1384 MB available, 2048 requested".
3. **Given** a node with 500 Mbps disk I/O and no existing reservations, **When** a new enrollment requests 100 Mbps, **Then** enrollment succeeds (400 Mbps remaining).
4. **Given** a node where CPU is exhausted but RAM and disk are available, **When** enrollment fails, **Then** the error message identifies only CPU as the bottleneck (not all three resources).
5. **Given** a node where multiple resources are exhausted, **When** enrollment fails, **Then** the error message lists all exhausted resources.
6. **Given** the control plane has aggregated reservation data for a node, **When** the node enrolls in a new project, **Then** the enrollment response includes the total existing reservations so the node can make its capacity decision.

---

### User Story 3 - Per-Node Resource Reservation Visibility (Priority: P3)

As a project administrator, I want to see the total resources reserved on each node and the remaining available capacity, so I can make informed decisions about where to enroll new agents.

The node listing in the UI currently shows each node's reserved resources for a single project. Administrators need an aggregated view: total capacity, total reserved (across all projects), and remaining available.

**Why this priority**: This is a usability enhancement. The quota enforcement (US2) already prevents over-commitment; this story adds visibility so administrators can proactively plan capacity rather than discovering exhaustion at enrollment time.

**Independent Test**: Enroll the same node in two projects with different resource allocations, then query the node listing and verify the aggregated reservation totals are correct.

**Acceptance Scenarios**:

1. **Given** a node enrolled in two projects (project A reserving 2.5 CPU / 4096 MB RAM, project B reserving 1.5 CPU / 2048 MB RAM), **When** the node listing is queried, **Then** the response includes total reserved: 4.0 CPU / 6144 MB RAM.
2. **Given** a node with 4.0 CPU cores reserved across two projects, **When** the node listing is queried, **Then** the response shows `node_total_reserved.cpu_cores = 4.0`.
3. **Given** a freshly enrolled node with no other projects, **When** the node listing is queried, **Then** `node_total_reserved` equals the single enrollment's reservation.

---

### Edge Cases

- What happens when a node is decommissioned from one project — are its reserved resources released back to the available pool? **Yes**: only ACTIVE, STALE, and DRAINING registrations count toward reserved resources.
- How does the system handle a node that re-enrolls after decommission — does it start with a clean resource slate? **Yes**: the new enrollment creates a fresh registration; the old DECOMMISSIONED one is excluded from resource accounting.
- What happens if two enrollments on the same node are processed concurrently — is there a race condition on resource accounting? **Mitigated**: the resource check and registration insert run within the same database transaction (READ COMMITTED). Concurrent enrollments may both see the same totals and both succeed — the node agent is the final authority and rejects over-commitment locally.
- What happens when a STALE or DRAINING node receives an enrollment attempt — should it be rejected regardless of available resources? **No**: enrollment targets a physical node (identified by hostname), not a specific registration. A node can be DRAINING for one project while accepting a new enrollment for another project.
- What if a node reports total capacity of zero for a resource (e.g., diskless node) and the token requests zero for that resource — should enrollment succeed? **Yes**: zero requested means no reservation needed; zero available with zero requested is not a conflict.

## Requirements

### Functional Requirements

- **FR-001**: System MUST accept fractional CPU core values (e.g., 0.5, 0.75, 2.5) in enrollment token creation and node enrollment.
- **FR-002**: System MUST store CPU core values with at least two decimal places of precision.
- **FR-003**: Control plane MUST, during enrollment, compute and provide the sum of all existing reservations (ACTIVE, STALE, DRAINING statuses) on the target node (identified by `node_hostname`) to the node agent as part of the enrollment flow.
- **FR-004**: Node agent MUST reject enrollment when any single resource (CPU, RAM, or disk I/O) would exceed its physical capacity (existing reservations + new request > physical capacity), and return a clear error message identifying each exhausted resource with the available and requested amounts.
- **FR-005**: System MUST NOT count DECOMMISSIONED enrollments toward a node's reserved resources.
- **FR-006**: Control plane MUST compute the reservation sum and create the enrollment registration within the same database transaction. Concurrent enrollments on the same node are a soft race (PostgreSQL READ COMMITTED isolation); the node agent is the final authority on capacity and rejects over-commitment.
- **FR-007**: System MUST expose per-node aggregated reserved resource data (total reserved across all projects on the same hostname) in the node listing response. Total physical capacity and available resources are known only to the node agent and are not exposed by the control plane.
- **FR-008**: System MUST preserve backward compatibility — existing integer CPU values must continue to work after the migration to fractional values.

### Key Entities

- **Enrollment Token**: Carries the resource requirements (CPU cores as fractional, RAM in MB, disk I/O in Mbps) that a node must satisfy and reserve upon enrollment.
- **Node Registration**: Records the resources reserved for a specific project on a specific node. Multiple registrations can exist on the same physical node (one per project).
- **Node Capacity**: The physical resources of a node (CPU, RAM, disk I/O), known only to the node agent. Not stored by the control plane.
- **Aggregated Reservations**: Computed by the control plane: sum of all non-decommissioned reservations on a node. Provided to the node agent during enrollment and exposed in the node listing for visibility.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Administrators can create enrollment tokens with fractional CPU values (e.g., 0.25 increments) and the values are correctly persisted and enforced.
- **SC-002**: When a node lacks sufficient resources for a new enrollment, the user receives an error message within 2 seconds that names the specific exhausted resource(s) and shows available vs. requested amounts.
- **SC-003**: For a node enrolled in 3+ projects, the aggregated reservation totals in the node listing equal the arithmetic sum of individual project reservations, and no resource is over-committed beyond 100% of declared capacity.
- **SC-004**: Existing enrollments with integer CPU values continue to function without data loss after the upgrade.

## Security Considerations

- No new unauthenticated endpoints are introduced. All resource data is scoped to project membership (existing RBAC).
- Resource exhaustion error messages expose only aggregate totals for the physical node (hostname-level), not per-project breakdowns. An attacker with enrollment access to one project cannot determine other projects' individual allocations.
- The node agent is the final authority on capacity. A compromised control plane sending falsified `existing_reservations` data cannot force a node to over-commit — the node validates against its own physical capacity.

## Clarifications

### Session 2026-02-19

- Q: How should the system identify that two registrations belong to the same physical machine for resource aggregation? → A: Match by `node_hostname`. Research (R1) found that the certificate CN encodes a per-registration UUID (not a shared physical identity), so hostname is the only stable cross-project identifier for a physical machine.
- Q: Who decides whether a node has sufficient capacity — the control plane or the node agent? → A: The node agent decides. The node knows its own physical resources. The control plane provides the sum of existing reservations across all projects on that node, and the node compares (existing reservations + new request) against its physical capacity, accepting or rejecting accordingly.

## Assumptions

- A physical node is identified by its `node_hostname` across enrollments. The hostname is reported by the node agent at enrollment time and is stable for a given machine. When the same node enrolls in multiple projects, each enrollment creates a separate registration with its own resource reservation, but the shared hostname links them for resource aggregation.
- The node agent knows its own physical capacity and is the authority on whether it can accept an enrollment. The control plane provides aggregated reservation data; the node makes the accept/reject decision.
- Disk I/O is measured in Mbps (megabits per second), consistent with the existing schema.
- Zero-value resource requests (e.g., `cpu_cores = 0`) are valid and mean "no reservation for this resource type".
- The node agent already reports its total capacity during enrollment (via `NodeCapacityDeclaration` in the proto). The node agent will need changes to perform the capacity check and return rejection messages.

## Out of Scope

- Dynamic resource reporting (node agents updating their capacity over time via heartbeat).
- Resource over-commitment policies (allowing intentional over-subscription with a configurable ratio).
- Per-tenant or per-organization resource quotas (this feature is per-node only).
- Historical resource usage tracking or trends.
