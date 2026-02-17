//! Unit tests for AgentConfig: URL resolution precedence.

use orthanc_agent::config::AgentConfig;
use std::path::PathBuf;
use std::time::Duration;

fn make_config(cli_url: Option<&str>) -> AgentConfig {
    AgentConfig {
        credential_dir: PathBuf::from("/tmp/creds"),
        control_plane_url: cli_url.map(String::from),
        heartbeat_interval: Duration::from_secs(10),
    }
}

#[test]
fn resolve_url_uses_enrollment_when_no_override() {
    // Clear env to ensure clean test
    std::env::remove_var("ORTHANC_CONTROL_PLANE_URL");

    let cfg = make_config(None);
    let url = cfg.resolve_url("https://enrollment.example.com");
    assert_eq!(url, "https://enrollment.example.com");
}

#[test]
fn resolve_url_cli_overrides_enrollment() {
    std::env::remove_var("ORTHANC_CONTROL_PLANE_URL");

    let cfg = make_config(Some("https://cli.example.com"));
    let url = cfg.resolve_url("https://enrollment.example.com");
    assert_eq!(url, "https://cli.example.com");
}

#[test]
fn resolve_url_env_overrides_cli_and_enrollment() {
    std::env::set_var("ORTHANC_CONTROL_PLANE_URL", "https://env.example.com");

    let cfg = make_config(Some("https://cli.example.com"));
    let url = cfg.resolve_url("https://enrollment.example.com");
    assert_eq!(url, "https://env.example.com");

    // Clean up
    std::env::remove_var("ORTHANC_CONTROL_PLANE_URL");
}

#[test]
fn resolve_url_empty_env_falls_through() {
    std::env::set_var("ORTHANC_CONTROL_PLANE_URL", "");

    let cfg = make_config(Some("https://cli.example.com"));
    let url = cfg.resolve_url("https://enrollment.example.com");
    assert_eq!(url, "https://cli.example.com");

    std::env::remove_var("ORTHANC_CONTROL_PLANE_URL");
}

#[test]
fn default_heartbeat_interval() {
    let cfg = make_config(None);
    assert_eq!(cfg.heartbeat_interval, Duration::from_secs(10));
}
