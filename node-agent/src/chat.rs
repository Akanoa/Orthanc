use std::collections::hash_map::DefaultHasher;
use std::hash::{Hash, Hasher};
use std::sync::Arc;
use std::time::Duration;

use futures_util::StreamExt;
use tokio::sync::{mpsc, Mutex};
use tonic::Streaming;

use crate::ai::rate_limit::RateLimiter;
use crate::ai::retry::{RetryError, RetryPolicy};
use crate::ai::{self, ConversationMessage, ToolCall, ToolCallParseEvent, ToolResult};
use crate::capability::register_builtins;
use crate::connection;
use crate::credential::ProjectCredential;
use crate::heartbeat::backoff_duration;
use crate::proto::uruk::{
    chat_execution_service_client::ChatExecutionServiceClient, control_plane_chat_event,
    node_chat_event, ChatComplete, ChatError, ChatTaskAssignment, ChatToken, ControlPlaneChatEvent,
    NodeChatEvent, NodeReady,
};
use crate::shutdown::ShutdownSignal;

const MAX_ITERATIONS: usize = 20;

const DEFAULT_WHITELIST: &[&str] = &[
    "git_read",
    "git_commit",
    "file_write",
    "shell_exec",
    "spawn_child",
];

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

    // Create shared rate limiter from env vars (if configured)
    let rate_limiter: Option<Arc<Mutex<RateLimiter>>> =
        RateLimiter::from_env().map(|rl| Arc::new(Mutex::new(rl)));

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

        let channel = match connection::create_mtls_channel(&credential, &control_plane_url).await {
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
        let disconnected = process_stream(incoming, tx, &mut shutdown, rate_limiter.clone()).await;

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
    rate_limiter: Option<Arc<Mutex<RateLimiter>>>,
) -> bool {
    loop {
        tokio::select! {
            msg = incoming.message() => {
                match msg {
                    Ok(Some(event)) => {
                        match event.event {
                            Some(control_plane_chat_event::Event::Assignment(assignment)) => {
                                let tx_clone = tx.clone();
                                let rl_clone = rate_limiter.clone();
                                tokio::spawn(async move {
                                    execute_chat_task(assignment, tx_clone, rl_clone).await;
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

/// Execute a single chat task with multi-turn tool support.
async fn execute_chat_task(
    assignment: ChatTaskAssignment,
    tx: mpsc::Sender<NodeChatEvent>,
    rate_limiter: Option<Arc<Mutex<RateLimiter>>>,
) {
    let task_id = assignment.task_id.clone();
    let start = std::time::Instant::now();

    tracing::debug!(
        task_id = %task_id,
        provider_type = %assignment.provider_type,
        model = %assignment.model,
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
                &format!("Unsupported AI provider type: {}", assignment.provider_type),
                false,
            )
            .await;
            return;
        }
    };

    // Build capability registry and resolve whitelist
    let registry = register_builtins();
    let whitelist: Vec<String> = if assignment.capability_whitelist.is_empty() {
        DEFAULT_WHITELIST.iter().map(|s| s.to_string()).collect()
    } else {
        assignment.capability_whitelist.clone()
    };
    tracing::info!(task_id = %task_id, whitelist = ?whitelist, "effective capability whitelist");

    let tool_defs = registry.tool_definitions(&whitelist);

    // Convert proto messages to ConversationMessage
    let mut messages: Vec<ConversationMessage> = assignment
        .messages
        .iter()
        .map(|m| ConversationMessage::Text {
            role: m.role.clone(),
            content: m.content.clone(),
        })
        .collect();

    let url = adapter.build_url(&assignment.endpoint_url, &assignment.model);
    let auth_headers = adapter.build_auth_headers(&assignment.api_key);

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

    let retry_policy = RetryPolicy::from_env();
    let mut stuck_detector = StuckLoopDetector::new();

    // Inject build version into the system prompt so the AI (and logs) can identify the exact build.
    let system_prompt = format!(
        "{}\n\n[orthanc-agent build {}]",
        assignment.system_prompt,
        env!("GIT_SHA_SHORT")
    );

    // Multi-turn conversation loop
    for iteration in 0..MAX_ITERATIONS {
        tracing::debug!(task_id = %task_id, iteration, "multi-turn loop iteration");

        let body = adapter.build_request_body_with_tools(
            &assignment.model,
            &system_prompt,
            &messages,
            &tool_defs,
        );

        // Proactive rate limiting: wait if token bucket is depleted
        if let Some(ref rl) = rate_limiter {
            rl.lock().await.acquire(&assignment.provider_type).await;
        }

        let outcome = match ai::retry::send_with_retry(
            &client,
            &url,
            &auth_headers,
            &body,
            &retry_policy,
            &assignment.provider_type,
        )
        .await
        {
            Ok(outcome) => outcome,
            Err(RetryError::RateLimitExhausted {
                attempts,
                total_wait,
                ..
            }) => {
                send_error(
                    &tx,
                    &task_id,
                    &format!(
                        "AI provider rate limit exceeded after {} attempts ({:.1}s total wait)",
                        attempts,
                        total_wait.as_secs_f64()
                    ),
                    true,
                )
                .await;
                return;
            }
            Err(RetryError::Transport {
                message, retryable, ..
            }) => {
                send_error(&tx, &task_id, &message, retryable).await;
                return;
            }
        };

        let response = outcome.response;
        let status = response.status();
        if !status.is_success() {
            // Read the error body for debugging — providers include details
            let error_body = response
                .text()
                .await
                .unwrap_or_else(|_| "<could not read response body>".to_string());
            // Try to extract a human-readable message from the JSON error body
            // Most providers use {"error":{"message":"..."}} (Anthropic, OpenAI)
            // or {"error":"..."} (simpler providers)
            let provider_message = serde_json::from_str::<serde_json::Value>(&error_body)
                .ok()
                .and_then(|json| {
                    let err = json.get("error")?;
                    if let Some(msg) = err.get("message").and_then(|m| m.as_str()) {
                        Some(msg.to_string())
                    } else {
                        err.as_str().map(|s| s.to_string())
                    }
                });

            let msg = match (status.as_u16(), &provider_message) {
                (401 | 403, _) => {
                    "AI provider authentication failed — check your API key".to_string()
                }
                (_, Some(detail)) => {
                    format!("AI provider error (HTTP {}): {}", status.as_u16(), detail)
                }
                (code, None) => format!("AI provider returned an error (HTTP {})", code),
            };
            tracing::warn!(
                task_id = %task_id,
                status = status.as_u16(),
                provider = %assignment.provider_type,
                body = %error_body,
                "AI provider error response"
            );
            send_error(&tx, &task_id, &msg, false).await;
            return;
        }

        // Stream response, accumulating text and tool calls
        let stream_result =
            stream_with_tool_calls(adapter.as_ref(), response, &tx, &task_id, start).await;

        let (full_text, tool_calls) = match stream_result {
            Ok(r) => r,
            Err(err_msg) => {
                send_error(&tx, &task_id, &err_msg, true).await;
                return;
            }
        };

        // If no tool calls, send final text and exit
        if tool_calls.is_empty() {
            let elapsed = start.elapsed();
            tracing::debug!(
                task_id = %task_id,
                duration_ms = elapsed.as_millis() as u64,
                response_len = full_text.len(),
                iterations = iteration + 1,
                "chat task complete (text-only response)"
            );
            let _ = tx
                .send(NodeChatEvent {
                    task_id: task_id.clone(),
                    event: Some(node_chat_event::Event::Complete(ChatComplete {
                        full_response: full_text,
                    })),
                })
                .await;
            return;
        }

        // Process tool calls
        let mut tool_results = Vec::new();
        let mut task_completed = false;

        for tc in &tool_calls {
            // Add tool use to conversation
            messages.push(ConversationMessage::ToolUse {
                id: tc.id.clone(),
                name: tc.name.clone(),
                input: tc.arguments.clone(),
            });

            // Check whitelist (task_complete is always allowed)
            if tc.name != "task_complete" && !whitelist.contains(&tc.name) {
                let available: Vec<&str> = whitelist.iter().map(|s| s.as_str()).collect();
                let err = format!(
                    "Capability '{}' is not in your whitelist. Available capabilities: {:?}",
                    tc.name, available
                );
                tool_results.push(ToolResult {
                    tool_call_id: tc.id.clone(),
                    content: err,
                    is_error: true,
                });
                continue;
            }

            // Validate args
            if let Err(validation_error) = registry.validate_args(&tc.name, &tc.arguments) {
                stuck_detector.push(&tc.name, &tc.arguments);
                if stuck_detector.is_stuck() {
                    send_error(
                        &tx,
                        &task_id,
                        "Stuck loop detected: same invalid tool call arguments 3 consecutive times",
                        false,
                    )
                    .await;
                    return;
                }
                let err_json = serde_json::to_string(&validation_error).unwrap_or_default();
                tool_results.push(ToolResult {
                    tool_call_id: tc.id.clone(),
                    content: err_json,
                    is_error: true,
                });
                continue;
            }

            // Reset stuck detector on valid call
            stuck_detector.clear();

            // task_complete → exit loop
            if tc.name == "task_complete" {
                let summary = tc
                    .arguments
                    .get("summary")
                    .and_then(|s| s.as_str())
                    .unwrap_or("Task completed");
                let elapsed = start.elapsed();
                tracing::info!(
                    task_id = %task_id,
                    duration_ms = elapsed.as_millis() as u64,
                    summary = %summary,
                    iterations = iteration + 1,
                    "task_complete signaled"
                );
                let _ = tx
                    .send(NodeChatEvent {
                        task_id: task_id.clone(),
                        event: Some(node_chat_event::Event::Complete(ChatComplete {
                            full_response: serde_json::to_string(&tc.arguments).unwrap_or_default(),
                        })),
                    })
                    .await;
                task_completed = true;
                break;
            }

            // Dispatch to capability (stubs return Permanent error)
            match registry.get(&tc.name) {
                Some(cap) => {
                    let ctx = crate::capability::CapabilityContext {
                        task_id: task_id.clone(),
                        fencing_token: 0,
                    };
                    match cap.execute(tc.arguments.clone(), &ctx).await {
                        Ok(result) => {
                            tool_results.push(ToolResult {
                                tool_call_id: tc.id.clone(),
                                content: serde_json::to_string(&result).unwrap_or_default(),
                                is_error: false,
                            });
                        }
                        Err(e) => {
                            let msg = match e {
                                crate::capability::CapabilityError::Permanent { message } => {
                                    message
                                }
                                crate::capability::CapabilityError::Transient {
                                    message, ..
                                } => message,
                                crate::capability::CapabilityError::InvalidInput { message } => {
                                    message
                                }
                                crate::capability::CapabilityError::Cancelled => {
                                    "Cancelled".to_string()
                                }
                            };
                            tool_results.push(ToolResult {
                                tool_call_id: tc.id.clone(),
                                content: msg,
                                is_error: true,
                            });
                        }
                    }
                }
                None => {
                    tool_results.push(ToolResult {
                        tool_call_id: tc.id.clone(),
                        content: format!("Unknown capability: {}", tc.name),
                        is_error: true,
                    });
                }
            }
        }

        if task_completed {
            return;
        }

        // Append tool results to messages and continue loop
        let result_messages = adapter.format_tool_results(&tool_results);
        messages.extend(result_messages);
    }

    // Max iterations exceeded
    send_error(
        &tx,
        &task_id,
        &format!(
            "Iteration budget exhausted: reached {} iterations without task_complete",
            MAX_ITERATIONS
        ),
        false,
    )
    .await;
}

/// Stream the AI provider response, accumulating text tokens and tool calls.
/// Returns (full_text, tool_calls) on success, Err(message) on stream error.
async fn stream_with_tool_calls(
    adapter: &dyn ai::AiAdapter,
    response: reqwest::Response,
    tx: &mpsc::Sender<NodeChatEvent>,
    task_id: &str,
    start: std::time::Instant,
) -> Result<(String, Vec<ToolCall>), String> {
    let mut full_text = String::new();
    let mut tool_calls: Vec<ToolCall> = Vec::new();
    let mut pending_tool_calls: std::collections::HashMap<String, (String, String)> =
        std::collections::HashMap::new(); // id -> (name, accumulated_args)
    let mut first_token = true;
    let mut stream = response.bytes_stream();
    let mut buffer = String::new();

    while let Some(chunk_result) = stream.next().await {
        let chunk = match chunk_result {
            Ok(c) => c,
            Err(e) => return Err(format!("AI provider stream interrupted: {}", e)),
        };

        buffer.push_str(&String::from_utf8_lossy(&chunk));

        while let Some(newline_pos) = buffer.find('\n') {
            let line = buffer[..newline_pos].trim_end_matches('\r').to_string();
            buffer = buffer[newline_pos + 1..].to_string();

            if line.is_empty() {
                continue;
            }

            // Try tool call parsing first
            if let Some(event) = adapter.parse_tool_calls(&line) {
                match event {
                    ToolCallParseEvent::Start { id, name } => {
                        pending_tool_calls.insert(id, (name, String::new()));
                    }
                    ToolCallParseEvent::ArgumentsDelta { id, delta } => {
                        // Find by exact id, or by any pending if id doesn't match
                        if let Some((_name, args)) = pending_tool_calls.get_mut(&id) {
                            args.push_str(&delta);
                        } else if let Some((_k, (_name, args))) =
                            pending_tool_calls.iter_mut().last()
                        {
                            args.push_str(&delta);
                        }
                    }
                    ToolCallParseEvent::End { id } => {
                        // Finalize: find the pending call and assemble
                        let key = if pending_tool_calls.contains_key(&id) {
                            Some(id)
                        } else {
                            pending_tool_calls.keys().last().cloned()
                        };
                        if let Some(key) = key {
                            if let Some((name, args_str)) = pending_tool_calls.remove(&key) {
                                let arguments: serde_json::Value = serde_json::from_str(&args_str)
                                    .unwrap_or(serde_json::json!({}));
                                tool_calls.push(ToolCall {
                                    id: key,
                                    name,
                                    arguments,
                                });
                            }
                        }
                    }
                    ToolCallParseEvent::TextDelta { content } => {
                        if first_token {
                            let elapsed = start.elapsed();
                            tracing::debug!(
                                task_id = %task_id,
                                first_token_ms = elapsed.as_millis() as u64,
                                "first token received from AI provider"
                            );
                            first_token = false;
                        }
                        full_text.push_str(&content);
                        let _ = tx
                            .send(NodeChatEvent {
                                task_id: task_id.to_string(),
                                event: Some(node_chat_event::Event::Token(ChatToken {
                                    token: content,
                                })),
                            })
                            .await;
                    }
                    ToolCallParseEvent::Done => {
                        // Finalize any remaining pending tool calls
                        for (id, (name, args_str)) in pending_tool_calls.drain() {
                            let arguments: serde_json::Value =
                                serde_json::from_str(&args_str).unwrap_or(serde_json::json!({}));
                            tool_calls.push(ToolCall {
                                id,
                                name,
                                arguments,
                            });
                        }
                        return Ok((full_text, tool_calls));
                    }
                }
                continue;
            }

            // Fall back to legacy token parsing
            if adapter.is_done(&line) {
                // Finalize any remaining pending tool calls
                for (id, (name, args_str)) in pending_tool_calls.drain() {
                    let arguments: serde_json::Value =
                        serde_json::from_str(&args_str).unwrap_or(serde_json::json!({}));
                    tool_calls.push(ToolCall {
                        id,
                        name,
                        arguments,
                    });
                }
                return Ok((full_text, tool_calls));
            }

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
                full_text.push_str(&token);
                let _ = tx
                    .send(NodeChatEvent {
                        task_id: task_id.to_string(),
                        event: Some(node_chat_event::Event::Token(ChatToken { token })),
                    })
                    .await;
            }
        }
    }

    // Stream ended without done signal — finalize pending
    for (id, (name, args_str)) in pending_tool_calls.drain() {
        let arguments: serde_json::Value =
            serde_json::from_str(&args_str).unwrap_or(serde_json::json!({}));
        tool_calls.push(ToolCall {
            id,
            name,
            arguments,
        });
    }

    Ok((full_text, tool_calls))
}

/// Detects when the AI is stuck producing the same invalid tool call repeatedly.
struct StuckLoopDetector {
    buffer: [(u64, u64); 3], // (name_hash, args_hash)
    count: usize,
}

impl StuckLoopDetector {
    fn new() -> Self {
        Self {
            buffer: [(0, 0); 3],
            count: 0,
        }
    }

    fn push(&mut self, name: &str, args: &serde_json::Value) {
        let mut h1 = DefaultHasher::new();
        name.hash(&mut h1);
        let name_hash = h1.finish();

        let mut h2 = DefaultHasher::new();
        let args_str = serde_json::to_string(args).unwrap_or_default();
        args_str.hash(&mut h2);
        let args_hash = h2.finish();

        let idx = self.count % 3;
        self.buffer[idx] = (name_hash, args_hash);
        self.count += 1;
    }

    fn is_stuck(&self) -> bool {
        self.count >= 3 && self.buffer[0] == self.buffer[1] && self.buffer[1] == self.buffer[2]
    }

    fn clear(&mut self) {
        self.buffer = [(0, 0); 3];
        self.count = 0;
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
