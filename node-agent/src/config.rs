use std::path::PathBuf;
use std::time::Duration;

pub struct AgentConfig {
    pub credential_dir: PathBuf,
    pub control_plane_url: Option<String>,
    pub grpc_url: Option<String>,
    pub heartbeat_interval: Duration,
    pub credential_poll_interval: Duration,
    pub health_port: u16,
}

impl AgentConfig {
    /// Resolve the gRPC URL for heartbeat (mTLS) with precedence:
    /// ORTHANC_GRPC_URL env > --grpc-url CLI > --control-plane-url CLI > enrollment.json value
    ///
    /// This should point to the dedicated gRPC port (e.g. :5526) for mTLS.
    /// Falls back to the enrollment URL if no override is set.
    pub fn resolve_url(&self, enrollment_url: &str) -> String {
        if let Some(ref grpc) = self.grpc_url {
            return grpc.clone();
        }
        if let Some(ref cli_url) = self.control_plane_url {
            return cli_url.clone();
        }
        enrollment_url.to_string()
    }
}
