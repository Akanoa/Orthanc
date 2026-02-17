use std::path::Path;
use std::time::Duration;
use tonic::transport::{Certificate, Channel, ClientTlsConfig, Identity};

use crate::credential::ProjectCredential;

/// Connection lifecycle states.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConnectionStatus {
    Connected,
    Reconnecting,
    Draining,
    Disconnected,
}

impl std::fmt::Display for ConnectionStatus {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Connected => write!(f, "CONNECTED"),
            Self::Reconnecting => write!(f, "RECONNECTING"),
            Self::Draining => write!(f, "DRAINING"),
            Self::Disconnected => write!(f, "DISCONNECTED"),
        }
    }
}

/// Create a TLS channel for the initial enrollment call (no client cert yet).
/// Uses the provided CA cert to verify the control plane.
pub async fn create_enrollment_channel(
    control_plane_url: &str,
    ca_cert_path: &Path,
) -> Result<Channel, String> {
    if control_plane_url.starts_with("http://") {
        // Plaintext for local dev
        let channel = Channel::from_shared(control_plane_url.to_string())
            .map_err(|e| format!("invalid URL: {}", e))?
            .connect_timeout(Duration::from_secs(10))
            .connect()
            .await
            .map_err(|e| format!("failed to connect to {}: {}", control_plane_url, e))?;
        return Ok(channel);
    }

    let ca_pem = std::fs::read(ca_cert_path)
        .map_err(|e| format!("failed to read CA cert {}: {}", ca_cert_path.display(), e))?;
    let ca_cert = Certificate::from_pem(ca_pem);

    let tls = ClientTlsConfig::new().ca_certificate(ca_cert);

    let channel = Channel::from_shared(control_plane_url.to_string())
        .map_err(|e| format!("invalid URL: {}", e))?
        .tls_config(tls)
        .map_err(|e| format!("TLS config error: {}", e))?
        .connect_timeout(Duration::from_secs(10))
        .connect()
        .await
        .map_err(|e| format!("failed to connect to {}: {}", control_plane_url, e))?;

    Ok(channel)
}

/// Create an mTLS channel using stored project credentials.
pub async fn create_mtls_channel(
    credential: &ProjectCredential,
    control_plane_url: &str,
) -> Result<Channel, String> {
    if control_plane_url.starts_with("http://") {
        let channel = Channel::from_shared(control_plane_url.to_string())
            .map_err(|e| format!("invalid URL: {}", e))?
            .connect_timeout(Duration::from_secs(10))
            .connect()
            .await
            .map_err(|e| format!("failed to connect to {}: {}", control_plane_url, e))?;
        return Ok(channel);
    }

    let ca_cert = Certificate::from_pem(&credential.ca_cert_pem);
    let identity = Identity::from_pem(&credential.client_cert_pem, &credential.client_key_pem);

    let tls = ClientTlsConfig::new()
        .ca_certificate(ca_cert)
        .identity(identity);

    let channel = Channel::from_shared(control_plane_url.to_string())
        .map_err(|e| format!("invalid URL: {}", e))?
        .tls_config(tls)
        .map_err(|e| format!("TLS config error: {}", e))?
        .connect_timeout(Duration::from_secs(10))
        .connect()
        .await
        .map_err(|e| format!("failed to connect to {}: {}", control_plane_url, e))?;

    Ok(channel)
}
