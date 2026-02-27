use super::openai::OpenAiAdapter;
use super::{AiAdapter, ConversationMessage, ToolCallParseEvent, ToolResult};
use crate::capability::ToolDefinition;

/// OpenAI-compatible adapter — delegates entirely to the OpenAI adapter.
/// The endpoint URL is expected to be the base URL of the compatible service.
pub struct OpenAiCompatibleAdapter;

impl AiAdapter for OpenAiCompatibleAdapter {
    fn build_url(&self, endpoint_url: &str, model: &str) -> String {
        OpenAiAdapter.build_url(endpoint_url, model)
    }

    fn build_auth_headers(&self, api_key: &str) -> Vec<(String, String)> {
        OpenAiAdapter.build_auth_headers(api_key)
    }

    fn build_request_body(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[(String, String)],
    ) -> String {
        OpenAiAdapter.build_request_body(model, system_prompt, messages)
    }

    fn parse_token_from_line(&self, line: &str) -> Option<String> {
        OpenAiAdapter.parse_token_from_line(line)
    }

    fn is_done(&self, line: &str) -> bool {
        OpenAiAdapter.is_done(line)
    }

    fn build_request_body_with_tools(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[ConversationMessage],
        tools: &[ToolDefinition],
    ) -> String {
        OpenAiAdapter.build_request_body_with_tools(model, system_prompt, messages, tools)
    }

    fn parse_tool_calls(&self, line: &str) -> Option<ToolCallParseEvent> {
        OpenAiAdapter.parse_tool_calls(line)
    }

    fn format_tool_results(&self, results: &[ToolResult]) -> Vec<ConversationMessage> {
        OpenAiAdapter.format_tool_results(results)
    }
}
