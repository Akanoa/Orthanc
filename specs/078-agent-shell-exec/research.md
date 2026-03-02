# Research: Agent Shell Execution Capability

**Feature**: 078-agent-shell-exec
**Date**: 2026-03-02

## R1: Linux Network Isolation Mechanism

**Decision**: Use `unshare(CLONE_NEWNET)` via `nix` crate in `pre_exec` closure.

**Rationale**: `CLONE_NEWNET` creates a new network namespace for the child process. The child sees only an unconfigured loopback interface (down by default) — no network traffic is possible. This is the simplest, most reliable mechanism for network isolation on Linux. Applied in `pre_exec` (after fork, before exec), it restricts only the child process while the parent agent remains unrestricted.

**Alternatives considered**:
- **iptables/nftables per-process rules**: Complex to manage, requires root, race conditions with concurrent processes. Rejected.
- **seccomp blocking network syscalls**: Too coarse (blocks `socket()` entirely), difficult to allow localhost while blocking external. Rejected.
- **Network namespace with `ip netns`**: Requires shell commands and cleanup. `unshare()` syscall is simpler and self-contained. Rejected.

**Requirements**: `nix` crate v0.29+ with `sched` feature. If agent runs without `CAP_SYS_ADMIN`, combine `CLONE_NEWUSER | CLONE_NEWNET` for unprivileged operation.

## R2: Filesystem Write Restriction Mechanism

**Decision**: Use Landlock LSM via the `landlock` crate for filesystem write restriction.

**Rationale**: Landlock is an unprivileged (no root needed since Linux 5.13), path-granular filesystem access control system. It natively understands filesystem hierarchies and allows write access to specific directories (workspace + `/tmp`) while keeping everything else read-only. Applied in `pre_exec`, it restricts only the child. Inherited by all descendant processes automatically.

**Alternatives considered**:
- **seccomp filtering write/open syscalls**: Cannot distinguish file paths — blocks all writes or none. Rejected.
- **chroot**: Requires root, breaks access to system binaries needed for builds. Rejected.
- **bind mounts with read-only overlay**: Requires root and complex setup. Rejected.
- **Application-level path checking (FileScope)**: Bypassed by arbitrary shell commands — they don't go through our Rust code. Rejected for enforcement, but useful for early validation.

**Requirements**: `landlock` crate v0.4+. Linux kernel 5.13+ (ABI V1). Prefer ABI V3 (Linux 6.2+) for Truncate support. If Landlock is unavailable, return an error — strict enforcement per FR-005 MUST.

## R3: Process Group Management and Timeout

**Decision**: Use `process_group(0)` (stable `CommandExt` API) + `nix::sys::signal::killpg` for process tree cleanup.

**Rationale**: `process_group(0)` puts the child in its own process group (PGID = child PID). On timeout, `killpg(pgid, SIGKILL)` kills the child and all descendants. Combined with `tokio::time::timeout` for async timeout enforcement.

**Alternatives considered**:
- **`kill_on_drop(true)` only**: Only kills direct child, not grandchildren. Insufficient. Rejected as sole mechanism (kept as safety net).
- **PID namespace (`CLONE_NEWPID`)**: More isolation but requires mounting `/proc` in the child. Overkill for this use case. Rejected.
- **cgroup freezer + kill**: Requires cgroup setup. Too heavy. Rejected.

**Graceful shutdown sequence**: SIGTERM → 2s grace → SIGKILL → reap with `child.wait()`.

## R4: Bounded Output Capture

**Decision**: Custom `read_bounded` async reader with explicit truncation tracking and pipe draining.

**Rationale**: Tokio doesn't provide built-in bounded capture. Using `AsyncReadExt::take()` alone doesn't drain remaining output, causing the child to deadlock on a full pipe buffer. A custom reader captures up to the limit, sets a truncation flag, then drains the remainder to `/dev/null`.

**Key detail**: After hitting the 512 KB limit, the reader MUST continue draining the pipe (copying to `tokio::io::sink()`) to prevent the child from blocking on `write()`.

## R5: Dangerous Command Pattern Detection

**Decision**: Static list of regex patterns checked before execution, with configurable extensibility.

**Rationale**: Known dangerous patterns (fork bombs, recursive root deletion, disk wipers) can be detected with regex matching on the command string before passing to the shell. This is a defense-in-depth measure — the sandbox prevents most damage, but rejecting obviously dangerous commands provides a better UX (immediate error vs. slow sandbox failure).

**Patterns to block**:
- Fork bombs: `:(){ :|:& };:` and variants
- Recursive root deletion: `rm -rf /`, `rm -rf /*`
- Disk wipers: `dd if=/dev/zero of=/dev/sda`, `mkfs` on device paths
- System commands: `shutdown`, `reboot`, `halt`, `poweroff`
- Dangerous writes: `> /dev/sda`, `dd of=/dev/`

## R6: New Dependencies Assessment

**Decision**: Add `nix` v0.29 and `landlock` v0.4 as `cfg(unix)` dependencies.

| Crate | Version | Size Impact | Maintenance | Risk |
|-------|---------|-------------|-------------|------|
| `nix` | 0.29 | ~200KB compiled | Actively maintained, 6K+ GitHub stars | Low — mature, widely used |
| `landlock` | 0.4 | ~50KB compiled | Maintained by Landlock kernel developers | Low — official crate |

Both are unix-only. Windows builds unaffected due to `cfg(unix)` gating.
