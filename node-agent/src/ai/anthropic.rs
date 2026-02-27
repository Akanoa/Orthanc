use super::{escape_json, AiAdapter, ConversationMessage, ToolCallParseEvent, ToolResult};
use crate::capability::ToolDefinition;

pub struct AnthropicAdapter;

impl AiAdapter for AnthropicAdapter {
    fn build_url(&self, endpoint_url: &str, _model: &str) -> String {
        format!("{}/v1/messages", endpoint_url.trim_end_matches('/'))
    }

    fn build_auth_headers(&self, api_key: &str) -> Vec<(String, String)> {
        vec![
            ("x-api-key".to_string(), api_key.to_string()),
            ("anthropic-version".to_string(), "2023-06-01".to_string()),
        ]
    }

    fn build_request_body(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[(String, String)],
    ) -> String {
        let mut msg_parts = Vec::new();
        for (role, content) in messages {
            let api_role = match role.as_str() {
                "agent" => "assistant",
                other => other,
            };
            msg_parts.push(format!(
                r#"{{"role":"{}","content":"{}"}}"#,
                api_role,
                escape_json(content)
            ));
        }
        format!(
            r#"{{"model":"{}","max_tokens":4096,"system":"{}","messages":[{}],"stream":true}}"#,
            escape_json(model),
            escape_json(system_prompt),
            msg_parts.join(",")
        )
    }

    fn parse_token_from_line(&self, line: &str) -> Option<String> {
        let data = line.strip_prefix("data: ")?;
        let parsed: serde_json::Value = serde_json::from_str(data).ok()?;
        parsed
            .get("delta")
            .and_then(|d| d.get("text"))
            .and_then(|t| t.as_str())
            .map(|s| s.to_string())
    }

    fn is_done(&self, line: &str) -> bool {
        line.starts_with("event: message_stop")
    }

    fn build_request_body_with_tools(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[ConversationMessage],
        tools: &[ToolDefinition],
    ) -> String {
        let mut msgs = Vec::new();
        for msg in messages {
            match msg {
                ConversationMessage::Text { role, content } => {
                    let api_role = match role.as_str() {
                        "agent" => "assistant",
                        other => other,
                    };
                    msgs.push(serde_json::json!({
                        "role": api_role,
                        "content": content
                    }));
                }
                ConversationMessage::ToolUse { id, name, input } => {
                    msgs.push(serde_json::json!({
                        "role": "assistant",
                        "content": [{
                            "type": "tool_use",
                            "id": id,
                            "name": name,
                            "input": input
                        }]
                    }));
                }
                ConversationMessage::ToolResult {
                    tool_call_id,
                    content,
                    is_error,
                } => {
                    msgs.push(serde_json::json!({
                        "role": "user",
                        "content": [{
                            "type": "tool_result",
                            "tool_use_id": tool_call_id,
                            "content": content,
                            "is_error": is_error
                        }]
                    }));
                }
            }
        }

        let tool_defs: Vec<serde_json::Value> = tools
            .iter()
            .map(|t| {
                serde_json::json!({
                    "name": t.name,
                    "description": t.description,
                    "input_schema": t.input_schema
                })
            })
            .collect();

        let mut body = serde_json::json!({
            "model": model,
            "max_tokens": 4096,
            "system": system_prompt,
            "messages": msgs,
            "stream": true
        });
        if !tool_defs.is_empty() {
            body["tools"] = serde_json::Value::Array(tool_defs);
        }
        serde_json::to_string(&body).unwrap()
    }

    fn parse_tool_calls(&self, line: &str) -> Option<ToolCallParseEvent> {
        let data = line.strip_prefix("data: ")?;
        let parsed: serde_json::Value = serde_json::from_str(data).ok()?;
        let event_type = parsed.get("type")?.as_str()?;

        match event_type {
            "content_block_start" => {
                let cb = parsed.get("content_block")?;
                if cb.get("type")?.as_str()? == "tool_use" {
                    Some(ToolCallParseEvent::Start {
                        id: cb.get("id")?.as_str()?.to_string(),
                        name: cb.get("name")?.as_str()?.to_string(),
                    })
                } else {
                    None
                }
            }
            "content_block_delta" => {
                let delta = parsed.get("delta")?;
                let delta_type = delta.get("type")?.as_str()?;
                match delta_type {
                    "input_json_delta" => {
                        let partial = delta.get("partial_json")?.as_str()?.to_string();
                        // Use index as a placeholder for id — the caller tracks by position
                        let index = parsed.get("index")?.as_u64()?.to_string();
                        Some(ToolCallParseEvent::ArgumentsDelta {
                            id: index,
                            delta: partial,
                        })
                    }
                    "text_delta" => {
                        let text = delta.get("text")?.as_str()?.to_string();
                        Some(ToolCallParseEvent::TextDelta { content: text })
                    }
                    _ => None,
                }
            }
            "content_block_stop" => {
                let index = parsed.get("index")?.as_u64()?.to_string();
                Some(ToolCallParseEvent::End { id: index })
            }
            "message_stop" => Some(ToolCallParseEvent::Done),
            _ => None,
        }
    }

    fn format_tool_results(&self, results: &[ToolResult]) -> Vec<ConversationMessage> {
        results
            .iter()
            .map(|r| ConversationMessage::ToolResult {
                tool_call_id: r.tool_call_id.clone(),
                content: r.content.clone(),
                is_error: r.is_error,
            })
            .collect()
    }
}
