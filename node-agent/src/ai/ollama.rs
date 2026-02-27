use super::openai::{build_openai_request_with_tools, format_openai_tool_results};
use super::{
    escape_json, format_openai_messages, AiAdapter, ConversationMessage, ToolCallParseEvent,
    ToolResult,
};
use crate::capability::ToolDefinition;

pub struct OllamaAdapter;

impl AiAdapter for OllamaAdapter {
    fn build_url(&self, endpoint_url: &str, _model: &str) -> String {
        format!("{}/api/chat", endpoint_url.trim_end_matches('/'))
    }

    fn build_auth_headers(&self, _api_key: &str) -> Vec<(String, String)> {
        // Ollama requires no authentication
        vec![]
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
        // Ollama uses NDJSON (no "data: " prefix)
        if line.is_empty() {
            return None;
        }
        let parsed: serde_json::Value = serde_json::from_str(line).ok()?;
        parsed
            .get("message")
            .and_then(|m| m.get("content"))
            .and_then(|t| t.as_str())
            .map(|s| s.to_string())
    }

    fn is_done(&self, line: &str) -> bool {
        if line.is_empty() {
            return false;
        }
        serde_json::from_str::<serde_json::Value>(line)
            .ok()
            .and_then(|v| v.get("done").and_then(|d| d.as_bool()))
            .unwrap_or(false)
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
        // Ollama uses NDJSON (no "data: " prefix). Parse similarly to OpenAI but from raw JSON.
        if line.is_empty() {
            return None;
        }
        let parsed: serde_json::Value = serde_json::from_str(line).ok()?;

        // Check for tool calls in message
        if let Some(message) = parsed.get("message") {
            if let Some(tool_calls) = message.get("tool_calls") {
                if let Some(tc) = tool_calls.get(0) {
                    if let Some(func) = tc.get("function") {
                        let name = func.get("name")?.as_str()?.to_string();
                        let id = format!("ollama_{}", name);
                        return Some(ToolCallParseEvent::Start { id, name });
                    }
                }
            }
        }

        // Check done
        if parsed
            .get("done")
            .and_then(|d| d.as_bool())
            .unwrap_or(false)
        {
            return Some(ToolCallParseEvent::Done);
        }

        // Text content
        if let Some(content) = parsed
            .get("message")
            .and_then(|m| m.get("content"))
            .and_then(|c| c.as_str())
        {
            if !content.is_empty() {
                return Some(ToolCallParseEvent::TextDelta {
                    content: content.to_string(),
                });
            }
        }

        None
    }

    fn format_tool_results(&self, results: &[ToolResult]) -> Vec<ConversationMessage> {
        format_openai_tool_results(results)
    }
}
