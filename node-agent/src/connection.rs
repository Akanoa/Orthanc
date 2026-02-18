use std::io::BufReader;

use hyper::Uri;
use hyper_rustls::HttpsConnector;
use hyper_util::client::legacy::connect::HttpConnector;
use hyper_util::client::legacy::Client as HyperClient;
use hyper_util::rt::TokioExecutor;
use rustls::pki_types::CertificateDer;
use rustls::{ClientConfig, RootCertStore};
use tonic_web::{GrpcWebCall, GrpcWebClientLayer, GrpcWebClientService};
use tower::ServiceBuilder;

use crate::credential::ProjectCredential;

/// The concrete gRPC-Web service type used by all tonic clients.
/// Wraps a hyper HTTPS client (which also handles plaintext http://) with `GrpcWebClientLayer`.
pub type GrpcWebSvc = GrpcWebClientService<
    HyperClient<HttpsConnector<HttpConnector>, GrpcWebCall<tonic::body::Body>>,
>;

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

/// Build a gRPC-Web service from a rustls `ClientConfig`.
/// The resulting service handles both `http://` and `https://` URLs.
fn build_grpc_web_svc(tls_config: ClientConfig) -> GrpcWebSvc {
    let https_connector = hyper_rustls::HttpsConnectorBuilder::new()
        .with_tls_config(tls_config)
        .https_or_http()
        .enable_http1()
        .build();

    let hyper_client = HyperClient::builder(TokioExecutor::new()).build(https_connector);

    ServiceBuilder::new()
        .layer(GrpcWebClientLayer::new())
        .service(hyper_client)
}

/// Load CA certificates from PEM bytes into a `RootCertStore`.
fn load_ca_certs(ca_pem: &[u8]) -> Result<RootCertStore, String> {
    let mut store = RootCertStore::empty();
    let certs: Vec<CertificateDer<'static>> = rustls_pemfile::certs(&mut BufReader::new(ca_pem))
        .collect::<Result<Vec<_>, _>>()
        .map_err(|e| format!("failed to parse CA PEM: {}", e))?;

    if certs.is_empty() {
        return Err("no certificates found in CA PEM".to_string());
    }

    for cert in certs {
        store
            .add(cert)
            .map_err(|e| format!("failed to add CA cert: {}", e))?;
    }
    Ok(store)
}

/// Load the platform's native root certificate store.
fn load_native_root_store() -> Result<RootCertStore, String> {
    let mut store = RootCertStore::empty();
    let certs = rustls_native_certs::load_native_certs();
    if !certs.errors.is_empty() {
        tracing::warn!(
            errors = ?certs.errors,
            "some native root certs could not be loaded"
        );
    }
    for cert in certs.certs {
        store
            .add(cert)
            .map_err(|e| format!("failed to add native root cert: {}", e))?;
    }
    if store.is_empty() {
        return Err("no native root certificates found".to_string());
    }
    Ok(store)
}

/// Create a gRPC-Web service for enrollment (server-verify only, no client cert).
/// When `ca_pem` is non-empty, uses it as the trust anchor.
/// When `ca_pem` is empty and the URL is `https://`, falls back to the platform's native root store.
/// For `http://` URLs (local dev), TLS is bypassed by the connector.
pub fn create_enrollment_svc(
    control_plane_url: &str,
    ca_pem: &[u8],
) -> Result<(GrpcWebSvc, Uri), String> {
    let uri: Uri = control_plane_url
        .parse()
        .map_err(|e| format!("invalid URL: {}", e))?;

    let tls_config = if control_plane_url.starts_with("http://") {
        // Plaintext — build a config with empty root store (won't be used for http://)
        ClientConfig::builder()
            .with_root_certificates(RootCertStore::empty())
            .with_no_client_auth()
    } else if ca_pem.is_empty() {
        let root_store = load_native_root_store()?;
        ClientConfig::builder()
            .with_root_certificates(root_store)
            .with_no_client_auth()
    } else {
        let root_store = load_ca_certs(ca_pem)?;
        ClientConfig::builder()
            .with_root_certificates(root_store)
            .with_no_client_auth()
    };

    Ok((build_grpc_web_svc(tls_config), uri))
}

/// Create a native gRPC channel with mTLS using stored project credentials.
///
/// Uses the stored Orthanc CA cert to verify the server (the gRPC server presents
/// an ephemeral cert signed by the same CA). Uses the stored client cert + key
/// for mutual TLS authentication.
///
/// For `http://` URLs (local dev), connects without TLS.
pub async fn create_mtls_channel(
    credential: &ProjectCredential,
    control_plane_url: &str,
) -> Result<tonic::transport::Channel, String> {
    use tonic::transport::{Certificate, ClientTlsConfig, Endpoint, Identity};

    let endpoint: Endpoint = control_plane_url
        .parse::<Endpoint>()
        .map_err(|e| format!("invalid gRPC URL: {}", e))?;

    let endpoint = if control_plane_url.starts_with("http://") {
        endpoint
    } else {
        let ca_cert = Certificate::from_pem(&credential.ca_cert_pem);
        let client_identity =
            Identity::from_pem(&credential.client_cert_pem, &credential.client_key_pem);

        let tls_config = ClientTlsConfig::new()
            .ca_certificate(ca_cert)
            .identity(client_identity);

        endpoint
            .tls_config(tls_config)
            .map_err(|e| format!("TLS config error: {}", e))?
    };

    endpoint
        .connect()
        .await
        .map_err(|e| format!("gRPC connect error: {}", e))
}
