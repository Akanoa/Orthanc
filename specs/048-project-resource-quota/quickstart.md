# Quickstart: Project Resource Quota Enforcement

**Feature**: 048-project-resource-quota
**Deliverable**: ADR document only (no implementation code)

## How to Validate the ADR

### 1. Review the ADR document

The deliverable is `docs/ADR/XXXX-project-resource-cgroups.md`. Review it for:

- Completeness: All options from the plan outline are evaluated
- Correctness: cgroup v2 control files, values, and behavior match kernel documentation
- Alignment: Recommended design uses soft limits with borrowing (per clarification)
- Prerequisites: Clearly documented node setup requirements
- Architecture: `ResourceEnforcer` trait is defined with clear implementor contracts

### 2. Verify cgroup v2 claims against kernel docs

Key references to check:
- [Kernel cgroup v2 documentation](https://docs.kernel.org/admin-guide/cgroup-v2.html)
- [systemd Cgroup Delegation](https://systemd.io/CGROUP_DELEGATION/)

Specific claims to verify:
- `cpu.weight` range is [1, 10000]
- `memory.low` provides best-effort protection (not hard guarantee)
- `memory.high` throttles without OOM killing
- `io.weight` provides proportional sharing during contention
- `pids.max` prevents fork bombs
- Rootless operation requires controller delegation via systemd drop-in

### 3. Cross-reference with existing architecture

- **Feature 039** (enrollment-resource-quota): Verify that the ADR's integration points align with the existing `ResourceEnvelopeRequest` proto message and `reserved_cpu_cores`/`reserved_ram_mb`/`reserved_disk_storage_mb` fields
- **ADR-0013** (Uruk execution model): Verify that cgroup placement aligns with the task spawning design
- **ADR-0017** (Node enrollment): Verify that prerequisite checks can be integrated into the enrollment flow

### 4. Test cgroup v2 operations locally (optional)

On a Linux machine with cgroup v2:

```bash
# Check cgroup v2 is enabled
cat /sys/fs/cgroup/cgroup.controllers

# Check your user session's cgroup
cat /proc/self/cgroup

# Verify controller delegation
cat /sys/fs/cgroup/$(cat /proc/self/cgroup | cut -d: -f3)/cgroup.controllers
```

If controllers are not available, apply the delegation config:

```bash
sudo mkdir -p /etc/systemd/system/user@.service.d
echo -e '[Service]\nDelegate=cpu cpuset io memory pids' | sudo tee /etc/systemd/system/user@.service.d/delegate.conf
sudo systemctl daemon-reload
```
