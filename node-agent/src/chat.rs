use std::time::Duration;

use futures_util::StreamExt;
use tokio::sync::mpsc;
use tonic::Streaming;

use crate::ai;
use crate::connection;
use crate::credential::ProjectCredential;
use crate::heartbeat::backoff_duration;
use crate::proto::uruk::{
    chat_execution_service_client::ChatExecutionServiceClient, control_plane_chat_event,
    node_chat_event, ChatComplete, ChatError, ChatToken, ChatTaskAssignment,
    ControlPlaneChatEvent, NodeChatEvent, NodeReady,
};
use crate::shutdown::ShutdownSignal;

/// Run the chat channel loop for a project. Connects to the CP ChatExecutionService,
/// sends NodeReady, and processes incoming task assignments.
pub async fn chat_channel_loop(
    credential: ProjectCredential,
    control_plane_url: String,
    mut shutdown: ShutdownSignal,
) {
    let project_id = credential.metadata.project_id;
    let node_id = credential.metadata.node_id;
    let mut retry_count: u32 = 0;

    tracing::info!(
        project_id = %project_id,
        node_id = %node_id,
        "starting chat channel loop"
    );

    loop {
        // Check shutdown before (re)connecting
        if shutdown.is_triggered() {
            break;
        }

        let channel = match connection::create_mtls_channel(&credential, &control_plane_url).await
        {
            Ok(ch) => ch,
            Err(e) => {
                retry_count += 1;
                let delay = backoff_duration(retry_count);
                tracing::warn!(
                    project_id = %project_id,
                    error = %e,
                    retry_count,
                    backoff_ms = delay.as_millis() as u64,
                    "chat channel: failed to create mTLS channel, will retry"
                );
                tokio::select! {
                    _ = tokio::time::sleep(delay) => continue,
                    _ = shutdown.recv() => break,
                }
            }
        };

        let mut client = ChatExecutionServiceClient::new(channel);

        // Create the outgoing (node→CP) channel
        let (tx, rx) = mpsc::channel::<NodeChatEvent>(32);
        let outgoing = tokio_stream::wrappers::ReceiverStream::new(rx);

        // Send NodeReady as the first message
        let ready_event = NodeChatEvent {
            task_id: String::new(),
            event: Some(node_chat_event::Event::Ready(NodeReady {
                node_id: node_id.to_string(),
                project_id: project_id.to_string(),
            })),
        };
        if tx.send(ready_event).await.is_err() {
            tracing::error!(
                project_id = %project_id,
                "chat channel: failed to send NodeReady"
            );
            continue;
        }

        // Open bidirectional stream
        let incoming = match client.chat_channel(outgoing).await {
            Ok(resp) => resp.into_inner(),
            Err(e) => {
                retry_count += 1;
                let delay = backoff_duration(retry_count);
                tracing::warn!(
                    project_id = %project_id,
                    error = %e,
                    retry_count,
                    backoff_ms = delay.as_millis() as u64,
                    "chat channel: stream open failed, will retry"
                );
                tokio::select! {
                    _ = tokio::time::sleep(delay) => continue,
                    _ = shutdown.recv() => break,
                }
            }
        };

        if retry_count > 0 {
            tracing::info!(
                project_id = %project_id,
                previous_retries = retry_count,
                "chat channel connected"
            );
            retry_count = 0;
        } else {
            tracing::info!(project_id = %project_id, "chat channel connected");
        }

        // Process incoming events from CP
        let disconnected = process_stream(incoming, tx, &mut shutdown).await;

        if !disconnected {
            // Clean shutdown
            break;
        }

        // Stream disconnected — retry
        retry_count += 1;
        let delay = backoff_duration(retry_count);
        tracing::warn!(
            project_id = %project_id,
            retry_count,
            backoff_ms = delay.as_millis() as u64,
            "chat channel disconnected, will reconnect"
        );
        tokio::select! {
            _ = tokio::time::sleep(delay) => {}
            _ = shutdown.recv() => break,
        }
    }

    tracing::info!(project_id = %project_id, "chat channel loop ended");
}

/// Process the bidirectional stream. Returns `true` if disconnected (should retry),
/// `false` if shutdown was requested.
async fn process_stream(
    mut incoming: Streaming<ControlPlaneChatEvent>,
    tx: mpsc::Sender<NodeChatEvent>,
    shutdown: &mut ShutdownSignal,
) -> bool {
    loop {
        tokio::select! {
            msg = incoming.message() => {
                match msg {
                    Ok(Some(event)) => {
                        match event.event {
                            Some(control_plane_chat_event::Event::Assignment(assignment)) => {
                                let tx_clone = tx.clone();
                                tokio::spawn(async move {
                                    execute_chat_task(assignment, tx_clone).await;
                                });
                            }
                            Some(control_plane_chat_event::Event::Cancellation(cancel)) => {
                                tracing::debug!(
                                    task_id = %cancel.task_id,
                                    reason = %cancel.reason,
                                    "received task cancellation (not yet supported)"
                                );
                            }
                            None => {
                                tracing::debug!("received empty control plane event");
                            }
                        }
                    }
                    Ok(None) => {
                        // Stream ended gracefully
                        tracing::info!("chat channel stream closed by server");
                        return true;
                    }
                    Err(e) => {
                        tracing::warn!(error = %e, "chat channel stream error");
                        return true;
                    }
                }
            }
            _ = shutdown.recv() => {
                tracing::info!("chat channel: shutdown signal received");
                return false;
            }
        }
    }
}

/// Execute a single chat task: call the AI provider and stream tokens back.
async fn execute_chat_task(assignment: ChatTaskAssignment, tx: mpsc::Sender<NodeChatEvent>) {
    let task_id = assignment.task_id.clone();
    let start = std::time::Instant::now();

    tracing::debug!(
        task_id = %task_id,
        provider_type = %assignment.provider_type,
        model = %assignment.model,
        // Credentials redacted — MUST NOT log api_key (FR-006)
        endpoint = %assignment.endpoint_url,
        message_count = assignment.messages.len(),
        "executing chat task"
    );

    let adapter = match ai::get_adapter(&assignment.provider_type) {
        Some(a) => a,
        None => {
            send_error(
                &tx,
                &task_id,
                &format!(
                    "Unsupported AI provider type: {}",
                    assignment.provider_type
                ),
                false,
            )
            .await;
            return;
        }
    };

    let url = adapter.build_url(&assignment.endpoint_url, &assignment.model);
    let auth_headers = adapter.build_auth_headers(&assignment.api_key);
    let messages: Vec<(String, String)> = assignment
        .messages
        .iter()
        .map(|m| (m.role.clone(), m.content.clone()))
        .collect();
    let body =
        adapter.build_request_body(&assignment.model, &assignment.system_prompt, &messages);

    // Build HTTP request
    let client = match reqwest::Client::builder()
        .timeout(Duration::from_secs(300))
        .connect_timeout(Duration::from_secs(10))
        .build()
    {
        Ok(c) => c,
        Err(e) => {
            send_error(
                &tx,
                &task_id,
                &format!("Failed to create HTTP client: {}", e),
                false,
            )
            .await;
            return;
        }
    };

    let mut request = client
        .post(&url)
        .header("Content-Type", "application/json")
        .body(body);

    for (key, value) in &auth_headers {
        request = request.header(key, value);
    }

    let response = match request.send().await {
        Ok(r) => r,
        Err(e) => {
            let msg = if e.is_connect() {
                format!("Cannot reach AI provider at {}", url)
            } else if e.is_timeout() {
                "AI provider timed out".to_string()
            } else {
                format!("AI provider stream interrupted: {}", e)
            };
            send_error(&tx, &task_id, &msg, true).await;
            return;
        }
    };

    // Check HTTP status
    let status = response.status();
    if !status.is_success() {
        let msg = match status.as_u16() {
            401 | 403 => {
                "AI provider authentication failed — check your API key".to_string()
            }
            429 => "AI provider rate limit exceeded — please wait and try again".to_string(),
            code => format!("AI provider returned an error (HTTP {})", code),
        };
        send_error(&tx, &task_id, &msg, status.as_u16() == 429).await;
        return;
    }

    // Stream response body line-by-line
    stream_response(adapter.as_ref(), response, &tx, &task_id, start).await;
}

/// Stream the AI provider response, parsing tokens and sending them back to CP.
async fn stream_response(
    adapter: &dyn ai::AiAdapter,
    response: reqwest::Response,
    tx: &mpsc::Sender<NodeChatEvent>,
    task_id: &str,
    start: std::time::Instant,
) {
    let mut full_response = String::new();
    let mut first_token = true;
    let mut stream = response.bytes_stream();
    let mut buffer = String::new();

    while let Some(chunk_result) = stream.next().await {
        let chunk = match chunk_result {
            Ok(c) => c,
            Err(e) => {
                send_error(
                    tx,
                    task_id,
                    &format!("AI provider stream interrupted: {}", e),
                    true,
                )
                .await;
                return;
            }
        };

        buffer.push_str(&String::from_utf8_lossy(&chunk));

        // Process complete lines from the buffer
        while let Some(newline_pos) = buffer.find('\n') {
            let line = buffer[..newline_pos].trim_end_matches('\r').to_string();
            buffer = buffer[newline_pos + 1..].to_string();

            if line.is_empty() {
                continue;
            }

            // Check done signal
            if adapter.is_done(&line) {
                let elapsed = start.elapsed();
                tracing::debug!(
                    task_id = %task_id,
                    duration_ms = elapsed.as_millis() as u64,
                    response_len = full_response.len(),
                    "chat task complete"
                );

                let _ = tx
                    .send(NodeChatEvent {
                        task_id: task_id.to_string(),
                        event: Some(node_chat_event::Event::Complete(ChatComplete {
                            full_response,
                        })),
                    })
                    .await;
                return;
            }

            // Try to parse a token
            if let Some(token) = adapter.parse_token_from_line(&line) {
                if first_token {
                    let elapsed = start.elapsed();
                    tracing::debug!(
                        task_id = %task_id,
                        first_token_ms = elapsed.as_millis() as u64,
                        "first token received from AI provider"
                    );
                    first_token = false;
                }

                full_response.push_str(&token);

                let _ = tx
                    .send(NodeChatEvent {
                        task_id: task_id.to_string(),
                        event: Some(node_chat_event::Event::Token(ChatToken {
                            token,
                        })),
                    })
                    .await;
            }
        }
    }

    // Stream ended without explicit done signal — send what we have
    if !full_response.is_empty() {
        let elapsed = start.elapsed();
        tracing::debug!(
            task_id = %task_id,
            duration_ms = elapsed.as_millis() as u64,
            "chat task complete (stream ended without done signal)"
        );
        let _ = tx
            .send(NodeChatEvent {
                task_id: task_id.to_string(),
                event: Some(node_chat_event::Event::Complete(ChatComplete {
                    full_response,
                })),
            })
            .await;
    } else {
        send_error(tx, task_id, "AI provider returned empty response", false).await;
    }
}

async fn send_error(
    tx: &mpsc::Sender<NodeChatEvent>,
    task_id: &str,
    message: &str,
    retryable: bool,
) {
    tracing::warn!(task_id = %task_id, error = %message, "chat task error");
    let _ = tx
        .send(NodeChatEvent {
            task_id: task_id.to_string(),
            event: Some(node_chat_event::Event::Error(ChatError {
                error_message: message.to_string(),
                retryable,
            })),
        })
        .await;
}
