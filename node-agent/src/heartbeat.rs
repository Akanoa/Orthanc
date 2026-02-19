use std::collections::HashSet;
use std::time::Duration;

use tonic::Code;

use crate::config::AgentConfig;
use crate::connection;
use crate::credential::{CredentialStore, ProjectCredential};
use crate::proto::observability::{
    observability_service_client::ObservabilityServiceClient, DirectiveType, HeartbeatRequest,
    HeartbeatResponse,
};
use crate::shutdown::ShutdownSignal;

/// Result of processing directives from a heartbeat response.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum HeartbeatAction {
    Continue,
    Shutdown,
    Unenroll,
    Decommissioned,
}

/// Extract the action to take from heartbeat response directives.
/// Deduplicates directive_ids against the `seen` set.
pub fn process_directives(
    response: &HeartbeatResponse,
    seen: &mut HashSet<String>,
) -> HeartbeatAction {
    let mut action = HeartbeatAction::Continue;

    for directive in &response.directives {
        // Deduplicate by directive_id
        if !directive.directive_id.is_empty() && !seen.insert(directive.directive_id.clone()) {
            tracing::debug!(
                directive_id = %directive.directive_id,
                "ignoring duplicate directive"
            );
            continue;
        }

        let directive_type = DirectiveType::try_from(directive.r#type)
            .unwrap_or(DirectiveType::DirectiveUnspecified);

        match directive_type {
            DirectiveType::DirectiveDrainNode => {
                tracing::info!(
                    reason = %directive.reason,
                    "received DRAIN_NODE directive"
                );
                action = HeartbeatAction::Shutdown;
            }
            DirectiveType::DirectiveUnenrollProject => {
                tracing::info!(
                    reason = %directive.reason,
                    "received UNENROLL_PROJECT directive"
                );
                // Unenroll takes priority over continue but not over shutdown/decommissioned
                if action == HeartbeatAction::Continue {
                    action = HeartbeatAction::Unenroll;
                }
            }
            DirectiveType::DirectiveDecommissionConfirmed => {
                tracing::info!(
                    reason = %directive.reason,
                    "received DECOMMISSION_CONFIRMED directive"
                );
                // Decommissioned takes priority over unenroll/continue but not over shutdown
                if action != HeartbeatAction::Shutdown {
                    action = HeartbeatAction::Decommissioned;
                }
            }
            DirectiveType::DirectiveCancelTask => {
                tracing::info!(
                    reason = %directive.reason,
                    target_task_id = %directive.target_task_id,
                    "received CANCEL_TASK directive (ignored — no task execution)"
                );
            }
            _ => {
                tracing::debug!(r#type = directive.r#type, "ignoring unknown directive type");
            }
        }
    }

    action
}

/// Compute exponential backoff duration with ±20% jitter.
/// Base: 1s, factor: 2x, cap: 60s.
pub fn backoff_duration(retry_count: u32) -> Duration {
    let base_ms: u64 = 1000;
    let uncapped = base_ms.saturating_mul(1u64 << retry_count.min(6));
    let capped = uncapped.min(60_000);
    // ±20% jitter
    let jitter_range = capped / 5; // 20%
    let jitter = if jitter_range > 0 {
        // Simple deterministic-ish jitter using retry_count as seed
        // For real randomness we'd use rand, but this avoids an extra dep
        let pseudo = (retry_count as u64).wrapping_mul(7919) % (jitter_range * 2 + 1);
        pseudo as i64 - jitter_range as i64
    } else {
        0
    };
    Duration::from_millis((capped as i64 + jitter).max(100) as u64)
}

/// Run the heartbeat loop for a single project.
async fn heartbeat_loop(
    credential: ProjectCredential,
    control_plane_url: String,
    interval: Duration,
    mut shutdown: ShutdownSignal,
    credential_store: &CredentialStore,
) {
    let project_id = credential.metadata.project_id;
    let node_id = credential.metadata.node_id;
    let mut seen_directives: HashSet<String> = HashSet::new();
    let mut retry_count: u32 = 0;
    let mut draining = false;

    tracing::info!(
        project_id = %project_id,
        node_id = %node_id,
        url = %control_plane_url,
        "starting heartbeat loop"
    );

    let channel = match connection::create_mtls_channel(&credential, &control_plane_url).await {
        Ok(ch) => ch,
        Err(e) => {
            tracing::error!(project_id = %project_id, error = %e, "failed to create mTLS gRPC channel");
            return;
        }
    };

    let mut client = ObservabilityServiceClient::new(channel);
    let mut tick = tokio::time::interval(interval);

    loop {
        tokio::select! {
            _ = tick.tick() => {}
            _ = shutdown.recv() => {
                tracing::info!(project_id = %project_id, "shutdown signal received, stopping heartbeat");
                break;
            }
        }

        let request = HeartbeatRequest {
            node_id: node_id.to_string(),
            uruk_id: String::new(),
            task_id: String::new(),
            fencing_token: 0,
            current_state: crate::proto::observability::UrukState::Idle.into(),
            timestamp: Some(prost_types::Timestamp::from(std::time::SystemTime::now())),
            resource_usage: None,
            project_id: project_id.to_string(),
            drain_complete: draining,
        };

        match client.heartbeat(request).await {
            Ok(resp) => {
                let response = resp.into_inner();

                if retry_count > 0 {
                    tracing::info!(
                        project_id = %project_id,
                        previous_retries = retry_count,
                        "heartbeat recovered"
                    );
                    retry_count = 0;
                }

                tracing::debug!(
                    project_id = %project_id,
                    acknowledged = response.acknowledged,
                    directives = response.directives.len(),
                    "heartbeat sent"
                );

                match process_directives(&response, &mut seen_directives) {
                    HeartbeatAction::Continue => {}
                    HeartbeatAction::Shutdown => {
                        tracing::info!(project_id = %project_id, "draining node, stopping heartbeat");
                        break;
                    }
                    HeartbeatAction::Unenroll => {
                        // Enter draining state — next heartbeat will signal drain_complete=true
                        // (since this agent has no running tasks, drain is immediate)
                        tracing::info!(project_id = %project_id, "unenrolling project, entering draining state");
                        draining = true;
                    }
                    HeartbeatAction::Decommissioned => {
                        tracing::info!(project_id = %project_id, "decommission confirmed, removing credentials");
                        credential_store.remove(project_id);
                        break;
                    }
                }
            }
            Err(e) => {
                // Check for rejection (node unknown / permission denied)
                if e.code() == Code::NotFound || e.code() == Code::PermissionDenied {
                    tracing::error!(
                        project_id = %project_id,
                        code = ?e.code(),
                        message = %e.message(),
                        "heartbeat rejected — removing credentials"
                    );
                    credential_store.remove(project_id);
                    break;
                }

                // Transient error — retry with backoff
                retry_count += 1;
                let delay = backoff_duration(retry_count);
                tracing::warn!(
                    project_id = %project_id,
                    error = %e,
                    retry_count = retry_count,
                    backoff_ms = delay.as_millis() as u64,
                    "heartbeat failed, will retry"
                );

                tokio::select! {
                    _ = tokio::time::sleep(delay) => {}
                    _ = shutdown.recv() => {
                        tracing::info!(project_id = %project_id, "shutdown during backoff");
                        break;
                    }
                }

                // Rebuild gRPC channel on transient errors
                match connection::create_mtls_channel(&credential, &control_plane_url).await {
                    Ok(new_channel) => {
                        client = ObservabilityServiceClient::new(new_channel);
                    }
                    Err(e) => {
                        tracing::error!(
                            project_id = %project_id,
                            error = %e,
                            "failed to rebuild mTLS gRPC channel"
                        );
                    }
                }
            }
        }
    }

    tracing::info!(project_id = %project_id, "heartbeat loop ended");
}

/// Run the daemon: start health server, load all credentials, spawn heartbeat loops, wait for shutdown.
pub async fn run_daemon(config: AgentConfig) -> Result<(), String> {
    let (coordinator, signal) = crate::shutdown::ShutdownCoordinator::new();

    // Start health server first (FR-002: available before gRPC connections)
    let health_signal = signal.clone();
    let health_port = config.health_port;
    let health_handle = tokio::spawn(async move {
        if let Err(e) = crate::health::run_health_server(health_port, health_signal).await {
            tracing::error!(error = %e, "health server failed");
        }
    });

    let store = CredentialStore::new(&config.credential_dir);
    let credentials = store.load_all();

    let mut join_set = tokio::task::JoinSet::new();

    if credentials.is_empty() {
        tracing::warn!(
            dir = %config.credential_dir.display(),
            "no enrolled projects found — running health server only"
        );
    } else {
        tracing::info!(
            projects = credentials.len(),
            dir = %config.credential_dir.display(),
            "loaded enrolled projects"
        );

        for cred in credentials {
            let url = config.resolve_url(&cred.metadata.control_plane_url);
            let interval = config.heartbeat_interval;
            let sig = signal.clone();
            let cred_dir = config.credential_dir.clone();

            join_set.spawn(async move {
                let store = CredentialStore::new(&cred_dir);
                heartbeat_loop(cred, url, interval, sig, &store).await;
            });
        }
    }

    // Wait for shutdown signal from OS
    crate::shutdown::wait_for_signal(coordinator).await;

    // Wait for all heartbeat loops to finish (they'll see the shutdown signal)
    while join_set.join_next().await.is_some() {}

    // Wait for health server to finish
    let _ = health_handle.await;

    tracing::info!("all tasks stopped, daemon exiting");
    Ok(())
}
