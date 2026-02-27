use super::openai::{
    build_openai_request_with_tools, format_openai_tool_results, parse_openai_tool_calls,
};
use super::{
    escape_json, format_openai_messages, AiAdapter, ConversationMessage, ToolCallParseEvent,
    ToolResult,
};
use crate::capability::ToolDefinition;

pub struct AzureOpenAiAdapter;

impl AiAdapter for AzureOpenAiAdapter {
    fn build_url(&self, endpoint_url: &str, model: &str) -> String {
        format!(
            "{}/openai/deployments/{}/chat/completions?api-version=2024-06-01",
            endpoint_url.trim_end_matches('/'),
            model
        )
    }

    fn build_auth_headers(&self, api_key: &str) -> Vec<(String, String)> {
        vec![("api-key".to_string(), api_key.to_string())]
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
        // Same SSE format as OpenAI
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
