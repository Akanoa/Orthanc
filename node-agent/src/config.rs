use std::path::PathBuf;
use std::time::Duration;

pub struct AgentConfig {
    pub credential_dir: PathBuf,
    pub control_plane_url: Option<String>,
    pub heartbeat_interval: Duration,
    pub health_port: u16,
}

impl AgentConfig {
    /// Resolve the control plane URL with precedence:
    /// ORTHANC_CONTROL_PLANE_URL env > --control-plane-url CLI > enrollment.json value
    pub fn resolve_url(&self, enrollment_url: &str) -> String {
        if let Ok(env_url) = std::env::var("ORTHANC_CONTROL_PLANE_URL") {
            if !env_url.is_empty() {
                return env_url;
            }
        }
        if let Some(ref cli_url) = self.control_plane_url {
            return cli_url.clone();
        }
        enrollment_url.to_string()
    }
}
