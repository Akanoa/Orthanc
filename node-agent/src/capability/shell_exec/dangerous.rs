//! Dangerous command pattern detection.
//!
//! Rejects commands matching known dangerous patterns (fork bombs,
//! recursive root deletion, disk wipers, system control commands)
//! before execution.

use regex::Regex;
use std::sync::LazyLock;

/// Error returned when a command matches a dangerous pattern.
#[derive(Debug)]
pub struct DangerousCommandError {
    pub description: String,
    pub category: String,
}

impl std::fmt::Display for DangerousCommandError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(
            f,
            "Command rejected: matches dangerous pattern '{}' (category: {})",
            self.description, self.category
        )
    }
}

struct DangerousPattern {
    pattern: Regex,
    description: &'static str,
    category: &'static str,
}

static PATTERNS: LazyLock<Vec<DangerousPattern>> = LazyLock::new(|| {
    vec![
        // Fork bombs
        DangerousPattern {
            pattern: Regex::new(r":\(\)\s*\{.*\|.*&\s*\}\s*;").unwrap(),
            description: "fork bomb (bash function recursion)",
            category: "fork_bomb",
        },
        // Recursive root deletion
        DangerousPattern {
            pattern: Regex::new(
                r"\brm\s+(-[a-zA-Z]*r[a-zA-Z]*f|-[a-zA-Z]*f[a-zA-Z]*r)\s+/(\s|$|\*)",
            )
            .unwrap(),
            description: "recursive deletion of root filesystem",
            category: "destructive_delete",
        },
        // Disk wipers — dd writing to block devices
        DangerousPattern {
            pattern: Regex::new(r"\bdd\b.*\bof=/dev/[a-z]").unwrap(),
            description: "disk wiper (dd to block device)",
            category: "disk_wipe",
        },
        // mkfs on block devices
        DangerousPattern {
            pattern: Regex::new(r"\bmkfs[\.\w]*\s.*/dev/[a-z]").unwrap(),
            description: "filesystem format on block device",
            category: "disk_wipe",
        },
        // System control commands
        DangerousPattern {
            pattern: Regex::new(r"\b(shutdown|reboot|halt|poweroff|init\s+[06])\b").unwrap(),
            description: "system control command",
            category: "system_control",
        },
        // Redirect to block device
        DangerousPattern {
            pattern: Regex::new(r">\s*/dev/(sd|hd|vd|nvme|xvd)[a-z]").unwrap(),
            description: "write redirect to block device",
            category: "disk_wipe",
        },
    ]
});

/// Check a command string against known dangerous patterns.
///
/// Returns `Ok(())` if the command is safe, or a `DangerousCommandError`
/// if it matches a known dangerous pattern.
pub fn check_command(cmd: &str) -> Result<(), DangerousCommandError> {
    for p in PATTERNS.iter() {
        if p.pattern.is_match(cmd) {
            return Err(DangerousCommandError {
                description: p.description.to_string(),
                category: p.category.to_string(),
            });
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blocks_rm_rf_root() {
        let err = check_command("rm -rf /").unwrap_err();
        assert_eq!(err.category, "destructive_delete");
    }

    #[test]
    fn blocks_rm_rf_root_wildcard() {
        let err = check_command("rm -rf /*").unwrap_err();
        assert_eq!(err.category, "destructive_delete");
    }

    #[test]
    fn blocks_fork_bomb() {
        let err = check_command(":(){ :|:& };:").unwrap_err();
        assert_eq!(err.category, "fork_bomb");
    }

    #[test]
    fn blocks_dd_to_device() {
        let err = check_command("dd if=/dev/zero of=/dev/sda bs=1M").unwrap_err();
        assert_eq!(err.category, "disk_wipe");
    }

    #[test]
    fn blocks_shutdown() {
        let err = check_command("shutdown -h now").unwrap_err();
        assert_eq!(err.category, "system_control");
    }

    #[test]
    fn blocks_reboot() {
        let err = check_command("reboot").unwrap_err();
        assert_eq!(err.category, "system_control");
    }

    #[test]
    fn allows_echo_hello() {
        assert!(check_command("echo hello").is_ok());
    }

    #[test]
    fn allows_cargo_test() {
        assert!(check_command("cargo test").is_ok());
    }

    #[test]
    fn allows_ls() {
        assert!(check_command("ls -la").is_ok());
    }

    #[test]
    fn allows_rm_rf_build_dir() {
        // Legitimate: removing a subdirectory, not root
        assert!(check_command("rm -rf ./build").is_ok());
    }

    #[test]
    fn allows_rm_rf_tmp_subdir() {
        // Legitimate: removing a specific tmp subdirectory
        assert!(check_command("rm -rf /tmp/foo").is_ok());
    }

    #[test]
    fn blocks_mkfs_on_device() {
        let err = check_command("mkfs.ext4 /dev/sda1").unwrap_err();
        assert_eq!(err.category, "disk_wipe");
    }

    #[test]
    fn error_display_includes_description_and_category() {
        let err = check_command("rm -rf /").unwrap_err();
        let msg = err.to_string();
        assert!(msg.contains("recursive deletion"));
        assert!(msg.contains("destructive_delete"));
    }
}
