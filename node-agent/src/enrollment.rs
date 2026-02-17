use std::path::Path;
use uuid::Uuid;

use crate::connection;
use crate::credential::CredentialStore;
use crate::proto::enrollment::{
    node_enrollment_service_client::NodeEnrollmentServiceClient, EnrollNodeRequest,
    EnrollNodeResponse, NodeCapacityDeclaration,
};

/// Handle the enrollment response, returning the response if accepted.
/// Never includes the token in error messages.
pub fn handle_enroll_response(response: EnrollNodeResponse) -> Result<EnrollNodeResponse, String> {
    if !response.accepted {
        let reason = if response.rejection_reason.is_empty() {
            "unknown reason".to_string()
        } else {
            response.rejection_reason.clone()
        };
        return Err(format!("enrollment rejected: {}", reason));
    }
    Ok(response)
}

/// Run the enrollment flow: connect, enroll, store credentials.
pub async fn run_enroll(
    control_plane_url: &str,
    token: &str,
    ca_cert_path: &Path,
    credential_dir: &Path,
    hostname: &str,
) -> Result<(), String> {
    tracing::info!(url = %control_plane_url, hostname = %hostname, "enrolling node");

    let channel = connection::create_enrollment_channel(control_plane_url, ca_cert_path).await?;

    let mut client = NodeEnrollmentServiceClient::new(channel);

    let request = EnrollNodeRequest {
        token_secret: token.to_string(),
        node_capacity: Some(NodeCapacityDeclaration {
            total_cpu_cores: num_cpus(),
            total_ram_mb: total_ram_mb(),
            total_disk_io_mbps: 0,
        }),
        node_hostname: hostname.to_string(),
        node_os: std::env::consts::OS.to_string(),
        node_agent_version: env!("CARGO_PKG_VERSION").to_string(),
    };

    let response = client
        .enroll_node(request)
        .await
        .map_err(|e| format!("gRPC error: {}", e))?
        .into_inner();

    let response = handle_enroll_response(response)?;

    let project_id = Uuid::parse_str(&response.project_id)
        .map_err(|e| format!("invalid project_id from server: {}", e))?;

    let store = CredentialStore::new(credential_dir);
    store.save(project_id, &response, control_plane_url)?;

    tracing::info!(
        project_id = %response.project_id,
        node_id = %response.node_id,
        "enrollment successful"
    );
    Ok(())
}

fn num_cpus() -> u32 {
    std::thread::available_parallelism()
        .map(|n| n.get() as u32)
        .unwrap_or(1)
}

fn total_ram_mb() -> u64 {
    // Best-effort; fallback to 0 if unavailable
    0
}
