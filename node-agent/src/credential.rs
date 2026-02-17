use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use uuid::Uuid;

use crate::proto::enrollment::EnrollNodeResponse;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EnrollmentMetadata {
    pub node_id: Uuid,
    pub project_id: Uuid,
    pub enrolled_at: DateTime<Utc>,
    pub control_plane_url: String,
}

#[derive(Debug, Clone)]
pub struct ProjectCredential {
    pub metadata: EnrollmentMetadata,
    pub client_cert_pem: Vec<u8>,
    pub client_key_pem: Vec<u8>,
    pub ca_cert_pem: Vec<u8>,
}

pub struct CredentialStore {
    base_dir: PathBuf,
}

/// Expand `~` at the start of a path to the user's home directory.
pub fn expand_path(path: &Path) -> PathBuf {
    let s = path.to_string_lossy();
    if s.starts_with("~/") || s == "~" {
        if let Some(home) = dirs_next_home() {
            return home.join(s.strip_prefix("~/").unwrap_or(""));
        }
    }
    path.to_owned()
}

fn dirs_next_home() -> Option<PathBuf> {
    std::env::var_os("HOME").map(PathBuf::from)
}

impl CredentialStore {
    pub fn new(base_dir: &Path) -> Self {
        Self {
            base_dir: base_dir.to_owned(),
        }
    }

    /// Save enrollment credentials to disk. Creates `.bak` of existing files.
    pub fn save(
        &self,
        project_id: Uuid,
        response: &EnrollNodeResponse,
        control_plane_url: &str,
    ) -> Result<(), String> {
        let dir = self.base_dir.join(project_id.to_string());

        // If directory exists, rotate current files to .bak
        if dir.exists() {
            self.rotate_to_bak(&dir)?;
        }

        // Create directory with mode 0700
        fs::create_dir_all(&dir)
            .map_err(|e| format!("failed to create directory {}: {}", dir.display(), e))?;
        set_dir_permissions(&dir)?;

        // Write PEM files
        write_file_secure(
            &dir.join("client-cert.pem"),
            &response.client_certificate,
            0o600,
        )?;
        write_file_secure(
            &dir.join("client-key.pem"),
            &response.client_private_key,
            0o600,
        )?;
        write_file_secure(&dir.join("ca-cert.pem"), &response.ca_certificate, 0o600)?;

        // Write enrollment metadata
        let node_id = Uuid::parse_str(&response.node_id)
            .map_err(|e| format!("invalid node_id from server: {}", e))?;
        let metadata = EnrollmentMetadata {
            node_id,
            project_id,
            enrolled_at: Utc::now(),
            control_plane_url: control_plane_url.to_string(),
        };
        let json = serde_json::to_string_pretty(&metadata)
            .map_err(|e| format!("failed to serialize metadata: {}", e))?;
        write_file_secure(&dir.join("enrollment.json"), json.as_bytes(), 0o600)?;

        tracing::info!(
            project_id = %project_id,
            node_id = %node_id,
            dir = %dir.display(),
            "credentials stored"
        );
        Ok(())
    }

    /// Load credentials for a single project.
    pub fn load(&self, project_id: Uuid) -> Result<ProjectCredential, String> {
        let dir = self.base_dir.join(project_id.to_string());
        self.load_from_dir(&dir)
    }

    /// Load all project credentials from the base directory.
    pub fn load_all(&self) -> Vec<ProjectCredential> {
        let entries = match fs::read_dir(&self.base_dir) {
            Ok(e) => e,
            Err(_) => return Vec::new(),
        };

        let mut creds = Vec::new();
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_dir() {
                continue;
            }
            // Directory name must be a valid UUID
            let dir_name = match path.file_name().and_then(|n| n.to_str()) {
                Some(n) => n.to_string(),
                None => continue,
            };
            if Uuid::parse_str(&dir_name).is_err() {
                continue;
            }
            match self.load_from_dir(&path) {
                Ok(cred) => creds.push(cred),
                Err(e) => {
                    tracing::warn!(dir = %path.display(), error = %e, "skipping corrupt credential");
                }
            }
        }
        creds
    }

    /// Remove credentials for a project.
    pub fn remove(&self, project_id: Uuid) {
        let dir = self.base_dir.join(project_id.to_string());
        if dir.exists() {
            if let Err(e) = fs::remove_dir_all(&dir) {
                tracing::warn!(project_id = %project_id, error = %e, "failed to remove credentials");
            } else {
                tracing::info!(project_id = %project_id, "credentials removed");
            }
        }
    }

    fn load_from_dir(&self, dir: &Path) -> Result<ProjectCredential, String> {
        let meta_path = dir.join("enrollment.json");
        let meta_bytes = fs::read(&meta_path)
            .map_err(|e| format!("failed to read {}: {}", meta_path.display(), e))?;
        let metadata: EnrollmentMetadata = serde_json::from_slice(&meta_bytes)
            .map_err(|e| format!("failed to parse {}: {}", meta_path.display(), e))?;

        let client_cert_pem = fs::read(dir.join("client-cert.pem"))
            .map_err(|e| format!("failed to read client-cert.pem: {}", e))?;
        let client_key_pem = fs::read(dir.join("client-key.pem"))
            .map_err(|e| format!("failed to read client-key.pem: {}", e))?;
        let ca_cert_pem = fs::read(dir.join("ca-cert.pem"))
            .map_err(|e| format!("failed to read ca-cert.pem: {}", e))?;

        Ok(ProjectCredential {
            metadata,
            client_cert_pem,
            client_key_pem,
            ca_cert_pem,
        })
    }

    fn rotate_to_bak(&self, dir: &Path) -> Result<(), String> {
        let files = [
            "client-cert.pem",
            "client-key.pem",
            "ca-cert.pem",
            "enrollment.json",
        ];
        for name in &files {
            let src = dir.join(name);
            if src.exists() {
                let dst = dir.join(format!("{}.bak", name));
                fs::rename(&src, &dst)
                    .map_err(|e| format!("failed to rotate {} to .bak: {}", name, e))?;
            }
        }
        Ok(())
    }
}

fn write_file_secure(path: &Path, data: &[u8], _mode: u32) -> Result<(), String> {
    fs::write(path, data).map_err(|e| format!("failed to write {}: {}", path.display(), e))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let perms = fs::Permissions::from_mode(_mode);
        fs::set_permissions(path, perms)
            .map_err(|e| format!("failed to set permissions on {}: {}", path.display(), e))?;
    }
    Ok(())
}

fn set_dir_permissions(_dir: &Path) -> Result<(), String> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let perms = fs::Permissions::from_mode(0o700);
        fs::set_permissions(_dir, perms)
            .map_err(|e| format!("failed to set permissions on {}: {}", _dir.display(), e))?;
    }
    Ok(())
}
