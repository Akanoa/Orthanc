//! Shell execution capability — sandboxed command runner for AI agents.
//!
//! Provides `run_command()` which spawns a child process in a sandboxed
//! environment with filesystem write restriction, optional network isolation,
//! bounded output capture, and timeout enforcement.

pub mod dangerous;
pub mod output;
pub mod sandbox;

use std::path::PathBuf;
use std::time::Duration;

/// Configuration for a single sandboxed command execution.
#[derive(Debug, Clone)]
pub struct SandboxConfig {
    /// Absolute path to the task's provisioned workspace.
    pub workspace_dir: PathBuf,
    /// If true, child process is isolated in a new network namespace (no network).
    pub network_isolated: bool,
    /// Maximum execution time before the process is killed.
    pub timeout: Duration,
    /// Maximum output size per stream (stdout and stderr independently).
    pub max_output_bytes: usize,
}

/// Output of a sandboxed command execution.
#[derive(Debug)]
pub struct CommandResult {
    pub stdout: Vec<u8>,
    pub stderr: Vec<u8>,
    /// Process exit code. None if killed by signal.
    pub exit_code: Option<i32>,
    /// Whether the command was killed due to timeout.
    pub timed_out: bool,
    /// Whether stdout was truncated at the size limit.
    pub stdout_truncated: bool,
    /// Whether stderr was truncated at the size limit.
    pub stderr_truncated: bool,
    /// Wall-clock execution time.
    pub duration: Duration,
}

/// Run a command in a sandboxed environment.
///
/// - `config`: Sandbox configuration (workspace, network, timeout, output limits).
/// - `program`: The program to execute.
/// - `args`: Arguments to pass to the program.
///
/// On Unix: applies Landlock filesystem restriction, optional CLONE_NEWNET,
/// process group isolation, bounded output capture, and timeout enforcement.
///
/// On non-Unix: returns an error (shell execution requires Linux).
pub async fn run_command(
    config: &SandboxConfig,
    program: &str,
    args: &[String],
) -> Result<CommandResult, std::io::Error> {
    sandbox::run_command(config, program, args).await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sandbox_config_construction() {
        let config = SandboxConfig {
            workspace_dir: PathBuf::from("/tmp/workspace"),
            network_isolated: true,
            timeout: Duration::from_secs(30),
            max_output_bytes: 512 * 1024,
        };
        assert_eq!(config.workspace_dir, PathBuf::from("/tmp/workspace"));
        assert!(config.network_isolated);
        assert_eq!(config.timeout, Duration::from_secs(30));
        assert_eq!(config.max_output_bytes, 524288);
    }

    #[test]
    fn sandbox_config_internet_variant() {
        let config = SandboxConfig {
            workspace_dir: PathBuf::from("/tmp/workspace"),
            network_isolated: false,
            timeout: Duration::from_secs(60),
            max_output_bytes: 512 * 1024,
        };
        assert!(!config.network_isolated);
        assert_eq!(config.timeout, Duration::from_secs(60));
    }

    #[test]
    fn command_result_fields() {
        let result = CommandResult {
            stdout: b"hello\n".to_vec(),
            stderr: Vec::new(),
            exit_code: Some(0),
            timed_out: false,
            stdout_truncated: false,
            stderr_truncated: false,
            duration: Duration::from_millis(42),
        };
        assert_eq!(result.exit_code, Some(0));
        assert!(!result.timed_out);
        assert!(!result.stdout_truncated);
        assert!(!result.stderr_truncated);
        assert_eq!(result.duration.as_millis(), 42);
    }

    // ── Unix-only integration tests ──
    // These tests spawn real processes and require Linux sandbox support.
    // They run in CI (Linux) but are skipped on Windows dev machines.

    #[cfg(unix)]
    mod unix_integration {
        use super::*;
        use std::fs;

        fn test_config(workspace: &std::path::Path, network_isolated: bool) -> SandboxConfig {
            SandboxConfig {
                workspace_dir: workspace.to_path_buf(),
                network_isolated,
                timeout: Duration::from_secs(10),
                max_output_bytes: 512 * 1024,
            }
        }

        #[tokio::test]
        async fn echo_hello_returns_exit_0() {
            let workspace = tempfile::tempdir().unwrap();
            let config = test_config(workspace.path(), true);
            let result = run_command(&config, "/bin/sh", &["-c".into(), "echo hello".into()])
                .await
                .unwrap();
            assert_eq!(result.exit_code, Some(0));
            assert_eq!(String::from_utf8_lossy(&result.stdout).trim(), "hello");
            assert!(!result.timed_out);
        }

        #[tokio::test]
        async fn timeout_kills_long_running_command() {
            let workspace = tempfile::tempdir().unwrap();
            let config = SandboxConfig {
                workspace_dir: workspace.path().to_path_buf(),
                network_isolated: true,
                timeout: Duration::from_secs(2),
                max_output_bytes: 512 * 1024,
            };
            let result = run_command(&config, "/bin/sh", &["-c".into(), "sleep 60".into()])
                .await
                .unwrap();
            assert!(result.timed_out);
        }

        #[tokio::test]
        async fn exit_code_propagation() {
            let workspace = tempfile::tempdir().unwrap();
            let config = test_config(workspace.path(), true);
            let result = run_command(&config, "/bin/sh", &["-c".into(), "exit 42".into()])
                .await
                .unwrap();
            assert_eq!(result.exit_code, Some(42));
        }

        #[tokio::test]
        async fn args_mode_bypasses_shell() {
            let workspace = tempfile::tempdir().unwrap();
            let config = test_config(workspace.path(), true);
            // In direct mode, "hello; rm -rf /" is a literal argument, not interpreted by shell
            let result = run_command(&config, "/bin/echo", &["hello; rm -rf /".into()])
                .await
                .unwrap();
            assert_eq!(result.exit_code, Some(0));
            assert_eq!(
                String::from_utf8_lossy(&result.stdout).trim(),
                "hello; rm -rf /"
            );
        }

        #[tokio::test]
        async fn working_directory_is_workspace() {
            let workspace = tempfile::tempdir().unwrap();
            let config = test_config(workspace.path(), true);
            let result = run_command(&config, "/bin/sh", &["-c".into(), "pwd".into()])
                .await
                .unwrap();
            let stdout = String::from_utf8_lossy(&result.stdout);
            assert!(
                stdout
                    .trim()
                    .ends_with(workspace.path().file_name().unwrap().to_str().unwrap()),
                "pwd output '{}' should match workspace",
                stdout.trim()
            );
        }

        #[tokio::test]
        async fn env_is_sanitized() {
            let workspace = tempfile::tempdir().unwrap();
            let config = test_config(workspace.path(), true);
            let result = run_command(&config, "/bin/sh", &["-c".into(), "env".into()])
                .await
                .unwrap();
            let env_output = String::from_utf8_lossy(&result.stdout);
            // Only PATH, HOME, LANG should be present
            assert!(env_output.contains("PATH="));
            assert!(env_output.contains("HOME="));
            assert!(env_output.contains("LANG="));
            // Credentials must NOT leak
            assert!(!env_output.contains("ORTHANC_CRED_SOCKET"));
            assert!(!env_output.contains("GIT_ASKPASS"));
        }

        #[tokio::test]
        async fn filesystem_write_outside_workspace_blocked() {
            let workspace = tempfile::tempdir().unwrap();
            let config = test_config(workspace.path(), true);
            let result = run_command(
                &config,
                "/bin/sh",
                &["-c".into(), "touch /etc/landlock-test-file 2>&1".into()],
            )
            .await
            .unwrap();
            // Should fail — Landlock blocks writes outside workspace
            assert_ne!(result.exit_code, Some(0));
        }

        #[tokio::test]
        async fn network_blocked_in_isolated_mode() {
            let workspace = tempfile::tempdir().unwrap();
            let config = test_config(workspace.path(), true);
            let result = run_command(
                &config,
                "/bin/sh",
                &[
                    "-c".into(),
                    "curl -s --connect-timeout 2 https://example.com 2>&1 || echo NETWORK_BLOCKED"
                        .into(),
                ],
            )
            .await
            .unwrap();
            let combined = format!(
                "{}{}",
                String::from_utf8_lossy(&result.stdout),
                String::from_utf8_lossy(&result.stderr)
            );
            // Either curl fails with network error or NETWORK_BLOCKED is echoed
            assert!(
                result.exit_code != Some(0) || combined.contains("NETWORK_BLOCKED"),
                "Network should be blocked in isolated mode, got: {}",
                combined
            );
        }
    }
}
