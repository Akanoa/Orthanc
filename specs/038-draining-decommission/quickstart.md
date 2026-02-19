# Quickstart: Draining-to-Decommissioned Transition

**Feature**: 038-draining-decommission
**Date**: 2026-02-19

## Scenario 1: Happy Path — Drain Complete

**Precondition**: A node is enrolled and ACTIVE for a project. The owner unenrolls it (feature 037), setting it to DRAINING.

1. **Node agent sends heartbeat** with `drain_complete = true` (no running tasks).
2. **Control plane** receives heartbeat, checks status is DRAINING, sees `drain_complete = true`.
3. **Control plane** transitions node to DECOMMISSIONED:
   - Updates `status = 'DECOMMISSIONED'`, `decommissioned_at = NOW()`
   - Inserts audit entry (`NODE_DECOMMISSIONED`)
4. **Control plane** returns `HeartbeatResponse` with `DIRECTIVE_DECOMMISSION_CONFIRMED`.
5. **Node agent** processes directive: deletes project credential directory, stops heartbeat loop.
6. **User** views project nodes: DECOMMISSIONED node is not shown.

**Verification**:
- DB: `SELECT status, decommissioned_at FROM node_registrations WHERE id = ?` → DECOMMISSIONED, non-null timestamp
- Audit: `SELECT * FROM audit_entries WHERE resource_id = ? AND action = 'NODE_DECOMMISSIONED'` → 1 row
- REST: `GET /api/v1/projects/{id}/nodes` → does not include the decommissioned node
- Agent: credential directory for the project no longer exists on disk

## Scenario 2: Still Draining (tasks in progress)

**Precondition**: Node is DRAINING with tasks running.

1. **Node agent sends heartbeat** with `drain_complete = false`.
2. **Control plane** returns `DIRECTIVE_UNENROLL_PROJECT` (same as before feature 038).
3. Node remains DRAINING.
4. Later, tasks finish. Agent sends heartbeat with `drain_complete = true`.
5. Flow continues as Scenario 1, step 2.

## Scenario 3: DECOMMISSIONED node sends another heartbeat

**Precondition**: Node already DECOMMISSIONED.

1. **Node agent** (not yet processed the directive) sends heartbeat.
2. **Control plane** sees status is DECOMMISSIONED.
3. **Control plane** returns `HeartbeatResponse` with `DIRECTIVE_DECOMMISSION_CONFIRMED` (idempotent).
4. **Node agent** processes directive and cleans up.

## Scenario 4: Node goes offline during DRAINING

**Precondition**: Node is DRAINING but stops heartbeating.

1. Staleness sweep (feature 036) marks it STALE after threshold.
2. Node stays DRAINING+STALE until manual intervention or the node comes back online.
3. If node comes back: sends heartbeat, recovers to DRAINING (STALE recovery does not apply to DRAINING — node stays DRAINING), and can then report drain_complete.

**Note**: The staleness sweep only transitions ACTIVE → STALE. DRAINING nodes that stop heartbeating remain DRAINING (they do not transition to STALE based on current implementation). This is acceptable — a permanently offline draining node will not block anything since it simply persists in DRAINING state.

## Testing Strategy

### Unit Tests (Scala)

1. **HeartbeatServiceSpec**: Test DRAINING + drain_complete=true → DECOMMISSIONED transition
2. **HeartbeatServiceSpec**: Test DRAINING + drain_complete=false → stays DRAINING, returns UNENROLL directive
3. **HeartbeatServiceSpec**: Test DECOMMISSIONED node heartbeat → returns DECOMMISSION_CONFIRMED directive
4. **HeartbeatServiceSpec**: Test ACTIVE node with drain_complete=true → ignored (not draining)
5. **EnrollmentServiceSpec**: Test listEnrolledNodes excludes DECOMMISSIONED by default

### Integration Tests (Rust)

6. **heartbeat::tests**: Test process_directives for DIRECTIVE_DECOMMISSION_CONFIRMED
7. **heartbeat::tests**: Test drain_complete flag is set in HeartbeatRequest

### E2E Tests (Playwright)

8. **Node list**: Verify DECOMMISSIONED node is not visible in the project nodes UI
