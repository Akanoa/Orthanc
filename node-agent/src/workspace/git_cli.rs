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

    /// Run a git command and return its stdout on success.
    pub async fn run_git_with_output(
        &self,
        args: &[String],
        working_dir: Option<&Path>,
    ) -> Result<String, String> {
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
            Ok(String::from_utf8_lossy(&output.stdout).to_string())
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

    /// Stage files for commit.
    pub async fn add(&self, repo_dir: &Path, files: &[String]) -> Result<(), String> {
        let mut args = vec!["add".to_string(), "--".to_string()];
        args.extend(files.iter().cloned());
        self.run_git(&args, Some(repo_dir)).await
    }

    /// Create a commit with a custom author identity.
    pub async fn commit_with_author(
        &self,
        repo_dir: &Path,
        message: &str,
        author_name: &str,
        author_email: &str,
    ) -> Result<String, String> {
        let author = format!("{} <{}>", author_name, author_email);
        let args = vec![
            "commit".to_string(),
            "--author".to_string(),
            author,
            "-m".to_string(),
            message.to_string(),
        ];
        self.run_git(&args, Some(repo_dir)).await?;

        // Return the commit SHA
        let sha_args = vec!["rev-parse".to_string(), "HEAD".to_string()];
        let sha = self.run_git_with_output(&sha_args, Some(repo_dir)).await?;
        Ok(sha.trim().to_string())
    }

    /// Push a branch to origin with retry on transient errors.
    pub async fn push(&self, repo_dir: &Path, branch: &str) -> Result<(), String> {
        self.run_git_with_retry(
            &["push".to_string(), "origin".to_string(), branch.to_string()],
            Some(repo_dir),
        )
        .await
    }

    /// Push and return the stderr/stdout for divergence detection.
    /// Does NOT retry — caller handles non-fast-forward logic.
    pub async fn push_no_retry(&self, repo_dir: &Path, branch: &str) -> Result<(), String> {
        self.run_git(
            &["push".to_string(), "origin".to_string(), branch.to_string()],
            Some(repo_dir),
        )
        .await
    }

    /// Rebase onto an upstream ref.
    pub async fn rebase(&self, repo_dir: &Path, upstream_ref: &str) -> Result<(), String> {
        self.run_git(
            &["rebase".to_string(), upstream_ref.to_string()],
            Some(repo_dir),
        )
        .await
    }

    /// Abort an in-progress rebase.
    pub async fn rebase_abort(&self, repo_dir: &Path) -> Result<(), String> {
        self.run_git(
            &["rebase".to_string(), "--abort".to_string()],
            Some(repo_dir),
        )
        .await
    }

    /// Create a new branch from a ref.
    pub async fn create_branch(
        &self,
        repo_dir: &Path,
        branch_name: &str,
        from_ref: &str,
    ) -> Result<(), String> {
        self.run_git(
            &[
                "checkout".to_string(),
                "-b".to_string(),
                branch_name.to_string(),
                from_ref.to_string(),
            ],
            Some(repo_dir),
        )
        .await
    }

    /// Push a new branch to origin with tracking.
    pub async fn push_new_branch(&self, repo_dir: &Path, branch_name: &str) -> Result<(), String> {
        self.run_git_with_retry(
            &[
                "push".to_string(),
                "-u".to_string(),
                "origin".to_string(),
                branch_name.to_string(),
            ],
            Some(repo_dir),
        )
        .await
    }

    /// Get the current HEAD SHA.
    pub async fn get_head_sha(&self, repo_dir: &Path) -> Result<String, String> {
        let sha = self
            .run_git_with_output(
                &["rev-parse".to_string(), "HEAD".to_string()],
                Some(repo_dir),
            )
            .await?;
        Ok(sha.trim().to_string())
    }

    /// Get the current branch name.
    pub async fn get_current_branch(&self, repo_dir: &Path) -> Result<String, String> {
        let branch = self
            .run_git_with_output(
                &[
                    "rev-parse".to_string(),
                    "--abbrev-ref".to_string(),
                    "HEAD".to_string(),
                ],
                Some(repo_dir),
            )
            .await?;
        Ok(branch.trim().to_string())
    }

    /// Check if a branch exists locally.
    pub async fn branch_exists(&self, repo_dir: &Path, branch_name: &str) -> Result<bool, String> {
        let result = self
            .run_git(
                &[
                    "rev-parse".to_string(),
                    "--verify".to_string(),
                    format!("refs/heads/{}", branch_name),
                ],
                Some(repo_dir),
            )
            .await;
        Ok(result.is_ok())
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

/// Check if a push error indicates a non-fast-forward rejection (remote divergence).
pub fn is_non_fast_forward(error: &str) -> bool {
    let patterns = ["non-fast-forward", "[rejected]", "failed to push some refs"];
    let lower = error.to_lowercase();
    patterns.iter().any(|p| lower.contains(&p.to_lowercase()))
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn non_fast_forward_detected() {
        assert!(is_non_fast_forward(
            "error: failed to push some refs to 'origin'"
        ));
        assert!(is_non_fast_forward(
            "! [rejected] main -> main (non-fast-forward)"
        ));
        assert!(is_non_fast_forward("To origin\n ! [rejected] main -> main (non-fast-forward)\nerror: failed to push some refs"));
    }

    #[test]
    fn non_fast_forward_case_insensitive() {
        assert!(is_non_fast_forward("NON-FAST-FORWARD"));
        assert!(is_non_fast_forward("[REJECTED]"));
    }

    #[test]
    fn transient_not_detected_as_divergence() {
        assert!(!is_non_fast_forward("Could not resolve host: github.com"));
        assert!(!is_non_fast_forward("Connection refused"));
        assert!(!is_non_fast_forward("SSL certificate problem"));
        assert!(!is_non_fast_forward("fatal: early EOF"));
    }

    #[test]
    fn normal_success_not_divergence() {
        assert!(!is_non_fast_forward(""));
        assert!(!is_non_fast_forward("Everything up-to-date"));
    }

    #[test]
    fn transient_error_detection() {
        assert!(is_transient_git_error("Could not resolve host: github.com"));
        assert!(is_transient_git_error("Connection refused"));
        assert!(is_transient_git_error(
            "The requested URL returned error: 503"
        ));
        assert!(is_transient_git_error("fatal: early EOF"));
        assert!(is_transient_git_error("RPC failed; curl 56"));
    }

    #[test]
    fn non_transient_errors() {
        assert!(!is_transient_git_error("Permission denied (publickey)"));
        assert!(!is_transient_git_error("repository not found"));
        assert!(!is_transient_git_error(
            "! [rejected] main -> main (non-fast-forward)"
        ));
    }
}
