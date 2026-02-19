# Quickstart: Node Heartbeat Expiry (036)

## Prerequisites

- JVM 21+
- PostgreSQL running (local or Docker)
- sbt installed (`C:\Users\Noa\AppData\Local\Coursier\data\bin\sbt.bat` on this machine)

## Configuration

The feature adds two configuration values to `application.conf`:

```hocon
orthanc.staleness {
  threshold = 5 minutes       # How long before an ACTIVE node is marked STALE
  sweep-interval = 1 minute   # How often the sweep runs
}
```

Override via environment variables:
- `ORTHANC_STALENESS_THRESHOLD` (e.g., `"30 seconds"` for testing)
- `ORTHANC_STALENESS_SWEEP_INTERVAL` (e.g., `"10 seconds"` for testing)

## Database Migration

Flyway will automatically apply `V013__add_stale_status.sql` on startup. This adds `'STALE'` to the `node_registrations.status` CHECK constraint.

## Verification

### 1. Build

```powershell
pushd "F:\Projets\Lab\Rust\orthanc\control-plane"
& "C:\Users\Noa\AppData\Local\Coursier\data\bin\sbt.bat" --no-colors compile
```

### 2. Run Tests

```powershell
pushd "F:\Projets\Lab\Rust\orthanc\control-plane"
& "C:\Users\Noa\AppData\Local\Coursier\data\bin\sbt.bat" --no-colors test
```

### 3. Manual Verification (with running control plane)

1. Enroll a node and let it send heartbeats.
2. Stop the node agent.
3. Wait for the staleness threshold + one sweep interval (default: 6 minutes).
4. Query the node list:
   ```
   GET /api/v1/projects/{project_id}/nodes
   ```
5. Verify the stopped node shows `"status": "STALE"`.
6. Restart the node agent.
7. Verify the node returns to `"status": "ACTIVE"` within seconds.

### 4. Check Logs

Look for structured log lines:
```
Node {nodeId} in project {projectId} transitioned ACTIVE → STALE (last heartbeat {duration} ago)
Node {nodeId} in project {projectId} transitioned STALE → ACTIVE (was stale for {duration})
```

## Key Files Changed

| File | Change |
|------|--------|
| `control-plane/build.sbt` | Added `pekko-cluster-typed` dependency |
| `control-plane/src/main/resources/application.conf` | Added `orthanc.staleness.*` and `pekko.cluster.*` config |
| `control-plane/src/main/resources/db/migration/V013__add_stale_status.sql` | Status CHECK constraint update |
| `proto/orthanc/enrollment/v1/node_enrollment.proto` | Added `REGISTRATION_STATUS_STALE = 4` |
| `control-plane/.../model/NodeRegistration.scala` | Added `RegistrationStatus.Stale` |
| `control-plane/.../config/AppConfig.scala` | Added `StalenessConfig` |
| `control-plane/.../repository/NodeRegistrationRepository.scala` | Added `markStaleNodes`, `updateStatusAndHeartbeat` |
| `control-plane/.../service/HeartbeatService.scala` | STALE → ACTIVE recovery on heartbeat |
| `control-plane/.../service/StalenessService.scala` | **NEW** — sweep domain logic |
| `control-plane/.../actor/StalenessSweepActor.scala` | **NEW** — Cluster Singleton periodic actor |
| `control-plane/.../Main.scala` | Wire Cluster Singleton |
