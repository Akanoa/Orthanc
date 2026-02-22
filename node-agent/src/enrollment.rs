use uuid::Uuid;

use crate::connection;
use crate::credential::CredentialStore;
use crate::proto::enrollment::{
    node_enrollment_service_client::NodeEnrollmentServiceClient, EnrollNodeRequest,
    EnrollNodeResponse, NodeCapacityDeclaration, ResourceEnvelopeRequest,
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

/// Run the enrollment flow: connect, enroll, store credentials, check capacity.
pub async fn run_enroll(
    control_plane_url: &str,
    token: &str,
    ca_pem: &[u8],
    credential_dir: &std::path::Path,
    hostname: &str,
) -> Result<(), String> {
    tracing::info!(url = %control_plane_url, hostname = %hostname, "enrolling node");

    let (svc, uri) = connection::create_enrollment_svc(control_plane_url, ca_pem)?;

    let mut client = NodeEnrollmentServiceClient::with_origin(svc, uri);

    let request = EnrollNodeRequest {
        token_secret: token.to_string(),
        node_capacity: Some(NodeCapacityDeclaration {
            total_cpu_cores: num_cpus(),
            total_ram_mb: total_ram_mb(),
            total_disk_storage_mb: total_disk_mb(),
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

    // Signal the running daemon to pick up new credentials (best-effort, FR-010)
    match crate::pid::PidFile::signal_daemon(credential_dir) {
        Ok(()) => {
            tracing::debug!(project_id = %project_id, "signaled daemon for credential reload")
        }
        Err(e) => {
            tracing::debug!(project_id = %project_id, error = %e, "could not signal daemon (best-effort)")
        }
    }

    // Check if this enrollment would over-commit the node's physical resources
    let physical_cpu = num_cpus();
    let physical_ram_mb = total_ram_mb();
    check_capacity(
        physical_cpu,
        physical_ram_mb,
        response.reserved_resources.as_ref(),
        response.existing_reservations.as_ref(),
    )?;

    tracing::info!(
        project_id = %response.project_id,
        node_id = %response.node_id,
        "enrollment successful"
    );
    Ok(())
}

fn num_cpus() -> f64 {
    std::thread::available_parallelism()
        .map(|n| n.get() as f64)
        .unwrap_or(1.0)
}

fn total_ram_mb() -> u64 {
    use sysinfo::System;
    let sys = System::new_with_specifics(
        sysinfo::RefreshKind::nothing().with_memory(sysinfo::MemoryRefreshKind::everything()),
    );
    sys.total_memory() / (1024 * 1024)
}

fn total_disk_mb() -> u32 {
    use sysinfo::Disks;
    let disks = Disks::new_with_refreshed_list();
    let total_bytes: u64 = disks.list().iter().map(|d| d.total_space()).sum();
    (total_bytes / (1024 * 1024)).min(u32::MAX as u64) as u32
}

/// Check whether the total reservations on this hostname exceed physical capacity.
/// Returns Ok(()) if within capacity, or Err with a descriptive message listing
/// all exhausted resources.
pub fn check_capacity(
    physical_cpu: f64,
    physical_ram_mb: u64,
    reserved: Option<&ResourceEnvelopeRequest>,
    existing: Option<&ResourceEnvelopeRequest>,
) -> Result<(), String> {
    let reserved_cpu = reserved.map(|r| r.cpu_cores).unwrap_or(0.0);
    let reserved_ram = reserved.map(|r| r.ram_mb).unwrap_or(0);
    let existing_cpu = existing.map(|e| e.cpu_cores).unwrap_or(0.0);
    let existing_ram = existing.map(|e| e.ram_mb).unwrap_or(0);

    // existing_reservations already includes this enrollment's reservation
    // (the control plane queries after inserting). So total = existing.
    let total_cpu = existing_cpu;
    let total_ram = existing_ram;

    let mut errors = Vec::new();

    if total_cpu > physical_cpu {
        let available = physical_cpu - (total_cpu - reserved_cpu);
        errors.push(format!(
            "Insufficient CPU: {:.1} cores available, {:.1} requested",
            if available > 0.0 { available } else { 0.0 },
            reserved_cpu
        ));
    }

    if physical_ram_mb > 0 && total_ram > physical_ram_mb {
        let available_ram = physical_ram_mb as i64 - (total_ram as i64 - reserved_ram as i64);
        errors.push(format!(
            "Insufficient RAM: {} MB available, {} MB requested",
            if available_ram > 0 {
                available_ram as u64
            } else {
                0
            },
            reserved_ram
        ));
    }

    if errors.is_empty() {
        Ok(())
    } else {
        Err(errors.join("; "))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn envelope(cpu: f64, ram: u64, disk: u32) -> ResourceEnvelopeRequest {
        ResourceEnvelopeRequest {
            cpu_cores: cpu,
            ram_mb: ram,
            disk_storage_mb: disk,
        }
    }

    #[test]
    fn test_capacity_within_limits() {
        let reserved = envelope(2.0, 4096, 100);
        let existing = envelope(6.0, 8192, 200);
        // Physical: 8 CPU, 16384 RAM. Existing total: 6 CPU, 8192 RAM. OK.
        let result = check_capacity(8.0, 16384, Some(&reserved), Some(&existing));
        assert!(result.is_ok());
    }

    #[test]
    fn test_capacity_cpu_exceeded() {
        let reserved = envelope(3.0, 2048, 50);
        let existing = envelope(9.0, 4096, 100); // total 9 CPU > 8 physical
        let result = check_capacity(8.0, 16384, Some(&reserved), Some(&existing));
        assert!(result.is_err());
        let err = result.unwrap_err();
        assert!(err.contains("Insufficient CPU"), "got: {}", err);
        assert!(err.contains("available"), "got: {}", err);
        assert!(err.contains("requested"), "got: {}", err);
    }

    #[test]
    fn test_capacity_ram_exceeded() {
        let reserved = envelope(2.0, 8192, 50);
        let existing = envelope(4.0, 20480, 100); // total 20480 RAM > 16384 physical
        let result = check_capacity(8.0, 16384, Some(&reserved), Some(&existing));
        assert!(result.is_err());
        let err = result.unwrap_err();
        assert!(err.contains("Insufficient RAM"), "got: {}", err);
    }

    #[test]
    fn test_capacity_multiple_resources_exceeded() {
        let reserved = envelope(3.0, 8192, 50);
        let existing = envelope(10.0, 20480, 100); // both CPU and RAM exceeded
        let result = check_capacity(8.0, 16384, Some(&reserved), Some(&existing));
        assert!(result.is_err());
        let err = result.unwrap_err();
        assert!(err.contains("Insufficient CPU"), "got: {}", err);
        assert!(err.contains("Insufficient RAM"), "got: {}", err);
    }

    #[test]
    fn test_capacity_zero_existing_reservations() {
        let reserved = envelope(2.0, 4096, 100);
        let existing = envelope(2.0, 4096, 100); // first enrollment, existing = reserved
        let result = check_capacity(8.0, 16384, Some(&reserved), Some(&existing));
        assert!(result.is_ok());
    }

    #[test]
    fn test_capacity_none_reservations() {
        // When no reservation data is returned (shouldn't happen, but handle gracefully)
        let result = check_capacity(8.0, 16384, None, None);
        assert!(result.is_ok());
    }

    #[test]
    fn test_capacity_zero_ram_skips_check() {
        // When physical RAM is 0 (detection failed), skip RAM check
        let reserved = envelope(2.0, 99999, 50);
        let existing = envelope(4.0, 99999, 100);
        let result = check_capacity(8.0, 0, Some(&reserved), Some(&existing));
        assert!(result.is_ok()); // Only CPU is checked, and that's fine
    }

    #[test]
    fn test_handle_enroll_response_accepted() {
        let response = EnrollNodeResponse {
            accepted: true,
            rejection_reason: String::new(),
            node_id: "test-node".to_string(),
            project_id: "test-project".to_string(),
            ..Default::default()
        };
        assert!(handle_enroll_response(response).is_ok());
    }

    #[test]
    fn test_handle_enroll_response_rejected() {
        let response = EnrollNodeResponse {
            accepted: false,
            rejection_reason: "Token expired".to_string(),
            ..Default::default()
        };
        let err = handle_enroll_response(response).unwrap_err();
        assert!(err.contains("Token expired"));
    }

    #[test]
    fn test_handle_enroll_response_rejected_empty_reason() {
        let response = EnrollNodeResponse {
            accepted: false,
            rejection_reason: String::new(),
            ..Default::default()
        };
        let err = handle_enroll_response(response).unwrap_err();
        assert!(err.contains("unknown reason"));
    }
}
