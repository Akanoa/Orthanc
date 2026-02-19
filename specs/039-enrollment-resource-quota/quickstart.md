# Quickstart: Enrollment Resource Quota

## Scenario 1: Fractional CPU Token Creation and Enrollment

1. Create a project and an enrollment token with fractional CPU:
   ```
   POST /api/v1/projects/{project_id}/enrollment-tokens
   {
     "requested_cpu_cores": 2.5,
     "requested_ram_mb": 4096,
     "requested_disk_io_mbps": 100,
     "usage_mode": "MULTI_USE",
     "max_uses": 3,
     "expires_at": "2026-02-20T00:00:00Z"
   }
   ```

2. Start a node agent with the token:
   ```
   orthanc-agent enroll --token <secret> --control-plane https://cp.example.com
   ```

3. Node agent declares its physical capacity (auto-detected: CPU cores, RAM, disk I/O).

4. Control plane creates registration with `reserved_cpu_cores = 2.5`.

5. Verify in UI: node listing shows `reserved_cpu_cores: 2.5` for this project.

## Scenario 2: Resource Exhaustion Detection

1. Same physical node (hostname `worker-01`) enrolls in project A with token requesting 6.0 CPU cores. Succeeds (node has 8 physical cores).

2. Same node enrolls in project B with token requesting 3.0 CPU cores.
   - Control plane computes: existing reservations on `worker-01` = 6.0 CPU cores.
   - Control plane returns `existing_reservations = { cpu_cores: 6.0, ram_mb: ..., disk_io_mbps: ... }` in the `EnrollNodeResponse`.
   - Node agent computes: 6.0 (existing) + 3.0 (new) = 9.0 > 8.0 (physical).
   - Node agent rejects: `"Insufficient CPU: 2.0 cores available, 3.0 requested"`.
   - Enrollment fails; no registration is created.

3. Admin sees the error, creates a token with 1.5 CPU cores instead. Second enrollment succeeds.

## Scenario 3: Aggregated Resource Visibility

1. Node `worker-01` is enrolled in:
   - Project A: 2.5 CPU / 4096 MB RAM / 50 Mbps disk
   - Project B: 1.5 CPU / 2048 MB RAM / 30 Mbps disk

2. Query node listing for project A:
   ```
   GET /api/v1/projects/{project_a_id}/nodes
   ```

3. Response includes per-registration data AND hostname-level aggregation:
   ```json
   {
     "node_id": "...",
     "reserved_cpu_cores": 2.5,
     "reserved_ram_mb": 4096,
     "node_hostname": "worker-01",
     "node_total_reserved": {
       "cpu_cores": 4.0,
       "ram_mb": 6144,
       "disk_io_mbps": 80
     }
   }
   ```

## Scenario 4: Backward Compatibility

1. Existing enrollment tokens with `requested_cpu_cores = 4` (integer) continue to work after migration.
2. The V015 migration converts INTEGER to NUMERIC(10,2): `4` becomes `4.00`.
3. The node listing shows `reserved_cpu_cores: 4.0` (fractional display, same value).
