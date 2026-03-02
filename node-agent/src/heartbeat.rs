use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::time::Duration;

use tokio::sync::{mpsc, watch};
use tonic::Code;
use uuid::Uuid;

use crate::config::AgentConfig;
use crate::connection;
use crate::credential::{CredentialDiff, CredentialStore, ProjectCredential};
use crate::proto::uruk::{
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

/// Tracking entry for a running heartbeat loop.
struct ActiveLoop {
    reload_tx: watch::Sender<bool>,
}

/// Run the heartbeat loop for a single project. Returns the project_id on exit
/// so the reconciliation loop can track which loop ended.
async fn heartbeat_loop(
    mut credential: ProjectCredential,
    control_plane_url: String,
    interval: Duration,
    mut shutdown: ShutdownSignal,
    mut reload: watch::Receiver<bool>,
    credential_dir: PathBuf,
) -> Uuid {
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
            return project_id;
        }
    };

    let mut client = ObservabilityServiceClient::new(channel);
    let mut tick = tokio::time::interval(interval);
    let store = CredentialStore::new(&credential_dir);

    loop {
        tokio::select! {
            _ = tick.tick() => {}
            _ = shutdown.recv() => {
                tracing::info!(project_id = %project_id, "shutdown signal received, stopping heartbeat");
                break;
            }
            result = reload.changed() => {
                if result.is_ok() && *reload.borrow() {
                    tracing::info!(project_id = %project_id, "reloading credentials");
                    match store.load(project_id) {
                        Ok(new_cred) => {
                            match connection::create_mtls_channel(&new_cred, &control_plane_url).await {
                                Ok(new_channel) => {
                                    client = ObservabilityServiceClient::new(new_channel);
                                    credential = new_cred;
                                    tracing::info!(project_id = %project_id, "credentials reloaded successfully");
                                }
                                Err(e) => {
                                    tracing::error!(
                                        project_id = %project_id,
                                        error = %e,
                                        "failed to create mTLS channel with reloaded credentials"
                                    );
                                }
                            }
                        }
                        Err(e) => {
                            tracing::error!(
                                project_id = %project_id,
                                error = %e,
                                "failed to reload credentials from disk"
                            );
                        }
                    }
                }
                continue;
            }
        }

        let request = HeartbeatRequest {
            node_id: node_id.to_string(),
            uruk_id: String::new(),
            task_id: String::new(),
            fencing_token: 0,
            current_state: crate::proto::uruk::UrukState::Idle.into(),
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
                        store.remove(project_id);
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
                    store.remove(project_id);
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
    project_id
}

/// Spawn a heartbeat loop for a credential and track it.
fn spawn_heartbeat_loop(
    config: &AgentConfig,
    signal: &ShutdownSignal,
    cred: ProjectCredential,
    active_loops: &mut HashMap<Uuid, ActiveLoop>,
    join_set: &mut tokio::task::JoinSet<Uuid>,
) {
    let project_id = cred.metadata.project_id;
    let url = config.resolve_url(&cred.metadata.control_plane_url);
    let interval = config.heartbeat_interval;
    let sig = signal.clone();
    let cred_dir = config.credential_dir.clone();
    let (reload_tx, reload_rx) = watch::channel(false);

    // Spawn chat channel alongside heartbeat (same credentials, same shutdown signal)
    let chat_cred = cred.clone();
    let chat_url = url.clone();
    let chat_sig = signal.clone();
    let chat_cred_dir = config.credential_dir.clone();
    tokio::spawn(crate::chat::chat_channel_loop(
        chat_cred,
        chat_url,
        chat_sig,
        chat_cred_dir,
    ));

    join_set.spawn(heartbeat_loop(
        cred, url, interval, sig, reload_rx, cred_dir,
    ));
    active_loops.insert(project_id, ActiveLoop { reload_tx });
}

/// Process a credential diff from the watcher: spawn new loops, signal reloads.
fn reconcile_diff(
    diff: CredentialDiff,
    config: &AgentConfig,
    signal: &ShutdownSignal,
    store: &CredentialStore,
    active_loops: &mut HashMap<Uuid, ActiveLoop>,
    join_set: &mut tokio::task::JoinSet<Uuid>,
) {
    // Handle added projects — spawn new heartbeat loops
    for project_id in diff.added {
        if active_loops.contains_key(&project_id) {
            tracing::debug!(project_id = %project_id, "already active, skipping");
            continue;
        }
        match store.load(project_id) {
            Ok(cred) => {
                tracing::info!(project_id = %project_id, "spawning heartbeat loop for new enrollment");
                spawn_heartbeat_loop(config, signal, cred, active_loops, join_set);
            }
            Err(e) => {
                tracing::error!(project_id = %project_id, error = %e, "failed to load credential for new enrollment");
            }
        }
    }

    // Handle changed projects — signal reload to existing loops (FR-008: no duplicates)
    for project_id in diff.changed {
        if let Some(active) = active_loops.get(&project_id) {
            tracing::info!(project_id = %project_id, "signaling credential reload");
            let _ = active.reload_tx.send(true);
        }
    }

    // Removed projects — informational only (decommission handled by directives)
    for project_id in &diff.removed {
        tracing::debug!(project_id = %project_id, "credential directory removed (informational)");
    }
}

/// Run the daemon: start health server, load credentials, watch for changes,
/// reconcile heartbeat loops, wait for shutdown.
pub async fn run_daemon(config: AgentConfig) -> Result<(), String> {
    let (coordinator, signal) = crate::shutdown::ShutdownCoordinator::new();

    // Write PID file for inter-process signaling (T009)
    let _pid_guard = crate::pid::PidGuard::write(&config.credential_dir)?;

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

    let mut active_loops: HashMap<Uuid, ActiveLoop> = HashMap::new();
    let mut join_set: tokio::task::JoinSet<Uuid> = tokio::task::JoinSet::new();

    if credentials.is_empty() {
        tracing::warn!(
            dir = %config.credential_dir.display(),
            "no enrolled projects found — waiting for enrollments"
        );
    } else {
        tracing::info!(
            projects = credentials.len(),
            dir = %config.credential_dir.display(),
            "loaded enrolled projects"
        );

        for cred in credentials {
            spawn_heartbeat_loop(&config, &signal, cred, &mut active_loops, &mut join_set);
        }
    }

    // Setup credential watcher
    let sighup_rx = crate::shutdown::reload_signal();
    let (diff_tx, mut diff_rx) = mpsc::channel::<CredentialDiff>(8);
    let watcher = crate::watcher::CredentialWatcher::new(
        config.credential_dir.clone(),
        config.credential_poll_interval,
    );
    let watcher_signal = signal.clone();
    tokio::spawn(async move {
        watcher.run(sighup_rx, diff_tx, watcher_signal).await;
    });

    // Spawn signal handler (triggers shutdown on SIGTERM/SIGINT)
    tokio::spawn(async move {
        crate::shutdown::wait_for_signal(coordinator).await;
    });

    // Main reconciliation loop
    let mut shutdown = signal.clone();
    loop {
        tokio::select! {
            Some(diff) = diff_rx.recv() => {
                reconcile_diff(diff, &config, &signal, &store, &mut active_loops, &mut join_set);
            }
            result = join_set.join_next(), if !join_set.is_empty() => {
                if let Some(Ok(project_id)) = result {
                    active_loops.remove(&project_id);
                    tracing::debug!(project_id = %project_id, "heartbeat loop exited");
                }
            }
            _ = shutdown.recv() => {
                tracing::info!("shutdown signal received, stopping reconciliation loop");
                break;
            }
        }
    }

    // Wait for all heartbeat loops to finish (they'll see the shutdown signal)
    while join_set.join_next().await.is_some() {}

    // Wait for health server to finish
    let _ = health_handle.await;

    tracing::info!("all tasks stopped, daemon exiting");
    Ok(())
}
