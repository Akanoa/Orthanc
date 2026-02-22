//! Unit tests for AgentConfig: URL resolution precedence.

use orthanc_agent::config::AgentConfig;
use std::path::PathBuf;
use std::time::Duration;

fn make_config(cli_url: Option<&str>, grpc_url: Option<&str>) -> AgentConfig {
    AgentConfig {
        credential_dir: PathBuf::from("/tmp/creds"),
        control_plane_url: cli_url.map(String::from),
        grpc_url: grpc_url.map(String::from),
        heartbeat_interval: Duration::from_secs(10),
        credential_poll_interval: Duration::from_secs(30),
        health_port: 8080,
    }
}

#[test]
fn default_heartbeat_interval() {
    let cfg = make_config(None, None);
    assert_eq!(cfg.heartbeat_interval, Duration::from_secs(10));
}

#[test]
fn resolve_url_precedence() {
    // 1. No grpc_url, no CLI => enrollment URL
    let cfg = make_config(None, None);
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://enrollment.example.com"
    );

    // 2. No grpc_url, CLI set => CLI wins over enrollment
    let cfg = make_config(Some("https://cli.example.com"), None);
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://cli.example.com"
    );

    // 3. grpc_url set => grpc_url wins over CLI and enrollment
    let cfg = make_config(
        Some("https://cli.example.com"),
        Some("https://grpc.example.com:5526"),
    );
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://grpc.example.com:5526"
    );

    // 4. grpc_url set, no CLI => grpc_url wins over enrollment
    let cfg = make_config(None, Some("https://grpc.example.com:5526"));
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://grpc.example.com:5526"
    );
}
