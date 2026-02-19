# Research: Draining-to-Decommissioned Transition

**Feature**: 038-draining-decommission
**Date**: 2026-02-19

## Decision 1: Drain-Complete Signal Mechanism

**Decision**: Extend the existing `HeartbeatRequest` protobuf with a `bool drain_complete` field (field 9). The node agent sets this to `true` when it has no running tasks for the project and is in a draining state.

**Rationale**: The heartbeat request already carries `node_id`, `project_id`, and `current_state`. Adding a boolean flag is the minimal protocol extension. The control plane already processes heartbeats per-project in `HeartbeatService.processHeartbeat`, so the logic for checking this flag and transitioning to DECOMMISSIONED fits naturally into the existing DRAINING branch.

**Alternatives considered**:
- **New RPC `ReportDrainComplete`**: Rejected — adds a new RPC to a service that already has a heartbeat path. The drain-complete signal is inherently a heartbeat concern (periodic status report).
- **Use `current_state = SHUTTING_DOWN`**: Rejected — `UrukState.SHUTTING_DOWN` is per-Uruk, not per-project. Conflating Uruk state with project drain state creates semantic confusion.
- **Infer from `active_uruks = 0` in `ResourceUsage`**: Rejected — zero active Uruks could be a transient state (between task assignments). An explicit flag is unambiguous.

## Decision 2: Decommission-Confirmed Directive

**Decision**: Add `DIRECTIVE_DECOMMISSION_CONFIRMED = 5` to the `DirectiveType` enum in `uruk_observability.proto`. The control plane returns this directive when a DECOMMISSIONED node sends a heartbeat. The node agent processes it by deleting project credentials and stopping heartbeats.

**Rationale**: The existing directive pattern (control plane returns directives in `HeartbeatResponse`) is well-established. `DIRECTIVE_UNENROLL_PROJECT` already triggers credential removal in the Rust agent. `DIRECTIVE_DECOMMISSION_CONFIRMED` follows the same pattern but signals final cleanup rather than draining.

**Alternatives considered**:
- **Reject heartbeat with gRPC error**: Rejected — the current behavior for DECOMMISSIONED nodes is to return `Left("Node is decommissioned")` which maps to `Status.NOT_FOUND`. This already causes the agent to remove credentials. However, this is a side effect of error handling, not explicit protocol behavior. An explicit directive is cleaner and allows the agent to distinguish "unknown node" from "decommissioned node."
- **Reuse `DIRECTIVE_UNENROLL_PROJECT`**: Rejected — semantic confusion. Unenroll means "start draining"; decommission-confirmed means "drain is done, clean up."

## Decision 3: HeartbeatService Logic for DRAINING → DECOMMISSIONED

**Decision**: Modify the DRAINING branch in `HeartbeatService.processHeartbeat` to check the `drain_complete` field. If `true`, transition to DECOMMISSIONED (using existing `updateStatusWithDecommission`), create an audit entry, and return `DIRECTIVE_DECOMMISSION_CONFIRMED`. If `false`, continue returning `DIRECTIVE_UNENROLL_PROJECT` as today.

**Rationale**: The transition logic stays in the heartbeat processing path, which is already the single entry point for DRAINING state interactions. No new service class or actor is needed.

**Alternatives considered**:
- **Separate `DecommissionService`**: Rejected — premature abstraction. The transition is a single conditional in one method.
- **Actor-based transition**: Rejected — no async coordination needed. The transition is a synchronous DB update within a transaction.

## Decision 4: REST API Filtering for DECOMMISSIONED Nodes

**Decision**: Change the `listEnrolledNodes` REST endpoint to exclude DECOMMISSIONED nodes by default. Pass `statusFilter` to exclude `DECOMMISSIONED` status in the SQL query. The existing `listByProjectId` already supports an optional status filter, but we need a negative filter (exclude one status). Add a `statusExclude` parameter to the repository method.

**Rationale**: The spec requires DECOMMISSIONED nodes to be hidden from the UI by default (FR-004). The simplest approach is to filter at the query level. The frontend calls `GET /api/v1/projects/{id}/nodes` without parameters.

**Alternatives considered**:
- **Filter in frontend JS**: Rejected — all nodes still transferred over the wire, wastes bandwidth, and the filtering logic should be authoritative on the server.
- **Add query parameter `?exclude_status=DECOMMISSIONED`**: Possible future enhancement, but for now the spec says "by default" — so the default behavior of the endpoint changes.

## Decision 5: Rust Agent Drain-Complete Signaling

**Decision**: In the Rust agent's heartbeat loop, when the agent receives `DIRECTIVE_UNENROLL_PROJECT` and has no running tasks (currently always true since task execution isn't implemented yet), set `drain_complete = true` on the next heartbeat. When the agent receives `DIRECTIVE_DECOMMISSION_CONFIRMED`, delete credentials and break the loop.

**Rationale**: The agent already processes directives in `process_directives()` and already removes credentials on `DIRECTIVE_UNENROLL_PROJECT`. The change is to split this into two phases: (1) on UNENROLL_PROJECT, set a flag to report drain_complete on next heartbeat instead of immediately breaking, (2) on DECOMMISSION_CONFIRMED, delete credentials and break.

**Alternatives considered**:
- **Keep current behavior (immediate credential removal on UNENROLL_PROJECT)**: Rejected — breaks the new protocol where the control plane needs the drain-complete heartbeat to transition to DECOMMISSIONED.
- **Introduce async task tracking**: Deferred — task execution isn't implemented yet. For now, the agent reports drain_complete immediately since it has no running tasks.

## Decision 6: Verification Impact (Constitution VI)

**Decision**: De minimis exception applies. This feature does not alter protocol state transitions in a way that requires TLA+ verification.

**Rationale**: The DRAINING → DECOMMISSIONED transition is a one-way, terminal state transition triggered by an explicit signal (drain_complete flag). There is no concurrent contention, no split-brain risk, and no recovery path from DECOMMISSIONED. The transition is idempotent (multiple drain_complete heartbeats result in the same DECOMMISSIONED state). The existing staleness sweep handles the edge case of permanently offline DRAINING nodes (marks them STALE). No new distributed coordination protocol is introduced.
