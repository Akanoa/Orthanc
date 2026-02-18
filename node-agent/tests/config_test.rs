//! Unit tests for AgentConfig: URL resolution precedence.
//!
//! Tests that mutate env vars are grouped into a single test to avoid
//! race conditions (Rust runs tests in parallel by default, and env vars
//! are process-global).

use orthanc_agent::config::AgentConfig;
use std::path::PathBuf;
use std::time::Duration;

fn make_config(cli_url: Option<&str>) -> AgentConfig {
    AgentConfig {
        credential_dir: PathBuf::from("/tmp/creds"),
        control_plane_url: cli_url.map(String::from),
        heartbeat_interval: Duration::from_secs(10),
        health_port: 8080,
    }
}

#[test]
fn default_heartbeat_interval() {
    let cfg = make_config(None);
    assert_eq!(cfg.heartbeat_interval, Duration::from_secs(10));
}

/// All env-var-dependent URL resolution tests run sequentially within a
/// single test to avoid parallel env var mutation races.
#[test]
fn resolve_url_precedence() {
    // 1. No env, no CLI => enrollment URL
    std::env::remove_var("ORTHANC_CONTROL_PLANE_URL");
    let cfg = make_config(None);
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://enrollment.example.com"
    );

    // 2. No env, CLI set => CLI wins
    std::env::remove_var("ORTHANC_CONTROL_PLANE_URL");
    let cfg = make_config(Some("https://cli.example.com"));
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://cli.example.com"
    );

    // 3. Env set => env wins over CLI and enrollment
    std::env::set_var("ORTHANC_CONTROL_PLANE_URL", "https://env.example.com");
    let cfg = make_config(Some("https://cli.example.com"));
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://env.example.com"
    );

    // 4. Empty env => falls through to CLI
    std::env::set_var("ORTHANC_CONTROL_PLANE_URL", "");
    let cfg = make_config(Some("https://cli.example.com"));
    assert_eq!(
        cfg.resolve_url("https://enrollment.example.com"),
        "https://cli.example.com"
    );

    // Clean up
    std::env::remove_var("ORTHANC_CONTROL_PLANE_URL");
}
