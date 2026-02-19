# Research: Node Heartbeat Expiry (036)

## R1: Pekko Cluster Singleton for Periodic Sweep

**Decision**: Use Pekko Cluster Singleton (typed API) to ensure exactly one sweep actor runs across all control plane instances.

**Rationale**: The spec requires a periodic background task that must not run concurrently on multiple nodes (FR-008, clarification Q1). Pekko Cluster Singleton is the standard pattern for this in Pekko-based systems. It handles leader election, failover, and lifecycle management automatically.

**Alternatives considered**:
- **`system.scheduler.scheduleAtFixedRate`**: Runs on every node independently. Would cause redundant DB writes and potential race conditions. Rejected.
- **Database advisory lock (`pg_advisory_lock`)**: Node-agnostic; any instance can attempt the sweep but only one acquires the lock. Viable but requires manual lock management, timeout handling, and doesn't integrate with Pekko's actor lifecycle. Rejected as more complex than Cluster Singleton for this use case.
- **External scheduler (cron, Kubernetes CronJob)**: Adds operational dependency. Rejected for a JVM-internal concern.

**Implementation details**:
- Dependency: `"org.apache.pekko" %% "pekko-cluster-typed" % "1.1.3"`
- Single-node dev mode: Use `pekko.cluster.seed-nodes = ["pekko://orthanc-control-plane@127.0.0.1:25520"]` for self-join.
- The singleton actor uses `Behaviors.withTimers` to schedule periodic `Tick` messages at the configured sweep interval.
- `SupervisorStrategy.restartWithBackoff` for resilience against transient DB failures.

**Risk**: Introducing Pekko Cluster is a non-trivial infrastructure change (first use in the control plane). Mitigated by:
1. Single-node cluster works out of the box with self-join seed node.
2. Cluster Singleton is a well-tested, stable Pekko feature.
3. The actor is simple (timer + service call), minimizing the surface area.

---

## R2: Global Sweep SQL Strategy

**Decision**: Single `UPDATE` statement with `RETURNING` clause to atomically mark stale nodes and retrieve their details for logging.

**Rationale**: A single SQL statement is more efficient than SELECT + UPDATE for bulk transitions (SC-004: 10k+ nodes). The `RETURNING` clause avoids a separate query for log data.

**Alternatives considered**:
- **SELECT then UPDATE in loop**: Simple but N+1 problem; poor performance at scale. Rejected.
- **SELECT FOR UPDATE SKIP LOCKED + batch UPDATE**: Useful for concurrent workers, but we have exactly one sweep (Cluster Singleton). Unnecessary complexity. Rejected.
- **Batched UPDATE with LIMIT**: Useful for very large datasets to avoid long transactions. Could be added later if sweep times exceed acceptable bounds. Not needed at 10k scale.

**Implementation**:
```sql
UPDATE node_registrations
SET status = 'STALE'
WHERE status = 'ACTIVE'
  AND (
    (last_heartbeat_at IS NOT NULL AND last_heartbeat_at < :threshold_time)
    OR
    (last_heartbeat_at IS NULL AND enrolled_at < :threshold_time)
  )
RETURNING id, project_id, last_heartbeat_at, enrolled_at
```

This handles both FR-001 (heartbeat-based staleness) and FR-005 (never-heartbeated nodes) in a single query.

---

## R3: Heartbeat Recovery (STALE → ACTIVE)

**Decision**: Extend `HeartbeatService.processHeartbeat` to detect STALE status and perform an atomic status + timestamp update.

**Rationale**: FR-003 and FR-009 require immediate recovery on heartbeat receipt (not deferred to next sweep). The heartbeat processing path already has the node lookup and transaction context.

**Alternatives considered**:
- **Separate recovery service**: Adds a service boundary for what is a single `if` check. Over-engineering. Rejected.
- **Sweep-based recovery**: Would add up to 1 minute latency to recovery. Violates SC-002 (<2s). Rejected.

**Implementation**:
- In `HeartbeatService.processHeartbeat`, when node status is STALE:
  1. Call new `repository.updateStatusAndHeartbeat(nodeId, "ACTIVE", Instant.now())`
  2. Log structured recovery message (FR-010)
  3. Return `HeartbeatResult(acknowledged = true, directives = Nil)`
- New repository method combines status + heartbeat update in one SQL statement.

---

## R4: Configuration Approach

**Decision**: Add `StalenessConfig` case class to `AppConfig`, loaded from `orthanc.staleness.*` HOCON namespace.

**Rationale**: Follows the existing `AppConfig` pattern (DbConfig, GrpcConfig, etc.). Type-safe, environment-variable overridable.

**Implementation**:
```hocon
orthanc.staleness {
  threshold = 5 minutes
  threshold = ${?ORTHANC_STALENESS_THRESHOLD}
  sweep-interval = 1 minute
  sweep-interval = ${?ORTHANC_STALENESS_SWEEP_INTERVAL}
}
```

```scala
final case class StalenessConfig(
    threshold: FiniteDuration,
    sweepInterval: FiniteDuration
)
```

---

## R5: Database Migration Strategy

**Decision**: Single Flyway migration `V013__add_stale_status.sql` that relaxes the CHECK constraint.

**Rationale**: The only schema change is adding `'STALE'` to the `status` CHECK constraint. No new columns needed — `last_heartbeat_at` and `enrolled_at` already exist.

**Implementation**:
```sql
ALTER TABLE node_registrations
  DROP CONSTRAINT node_registrations_status_check,
  ADD CONSTRAINT node_registrations_status_check
    CHECK (status IN ('ACTIVE', 'DRAINING', 'DECOMMISSIONED', 'STALE'));
```

**Note**: PostgreSQL requires dropping and re-adding CHECK constraints (no `ALTER CONSTRAINT ... ADD VALUE` for CHECK). This is safe because it's a widening change — all existing data remains valid.

---

## R6: Pekko Cluster Configuration for Single-Node Dev

**Decision**: Configure Pekko Cluster to self-join in single-node mode for development, with environment-variable-driven seed nodes for production.

**Rationale**: The control plane currently runs as a single instance. Full multi-node clustering is a future concern, but Cluster Singleton requires a formed cluster. Self-join is the standard approach for single-node Pekko Cluster deployments.

**Implementation**:
```hocon
pekko {
  actor.provider = "cluster"
  remote.artery {
    canonical.hostname = "127.0.0.1"
    canonical.hostname = ${?PEKKO_REMOTE_HOSTNAME}
    canonical.port = 25520
    canonical.port = ${?PEKKO_REMOTE_PORT}
  }
  cluster {
    seed-nodes = ["pekko://orthanc-control-plane@127.0.0.1:25520"]
    seed-nodes = ${?PEKKO_CLUSTER_SEED_NODES}
    downing-provider-class = "org.apache.pekko.cluster.sbr.SplitBrainResolverProvider"
  }
}
```

**Risk**: Pekko remote opens port 25520 for inter-node communication. In production, this port must be firewalled or bound to internal network only. For single-node dev, binding to 127.0.0.1 is safe.

---

## R7: Unenroll/Decommission Behavior for STALE Nodes

**Decision**: Allow administrative actions (unenroll → DRAINING, decommission → DECOMMISSIONED) on STALE nodes.

**Rationale**: The spec edge cases explicitly state that STALE must not block administrative actions. Currently, `EnrollmentService.unenrollNode` rejects non-ACTIVE nodes. This must be relaxed to accept STALE nodes too.

**Implementation**: Change the status check from `status != "ACTIVE"` to `status NOT IN ("ACTIVE", "STALE")` in `EnrollmentService.unenrollNode`.
