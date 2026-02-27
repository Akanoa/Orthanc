use super::{escape_json, AiAdapter, ConversationMessage, ToolCallParseEvent, ToolResult};
use crate::capability::ToolDefinition;

pub struct GeminiAdapter;

impl AiAdapter for GeminiAdapter {
    fn build_url(&self, endpoint_url: &str, model: &str) -> String {
        format!(
            "{}/v1beta/models/{}:streamGenerateContent?alt=sse",
            endpoint_url.trim_end_matches('/'),
            model
        )
    }

    fn build_auth_headers(&self, api_key: &str) -> Vec<(String, String)> {
        vec![("x-goog-api-key".to_string(), api_key.to_string())]
    }

    fn build_request_body(
        &self,
        _model: &str,
        system_prompt: &str,
        messages: &[(String, String)],
    ) -> String {
        let mut content_parts = Vec::new();
        for (role, content) in messages {
            // Gemini uses "model" instead of "assistant"
            let api_role = match role.as_str() {
                "agent" | "assistant" => "model",
                other => other,
            };
            content_parts.push(format!(
                r#"{{"role":"{}","parts":[{{"text":"{}"}}]}}"#,
                api_role,
                escape_json(content)
            ));
        }

        let system_part = if system_prompt.is_empty() {
            String::new()
        } else {
            format!(
                r#","systemInstruction":{{"parts":[{{"text":"{}"}}]}}"#,
                escape_json(system_prompt)
            )
        };

        format!(
            r#"{{"contents":[{}]{}}}"#,
            content_parts.join(","),
            system_part
        )
    }

    fn parse_token_from_line(&self, line: &str) -> Option<String> {
        let data = line.strip_prefix("data: ")?;
        let parsed: serde_json::Value = serde_json::from_str(data).ok()?;
        parsed
            .get("candidates")
            .and_then(|c| c.get(0))
            .and_then(|c| c.get("content"))
            .and_then(|c| c.get("parts"))
            .and_then(|p| p.get(0))
            .and_then(|p| p.get("text"))
            .and_then(|t| t.as_str())
            .map(|s| s.to_string())
    }

    fn is_done(&self, line: &str) -> bool {
        line.contains("\"finishReason\":\"STOP\"")
    }

    fn build_request_body_with_tools(
        &self,
        _model: &str,
        system_prompt: &str,
        messages: &[ConversationMessage],
        tools: &[ToolDefinition],
    ) -> String {
        let mut contents = Vec::new();
        for msg in messages {
            match msg {
                ConversationMessage::Text { role, content } => {
                    let api_role = match role.as_str() {
                        "agent" | "assistant" => "model",
                        other => other,
                    };
                    contents.push(serde_json::json!({
                        "role": api_role,
                        "parts": [{"text": content}]
                    }));
                }
                ConversationMessage::ToolUse { id: _, name, input } => {
                    contents.push(serde_json::json!({
                        "role": "model",
                        "parts": [{"functionCall": {"name": name, "args": input}}]
                    }));
                }
                ConversationMessage::ToolResult {
                    tool_call_id: _,
                    content,
                    ..
                } => {
                    // Try to parse content as JSON for the response object
                    let response_val: serde_json::Value = serde_json::from_str(content)
                        .unwrap_or(serde_json::json!({"result": content}));
                    contents.push(serde_json::json!({
                        "role": "function",
                        "parts": [{"functionResponse": {"name": "tool", "response": response_val}}]
                    }));
                }
            }
        }

        let func_decls: Vec<serde_json::Value> = tools
            .iter()
            .map(|t| {
                serde_json::json!({
                    "name": t.name,
                    "description": t.description,
                    "parameters": t.input_schema
                })
            })
            .collect();

        let mut body = serde_json::json!({
            "contents": contents,
            "generationConfig": {"candidateCount": 1}
        });

        if !system_prompt.is_empty() {
            body["systemInstruction"] = serde_json::json!({"parts": [{"text": system_prompt}]});
        }
        if !func_decls.is_empty() {
            body["tools"] = serde_json::json!([{"functionDeclarations": func_decls}]);
        }
        serde_json::to_string(&body).unwrap()
    }

    fn parse_tool_calls(&self, line: &str) -> Option<ToolCallParseEvent> {
        let data = line.strip_prefix("data: ")?;
        let parsed: serde_json::Value = serde_json::from_str(data).ok()?;

        // Check for function calls in parts
        let parts = parsed
            .get("candidates")?
            .get(0)?
            .get("content")?
            .get("parts")?;

        if let Some(parts_arr) = parts.as_array() {
            for part in parts_arr {
                if let Some(fc) = part.get("functionCall") {
                    let name = fc.get("name")?.as_str()?.to_string();
                    let id = format!("gemini_{}", name);
                    // Gemini sends complete function calls (not streamed), so emit Start + args + End
                    // We return Start here; the caller should also check for the full args
                    return Some(ToolCallParseEvent::Start { id, name });
                }
            }
        }

        None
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
