use clap::{Parser, Subcommand};
use std::path::PathBuf;

use orthanc_agent::{chat, config, credential, enrollment, heartbeat};

#[derive(Parser)]
#[command(name = "orthanc-agent", version, about = "Orthanc node agent")]
struct Cli {
    #[command(subcommand)]
    command: Command,
}

#[derive(Subcommand)]
enum Command {
    /// Enroll this node to a project using an enrollment token
    Enroll {
        /// Control plane gRPC URL
        #[arg(long)]
        control_plane_url: String,

        /// Enrollment token (or set ORTHANC_ENROLL_TOKEN)
        #[arg(long, env = "ORTHANC_ENROLL_TOKEN")]
        token: String,

        /// CA certificate file path for verifying the control plane
        #[arg(long)]
        ca_cert: Option<PathBuf>,

        /// Inline CA certificate PEM content (takes precedence over --ca-cert).
        /// Only needed when the control plane uses a self-signed/private CA.
        /// Do NOT set for public CAs (Let's Encrypt) — use native/bundled roots instead.
        #[arg(long)]
        ca_cert_pem: Option<String>,

        /// Directory to store credentials
        #[arg(
            long,
            env = "ORTHANC_CREDENTIAL_DIR",
            default_value = "~/.orthanc/credentials"
        )]
        credential_dir: PathBuf,

        /// Hostname to report
        #[arg(long, default_value_t = hostname())]
        hostname: String,
    },
    /// Run the heartbeat daemon for all enrolled projects
    Run {
        /// Directory containing credentials
        #[arg(
            long,
            env = "ORTHANC_CREDENTIAL_DIR",
            default_value = "~/.orthanc/credentials"
        )]
        credential_dir: PathBuf,

        /// Override control plane URL (fallback for gRPC if --grpc-url is not set)
        #[arg(long, env = "ORTHANC_CONTROL_PLANE_URL")]
        control_plane_url: Option<String>,

        /// gRPC URL for heartbeat mTLS (e.g. https://host:5526)
        #[arg(long, env = "ORTHANC_GRPC_URL")]
        grpc_url: Option<String>,

        /// Heartbeat interval in seconds
        #[arg(long, default_value = "10")]
        heartbeat_interval: u64,

        /// Log level
        #[arg(long, default_value = "info")]
        log_level: String,

        /// Log format: "text" or "json"
        #[arg(long, env = "ORTHANC_LOG_FORMAT", default_value = "text")]
        log_format: String,

        /// Credential polling interval in seconds (fallback detection)
        #[arg(long, env = "ORTHANC_CREDENTIAL_POLL_INTERVAL", default_value = "30")]
        credential_poll_interval: u64,

        /// Port for the HTTP health/liveness endpoint
        #[arg(long, env = "ORTHANC_HEALTH_PORT", default_value = "8080")]
        health_port: u16,
    },
    /// Show enrolled projects and their status
    Status {
        /// Directory containing credentials
        #[arg(
            long,
            env = "ORTHANC_CREDENTIAL_DIR",
            default_value = "~/.orthanc/credentials"
        )]
        credential_dir: PathBuf,
    },
}

fn hostname() -> String {
    gethostname::gethostname().to_string_lossy().into_owned()
}

/// Resolve CA certificate PEM bytes from inline content or file path.
/// Returns empty `Vec` when no custom CA is provided (native roots will be used).
fn resolve_ca_pem(ca_cert_pem: Option<String>, ca_cert: Option<PathBuf>) -> Vec<u8> {
    // Inline PEM takes precedence
    if let Some(pem) = ca_cert_pem {
        return pem.replace("\\n", "\n").into_bytes();
    }
    // File path
    if let Some(path) = ca_cert {
        match std::fs::read(&path) {
            Ok(bytes) => return bytes,
            Err(e) => {
                eprintln!("Error: failed to read CA cert {}: {}", path.display(), e);
                std::process::exit(1);
            }
        }
    }
    // No custom CA provided — return empty to use native root store fallback
    Vec::new()
}

fn init_tracing(level: &str, format: &str) {
    use tracing_subscriber::EnvFilter;

    let filter = EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new(level));

    match format {
        "json" => {
            tracing_subscriber::fmt()
                .json()
                .with_env_filter(filter)
                .init();
        }
        _ => {
            tracing_subscriber::fmt().with_env_filter(filter).init();
        }
    }
}

#[tokio::main]
async fn main() {
    rustls::crypto::ring::default_provider()
        .install_default()
        .expect("failed to install rustls CryptoProvider");

    let cli = Cli::parse();

    match cli.command {
        Command::Enroll {
            control_plane_url,
            token,
            ca_cert,
            ca_cert_pem,
            credential_dir,
            hostname,
        } => {
            init_tracing("info", "text");

            let ca_pem = resolve_ca_pem(ca_cert_pem, ca_cert);

            if let Err(e) = enrollment::run_enroll(
                &control_plane_url,
                &token,
                &ca_pem,
                &credential::expand_path(&credential_dir),
                &hostname,
            )
            .await
            {
                tracing::error!(error = %e, "enrollment failed");
                std::process::exit(1);
            }
        }
        Command::Run {
            credential_dir,
            control_plane_url,
            grpc_url,
            heartbeat_interval,
            log_level,
            log_format,
            credential_poll_interval,
            health_port,
        } => {
            init_tracing(&log_level, &log_format);

            let askpass = chat::find_askpass_binary();
            if askpass.exists() {
                tracing::info!(path = %askpass.display(), "orthanc-askpass available");
            } else {
                tracing::warn!(path = %askpass.display(), "orthanc-askpass not found — git operations will fail");
            }

            let cfg = config::AgentConfig {
                credential_dir: credential::expand_path(&credential_dir),
                control_plane_url,
                grpc_url,
                heartbeat_interval: std::time::Duration::from_secs(heartbeat_interval),
                credential_poll_interval: std::time::Duration::from_secs(credential_poll_interval),
                health_port,
            };
            if let Err(e) = heartbeat::run_daemon(cfg).await {
                tracing::error!(error = %e, "agent daemon failed");
                std::process::exit(1);
            }
        }
        Command::Status { credential_dir } => {
            init_tracing("warn", "text");
            let dir = credential::expand_path(&credential_dir);
            let creds = credential::CredentialStore::new(&dir).load_all();
            if creds.is_empty() {
                println!("No enrolled projects found in {}", dir.display());
            } else {
                println!(
                    "{:<38} {:<38} {:<26} CONTROL_PLANE_URL",
                    "PROJECT_ID", "NODE_ID", "ENROLLED_AT"
                );
                for c in &creds {
                    println!(
                        "{:<38} {:<38} {:<26} {}",
                        c.metadata.project_id,
                        c.metadata.node_id,
                        c.metadata.enrolled_at.to_rfc3339(),
                        c.metadata.control_plane_url,
                    );
                }
                println!("\n{} project(s) enrolled.", creds.len());
            }
        }
    }
}
