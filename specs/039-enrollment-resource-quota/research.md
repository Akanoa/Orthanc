# Research: Enrollment Resource Quota

## R1: Physical Node Identity for Cross-Project Aggregation

**Problem**: The spec says to match by client certificate subject (CN/SAN). However, the certificate CN is `node-<nodeId>` where `nodeId` is a per-registration UUID — each enrollment creates a new UUID. There is no shared "physical machine" identifier in the certificate across enrollments.

**Decision**: Use `node_hostname` as the aggregation key for same-machine identification.

**Rationale**:
- `node_hostname` is the only field that naturally persists across enrollments on the same physical machine.
- The node agent reports its OS hostname at enrollment time — this is stable for a given machine.
- The certificate's CN encodes a per-registration UUID, which is unique per project enrollment, not per physical node. It cannot serve as a cross-project aggregation key.
- The `node_credentials` table links to `node_registrations` via `node_registration_id` (FK), which is also per-registration, not per-machine.

**Alternatives considered**:
- Certificate subject matching: Rejected — CN is per-registration, not per-machine.
- New `machine_id` field: Overkill for MVP. Hostname is sufficient and already available. Can be added later if hostname collisions become a real issue.

**Impact on spec**: The spec assumption about "client certificate subject" for identity needs correction. Hostname-based matching is simpler and works with the existing schema without new columns.

## R2: CPU Type Migration — Integer to Fractional

**Problem**: CPU cores are currently `INTEGER` in PostgreSQL, `Int` in Scala, and `uint32` in protobuf. Feature requires fractional values (0.75, 2.5).

**Decision**:
- **PostgreSQL**: `ALTER COLUMN ... TYPE NUMERIC(10,2)` — lossless conversion from INTEGER, stores 2 decimal places, exact arithmetic (no floating-point rounding).
- **Protobuf**: Change `uint32 cpu_cores` → `double cpu_cores` in `ResourceEnvelopeRequest` and `NodeCapacityDeclaration`. This is a wire-compatible change for existing clients: uint32 field 1 and double field 1 are NOT wire-compatible — old clients sending uint32 will not decode as double. However, there are no long-lived connections; both node-agent and control-plane are updated together in a single deployment.
- **Scala**: `Int` → `Double` for `requestedCpuCores` and `reservedCpuCores` in model case classes. `rs.int("...")` → `rs.double("...")` in ScalikeJDBC result-set mapping.
- **Rust**: `u32` → `f64` (prost maps protobuf `double` to `f64`).

**Rationale**: `NUMERIC(10,2)` avoids floating-point surprises in SQL aggregation (`SUM`). Protobuf `double` is the standard for fractional numeric values. The deployment is atomic (both sides updated together), so wire compatibility during a rolling upgrade is not a concern.

**Alternatives considered**:
- `DOUBLE PRECISION` in Postgres: Rejected — floating-point arithmetic can produce rounding errors in SUM aggregation (e.g., 0.1 + 0.2 ≠ 0.3). `NUMERIC` is exact.
- Millicore integer (1000 = 1 core): Rejected — adds conceptual complexity; users think in cores, not millicores.

## R3: Aggregation Query for Existing Reservations

**Problem**: At enrollment time, the control plane needs to compute the sum of existing reservations on the same physical node (by hostname), excluding DECOMMISSIONED registrations.

**Decision**: SQL query pattern:
```sql
SELECT COALESCE(SUM(reserved_cpu_cores), 0) AS total_cpu,
       COALESCE(SUM(reserved_ram_mb), 0) AS total_ram,
       COALESCE(SUM(reserved_disk_io_mbps), 0) AS total_disk
FROM node_registrations
WHERE node_hostname = ?
  AND status IN ('ACTIVE', 'STALE', 'DRAINING')
```

Run within the same `DB.localTx` as the enrollment insert — the transaction guarantees atomicity. PostgreSQL's default `READ COMMITTED` isolation is sufficient since the enrollment `INSERT` creates a new row (no conflicting UPDATE), and concurrent enrollments on the same hostname would see each other's committed inserts.

**Rationale**: Simple, uses existing columns and indexes. No schema changes needed for the aggregation itself.

**Note on race conditions**: If two concurrent enrollments on the same hostname both run the SUM query before either commits, they'd both see the same totals and could both succeed — potentially over-committing. The node agent is the final authority and will reject if its physical capacity is exceeded, so this is a soft check. For strict enforcement, a `SELECT ... FOR UPDATE` on the relevant rows would serialize concurrent enrollments per hostname.

## R4: EnrollNodeResponse — Including Aggregated Reservations

**Problem**: The node agent needs the aggregated existing reservations to make its capacity decision. The current `EnrollNodeResponse` does not include this data.

**Decision**: Add a new field to `EnrollNodeResponse`:
```protobuf
ResourceEnvelopeRequest existing_reservations = 9;
```
This carries the SUM of all non-decommissioned reservations on the node (by hostname) at the moment of enrollment. The node agent compares:
- `existing_reservations + token.requested_resources` vs `node.physical_capacity`

If any resource exceeds physical capacity, the node agent rejects with a descriptive error message.

**Rationale**: Adding a new field (number 9) is backward-compatible — old clients ignore unknown fields. The node agent is already being updated to perform the capacity check, so it will expect this field.

## R5: Node-Agent Capacity Check Logic

**Problem**: The node agent currently does not validate resource capacity. It trusts the control plane's `accepted=true` response.

**Decision**: After receiving `EnrollNodeResponse` with `accepted=true`, the node agent:
1. Reads `existing_reservations` from the response.
2. Adds `reserved_resources` (the new reservation) to get total committed.
3. Compares against its physical capacity (CPU from `available_parallelism()`, RAM from sysinfo, disk from config/env).
4. If any resource exceeds capacity, logs a clear error and returns failure (does NOT save credentials).

The error message format: `"Insufficient <RESOURCE>: <available> available, <requested> requested"` — listing all exhausted resources.

**Note**: The node agent currently hardcodes `total_disk_io_mbps = 0` and `total_ram_mb = 0`. For the capacity check to work for RAM, the agent needs to read actual system RAM (e.g., via `sysinfo` crate). Disk I/O detection is harder and may remain at 0 (meaning "unlimited" / no enforcement) for this iteration.

## R6: Per-Node Aggregated Visibility in Node Listing

**Problem**: FR-007 requires the node listing to show aggregated resource data per node.

**Decision**: The REST endpoint `GET /api/v1/projects/{project_id}/nodes` already returns `EnrolledNodeResponse` with per-registration reserved resources. For aggregated cross-project visibility, extend the response with an optional `node_total_reserved` field showing the hostname-level aggregation.

The gRPC `ListEnrolledNodes` already returns `EnrolledNodeInfo` with `reserved_resources` per registration. Add an `existing_reservations` field (or a new `NodeResourceSummary` message) to `EnrolledNodeInfo`.

**Rationale**: This is a display-only enhancement. The aggregation query (R3) is reusable. For the REST response, it requires a JOIN or subquery to group by hostname.

**Deferred**: Full per-node resource dashboard (total capacity, reserved, available). For now, just showing the aggregated reserved amount per hostname in the existing listing is sufficient for US3.
