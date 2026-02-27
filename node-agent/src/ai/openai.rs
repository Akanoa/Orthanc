use super::{
    escape_json, format_openai_messages, AiAdapter, ConversationMessage, ToolCallParseEvent,
    ToolResult,
};
use crate::capability::ToolDefinition;

pub struct OpenAiAdapter;

impl AiAdapter for OpenAiAdapter {
    fn build_url(&self, endpoint_url: &str, _model: &str) -> String {
        format!("{}/v1/chat/completions", endpoint_url.trim_end_matches('/'))
    }

    fn build_auth_headers(&self, api_key: &str) -> Vec<(String, String)> {
        vec![("Authorization".to_string(), format!("Bearer {}", api_key))]
    }

    fn build_request_body(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[(String, String)],
    ) -> String {
        let msgs = format_openai_messages(system_prompt, messages);
        format!(
            r#"{{"model":"{}","messages":{},"stream":true}}"#,
            escape_json(model),
            msgs
        )
    }

    fn parse_token_from_line(&self, line: &str) -> Option<String> {
        let data = line.strip_prefix("data: ")?;
        if data == "[DONE]" {
            return None;
        }
        let parsed: serde_json::Value = serde_json::from_str(data).ok()?;
        parsed
            .get("choices")
            .and_then(|c| c.get(0))
            .and_then(|c| c.get("delta"))
            .and_then(|d| d.get("content"))
            .and_then(|t| t.as_str())
            .map(|s| s.to_string())
    }

    fn is_done(&self, line: &str) -> bool {
        line == "data: [DONE]"
    }

    fn build_request_body_with_tools(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[ConversationMessage],
        tools: &[ToolDefinition],
    ) -> String {
        build_openai_request_with_tools(model, system_prompt, messages, tools)
    }

    fn parse_tool_calls(&self, line: &str) -> Option<ToolCallParseEvent> {
        parse_openai_tool_calls(line)
    }

    fn format_tool_results(&self, results: &[ToolResult]) -> Vec<ConversationMessage> {
        format_openai_tool_results(results)
    }
}

/// Shared OpenAI-format request builder (reused by Azure, Ollama, OpenAI-compat).
pub fn build_openai_request_with_tools(
    model: &str,
    system_prompt: &str,
    messages: &[ConversationMessage],
    tools: &[ToolDefinition],
) -> String {
    let mut msgs = Vec::new();
    if !system_prompt.is_empty() {
        msgs.push(serde_json::json!({"role": "system", "content": system_prompt}));
    }
    for msg in messages {
        match msg {
            ConversationMessage::Text { role, content } => {
                let api_role = match role.as_str() {
                    "agent" => "assistant",
                    other => other,
                };
                msgs.push(serde_json::json!({"role": api_role, "content": content}));
            }
            ConversationMessage::ToolUse { id, name, input } => {
                msgs.push(serde_json::json!({
                    "role": "assistant",
                    "tool_calls": [{
                        "id": id,
                        "type": "function",
                        "function": {
                            "name": name,
                            "arguments": serde_json::to_string(input).unwrap_or_default()
                        }
                    }]
                }));
            }
            ConversationMessage::ToolResult {
                tool_call_id,
                content,
                ..
            } => {
                msgs.push(serde_json::json!({
                    "role": "tool",
                    "tool_call_id": tool_call_id,
                    "content": content
                }));
            }
        }
    }

    let tool_defs: Vec<serde_json::Value> = tools
        .iter()
        .map(|t| {
            serde_json::json!({
                "type": "function",
                "function": {
                    "name": t.name,
                    "description": t.description,
                    "parameters": t.input_schema
                }
            })
        })
        .collect();

    let mut body = serde_json::json!({
        "model": model,
        "messages": msgs,
        "stream": true
    });
    if !tool_defs.is_empty() {
        body["tools"] = serde_json::Value::Array(tool_defs);
    }
    serde_json::to_string(&body).unwrap()
}

/// Shared OpenAI-format tool call parser (SSE).
pub fn parse_openai_tool_calls(line: &str) -> Option<ToolCallParseEvent> {
    let data = line.strip_prefix("data: ")?;
    if data == "[DONE]" {
        return Some(ToolCallParseEvent::Done);
    }
    let parsed: serde_json::Value = serde_json::from_str(data).ok()?;
    let choice = parsed.get("choices")?.get(0)?;
    let delta = choice.get("delta")?;

    // Check for tool calls
    if let Some(tool_calls) = delta.get("tool_calls") {
        if let Some(tc) = tool_calls.get(0) {
            let index = tc.get("index")?.as_u64()?.to_string();
            if let Some(func) = tc.get("function") {
                if let Some(name) = func.get("name").and_then(|n| n.as_str()) {
                    // First chunk: has function name → Start
                    let id = tc
                        .get("id")
                        .and_then(|i| i.as_str())
                        .unwrap_or(&index)
                        .to_string();
                    return Some(ToolCallParseEvent::Start {
                        id,
                        name: name.to_string(),
                    });
                }
                if let Some(args) = func.get("arguments").and_then(|a| a.as_str()) {
                    if !args.is_empty() {
                        return Some(ToolCallParseEvent::ArgumentsDelta {
                            id: index,
                            delta: args.to_string(),
                        });
                    }
                }
            }
        }
    }

    // Check finish_reason
    if let Some(finish) = choice.get("finish_reason").and_then(|f| f.as_str()) {
        if finish == "tool_calls" || finish == "stop" {
            return Some(ToolCallParseEvent::End { id: String::new() });
        }
    }

    // Check for text content
    if let Some(content) = delta.get("content").and_then(|c| c.as_str()) {
        if !content.is_empty() {
            return Some(ToolCallParseEvent::TextDelta {
                content: content.to_string(),
            });
        }
    }

    None
}

/// Shared OpenAI-format tool result formatter.
pub fn format_openai_tool_results(results: &[ToolResult]) -> Vec<ConversationMessage> {
    results
        .iter()
        .map(|r| ConversationMessage::ToolResult {
            tool_call_id: r.tool_call_id.clone(),
            content: r.content.clone(),
            is_error: r.is_error,
        })
        .collect()
}
