# Feature Specification: Project Resource Quota Enforcement

**Feature Branch**: `048-project-resource-quota`
**Created**: 2026-02-21
**Status**: Draft
**Input**: User description: "Node agents are shared between projects with budget. Enforce RAM, CPU and Disk storage quotas at the project level to prevent resource starvation by sibling projects. RFC to breakdown the problem and find the best suitable enforcement approach."

## Clarifications

### Session 2026-02-21

- Q: Does this RFC cover enrollment-time budget caps only, or also runtime resource isolation on shared nodes? → A: Runtime resource isolation only (cgroups on node agents). Enrollment-time project budgets are out of scope and may be addressed in a future RFC.
- Q: Should projects be able to borrow idle resources from other projects' unused allocations? → A: Yes — soft limits with borrowing. Projects can use idle resources, but are throttled back when the owning project needs them.
- Q: Is the deliverable an ADR/RFC document only, or should this feature also include implementation code? → A: ADR/RFC document only. Evaluate approaches and recommend a design. Implementation will follow in a separate feature.

## Context

Node agents are shared between projects. Each enrollment reserves a slice of the node's physical resources (CPU, RAM, disk) — defined at enrollment time via the resource envelope (feature 039). However, there is currently **no runtime enforcement** of these reservations. A misbehaving or resource-hungry task from Project A can consume all available CPU/RAM on the node, starving sibling Project B's tasks even though Project B has a valid reservation.

This RFC explores how the **node agent** (Rust) can enforce resource isolation at runtime using OS-level mechanisms (cgroup v2 on Linux), ensuring each project's tasks are confined to their reserved resource envelope.

**Deliverable**: An ADR document evaluating enforcement approaches and recommending a design. No implementation code — implementation will follow in a separate feature once the approach is validated.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Runtime CPU Isolation Between Projects (Priority: P1)

As a **project owner** with tasks running on a shared node, I want my project's reserved CPU to be guaranteed and isolated so that another project's CPU-intensive workload cannot slow down my tasks.

**Why this priority**: CPU starvation is the most immediately visible and disruptive form of resource contention on shared nodes.

**Independent Test**: Can be tested by enrolling two projects on the same node, running CPU-intensive tasks for both, and verifying that each project's tasks are limited to their reserved CPU cores.

**Acceptance Scenarios**:

1. **Given** a node with 8 cores, Project A reserving 4 cores and Project B reserving 4 cores, **When** Project A launches a CPU-bound workload that tries to use all 8 cores, **Then** Project A's processes are limited to 4 cores and Project B's tasks continue to receive their full 4-core allocation.
2. **Given** a node with 8 cores and Project A reserving 2 cores, **When** Project A is the only active project and Project B is idle, **Then** Project A's processes may burst beyond 2 cores using idle resources.
3. **Given** a node with 8 cores, Project A reserving 2 cores and currently bursting to 6 cores using idle resources, **When** Project B starts CPU-intensive tasks, **Then** Project A is throttled back to its guaranteed 2 cores and Project B receives its full allocation.
4. **Given** a node where no projects are currently enrolled, **When** no cgroup enforcement is configured, **Then** the node agent itself runs without resource restrictions (baseline behavior).

---

### User Story 2 - Runtime Memory Isolation Between Projects (Priority: P1)

As a **project owner**, I want my project's reserved RAM to be enforced so that another project's memory-hungry process cannot cause my tasks to be OOM-killed or swapped out.

**Why this priority**: Memory starvation leads to OOM kills or severe swap thrashing — both catastrophic for running agent tasks.

**Independent Test**: Can be tested by enrolling two projects on the same node, running a memory-intensive task for one, and verifying that the other project's tasks are unaffected.

**Acceptance Scenarios**:

1. **Given** a node with 16 GB RAM, Project A reserving 8 GB and Project B reserving 8 GB, **When** Project A launches a process that tries to allocate 12 GB, **Then** Project A's process is throttled at 8 GB (memory reclaim pressure) and if it persists beyond a hard ceiling, the process is killed. Project B's tasks are unaffected.
2. **Given** a project with 4 GB reserved RAM and another project idle, **When** the active project's task allocates 6 GB, **Then** the system allows the burst but applies memory pressure (reclaim/throttle) to reclaim excess when the idle project becomes active.
3. **Given** a project whose task exceeds its memory hard limit (reservation + burst margin), **When** the kernel cannot reclaim enough memory, **Then** the system OOM-kills the offending process and reports the event to the node agent.

---

### User Story 3 - Runtime Disk I/O Isolation Between Projects (Priority: P2)

As a **project owner**, I want disk I/O from other projects to not bottleneck my project's tasks so that heavy disk operations (e.g., large git clones, log writes) from a sibling project don't cause my tasks to stall.

**Why this priority**: Disk I/O contention is less immediately critical than CPU/RAM but still causes significant performance degradation on shared nodes, especially during git operations.

**Independent Test**: Can be tested by enrolling two projects, running a disk-intensive operation for one, and measuring whether the other project's I/O throughput remains within acceptable bounds.

**Acceptance Scenarios**:

1. **Given** a node shared between two projects, **When** Project A performs a large git clone, **Then** Project B's disk I/O is not degraded below its reserved bandwidth.
2. **Given** a project with a disk I/O limit configured, **When** a task exceeds the I/O bandwidth limit, **Then** the task's I/O operations are throttled (not killed).

---

### User Story 4 - Disk Storage Quota Per Project (Priority: P2)

As a **project owner**, I want each project's disk storage consumption to be bounded so that one project cannot fill the entire disk and prevent other projects from operating.

**Why this priority**: Disk space exhaustion affects all processes on the node, not just the offending project. Important for shared nodes.

**Independent Test**: Can be tested by configuring a storage quota for a project, writing data up to the limit, and verifying that further writes fail gracefully.

**Acceptance Scenarios**:

1. **Given** a project with a 10 GB disk storage quota, **When** the project's tasks have written 10 GB of data, **Then** further write attempts fail with "disk quota exceeded" and tasks from other projects can still write to disk.
2. **Given** a project whose tasks generate temporary files, **When** the project's storage quota is reached, **Then** the node agent reports the quota exhaustion event for visibility.

---

### Edge Cases

- What happens if the node's OS does not support cgroup v2? (e.g., older Linux kernels, or non-Linux platforms like Windows/macOS where cgroups don't exist)
- What happens if the cgroup controller delegation is not configured on the host? (The node agent needs `cpu`, `memory`, `io` controllers delegated to its user session.)
- How does the system handle a process that forks many children? (All child processes must inherit the parent's cgroup.)
- What happens when a project's reserved resources are changed (e.g., node unenrolled and re-enrolled with different resource envelope)? Must running tasks be migrated to a new cgroup?
- How are the node agent's own resources (outside any project) accounted for? The agent process itself needs CPU/RAM to operate.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Node agent MUST create an isolated resource group per enrolled project, limiting CPU, RAM, and disk I/O using the resource values from the enrollment's reserved resource envelope (CPU cores, RAM MB, disk storage MB).
- **FR-002**: Node agent MUST place all processes spawned for a project (agent tasks, subprocesses, child forks) within that project's resource group. All child processes MUST inherit the resource restrictions of the parent project group.
- **FR-003**: When a project's process exceeds its memory limit, the system MUST terminate the offending process and report the event to the node agent.
- **FR-004**: When a project's process exceeds its guaranteed CPU allocation and other projects need their reserved CPU, the system MUST throttle the exceeding project back to its guaranteed allocation.
- **FR-005**: When a project's process exceeds its disk I/O limit, the system MUST throttle I/O operations (not terminate the process).
- **FR-006**: Node agent MUST reserve a portion of node resources for its own operation (not allocatable to projects) to prevent the agent itself from being starved.
- **FR-007**: Node agent MUST gracefully degrade on platforms or configurations where runtime resource isolation is unavailable, logging a warning but continuing to operate without enforcement.
- **FR-008**: Node agent MUST clean up resource groups when a project is unenrolled or the node agent shuts down.
- **FR-009**: Node agent MUST log resource limit violations (OOM kills, CPU throttling, I/O throttling) with the project identifier for observability.
- **FR-010**: Node agent MUST allow projects to burst beyond their reserved allocation when other projects' resources are idle, with guaranteed fallback to the reserved allocation under contention.
- **FR-011**: Each resource dimension MUST have both a guaranteed minimum (the reservation) and a mechanism to reclaim burst usage when the owning project needs its resources back.

### Key Entities

- **Project Resource Group**: An OS-level resource isolation boundary (e.g., cgroup) created per enrolled project on a node. Configured with the project's reserved CPU, RAM, and disk I/O limits. Contains all processes spawned for that project.
- **Resource Envelope**: The CPU, RAM, and disk values reserved at enrollment time (feature 039). Used as input to configure the project's resource group.
- **Node Agent Reserve**: A portion of node resources set aside for the node agent process itself, not allocatable to any project.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: On a shared node with two enrolled projects, a CPU-bound workload from one project does not reduce the other project's available CPU below its reserved allocation.
- **SC-002**: On a shared node, a memory-hungry process from one project is terminated before it can impact the other project's memory availability.
- **SC-003**: 100% of processes spawned for a project (including child forks) are placed within that project's resource group.
- **SC-004**: Resource limit violation events (OOM, throttling) are logged within 5 seconds with the correct project identifier.
- **SC-005**: On platforms without resource isolation support, the node agent operates normally with a logged warning (no crash, no enrollment failure).
- **SC-006**: Resource groups are fully cleaned up within 30 seconds of project unenrollment or agent shutdown.

## Security Considerations

- **No new attack surface**: This feature introduces OS-level resource isolation (cgroups) on the node agent. No new network endpoints, credentials, or secrets are introduced.
- **Cross-project isolation**: cgroup enforcement prevents one project's processes from consuming resources reserved for another project, which is itself a security property (resource-based denial-of-service prevention).
- **Rootless operation**: The node agent operates as a non-root user. The one-time controller delegation setup requires root, but runtime enforcement does not.
- **No secrets in logs**: Resource violation logs (OOM kills, throttling events) include project identifiers but MUST NOT include process memory contents, command-line arguments, or environment variables that may contain secrets.

## Assumptions

- The primary target platform is Linux with cgroup v2 support (kernel 5.2+). Other platforms (Windows, macOS) will operate in degraded mode without runtime enforcement.
- The node agent runs as a non-root user with a systemd user session that has cgroup controller delegation (`cpu`, `memory`, `io`, `pids`).
- Resource allocations use a soft-limit model with borrowing: each project is guaranteed its reserved resources but may burst beyond them when other projects' allocations are idle. Under contention, projects are throttled back to their guaranteed reservation.
- The existing enrollment resource envelope (feature 039) provides the resource values used for cgroup configuration. No new resource negotiation protocol is needed.
- Disk storage quotas (as opposed to I/O bandwidth) may require mechanisms beyond cgroups (e.g., filesystem quotas, overlay mounts). The RFC will evaluate approaches.
- The node agent's own resource footprint is small relative to total node capacity (assumed <5% of CPU and <512 MB RAM).
