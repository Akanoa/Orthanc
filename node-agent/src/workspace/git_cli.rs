use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::time::Duration;

use tokio::process::Command;

/// Wrapper around the git CLI that sets `GIT_ASKPASS` and related env vars
/// on each spawned process. Never sets these in the global environment.
pub struct GitCli {
    askpass_bin: PathBuf,
    cred_socket: String,
}

impl GitCli {
    pub fn new(askpass_bin: &Path, cred_socket: &str) -> Self {
        Self {
            askpass_bin: askpass_bin.to_path_buf(),
            cred_socket: cred_socket.to_string(),
        }
    }

    /// Clone a repository into the target directory.
    pub async fn clone(
        &self,
        repository_url: &str,
        target_dir: &Path,
        branch: &str,
        depth: u32,
    ) -> Result<(), String> {
        // Ensure parent directory exists
        if let Some(parent) = target_dir.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|e| format!("failed to create workspace parent directory: {}", e))?;
        }

        let mut args = vec!["clone".to_string()];
        if depth > 0 {
            args.push("--depth".to_string());
            args.push(depth.to_string());
        }
        args.push("--branch".to_string());
        args.push(branch.to_string());
        args.push(repository_url.to_string());
        args.push(target_dir.to_string_lossy().to_string());

        self.run_git_with_retry(&args, None).await
    }

    /// Fetch from origin.
    pub async fn fetch(&self, repo_dir: &Path) -> Result<(), String> {
        self.run_git_with_retry(&["fetch".to_string(), "origin".to_string()], Some(repo_dir))
            .await
    }

    /// Checkout a branch.
    pub async fn checkout(&self, repo_dir: &Path, branch: &str) -> Result<(), String> {
        self.run_git(
            &["checkout".to_string(), branch.to_string()],
            Some(repo_dir),
        )
        .await
    }

    /// Run a git command with credential env vars set.
    async fn run_git(&self, args: &[String], working_dir: Option<&Path>) -> Result<(), String> {
        let mut cmd = Command::new("git");
        cmd.args(args)
            .env("GIT_ASKPASS", &self.askpass_bin)
            .env("ORTHANC_CRED_SOCKET", &self.cred_socket)
            .env("GIT_TRACE", "0")
            .env("GIT_TERMINAL_PROMPT", "0")
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());

        if let Some(dir) = working_dir {
            cmd.current_dir(dir);
        }

        let output = cmd
            .output()
            .await
            .map_err(|e| format!("failed to execute git: {}", e))?;

        if output.status.success() {
            Ok(())
        } else {
            let stderr = String::from_utf8_lossy(&output.stderr);
            Err(format!(
                "git {} failed (exit {}): {}",
                args.first().unwrap_or(&"?".to_string()),
                output.status.code().unwrap_or(-1),
                stderr.trim()
            ))
        }
    }

    /// Run a git network command with exponential backoff retry.
    /// Retries: 1s, 2s, 4s, 8s, 16s (max 5 retries with ~25% jitter).
    async fn run_git_with_retry(
        &self,
        args: &[String],
        working_dir: Option<&Path>,
    ) -> Result<(), String> {
        let max_retries = 5u32;
        let mut attempt = 0u32;

        loop {
            match self.run_git(args, working_dir).await {
                Ok(()) => return Ok(()),
                Err(e) if attempt < max_retries && is_transient_git_error(&e) => {
                    attempt += 1;
                    let base_delay = Duration::from_secs(1 << (attempt - 1));
                    // Add ~25% jitter
                    let jitter_ms = (base_delay.as_millis() as f64 * 0.25 * rand_fraction()) as u64;
                    let delay = base_delay + Duration::from_millis(jitter_ms);
                    tracing::debug!(
                        attempt = attempt,
                        max_retries = max_retries,
                        delay_ms = delay.as_millis() as u64,
                        error = %e,
                        "retrying git command after transient error"
                    );
                    tokio::time::sleep(delay).await;
                }
                Err(e) => return Err(e),
            }
        }
    }
}

/// Check if a git error is transient (network-related) and worth retrying.
fn is_transient_git_error(error: &str) -> bool {
    let transient_patterns = [
        "Could not resolve host",
        "Connection refused",
        "Connection timed out",
        "Connection reset",
        "SSL",
        "unable to access",
        "couldn't connect to server",
        "The requested URL returned error: 5", // 5xx errors
        "fatal: early EOF",
        "RPC failed",
    ];
    transient_patterns
        .iter()
        .any(|pattern| error.contains(pattern))
}

/// Simple pseudo-random fraction [0.0, 1.0) using timestamp.
/// Good enough for jitter; no need for a CSPRNG here.
fn rand_fraction() -> f64 {
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .subsec_nanos();
    (nanos % 1000) as f64 / 1000.0
}
