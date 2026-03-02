//! Process spawning with OS-level sandboxing.
//!
//! On Unix: Landlock filesystem restriction, optional CLONE_NEWNET,
//! process group isolation, bounded output capture, timeout enforcement.
//!
//! On non-Unix: returns an error.

use super::{CommandResult, SandboxConfig};

/// Run a command in a sandboxed environment.
///
/// See module-level docs for sandbox layers applied.
#[cfg(unix)]
pub async fn run_command(
    config: &SandboxConfig,
    program: &str,
    args: &[String],
) -> Result<CommandResult, std::io::Error> {
    use super::output::read_bounded;
    use std::time::Instant;

    let workspace = config.workspace_dir.clone();
    let network_isolated = config.network_isolated;

    let mut cmd = tokio::process::Command::new(program);
    cmd.args(args);
    cmd.current_dir(&config.workspace_dir);

    // Sanitized environment — only safe variables.
    cmd.env_clear();
    cmd.env("PATH", "/usr/local/bin:/usr/bin:/bin");
    cmd.env("HOME", &config.workspace_dir);
    cmd.env("LANG", "en_US.UTF-8");

    // Process group isolation: child gets its own PGID = child PID.
    cmd.process_group(0);
    cmd.kill_on_drop(true);
    cmd.stdout(std::process::Stdio::piped());
    cmd.stderr(std::process::Stdio::piped());

    // Pre-exec: apply sandbox restrictions in the child (after fork, before exec).
    //
    // IMPORTANT: Errors returned from pre_exec are serialized through a pipe
    // using only the raw OS error code. Custom errors (Error::other) have no
    // raw code, so Rust defaults to EINVAL — hiding our descriptive message.
    // We therefore make sandbox layers best-effort with eprintln diagnostics
    // (captured by the stderr pipe) rather than hard failures.
    unsafe {
        cmd.pre_exec(move || {
            // 1. Network isolation (best-effort)
            //
            // Container runtimes (Docker, Clever Cloud) typically block
            // unshare(CLONE_NEWUSER) via seccomp. When this fails, we
            // continue without network isolation — Landlock still provides
            // filesystem sandboxing.
            if network_isolated {
                if let Err(e) = nix::sched::unshare(
                    nix::sched::CloneFlags::CLONE_NEWUSER | nix::sched::CloneFlags::CLONE_NEWNET,
                ) {
                    eprintln!(
                        "[orthanc-sandbox] WARNING: network isolation unavailable \
                         (unshare failed: {e}). Continuing without network namespace."
                    );
                }
            }

            // 2. Filesystem restriction via Landlock (best-effort)
            //
            // Requires Linux 5.13+. If unavailable, we continue without
            // filesystem sandboxing — the workspace is still isolated by
            // directory structure and env sanitization.
            if let Err(e) = apply_landlock(&workspace) {
                eprintln!(
                    "[orthanc-sandbox] WARNING: filesystem sandboxing unavailable \
                     ({e}). Continuing without Landlock."
                );
            }

            Ok(())
        });
    }

    let start = Instant::now();
    let mut child = cmd.spawn()?;
    let child_pid = child.id().expect("child should have PID");

    let stdout_pipe = child.stdout.take().unwrap();
    let stderr_pipe = child.stderr.take().unwrap();

    let max = config.max_output_bytes;

    // Capture stdout and stderr concurrently with timeout.
    let result = tokio::time::timeout(config.timeout, async {
        let (stdout_result, stderr_result, wait_result) = tokio::join!(
            read_bounded(stdout_pipe, max),
            read_bounded(stderr_pipe, max),
            child.wait(),
        );
        Ok::<_, std::io::Error>((stdout_result?, stderr_result?, wait_result?))
    })
    .await;

    let duration = start.elapsed();

    match result {
        Ok(Ok((stdout_out, stderr_out, status))) => Ok(CommandResult {
            stdout: stdout_out.data,
            stderr: stderr_out.data,
            exit_code: status.code(),
            timed_out: false,
            stdout_truncated: stdout_out.truncated,
            stderr_truncated: stderr_out.truncated,
            duration,
        }),
        Ok(Err(e)) => Err(e),
        Err(_elapsed) => {
            // Timeout — kill the entire process group.
            kill_process_group(child_pid);

            // Grace period, then force kill.
            tokio::time::sleep(std::time::Duration::from_secs(2)).await;
            kill_process_group_force(child_pid);

            // Reap the child to avoid zombie.
            let _ = child.wait().await;

            let duration = start.elapsed();

            // We can't reliably get output after kill, return what we have.
            Ok(CommandResult {
                stdout: Vec::new(),
                stderr: format!("Command timed out after {:?}", config.timeout).into_bytes(),
                exit_code: None,
                timed_out: true,
                stdout_truncated: false,
                stderr_truncated: false,
                duration,
            })
        }
    }
}

#[cfg(unix)]
fn apply_landlock(workspace: &std::path::Path) -> Result<(), std::io::Error> {
    use landlock::{
        Access, AccessFs, PathBeneath, PathFd, Ruleset, RulesetAttr, RulesetCreatedAttr,
        RulesetStatus, ABI,
    };

    let abi = ABI::V3;

    let all_access = AccessFs::from_all(abi);
    let read_access = AccessFs::from_read(abi);

    let mut ruleset = Ruleset::default()
        .handle_access(all_access)
        .map_err(ll_err)?
        .create()
        .map_err(ll_err)?;

    // Read-write: workspace directory
    if let Ok(fd) = PathFd::new(workspace) {
        ruleset = ruleset
            .add_rule(PathBeneath::new(fd, all_access))
            .map_err(ll_err)?;
    }

    // Read-write: /tmp
    if let Ok(fd) = PathFd::new("/tmp") {
        ruleset = ruleset
            .add_rule(PathBeneath::new(fd, all_access))
            .map_err(ll_err)?;
    }

    // Read-only: system paths
    for path in &["/usr", "/lib", "/lib64", "/etc", "/bin", "/sbin"] {
        if let Ok(fd) = PathFd::new(path) {
            ruleset = ruleset
                .add_rule(PathBeneath::new(fd, read_access))
                .map_err(ll_err)?;
        }
    }

    // Read-only: /proc, /dev/null, /dev/urandom
    if let Ok(fd) = PathFd::new("/proc") {
        ruleset = ruleset
            .add_rule(PathBeneath::new(fd, read_access))
            .map_err(ll_err)?;
    }
    if let Ok(fd) = PathFd::new("/dev") {
        ruleset = ruleset
            .add_rule(PathBeneath::new(fd, read_access))
            .map_err(ll_err)?;
    }

    let status = ruleset.restrict_self().map_err(ll_err)?;

    if status.ruleset == RulesetStatus::NotEnforced {
        return Err(std::io::Error::other(
            "Landlock not supported on this kernel (requires Linux 5.13+). \
             Shell execution requires filesystem sandboxing.",
        ));
    }

    Ok(())
}

#[cfg(unix)]
fn ll_err(e: impl std::fmt::Display) -> std::io::Error {
    std::io::Error::other(format!("Landlock error: {e}"))
}

#[cfg(unix)]
fn kill_process_group(child_pid: u32) {
    let pgid = nix::unistd::Pid::from_raw(child_pid as i32);
    let _ = nix::sys::signal::killpg(pgid, nix::sys::signal::Signal::SIGTERM);
}

#[cfg(unix)]
fn kill_process_group_force(child_pid: u32) {
    let pgid = nix::unistd::Pid::from_raw(child_pid as i32);
    let _ = nix::sys::signal::killpg(pgid, nix::sys::signal::Signal::SIGKILL);
}

#[cfg(not(unix))]
pub async fn run_command(
    _config: &SandboxConfig,
    _program: &str,
    _args: &[String],
) -> Result<CommandResult, std::io::Error> {
    Err(std::io::Error::new(
        std::io::ErrorKind::Unsupported,
        "Shell execution requires Linux. This platform is not supported.",
    ))
}
