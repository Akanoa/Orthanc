# Data Model: Enrollment Resource Quota

## Schema Changes

### Migration V015: Alter CPU columns from INTEGER to NUMERIC

**Table: `enrollment_tokens`**

| Column | Before | After | Notes |
|--------|--------|-------|-------|
| `requested_cpu_cores` | `INTEGER NOT NULL DEFAULT 0` | `NUMERIC(10,2) NOT NULL DEFAULT 0` | Lossless — existing integers cast to `NUMERIC` |

**Table: `node_registrations`**

| Column | Before | After | Notes |
|--------|--------|-------|-------|
| `reserved_cpu_cores` | `INTEGER NOT NULL DEFAULT 0` | `NUMERIC(10,2) NOT NULL DEFAULT 0` | Lossless — existing integers cast to `NUMERIC` |

No new tables, columns, or indexes required. The aggregation query (`SUM ... GROUP BY node_hostname WHERE status IN (...)`) uses existing columns and the existing index on `node_hostname` (if present) or a sequential scan (registrations per hostname are small).

### Migration SQL (V015)

```sql
-- Widen CPU columns from INTEGER to NUMERIC(10,2) for fractional core support.
-- This is a lossless conversion: existing integer values (e.g., 4) become 4.00.
ALTER TABLE enrollment_tokens
  ALTER COLUMN requested_cpu_cores TYPE NUMERIC(10,2);

ALTER TABLE node_registrations
  ALTER COLUMN reserved_cpu_cores TYPE NUMERIC(10,2);
```

## Entity Changes

### EnrollmentToken (Scala model)

| Field | Before | After |
|-------|--------|-------|
| `requestedCpuCores` | `Int` | `Double` |

### NodeRegistration (Scala model)

| Field | Before | After |
|-------|--------|-------|
| `reservedCpuCores` | `Int` | `Double` |

### ResourceEnvelope (Scala model)

| Field | Before | After |
|-------|--------|-------|
| `cpuCores` | `Int` | `Double` |

### EnrollmentResult (Scala model)

No structural change — it uses `ResourceEnvelope` which is updated above.

### New: AggregatedReservations (Scala value object)

```
AggregatedReservations(
  cpuCores: Double,     // SUM of reserved_cpu_cores for non-decommissioned registrations
  ramMb: Long,          // SUM of reserved_ram_mb
  diskIoMbps: Int       // SUM of reserved_disk_io_mbps
)
```

Not persisted. Computed by the repository at enrollment time and for display.

## Proto Changes

### ResourceEnvelopeRequest

| Field | Before | After |
|-------|--------|-------|
| `cpu_cores` (1) | `uint32` | `double` |

### NodeCapacityDeclaration

| Field | Before | After |
|-------|--------|-------|
| `total_cpu_cores` (1) | `uint32` | `double` |

### EnrollNodeResponse

| Field | Number | Type | New? |
|-------|--------|------|------|
| `existing_reservations` | 9 | `ResourceEnvelopeRequest` | **Yes** — sum of non-decommissioned reservations on the same hostname |

### EnrolledNodeInfo

| Field | Number | Type | New? |
|-------|--------|------|------|
| `node_total_reserved` | 12 | `ResourceEnvelopeRequest` | **Yes** — aggregated reserved resources across all projects on this hostname |

## Rust (node-agent) Changes

| Item | Before | After |
|------|--------|-------|
| `num_cpus()` return type | `u32` | `f64` |
| `total_ram_mb()` return type | `u64` (always 0) | `u64` (real value via `sysinfo` crate) |
| Capacity check | None | Compare `existing_reservations + reserved_resources` vs physical capacity |
| Error handling | Trust `accepted=true` | Validate locally; reject if capacity exceeded |

## Aggregation Key

**Node physical identity**: `node_hostname` column in `node_registrations`. All registrations with the same hostname on the same machine are aggregated together. The hostname is reported by the node agent at enrollment time and is stable for a given machine.
