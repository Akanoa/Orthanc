# ADR-0025: Project Resource Isolation via cgroup v2

**Date**: 2026-02-21
**Status**: Proposed
**Deciders**: Orthanc core team
**Relates to**: [ADR-0017](0017-node-enrollment.md) (Node Enrollment), [Feature 039](../../specs/039-enrollment-resource-quota/) (Enrollment Resource Quota)

## 1. Context

Orthanc node agents are shared between projects. When a node enrolls in multiple projects, each enrollment reserves a slice of the node's physical resources — CPU cores, RAM, and disk storage — via the **resource envelope** defined at enrollment time (feature 039, `ResourceEnvelopeRequest` in `proto/orthanc/enrollment/v1/node_enrollment.proto`).

However, these reservations are currently **booking-level only**. The control plane validates that a node's physical capacity can accommodate the requested reservation (ADR-0017 §4), but there is no runtime enforcement on the node itself. A misbehaving or resource-hungry task from Project A can consume all available CPU, RAM, or disk I/O on the node, starving sibling Project B's tasks — even though Project B has a valid reservation.

The node agent (Rust) currently operates at the enrollment and heartbeat stage. Task execution is designed but not yet implemented (ADR-0013 describes the Uruk execution model; `TaskService::AssignTask` RPC is defined in `proto/orthanc/uruk/v1/uruk_task.proto`). Each enrolled project has:

- Per-project credentials on disk (`~/.orthanc/credentials/<project_id>/`) with enrollment metadata including reserved resources
- Per-project heartbeat loops (separate tokio tasks)
- Graceful shutdown via `ShutdownCoordinator`

**Deployment constraint**: Production nodes run in **rootless environments** (VMs or containers where the agent has no root access). The node agent cannot install systemd drop-ins, configure filesystem quotas, or modify kernel parameters. This is a hard constraint that limits which cgroup v2 controllers are available: without the `Delegate=cpu cpuset io` systemd configuration, only `memory` and `pids` controllers are delegated to unprivileged user sessions by default.

This ADR evaluates approaches for enforcing resource isolation at the OS level, ensuring each project's tasks are confined to their reserved resource envelope at runtime. The model requested is **soft limits with borrowing**: projects are guaranteed their reserved resources but may burst beyond them when other projects' allocations are idle; under contention, projects are throttled back to their guaranteed reservation.

## 2. Problem Statement

**How do we enforce CPU, RAM, disk I/O, and disk storage limits per project at runtime on shared Linux nodes?**

Constraints:

- **Rootless operation (hard constraint)**: The node agent runs as a non-root user in rootless environments. There is **no root access** — not even for one-time setup. Runtime enforcement must work entirely within unprivileged user capabilities.
- **Soft limits with borrowing**: Projects may burst beyond their reservation when peers are idle, but must be throttled back when peers need their resources.
- **Graceful degradation**: On platforms or configurations where enforcement is unavailable (non-Linux, missing cgroup controllers), the agent must continue operating normally with a logged warning.
- **Alignment with feature 039**: The enforcement limits are derived from the existing `ResourceEnvelopeRequest` (CPU cores, RAM MB, disk storage MB). No new resource negotiation protocol is needed.
- **Observability**: Resource limit violations (OOM kills, CPU throttling, I/O throttling) must be logged with the project identifier.

## 3. Decision Drivers

1. **Enforcement effectiveness**: Kernel-level enforcement is strongly preferred over application-level monitoring. Kernel mechanisms cannot be bypassed by user-space processes and have negligible overhead.
2. **Fully rootless operation**: The node agent runs in rootless environments with **no root access at all** — not even for one-time setup. The solution must work entirely within unprivileged user capabilities. This means only cgroup v2 controllers that are delegated by default (`memory`, `pids`) are guaranteed available. `cpu` and `io` controllers require explicit delegation by the platform operator.
3. **Complexity and maintenance burden**: Simpler solutions with fewer dependencies are preferred. The enforcement layer should be a small, self-contained module (~200–300 lines of Rust).
4. **Platform coverage**: Linux is the primary production platform. macOS and Windows are developer workstations where multi-project isolation is not needed.
5. **Alignment with existing model**: The resource envelope from enrollment (CPU cores, RAM MB, disk storage MB) should map directly to enforcement limits without translation or additional negotiation.

## 4. Options Evaluated

### 4.1 CPU Enforcement

CPU enforcement must provide a guaranteed minimum under contention while allowing burst usage of idle resources.

#### Option A: `cpu.weight` only (proportional sharing)

**How it works**: The `cpu.weight` file (range 1–10000, default 100) controls proportional CPU time distribution among sibling cgroups. It is only effective under contention — when a cgroup is the only one requesting CPU, it receives 100% regardless of its weight.

**Configuration**: Set `cpu.weight` proportionally to the project's reserved CPU relative to total node CPU. Example: on an 8-core node, Project A reserving 2 cores gets `cpu.weight = 250` (2/8 × 1000), Project B reserving 6 cores gets `cpu.weight = 750`.

```
echo 250 > /sys/fs/cgroup/.../project-A/cpu.weight
echo 750 > /sys/fs/cgroup/.../project-B/cpu.weight
```

**Behavior**:
- **Under contention**: CPU time is divided proportionally (2:6 ratio). Project A gets ~25%, Project B gets ~75%. This is the guaranteed minimum.
- **When idle**: If Project B is idle, Project A can use 100% of CPU — full borrowing.

**Pros**: Simplest configuration. Automatically handles borrowing. Zero overhead when no contention.
**Cons**: No hard ceiling — a single project can monopolize all cores when alone, which may be undesirable if the agent itself needs CPU.

#### Option B: `cpu.weight` + `cpu.max` (proportional sharing + hard ceiling) — RECOMMENDED

**How it works**: Combines `cpu.weight` for proportional sharing with `cpu.max` for a hard bandwidth ceiling.

- `cpu.weight`: Proportional distribution under contention (same as Option A).
- `cpu.max` (format `$MAX $PERIOD`, default `max 100000`): Hard limit in microseconds. Example: `400000 100000` means 400ms of CPU time per 100ms period = 4 CPU cores maximum.
- `cpu.max.burst` (range 0–$MAX, default 0): Allows temporary spikes above `cpu.max` using accumulated credits from periods of underutilization.

**Configuration** for Project A (2 cores reserved on an 8-core node):

```
echo 250 > /sys/fs/cgroup/.../project-A/cpu.weight
echo "800000 100000" > /sys/fs/cgroup/.../project-A/cpu.max     # 8 cores max (full node)
echo "200000" > /sys/fs/cgroup/.../project-A/cpu.max.burst       # Allow burst credits
```

The `cpu.max` is set to the full node capacity (or a fraction like 80%) as a safety net, not as the primary enforcement. The primary enforcement is through `cpu.weight` under contention.

**Behavior**:
- **Under contention**: `cpu.weight` distributes proportionally — Project A gets its guaranteed 2 cores.
- **When idle**: Project A can burst up to `cpu.max` limit (e.g., the full node), borrowing idle resources.
- **Safety net**: Even when alone, a project cannot exceed `cpu.max`, leaving headroom for the node agent.

**Note**: cgroup v2 has **no `cpu.min` file**. Unlike memory, the CPU controller does not offer an absolute guarantee — only proportional weight. This is acceptable because `cpu.weight` under contention naturally provides proportional guarantees, and AI agent workloads are typically CPU-intensive, making contention the common case.

**Pros**: Borrowing + safety net. `cpu.max.burst` handles short spikes gracefully. Weight-based sharing is fair under contention.
**Cons**: Slightly more configuration than Option A. `cpu.max` must be tuned per node.

#### Option C: `cpu.max` only (hard bandwidth limit)

**How it works**: Only uses `cpu.max` to set a hard bandwidth limit. No proportional sharing.

```
echo "200000 100000" > /sys/fs/cgroup/.../project-A/cpu.max   # 2 cores max
```

**Behavior**:
- **Under contention**: Each project is capped at its reservation — no over-commitment.
- **When idle**: Project A is still capped at 2 cores. Idle resources from Project B go unused.

**Pros**: Simplest mental model. Predictable, no surprises.
**Cons**: **Wastes idle resources** — directly contradicts the soft-limit-with-borrowing requirement. Rejected.

#### Decision: Option B (`cpu.weight` + `cpu.max`)

Proportional sharing via `cpu.weight` handles the common case (guaranteed minimums under contention, full borrowing when idle). `cpu.max` provides a safety net to prevent any single project from consuming 100% of node resources, leaving headroom for the node agent process itself.

---

### 4.2 Memory Enforcement

Memory enforcement must provide a soft guarantee (protected from reclaim), allow borrowing of idle memory, throttle before killing, and have a hard OOM ceiling.

#### Option A: `memory.max` only (hard OOM limit)

**How it works**: `memory.max` (default `max`) sets an absolute ceiling. When a cgroup's usage reaches this limit, the cgroup-local OOM killer is invoked — killing processes within the cgroup only, not system-wide.

```
echo 4294967296 > /sys/fs/cgroup/.../project-A/memory.max   # 4 GB hard limit
```

**Behavior**:
- **At limit**: Processes are OOM-killed immediately.
- **Below limit**: No restrictions.

**Pros**: Simple. Strong isolation — a runaway project cannot crash the entire node.
**Cons**: No borrowing (project is capped at its reservation). No throttling before kill — abrupt OOM deaths. Rejected.

#### Option B: `memory.low` + `memory.max` (soft guarantee + hard limit)

**How it works**: Adds `memory.low` (best-effort protection, default 0) to provide a soft reservation.

- `memory.low`: The kernel avoids reclaiming memory from this cgroup when usage is below this threshold and ancestors are also below their boundaries. This is the "guaranteed minimum."
- `memory.max`: Hard OOM ceiling (same as Option A).

```
echo 4294967296 > /sys/fs/cgroup/.../project-A/memory.low   # 4 GB soft guarantee
echo 8589934592 > /sys/fs/cgroup/.../project-A/memory.max   # 8 GB hard limit
```

**Behavior**:
- **Below `memory.low`**: Memory is protected from reclaim.
- **Between `memory.low` and `memory.max`**: Subject to normal reclaim pressure.
- **At `memory.max`**: OOM-killed.

**Pros**: Guaranteed minimum + some borrowing up to `memory.max`.
**Cons**: No throttling — jumps directly from normal operation to OOM kill. For memory-hungry AI workloads, this can be too abrupt.

#### Option C: `memory.low` + `memory.high` + `memory.max` (full layered model) — RECOMMENDED

**How it works**: Adds `memory.high` (throttle threshold, default `max`) as a middle layer between the soft guarantee and the hard kill.

- `memory.low`: Soft guarantee (protected from reclaim). Set to the project's reserved RAM.
- `memory.high`: Throttle threshold. When exceeded, the kernel heavily throttles allocations and applies aggressive reclaim pressure — but does **not** invoke the OOM killer. This creates back-pressure, slowing down the offending project without killing it.
- `memory.max`: Hard OOM ceiling. Only invoked if throttling at `memory.high` cannot bring usage below the limit.

**Configuration** for a project with 4 GB reserved RAM:

```
echo 4294967296  > /sys/fs/cgroup/.../project-A/memory.low    # 4 GB soft guarantee
echo 6442450944  > /sys/fs/cgroup/.../project-A/memory.high   # 6 GB throttle threshold
echo 8589934592  > /sys/fs/cgroup/.../project-A/memory.max    # 8 GB hard OOM limit
```

**Behavior**:
- **Below 4 GB (`memory.low`)**: Protected from reclaim. This is the project's guaranteed reservation.
- **4–6 GB (between `low` and `high`)**: Subject to normal reclaim. The project is borrowing idle memory.
- **6–8 GB (between `high` and `max`)**: Heavily throttled. Allocation slows down, kernel aggressively reclaims pages. The project is warned to reduce usage.
- **Above 8 GB (`memory.max`)**: Cgroup-local OOM killer invokes. Processes within this cgroup are killed.

**Note on `memory.min`**: cgroup v2 also provides `memory.min` (hard guarantee, default 0), which absolutely prevents reclaim below the threshold — stronger than `memory.low`. However, `memory.min` across many cgroups can over-commit physical memory, fragmenting the memory pool. `memory.low` (best-effort) is sufficient for orthanc's use case because the node's total `memory.low` should not exceed physical RAM.

**Pros**: Graceful degradation from normal → throttled → killed. Borrowing is natural (use idle memory, give it back under pressure). Throttling prevents abrupt OOM kills for transient spikes.
**Cons**: More configuration. `memory.high` tuning (how much above `memory.low`?) requires judgment.

#### Decision: Option C (`memory.low` + `memory.high` + `memory.max`)

The full layered model provides the best match for soft limits with borrowing. The throttle-before-kill behavior of `memory.high` is critical for AI agent workloads where a brief memory spike during inference should not immediately kill the process.

---

### 4.3 Disk I/O Enforcement

Disk I/O enforcement must prevent one project's heavy I/O (e.g., large git clones) from starving another project's disk access.

#### Option A: `io.weight` only (proportional sharing)

**How it works**: `io.weight` (range 1–10000, default 100) controls proportional I/O time distribution among sibling cgroups. Format: `default 100` with optional per-device overrides `$MAJ:$MIN $WEIGHT`.

```
echo "default 200" > /sys/fs/cgroup/.../project-A/io.weight
```

**Behavior**:
- **Under contention**: I/O time is divided proportionally by weight.
- **When idle**: A project can use the full disk bandwidth.

cgroup v2's I/O controller provides **unified accounting**: buffered writes, metadata operations, swap I/O, and direct I/O are all tracked under the same cgroup. This is a major improvement over cgroup v1, which only tracked direct I/O in the `blkio` controller.

**Pros**: Simple. Handles borrowing automatically. Unified accounting.
**Cons**: No hard ceiling for noisy-neighbor scenarios.

#### Option B: `io.weight` + `io.max` (proportional + hard bandwidth caps) — RECOMMENDED

**How it works**: Adds `io.max` for hard per-device bandwidth limits.

- `io.weight`: Proportional sharing (same as Option A).
- `io.max` (per-device): Hard limits on read/write bytes-per-second and IOPS. Format: `$MAJ:$MIN rbps=$BYTES wbps=$BYTES riops=$OPS wiops=$OPS`. The special value `max` removes a limit.

```
echo "default 200" > /sys/fs/cgroup/.../project-A/io.weight
echo "8:0 rbps=104857600 wbps=52428800" > /sys/fs/cgroup/.../project-A/io.max   # 100MB/s read, 50MB/s write on device 8:0
```

**Note**: `io.latency` is a more sophisticated mechanism that throttles peers when a protected workload's latency target is exceeded. It is deferred for a future iteration — it requires per-device tuning and is better suited for database workloads than AI agent tasks.

**Pros**: Proportional sharing + hard caps for noisy neighbors. Comprehensive I/O accounting.
**Cons**: `io.max` requires knowing the device major:minor numbers. Per-device configuration adds complexity.

#### PID Limits: `pids.max`

In addition to I/O enforcement, the `pids.max` controller provides fork bomb protection:

```
echo 512 > /sys/fs/cgroup/.../project-A/pids.max
```

When the limit is reached, `fork()` / `clone()` returns `-EAGAIN`. This is essential for preventing a runaway agent from exhausting the system's PID space. The per-project limit should be generous (256–512) since AI agents may spawn multiple child processes.

#### Decision: Option B (`io.weight` + `io.max`) + `pids.max`

Proportional sharing handles the common case. `io.max` provides hard caps for noisy-neighbor protection on known devices. `pids.max` prevents fork bombs.

---

### 4.4 Disk Storage Enforcement

cgroup v2 **cannot** enforce disk space consumption — only I/O bandwidth (throughput and IOPS). Disk storage quotas require a separate mechanism.

#### Option A: XFS/ext4 Project Quotas (pre-provisioned, kernel-level)

**How it works**: Both XFS and ext4 (kernel 4.5+) support per-directory "project quotas." Each directory is assigned a numeric project ID, and hard/soft limits are set per project ID.

**Setup** (requires root):
1. Mount filesystem with `prjquota` option
2. Assign project IDs to directories via `/etc/projects` and `/etc/projid`
3. Set limits: `xfs_quota -x -c 'limit -p bhard=10g <project-id>' /mount`

**Enforcement**: Kernel-level — writes fail with `EDQUOT` when the quota is exceeded. Robust and transparent to user-space processes.

**Rootless feasibility**: **Poor at setup** (requires root for `quotactl()` syscall and project ID assignment). **Good at runtime** (enforcement is kernel-level, no agent privileges needed). Reading quota status is unprivileged.

**Pros**: Kernel-level enforcement (preventive, not reactive). No agent overhead. Battle-tested.
**Cons**: Requires privileged node setup. XFS-specific tooling.

#### Option B: Application-Level Monitoring (walkdir + cgroup.freeze)

**How it works**: The node agent periodically scans project directories using `walkdir`-based size calculation. When usage exceeds the quota:
1. Write `1` to `cgroup.freeze` to pause all processes in the project's cgroup
2. Log the quota violation
3. Unfreeze when the user cleans up data

**Rootless feasibility**: **Good** — fully rootless at both setup and runtime.

**Pros**: No privileged setup. Works on any filesystem.
**Cons**: **Reactive, not preventive** — there is a window between a write and the next check where disk usage can exceed the limit. Scanning large directories is expensive (100K files can take seconds). Freezing processes is disruptive.

#### Option C: Layered (quotas primary + monitoring fallback) — RECOMMENDED

**How it works**: Use filesystem project quotas when configured (kernel-level, preventive). Fall back to application-level monitoring when quotas are not available (detected at agent startup).

**Rejected alternatives**:
- **OverlayFS with size limits**: Requires root for kernel `mount()` — not viable rootless.
- **`fanotify` interception**: `FAN_OPEN_PERM` / `FAN_ACCESS_PERM` requires `CAP_SYS_ADMIN` — not rootless. Notification-only mode cannot block writes.

#### Decision: Option C (Layered)

Filesystem quotas provide the gold-standard kernel-level enforcement. Application-level monitoring provides degraded coverage when quotas aren't configured. The enrollment process should document quota setup as a recommended node prerequisite.

---

### 4.5 cgroup Management Approach

How does the node agent create and manage cgroup hierarchies?

#### Option A: `systemd-run --user` for everything

**How it works**: The agent invokes `systemd-run --user --scope -p MemoryMax=4G -- <command>` to create transient systemd scope units that wrap child processes. systemd manages cgroup lifecycle automatically.

**Limitation**: By default, unprivileged users only get `memory` and `pids` controllers delegated. The `cpu`, `cpuset`, and `io` controllers are **not** available unless a system administrator has explicitly configured controller delegation. Even with delegation, `systemd-run` properties cannot set all cgroup v2 control files (e.g., `memory.low`, `memory.high`, `io.weight` are not exposed as systemd properties).

**Pros**: Simple invocation. systemd manages cleanup.
**Cons**: Cannot set all control parameters. Requires systemd on the host. Controller availability limited.

#### Option B: Direct Filesystem Operations

**How it works**: The agent reads `/proc/self/cgroup` to discover its own cgroup path, creates child directories directly under it, and writes to control files:

```
mkdir /sys/fs/cgroup/.../orthanc-agent/project-{uuid}
echo "+cpu +memory +io +pids" > /sys/fs/cgroup/.../orthanc-agent/cgroup.subtree_control
echo "200" > /sys/fs/cgroup/.../orthanc-agent/project-{uuid}/cpu.weight
```

**Important constraint**: The **no internal process constraint** means a cgroup with controllers enabled in `cgroup.subtree_control` cannot have processes directly in it — they must be in leaf cgroups. The node agent process must be in a separate leaf cgroup (e.g., `orthanc-agent/agent/`) alongside the per-project leaf cgroups.

**Pros**: Full control over all control files. Zero dependencies. Transparent.
**Cons**: Must handle the no-internal-process constraint. Manual cleanup required.

#### Option C: Hybrid (systemd scope + direct fs for children) — RECOMMENDED

**How it works**:
1. The node agent starts within a systemd user scope (via `systemd-run --user --scope -p Delegate=yes` or a user-level `.service` unit with `Delegate=yes`). This gives the agent a delegated cgroup subtree.
2. The agent reads `/proc/self/cgroup` to discover its cgroup path.
3. Within the delegated subtree, the agent creates child cgroups directly via filesystem operations for per-project isolation.

This combines systemd's lifecycle management (the agent's top-level scope is cleaned up when the agent exits) with the flexibility of direct cgroup manipulation (full access to all control files).

**Prerequisite** (one-time, requires root):

```ini
# /etc/systemd/system/user@.service.d/delegate.conf
[Service]
Delegate=cpu cpuset io memory pids
```

Then: `sudo systemctl daemon-reload`

This configures systemd to delegate the `cpu`, `cpuset`, `io`, `memory`, and `pids` controllers to user sessions. Without this, only `memory` and `pids` are available by default.

#### Option D: `cgroups-rs` Crate

**How it works**: Use the `cgroups-rs` crate (0.4.x, maintained by Kata Containers) for cgroup management.

```rust
let cg = CgroupBuilder::new("project-A")
    .memory().memory_hard_limit(4 * 1024 * 1024 * 1024).done()
    .build(Box::new(V2::new()));
```

**Cons**: OCI-container-centric API that doesn't map cleanly to orthanc's project isolation model. 0.x semver (no stability guarantees). Brings `zbus` dependency (async runtime concerns). 20 open issues suggest incomplete development.

#### Decision: Option C (Hybrid)

systemd manages the agent's top-level scope. Direct filesystem operations give full control over per-project cgroups. This approach has zero runtime dependencies beyond the kernel, and the one-time root setup is a documented node prerequisite.

---

### 4.6 Process Placement

How are child processes placed into the correct project cgroup?

#### Option A: `pre_exec` with raw `libc` syscalls — RECOMMENDED

**How it works**: Rust's `CommandExt::pre_exec` (unsafe) schedules a closure to run in the child process after `fork()` but before `exec()`. The closure writes `"0\n"` (meaning "current PID") to the target cgroup's `cgroup.procs` file.

```rust
use std::os::unix::process::CommandExt;

let cgroup_procs = format!("/sys/fs/cgroup/.../project-{}/cgroup.procs", project_id);

unsafe {
    cmd.pre_exec(move || {
        // Use raw libc calls — guaranteed async-signal-safe
        let path = std::ffi::CString::new(cgroup_procs.as_bytes())?;
        let fd = libc::open(path.as_ptr(), libc::O_WRONLY);
        if fd < 0 { return Err(std::io::Error::last_os_error()); }
        let buf = b"0\n";
        let written = libc::write(fd, buf.as_ptr() as *const libc::c_void, buf.len());
        libc::close(fd);
        if written < 0 { return Err(std::io::Error::last_os_error()); }
        Ok(())
    });
}
```

**Race window**: Between `fork()` and the `pre_exec` closure executing, the child briefly exists in the parent's cgroup. This window is microseconds — negligible for AI agent processes that run minutes to hours.

**Why raw `libc`**: The `pre_exec` closure runs in a post-fork environment where only async-signal-safe functions are allowed. `libc::open`/`libc::write`/`libc::close` are POSIX async-signal-safe. Using `std::fs::write` could trigger Rust's allocator, which is not guaranteed safe.

**Pros**: Stable Rust APIs. Small race window. Well-understood pattern.
**Cons**: Requires `unsafe`. Race window exists (microseconds).

#### Option B: Post-spawn PID Write

**How it works**: Spawn the child normally, then write its PID to `cgroup.procs`:

```rust
let child = Command::new("agent").spawn()?;
std::fs::write(format!(".../cgroup.procs"), child.id().to_string())?;
```

**Pros**: No `unsafe` code.
**Cons**: Larger race window (child may run for some time before being moved). If the child exits quickly, the PID write may fail.

#### Option C: `clone3()` + `CLONE_INTO_CGROUP` (kernel 5.7+)

**How it works**: The `clone3()` syscall with `CLONE_INTO_CGROUP` atomically creates the child process in the target cgroup. **Zero race condition**.

**Cons**: The Rust `clone3` crate (0.2.x) is immature (39% documented, uncertain maintenance). Using `clone3()` directly requires managing the child process lifecycle manually (no `Command` abstraction). Requires kernel 5.7+ (June 2020).

**Future**: When the Rust ecosystem matures, migrating from `pre_exec` to `clone3` is straightforward and eliminates the race window entirely.

#### Decision: Option A (`pre_exec`)

The microsecond race window is irrelevant for long-running AI agent processes. `pre_exec` uses stable, well-understood Rust APIs. Migration to `clone3` is planned for when the ecosystem matures.

---

### 4.7 Platform Strategy

How does the system behave on non-Linux platforms?

#### Option A: Linux-only, others degrade — RECOMMENDED

**Linux** (production): Full cgroup v2 enforcement via `CgroupEnforcer`.

**macOS** (developer workstation): No cgroup equivalent. `setrlimit`/`getrlimit` is per-process only and cannot aggregate usage across a group of processes. `RLIMIT_RSS` is often ignored by the macOS kernel. `sandbox-exec` is deprecated and is a security sandbox, not a resource controller.

**Windows** (developer workstation): Job Objects are the closest equivalent — they support CPU rate control (`JobObjectCpuRateControlInformation`), memory limits (`JOB_OBJECT_LIMIT_JOB_MEMORY`), and process count limits (`JOB_OBJECT_LIMIT_ACTIVE_PROCESS`). However, they lack the nuanced soft-limit/throttle model (no `memory.high` equivalent — limits are hard-kill) and have no I/O proportional sharing.

**Non-Linux platforms**: `NoopEnforcer` — logs a warning at startup, does not enforce limits, returns `None` for resource usage stats.

```rust
pub trait ResourceEnforcer: Send + Sync {
    /// Create a resource sandbox for a project with the given limits.
    fn create_project_sandbox(&self, project_id: &str, limits: &ResourceLimits) -> Result<()>;

    /// Place a process into a project's sandbox.
    fn add_process(&self, project_id: &str, pid: u32) -> Result<()>;

    /// Read current resource usage for a project.
    fn read_usage(&self, project_id: &str) -> Result<Option<ResourceUsage>>;

    /// Remove a project's sandbox and kill any remaining processes.
    fn remove_project_sandbox(&self, project_id: &str) -> Result<()>;
}
```

#### Option B: Linux + Windows Job Objects

Adds `JobObjectEnforcer` for Windows behind the same `ResourceEnforcer` trait. Covers CPU and memory hard limits but not soft limits or I/O proportional sharing.

**Cons**: Disproportionate implementation effort for developer workstations. No soft-limit model.

#### Option C: Full Cross-Platform

Implement enforcement on all platforms using platform-specific mechanisms.

**Cons**: macOS has no viable mechanism for process-group resource control. Effort is not justified.

#### Decision: Option A (Linux-only, others degrade)

Production nodes are Linux servers. Implementing enforcement on macOS/Windows provides minimal value for significant effort. The `ResourceEnforcer` trait allows adding platform support later if needed.

---

### 4.8 Rust Implementation Strategy

How is cgroup management implemented in Rust?

#### Option A: Direct Filesystem Operations via `std::fs` — RECOMMENDED

The cgroup v2 filesystem API is intentionally simple — flat files designed to be managed by shell scripts. A small `cgroup` module (~200–300 lines) encapsulates all operations:

```rust
pub struct CgroupManager {
    base_path: PathBuf,  // e.g., /sys/fs/cgroup/.../orthanc-agent
}

impl CgroupManager {
    /// Discover the agent's cgroup path from /proc/self/cgroup
    pub fn new() -> Result<Self>;

    /// Create a project cgroup with resource limits
    pub fn create_project(&self, project_id: &str, limits: &ResourceLimits) -> Result<()> {
        let path = self.base_path.join(format!("project-{}", project_id));
        fs::create_dir_all(&path)?;

        // Enable controllers in parent
        fs::write(self.base_path.join("cgroup.subtree_control"), "+cpu +memory +io +pids")?;

        // CPU: weight + max
        fs::write(path.join("cpu.weight"), format!("{}", limits.cpu_weight))?;
        if let Some(max) = limits.cpu_max_us {
            fs::write(path.join("cpu.max"), format!("{} 100000", max))?;
        }

        // Memory: low + high + max
        fs::write(path.join("memory.low"), format!("{}", limits.memory_low_bytes))?;
        fs::write(path.join("memory.high"), format!("{}", limits.memory_high_bytes))?;
        fs::write(path.join("memory.max"), format!("{}", limits.memory_max_bytes))?;

        // I/O weight
        fs::write(path.join("io.weight"), format!("default {}", limits.io_weight))?;

        // PID limit
        fs::write(path.join("pids.max"), format!("{}", limits.pids_max))?;

        Ok(())
    }

    /// Move a process into a project's cgroup
    pub fn add_process(&self, project_id: &str, pid: u32) -> Result<()>;

    /// Remove a project's cgroup (kill remaining processes first)
    pub fn remove_project(&self, project_id: &str) -> Result<()>;

    /// Read resource usage stats from cgroup control files
    pub fn read_stats(&self, project_id: &str) -> Result<ResourceStats>;
}
```

**Pros**: Zero additional dependencies. Full transparency. Easy to test (mock filesystem or use tmpfs). No API stability concerns from third-party crates.
**Cons**: Must handle error conditions manually (controller not available, permission denied). Must parse stat files manually.

#### Option B: `cgroups-rs` Crate

Version 0.4.x (maintained by Kata Containers, Apache-2.0). Provides a builder pattern API:

```rust
let cg = CgroupBuilder::new("project-A")
    .memory().memory_hard_limit(4 * GB).done()
    .pid().maximum_number_of_processes(MaxValue::Value(256)).done()
    .build(Box::new(V2::new()));
```

**Cons**: OCI-container-centric API. 0.x semver (no stability guarantees). Brings `zbus` dependency for systemd integration (async runtime concerns). 20 open issues. The API does not expose `memory.low` or `memory.high` directly.

#### Decision: Option A (Direct filesystem operations)

The cgroup v2 filesystem interface is intentionally simple. A Rust wrapper adds complexity without proportional benefit. Direct operations are transparent, testable, and fully under our control.

---

## 5. Decision (Recommended Design)

### Full Tier (with root delegation)

| Resource | Guaranteed Minimum | Burst Mechanism | Hard Ceiling | Mechanism |
|----------|-------------------|-----------------|--------------|-----------|
| CPU | `cpu.weight` (proportional under contention) | Idle resources available automatically | `cpu.max` (bandwidth limit) | cgroup `cpu.weight`, `cpu.max`, `cpu.max.burst` |
| Memory | `memory.low` (best-effort reclaim protection) | Use idle memory up to `memory.high` | `memory.max` (OOM kill) | cgroup `memory.low`, `memory.high`, `memory.max` |
| Disk I/O | `io.weight` (proportional under contention) | Full bandwidth when idle | `io.max` (per-device caps) | cgroup `io.weight`, `io.max` |
| Disk Storage | XFS/ext4 project quotas (kernel-level) | N/A (hard quota) | `EDQUOT` on exceed | Filesystem quotas |
| PIDs | — | — | `pids.max` (fork bomb protection) | cgroup `pids.max` |

### Rootless Tier (default — no root access)

| Resource | Mechanism | Enforcement Quality | Borrowing | Notes |
|----------|-----------|-------------------|-----------|-------|
| CPU | `sched_setaffinity()` + `nice()` | **Hard** (kernel, core pinning) | **No** | Whole-core assignment only. `nice()` for shared-core priority. |
| Memory | cgroup `memory.low/high/max` | **Hard** (kernel) | **Yes** | Full layered model. Works rootless out of the box. |
| Disk I/O | `ionice` / `ioprio_set()` | **Soft** (priority hint) | N/A | Scheduling priority only. No hard bandwidth limit. |
| Disk Storage | `walkdir` + `cgroup.freeze` | **Soft** (reactive) | N/A | Polling gap. Not preventive. |
| PIDs | cgroup `pids.max` | **Hard** (kernel) | N/A | Works rootless out of the box. |

### Cross-cutting decisions

**Management**: Hybrid — systemd user scope for agent lifecycle + direct filesystem operations for per-project cgroups (§4.5 Option C).

**Process placement**: `pre_exec` with raw `libc` syscalls (§4.6 Option A). Future migration to `clone3` + `CLONE_INTO_CGROUP`.

**CPU pinning** (rootless): `libc::sched_setaffinity()` in the `pre_exec` hook — same call site as cgroup placement.

**Platform**: Linux-only enforcement; non-Linux degrades via `NoopEnforcer` (§4.7 Option A).

**Implementation**: Direct `std::fs` operations in a `CgroupManager` module (~200–300 lines) (§4.8 Option A).

## 6. Architecture

### 6.1 `ResourceEnforcer` Trait

```rust
/// Platform-agnostic trait for project resource isolation.
/// Linux: CgroupEnforcer (full enforcement via cgroup v2)
/// Non-Linux: NoopEnforcer (logs warning, no enforcement)
pub trait ResourceEnforcer: Send + Sync {
    /// Create a resource sandbox for a project.
    /// Called at enrollment time when reserved_resources are known.
    fn create_project_sandbox(
        &self,
        project_id: &str,
        limits: &ResourceLimits,
    ) -> Result<(), EnforcerError>;

    /// Place a child process into a project's sandbox.
    /// Called via pre_exec when spawning Uruk task processes.
    fn add_process(
        &self,
        project_id: &str,
        pid: u32,
    ) -> Result<(), EnforcerError>;

    /// Read current resource usage for a project.
    /// Called during heartbeat to populate ResourceUsage proto.
    fn read_usage(
        &self,
        project_id: &str,
    ) -> Result<Option<ResourceUsage>, EnforcerError>;

    /// Remove a project's sandbox and terminate remaining processes.
    /// Called on unenrollment or agent shutdown.
    fn remove_project_sandbox(
        &self,
        project_id: &str,
    ) -> Result<(), EnforcerError>;

    /// Check if enforcement is available on this platform/configuration.
    fn is_available(&self) -> bool;
}
```

### 6.2 `CgroupEnforcer` (Linux)

Implements `ResourceEnforcer` using cgroup v2 filesystem operations:

1. **`new()`**: Read `/proc/self/cgroup` to discover the agent's cgroup path. Verify that required controllers (`cpu`, `memory`, `io`, `pids`) are available via `cgroup.controllers`. If not, log a warning and return `NoopEnforcer` instead.
2. **`create_project_sandbox()`**: Create `project-{uuid}` directory under the agent's cgroup. Enable controllers in `cgroup.subtree_control`. Write limit files (`cpu.weight`, `memory.low`, etc.).
3. **`add_process()`**: Write PID to `project-{uuid}/cgroup.procs`. For task spawning, this is done via `pre_exec` in the child process (writing `"0"` for self).
4. **`read_usage()`**: Parse `cpu.stat` (usage_usec, system_usec), `memory.current`, `memory.stat`, `io.stat` into `ResourceUsage` proto fields.
5. **`remove_project_sandbox()`**: Kill remaining processes (write `1` to `cgroup.kill` if available, kernel 5.14+, otherwise iterate `cgroup.procs` and send SIGKILL). Wait for processes to exit. Remove cgroup directory (`rmdir`).

### 6.3 `NoopEnforcer` (non-Linux)

Logs a warning at startup: `"Resource enforcement not available on this platform. Limits will not be enforced."` Returns `Ok(())` for all mutation operations and `Ok(None)` for `read_usage()`. `is_available()` returns `false`.

### 6.4 cgroup Hierarchy Layout

```
/sys/fs/cgroup/user.slice/user-1000.slice/user@1000.service/
└── orthanc-agent.scope/              # Systemd user scope (Delegate=yes)
    ├── cgroup.subtree_control         # "+cpu +memory +io +pids"
    ├── agent/                         # Leaf cgroup for the agent process itself
    │   └── cgroup.procs              # Agent PID (moved here to satisfy no-internal-process constraint)
    ├── project-{uuid-A}/             # Project A's resource sandbox
    │   ├── cpu.weight                # Proportional CPU share
    │   ├── cpu.max                   # Hard CPU ceiling
    │   ├── memory.low                # Soft memory guarantee
    │   ├── memory.high               # Memory throttle threshold
    │   ├── memory.max                # Hard OOM limit
    │   ├── io.weight                 # Proportional I/O share
    │   ├── pids.max                  # Fork bomb protection
    │   └── cgroup.procs             # PIDs of Project A's tasks
    └── project-{uuid-B}/             # Project B's resource sandbox
        └── ...                       # Same structure
```

### 6.5 Integration Points in Node Agent Lifecycle

| Phase | Existing Code | cgroup v2 Action |
|-------|--------------|------------------|
| **Enrollment** | `credential.rs:52-102` (save credentials + reserved_resources) | Call `enforcer.create_project_sandbox(project_id, limits)` with limits derived from `reserved_resources` |
| **Task Spawn** | Future: `TaskService::AssignTask` handler | Use `pre_exec` to call `enforcer.add_process(project_id, pid)` before exec |
| **Heartbeat** | `heartbeat.rs:149-159` (builds `HeartbeatRequest`) | Call `enforcer.read_usage(project_id)` and populate `ResourceUsage` proto fields (currently sends `None`) |
| **Shutdown/Drain** | `shutdown.rs:50-105` + `heartbeat.rs:187-196` | Call `enforcer.remove_project_sandbox(project_id)` during decommission, after `credential_store.remove()` |

### 6.6 Observability Design

Resource limit violations are detected and logged as follows:

- **OOM kills**: Monitor `memory.events` file for `oom_kill` counter changes. The heartbeat loop can check this file each cycle and log when the counter increments: `WARN project={project_id} event=oom_kill count={delta}`.
- **CPU throttling**: Read `cpu.stat` for `nr_throttled` and `throttled_usec`. Log when throttling is significant: `INFO project={project_id} event=cpu_throttled periods={nr_throttled} duration_us={throttled_usec}`.
- **Memory pressure**: Read `memory.pressure` for PSI (Pressure Stall Information) metrics. Log when `some avg10` exceeds a threshold.
- **I/O throttling**: Detected indirectly via `io.pressure` PSI metrics.

All violation logs include the `project_id` field for correlation. Logs MUST NOT include process memory contents, command-line arguments, or environment variables (which may contain secrets like API keys).

## 7. Prerequisites & Deployment

### Deployment Model: Rootless Environments

Production nodes run in **rootless environments** (VMs or containers where the agent has no root access). The node agent cannot install systemd drop-ins, configure filesystem quotas, or modify kernel parameters. This is a hard constraint that shapes the entire enforcement strategy.

### Rootless Enforcement Summary

The following table summarizes **every enforcement mechanism** available per resource dimension, whether it requires root, the type of enforcement it provides, and whether it supports idle resource borrowing.

#### CPU

| Mechanism | Root Required? | Enforcement | Borrowing | Fractional Cores | Notes |
|-----------|---------------|-------------|-----------|-----------------|-------|
| `cpu.weight` + `cpu.max` (cgroup) | **Yes** (delegation) | Hard (kernel) | Yes | Yes | Gold standard — requires `Delegate=cpu` |
| `sched_setaffinity()` (CPU pinning) | **No** | **Hard (kernel)** | No | No (whole cores only) | Available rootless for same-UID children. Pins processes to specific cores. |
| `nice()` / `setpriority()` | **No** | Soft (priority hint) | N/A | N/A | Adjusts CFS scheduler priority (nice 0–19). No hard limit — project still gets CPU if available. |
| `RLIMIT_CPU` via `setrlimit` | **No** | Hard (kills) | No | N/A | Cumulative CPU seconds — sends SIGXCPU then SIGKILL. Kills long-running processes, not suitable for AI agents. |
| Application-level monitoring | **No** | Soft (reactive) | N/A | Yes | Poll `/proc/{pid}/stat`, aggregate per project, SIGSTOP on exceed. Polling gap allows bursts. |

**Rootless recommendation**: `sched_setaffinity()` for hard CPU isolation (pin each project's processes to their reserved cores). Combine with `nice()` for priority differentiation within shared cores when fractional allocation is needed. Request platform-level `Delegate=cpu` for the ideal solution.

**`sched_setaffinity()` details**: An unprivileged process can set the CPU affinity of any process with the same UID. Since the node agent spawns all child processes, it can pin them to specific cores using `libc::sched_setaffinity()`. Example: on an 8-core node, Project A (2 cores) is pinned to cores 0–1, Project B (4 cores) to cores 2–5, leaving cores 6–7 for the agent and headroom.

**Trade-off vs cgroup `cpu.weight`**: Core pinning provides hard isolation but **no borrowing** — if Project B is idle, Project A cannot use cores 2–5. This wastes idle resources. For oversubscribed nodes (total reservations < total cores), some cores may go unassigned and available as a shared pool.

#### Memory

| Mechanism | Root Required? | Enforcement | Borrowing | Notes |
|-----------|---------------|-------------|-----------|-------|
| `memory.low` + `memory.high` + `memory.max` (cgroup) | **No** | **Hard (kernel)** | **Yes** | `memory` controller delegated by default. Full layered model works rootless. |

**Rootless status**: **Fully available.** This is the most critical enforcement dimension and it works out of the box. No action needed.

#### Disk I/O

| Mechanism | Root Required? | Enforcement | Borrowing | Notes |
|-----------|---------------|-------------|-----------|-------|
| `io.weight` + `io.max` (cgroup) | **Yes** (delegation) | Hard (kernel) | Yes | Requires `Delegate=io` |
| `ionice` / `ioprio_set()` | **No** | Soft (priority hint) | N/A | Sets I/O scheduling class and priority. "Best-effort" class available rootless. No hard limit — only affects scheduling order. |
| Application-level monitoring | **No** | Soft (reactive) | N/A | Poll `/proc/{pid}/io` for read/write bytes, SIGSTOP on exceed. Polling gap. |

**Rootless recommendation**: `ionice` (via `ioprio_set()` syscall) for best-effort I/O priority differentiation. Set lower-priority projects to higher nice I/O values. This is a weak mechanism — it only affects scheduling order under contention, not bandwidth. Request platform-level `Delegate=io` for hard enforcement.

#### Disk Storage

| Mechanism | Root Required? | Enforcement | Preventive? | Notes |
|-----------|---------------|-------------|-------------|-------|
| XFS/ext4 project quotas | **Yes** | Hard (kernel) | Yes | Requires root for `quotactl()` and project ID assignment |
| `walkdir` monitoring + `cgroup.freeze` | **No** | Soft (reactive) | **No** (polling gap) | Periodically scan project directories, freeze cgroup on exceed |

**Rootless recommendation**: Application-level monitoring with `walkdir`-based scanning (e.g., every 30 seconds). When a project exceeds its storage quota, freeze its cgroup (`cgroup.freeze = 1`). This is reactive, not preventive — a burst of writes can exceed the quota before the next scan.

#### PIDs / Fork Bomb Protection

| Mechanism | Root Required? | Enforcement | Notes |
|-----------|---------------|-------------|-------|
| `pids.max` (cgroup) | **No** | **Hard (kernel)** | `pids` controller delegated by default. Works rootless. |

**Rootless status**: **Fully available.** No action needed.

### Enforcement Tiers

The agent probes available capabilities at startup and operates at the highest tier possible:

| Tier | Requirements | CPU | Memory | Disk I/O | Disk Storage | PIDs |
|------|-------------|-----|--------|----------|-------------|------|
| **Full** | Root-delegated `cpu` + `io` controllers + filesystem quotas | `cpu.weight` + `cpu.max` (kernel, borrowing) | `memory.low/high/max` (kernel) | `io.weight` + `io.max` (kernel) | Filesystem quotas (kernel, preventive) | `pids.max` (kernel) |
| **Rootless** (default) | No root access | `sched_setaffinity` (kernel, no borrowing) + `nice` (soft) | `memory.low/high/max` (kernel) | `ionice` (soft, priority only) | `walkdir` monitoring (reactive) | `pids.max` (kernel) |
| **None** | No cgroup v2 or non-Linux | No enforcement | No enforcement | No enforcement | No enforcement | No enforcement |

### Kernel Requirements

- **Minimum**: Linux kernel 5.2+ for full cgroup v2 support (unified hierarchy)
- **Recommended**: Linux kernel 5.7+ for `clone3` + `CLONE_INTO_CGROUP` (future migration)
- **Optional**: Linux kernel 5.14+ for `cgroup.kill` (efficient mass process termination)

### Controller Delegation Setup (self-managed nodes only)

For self-managed nodes where root access is available, the following upgrades a node from "Rootless" tier to "Full" tier:

```bash
sudo mkdir -p /etc/systemd/system/user@.service.d
sudo tee /etc/systemd/system/user@.service.d/delegate.conf <<EOF
[Service]
Delegate=cpu cpuset io memory pids
EOF
sudo systemctl daemon-reload
```

### Enrollment-Time Capability Probing

The node agent probes available enforcement capabilities at startup:

1. **cgroup v2 available**: Check if `/sys/fs/cgroup/cgroup.controllers` exists and is readable
2. **Discover delegated controllers**: Read `cgroup.controllers` for the agent's own cgroup. Record which of `cpu`, `memory`, `io`, `pids` are listed.
3. **Subtree control writable**: Attempt to enable available controllers in `cgroup.subtree_control`
4. **Probe `sched_setaffinity()`**: Verify the agent can set CPU affinity on a test child process (same UID check)
5. **Determine enforcement tier**: Full (all cgroup controllers + filesystem quotas), Rootless (memory + pids cgroup, CPU pinning, ionice, walkdir monitoring), or None
6. **Report in heartbeat**: Include an `enforcement_tier` field and a `capabilities` bitmask so the control plane and UI can show which nodes have which enforcement capabilities

If cgroup v2 is not available at all, the agent falls back to `NoopEnforcer` (Tier "None").

## 8. Consequences

### Positive

- **Memory isolation works rootless**: The most critical enforcement dimension (memory) is fully available without root. `memory.low/high/max` provides kernel-level protection with soft limits, throttling, and OOM containment — all out of the box.
- **PID limits work rootless**: Fork bomb protection via `pids.max` is fully available without root.
- **CPU pinning works rootless**: `sched_setaffinity()` provides hard kernel-level CPU isolation without root — each project's processes are physically confined to their assigned cores.
- **OOM containment**: Memory OOM kills are scoped to the offending project's cgroup — not system-wide. Other projects and the node agent are unaffected.
- **Graceful tier degradation**: The agent probes capabilities at startup and operates at the best available tier. Self-managed nodes with root get full cgroup enforcement with borrowing; rootless nodes get memory + CPU pinning + PID limits; non-Linux nodes get logging-only.
- **Observability**: Resource violations are logged with project identifiers, enabling diagnosis of resource contention issues.

### Negative

- **No CPU borrowing in rootless environments**: `sched_setaffinity()` provides hard CPU isolation but **no borrowing** — idle cores from other projects cannot be used. This wastes resources when only one project is active. The cgroup `cpu.weight` mechanism (which supports borrowing) requires root-level controller delegation.
- **Disk I/O enforcement is weak rootless**: `ionice` only adjusts I/O scheduling priority — it does not provide hard bandwidth limits. A project doing heavy disk I/O can still impact siblings, just with lower scheduling priority.
- **Disk storage enforcement is reactive rootless**: `walkdir`-based monitoring has a polling gap — a burst of writes can exceed the quota before the next scan. Preventive kernel-level quotas (XFS/ext4) require root.
- **Linux-only enforcement**: macOS and Windows nodes operate without resource isolation. This is acceptable for developer workstations.

### Risks

- **CPU fragmentation with core pinning**: On nodes with few cores (e.g., 4-core), assigning whole cores to projects leaves little room for the agent itself and limits flexibility. Mitigation: reserve at least 1 core for the agent; use `nice()` for projects sharing cores when fractional allocation is needed.
- **Disk quota gap**: Without filesystem quotas, a burst of writes can exceed the quota between scans. Mitigation: frequent scan intervals (e.g., 30 seconds) and `cgroup.freeze` to pause offending projects immediately upon detection.
- **`memory.low` is best-effort**: Under extreme memory pressure, the kernel may reclaim memory below the `memory.low` threshold. This is rare in practice but means the guarantee is not absolute. Mitigation: `memory.max` provides a hard OOM ceiling.
- **Platform delegation request**: Full cgroup enforcement (CPU borrowing, I/O bandwidth) requires the platform operator to enable `Delegate=cpu io`. This is outside the agent's control and depends on the hosting provider's willingness to support it.

## 9. Future Work

- **`clone3()` + `CLONE_INTO_CGROUP`**: Migrate from `pre_exec` to `clone3` for zero-race atomic process placement when the Rust ecosystem matures (kernel 5.7+ already supports this).
- **Windows Job Objects**: If Windows nodes become production targets, implement `JobObjectEnforcer` behind the `ResourceEnforcer` trait for CPU and memory hard limits.
- **Enrollment-time project budget enforcement**: Separate RFC for control-plane-side project budget limits (maximum total resources a project can reserve across all nodes).
- **Dynamic limit adjustment**: Allow changing a project's resource limits without re-enrolling the node (update cgroup control files in-place).
- **`io.latency`**: Advanced I/O QoS based on completion latency targets — useful for database or latency-sensitive workloads. Requires per-device tuning.
- **`fanotify`**: Real-time disk usage interception for preventive (not reactive) disk quota enforcement — requires a privileged helper process with `CAP_SYS_ADMIN`.
- **GPU resource isolation**: If GPU-accelerated AI inference is added, investigate cgroup v2 `misc` controller or device-level isolation (e.g., NVIDIA MPS).

