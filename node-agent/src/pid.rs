use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};

const PID_FILENAME: &str = ".daemon.pid";

/// Manages the daemon PID file for inter-process signaling.
pub struct PidFile;

impl PidFile {
    /// Write the current process PID to `{credential_dir}/.daemon.pid`.
    /// Uses atomic write (temp file + rename) with `0600` permissions on Unix.
    pub fn write(credential_dir: &Path) -> Result<PathBuf, String> {
        let pid_path = credential_dir.join(PID_FILENAME);
        let tmp_path = credential_dir.join(".daemon.pid.tmp");

        // Ensure credential directory exists
        fs::create_dir_all(credential_dir)
            .map_err(|e| format!("failed to create credential dir: {}", e))?;

        let pid = std::process::id();
        let mut file = fs::File::create(&tmp_path)
            .map_err(|e| format!("failed to create temp PID file: {}", e))?;
        writeln!(file, "{}", pid).map_err(|e| format!("failed to write PID: {}", e))?;
        drop(file);

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let perms = fs::Permissions::from_mode(0o600);
            fs::set_permissions(&tmp_path, perms)
                .map_err(|e| format!("failed to set PID file permissions: {}", e))?;
        }

        fs::rename(&tmp_path, &pid_path)
            .map_err(|e| format!("failed to rename PID file: {}", e))?;

        tracing::debug!(pid = pid, path = %pid_path.display(), "PID file written");
        Ok(pid_path)
    }

    /// Read the PID from `{credential_dir}/.daemon.pid`.
    /// Returns `None` if the file doesn't exist or can't be parsed.
    pub fn read(credential_dir: &Path) -> Option<u32> {
        let pid_path = credential_dir.join(PID_FILENAME);
        let content = fs::read_to_string(&pid_path).ok()?;
        content.trim().parse::<u32>().ok()
    }

    /// Remove the PID file (best-effort).
    pub fn remove(credential_dir: &Path) {
        let pid_path = credential_dir.join(PID_FILENAME);
        if pid_path.exists() {
            let _ = fs::remove_file(&pid_path);
            tracing::debug!(path = %pid_path.display(), "PID file removed");
        }
    }

    /// Send a reload signal to the running daemon.
    /// Reads the PID file, validates the process is alive, and sends SIGHUP.
    /// Returns Ok(()) on success or if there's nothing to signal (best-effort).
    pub fn signal_daemon(credential_dir: &Path) -> Result<(), String> {
        let pid = match Self::read(credential_dir) {
            Some(p) => p,
            None => {
                tracing::debug!("no daemon PID file found, skipping signal");
                return Ok(());
            }
        };

        signal_pid(pid)
    }
}

#[cfg(unix)]
fn signal_pid(pid: u32) -> Result<(), String> {
    use std::ffi::c_int;
    let pid = pid as c_int;

    // Check if process is alive (kill -0)
    let alive = unsafe { libc::kill(pid, 0) };
    if alive != 0 {
        tracing::debug!(pid = pid, "daemon process not found, skipping signal");
        return Ok(());
    }

    // Send SIGHUP
    let result = unsafe { libc::kill(pid, libc::SIGHUP) };
    if result == 0 {
        tracing::debug!(pid = pid, "SIGHUP sent to daemon");
        Ok(())
    } else {
        let err = std::io::Error::last_os_error();
        tracing::debug!(pid = pid, error = %err, "failed to send SIGHUP");
        Ok(()) // best-effort: don't fail enrollment
    }
}

#[cfg(windows)]
fn signal_pid(pid: u32) -> Result<(), String> {
    tracing::debug!(
        pid = pid,
        "SIGHUP not supported on Windows, skipping signal"
    );
    Ok(())
}

/// RAII guard that removes the PID file on drop.
pub struct PidGuard {
    credential_dir: PathBuf,
}

impl PidGuard {
    /// Write the PID file and return a guard that removes it on drop.
    pub fn write(credential_dir: &Path) -> Result<Self, String> {
        PidFile::write(credential_dir)?;
        Ok(Self {
            credential_dir: credential_dir.to_owned(),
        })
    }
}

impl Drop for PidGuard {
    fn drop(&mut self) {
        PidFile::remove(&self.credential_dir);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn write_then_read_returns_current_pid() {
        let dir = tempfile::tempdir().unwrap();
        PidFile::write(dir.path()).unwrap();
        let pid = PidFile::read(dir.path());
        assert_eq!(pid, Some(std::process::id()));
    }

    #[test]
    fn remove_then_read_returns_none() {
        let dir = tempfile::tempdir().unwrap();
        PidFile::write(dir.path()).unwrap();
        PidFile::remove(dir.path());
        assert_eq!(PidFile::read(dir.path()), None);
    }

    #[test]
    fn signal_daemon_with_no_pid_file_returns_ok() {
        let dir = tempfile::tempdir().unwrap();
        assert!(PidFile::signal_daemon(dir.path()).is_ok());
    }

    #[test]
    fn pid_guard_removes_file_on_drop() {
        let dir = tempfile::tempdir().unwrap();
        {
            let _guard = PidGuard::write(dir.path()).unwrap();
            assert!(PidFile::read(dir.path()).is_some());
        }
        // Guard dropped — file should be gone
        assert_eq!(PidFile::read(dir.path()), None);
    }

    #[test]
    fn read_nonexistent_returns_none() {
        let dir = tempfile::tempdir().unwrap();
        assert_eq!(PidFile::read(dir.path()), None);
    }
}
