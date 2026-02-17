use clap::{Parser, Subcommand};
use std::path::PathBuf;

use orthanc_agent::{config, credential, enrollment, heartbeat};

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

        /// CA certificate for verifying the control plane
        #[arg(long)]
        ca_cert: PathBuf,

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

        /// Override control plane URL for all projects
        #[arg(long, env = "ORTHANC_CONTROL_PLANE_URL")]
        control_plane_url: Option<String>,

        /// Heartbeat interval in seconds
        #[arg(long, default_value = "10")]
        heartbeat_interval: u64,

        /// Log level
        #[arg(long, default_value = "info")]
        log_level: String,

        /// Log format: "text" or "json"
        #[arg(long, env = "ORTHANC_LOG_FORMAT", default_value = "text")]
        log_format: String,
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
    let cli = Cli::parse();

    match cli.command {
        Command::Enroll {
            control_plane_url,
            token,
            ca_cert,
            credential_dir,
            hostname,
        } => {
            init_tracing("info", "text");
            if let Err(e) = enrollment::run_enroll(
                &control_plane_url,
                &token,
                &ca_cert,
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
            heartbeat_interval,
            log_level,
            log_format,
        } => {
            init_tracing(&log_level, &log_format);
            let cfg = config::AgentConfig {
                credential_dir: credential::expand_path(&credential_dir),
                control_plane_url,
                heartbeat_interval: std::time::Duration::from_secs(heartbeat_interval),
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
