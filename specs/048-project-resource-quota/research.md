# Research: Project Resource Quota Enforcement

**Feature**: 048-project-resource-quota
**Date**: 2026-02-21

## Decision 1: cgroup v2 Controller Configuration for Soft Limits with Borrowing

**Decision**: Use a layered combination of cgroup v2 controllers per resource dimension.

### CPU: `cpu.weight` + `cpu.max`

- **`cpu.weight`** (1–10000): Proportional CPU sharing among sibling cgroups. Only effective under contention — when idle, a project can use all available CPU. Set proportionally to the project's reserved CPU cores relative to total node CPU.
- **`cpu.max`** (`$MAX $PERIOD`): Hard bandwidth ceiling. Prevents any single project from monopolizing all cores even when others are idle (optional safety net). Example: `400000 100000` = 4 CPUs max.
- **No `cpu.min`**: cgroup v2 has no absolute CPU guarantee — only proportional weight. This is acceptable because weight-based sharing naturally provides guarantees under contention.

### Memory: `memory.low` + `memory.high` + `memory.max`

- **`memory.low`** (soft protection): The project's reserved RAM. Kernel avoids reclaiming below this threshold. This is the "guaranteed minimum."
- **`memory.high`** (throttle threshold): Set above `memory.low` — allows bursting. When exceeded, the kernel throttles allocations and applies reclaim pressure without killing. This creates back-pressure.
- **`memory.max`** (hard OOM limit): Absolute ceiling. If exceeded, the cgroup-local OOM killer terminates processes within the cgroup only.

### I/O: `io.weight` + `io.max`

- **`io.weight`** (1–10000): Proportional I/O time distribution. Effective during contention.
- **`io.max`** (per-device): Hard bandwidth limits (rbps, wbps, riops, wiops). Optional — use for noisy-neighbor protection on specific devices.

### PIDs: `pids.max`

- Fork bomb protection. Set per project (e.g., 256 or 512).

**Rationale**: This combination provides guaranteed minimums via weight/low, allows borrowing via proportional sharing, and has safety nets via max limits. cgroup v2's unified accounting (including buffered writes, swap, metadata) is a major advantage over v1.

**Alternatives considered**:
- Hard limits only (`cpu.max` + `memory.max`): Simpler but wastes idle resources — rejected per clarification.
- `memory.min` (hard guarantee): Fragments physical memory — `memory.low` (best-effort) is sufficient.
- `io.latency`: Sophisticated but requires per-device tuning — deferred.

---

## Decision 2: Rootless cgroup v2 Approach

**Decision**: Hybrid — `systemd-run --user --scope` for the top-level agent scope + direct filesystem operations for per-project cgroup management.

### How it works

1. The node agent starts within a systemd user scope (either via `systemd-run --user --scope -p Delegate=yes` or a user-level service unit with `Delegate=yes`).
2. The agent reads `/proc/self/cgroup` to discover its cgroup path.
3. Within its delegated subtree, the agent creates child cgroups directly via filesystem operations: `mkdir project-{uuid}`, write to `cgroup.subtree_control`, `cpu.weight`, `memory.low`, etc.

### Prerequisites (one-time, requires root)

The node host must have cgroup controller delegation configured:

```ini
# /etc/systemd/system/user@.service.d/delegate.conf
[Service]
Delegate=cpu cpuset io memory pids
```

The enrollment process should verify this prerequisite and warn if missing.

**Rationale**: systemd handles the lifecycle of the top-level scope; direct filesystem operations give full control over the per-project cgroup hierarchy without the overhead of an external crate.

**Alternatives considered**:
- `systemd-run` for everything: Too limited — cannot set all control parameters via properties alone.
- Direct filesystem only (no systemd): Works but loses lifecycle management for the top-level scope.

---

## Decision 3: Disk Storage Quota Mechanism

**Decision**: Layered approach — pre-provisioned XFS/ext4 project quotas (primary) + application-level monitoring fallback.

### Primary: Filesystem project quotas

- XFS and ext4 both support per-directory "project quotas" (kernel 4.5+ for ext4).
- Configured with `prjquota` mount option and `xfs_quota` / `tune2fs` commands.
- **Requires root for setup** but enforcement is kernel-level and robust.
- The enrollment process documents this as a node prerequisite.

### Fallback: Application-level monitoring

- When filesystem quotas are not configured, the agent periodically scans project directories using `walkdir`-based size calculation.
- Over-limit projects get their cgroup frozen (`cgroup.freeze = 1`).
- Enforcement is reactive (polling interval gap), not preventive.

**Rationale**: cgroups v2 cannot enforce disk space — only I/O bandwidth. Filesystem quotas are the only kernel-level mechanism. The fallback provides degraded coverage when quotas aren't configured.

**Alternatives considered**:
- OverlayFS with size limits: Requires root for mount — not viable rootless.
- `fanotify` interception: `FAN_OPEN_PERM` requires `CAP_SYS_ADMIN` — not rootless.
- No disk storage enforcement: Disk exhaustion affects all projects on the node — too risky.

---

## Decision 4: Rust Implementation Strategy

**Decision**: Direct filesystem operations via `std::fs` — no external cgroup crate.

The cgroup v2 filesystem API is intentionally simple (flat files). A small `cgroup` module (~200-300 lines) encapsulates all operations:

- `CgroupManager::new()` — discover agent's cgroup path from `/proc/self/cgroup`
- `CgroupManager::create_project(project_id, limits)` — create cgroup directory, set limits
- `CgroupManager::add_process(project_id, pid)` — write PID to `cgroup.procs`
- `CgroupManager::remove_project(project_id)` — kill processes, remove cgroup directory
- `CgroupManager::read_stats(project_id)` — parse `cpu.stat`, `memory.current`, etc.

**Rationale**: Zero additional dependencies. The only maintained crate (`cgroups-rs` 0.4.x) is OCI-container-centric with an unstable API. Direct fs operations are transparent, testable (mock filesystem), and fully under our control.

**Alternatives considered**:
- `cgroups-rs`: OCI-centric API, 0.x semver, brings `zbus` dependency — rejected.
- `controlgroup`: Unmaintained (5+ years) — rejected.

---

## Decision 5: Platform Fallback Strategy

**Decision**: Graceful degradation on non-Linux platforms via a `ResourceEnforcer` trait.

```
trait ResourceEnforcer {
    fn create_project_sandbox(project_id, limits) -> Result<()>
    fn add_process(project_id, pid) -> Result<()>
    fn read_usage(project_id) -> Result<ResourceUsage>
    fn remove_project_sandbox(project_id) -> Result<()>
}
```

- **Linux**: `CgroupEnforcer` — full cgroup v2 enforcement
- **Non-Linux**: `NoopEnforcer` — logs warning at startup, no enforcement, returns `None` for usage stats

**Rationale**: Production nodes are Linux servers. macOS/Windows are developer workstations where multi-project isolation is not needed. Windows Job Objects could be added later if needed.

**Alternatives considered**:
- Windows Job Objects: Moderate coverage (CPU/memory hard limits) but no soft-limit model, no I/O proportional sharing — disproportionate effort for edge case.
- macOS `setrlimit`: Per-process only, no process-group aggregation — ineffective.

---

## Decision 6: Process Placement Strategy

**Decision**: Use `pre_exec` hook with raw `libc` syscalls for placing child processes in cgroups.

After `fork()` but before `exec()`, the child writes `"0\n"` (meaning "current PID") to the target cgroup's `cgroup.procs` file using `libc::open` / `libc::write` / `libc::close` (async-signal-safe).

**Rationale**: The race window between `fork()` and `pre_exec` is microseconds — negligible for AI agent processes that run minutes to hours. `pre_exec` uses stable Rust APIs and avoids the complexity of `clone3`.

**Alternatives considered**:
- `clone3()` + `CLONE_INTO_CGROUP` (kernel 5.7+): Zero-race atomic placement but the Rust crate (`clone3` 0.2.x) is immature and requires manual `exec()` lifecycle — deferred to future migration.
- Post-spawn PID write: Larger race window, PID may be stale if child exits quickly — rejected.
- Move parent to cgroup then fork: Unsafe in multi-threaded (tokio) context — rejected.

---

## Node Agent Architecture Context

The node agent is currently at the enrollment/heartbeat stage. Key findings for the ADR:

### What exists
- **Per-project credentials on disk**: `~/.orthanc/credentials/<project_id>/` with enrollment metadata including reserved resources (CPU, RAM, disk)
- **Per-project heartbeat loops**: Each enrolled project spawns a separate tokio task
- **Graceful shutdown**: `ShutdownCoordinator` broadcasts to all per-project tasks
- **Resource detection at enrollment**: `sysinfo` crate for RAM/disk, `available_parallelism()` for CPU

### What doesn't exist yet (but is designed in proto/ADRs)
- **Task spawning**: `TaskService::AssignTask` RPC (proto defined, not implemented)
- **Uruk execution**: Tokio async tasks per agent task (ADR-0013 design)
- **Resource monitoring**: `ResourceUsage` proto defined but heartbeat sends `None`

### Integration points for cgroup v2
1. **Enrollment**: Pre-create per-project cgroup with limits from `reserved_resources`
2. **Task spawn**: Place spawned Uruk processes in project's cgroup via `pre_exec`
3. **Heartbeat**: Report actual cgroup metrics (`cpu.stat`, `memory.current`) in `ResourceUsage`
4. **Shutdown/drain**: Clean up cgroup directories on decommission
