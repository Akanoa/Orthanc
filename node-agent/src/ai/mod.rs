pub mod anthropic;
pub mod azure;
pub mod gemini;
pub mod ollama;
pub mod openai;
pub mod openai_compat;
pub mod rate_limit;
pub mod retry;

use crate::capability::ToolDefinition;

/// Provider-agnostic conversation message for tool-aware methods.
#[derive(Debug, Clone)]
pub enum ConversationMessage {
    Text {
        role: String,
        content: String,
    },
    ToolUse {
        id: String,
        name: String,
        input: serde_json::Value,
    },
    ToolResult {
        tool_call_id: String,
        content: String,
        is_error: bool,
    },
}

/// A tool call assembled from streaming parse events.
#[derive(Debug, Clone)]
pub struct ToolCall {
    pub id: String,
    pub name: String,
    pub arguments: serde_json::Value,
}

/// Result of executing a tool call, sent back to the AI.
#[derive(Debug, Clone)]
pub struct ToolResult {
    pub tool_call_id: String,
    pub content: String,
    pub is_error: bool,
}

/// Streaming parse events emitted line-by-line during response streaming.
#[derive(Debug, Clone)]
pub enum ToolCallParseEvent {
    Start { id: String, name: String },
    ArgumentsDelta { id: String, delta: String },
    End { id: String },
    TextDelta { content: String },
    Done,
}

/// Trait for AI provider adapters. Each adapter knows how to build requests
/// and parse streaming responses for a specific AI provider.
pub trait AiAdapter: Send + Sync {
    /// Build the full URL for the streaming API call.
    fn build_url(&self, endpoint_url: &str, model: &str) -> String;

    /// Build authentication headers for the AI provider.
    fn build_auth_headers(&self, api_key: &str) -> Vec<(String, String)>;

    /// Build the JSON request body for the streaming API call.
    fn build_request_body(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[(String, String)],
    ) -> String;

    /// Try to extract a token from a streaming response line.
    /// Returns `Some(token)` if the line contains a token, `None` otherwise.
    fn parse_token_from_line(&self, line: &str) -> Option<String>;

    /// Check if the given line signals that the AI provider is done generating.
    fn is_done(&self, line: &str) -> bool;

    /// Build a JSON request body that includes tool definitions.
    fn build_request_body_with_tools(
        &self,
        model: &str,
        system_prompt: &str,
        messages: &[ConversationMessage],
        tools: &[ToolDefinition],
    ) -> String;

    /// Parse a streaming response line for tool call events.
    fn parse_tool_calls(&self, line: &str) -> Option<ToolCallParseEvent>;

    /// Format tool results as conversation messages for the next turn.
    fn format_tool_results(&self, results: &[ToolResult]) -> Vec<ConversationMessage>;
}

/// Get the appropriate adapter for a provider type string.
pub fn get_adapter(provider_type: &str) -> Option<Box<dyn AiAdapter>> {
    match provider_type {
        "anthropic" => Some(Box::new(anthropic::AnthropicAdapter)),
        "openai" => Some(Box::new(openai::OpenAiAdapter)),
        "gemini" => Some(Box::new(gemini::GeminiAdapter)),
        "ollama" => Some(Box::new(ollama::OllamaAdapter)),
        "azure_openai" => Some(Box::new(azure::AzureOpenAiAdapter)),
        "openai_compatible" => Some(Box::new(openai_compat::OpenAiCompatibleAdapter)),
        _ => None,
    }
}

/// Escape a string for safe inclusion in a JSON string value.
pub fn escape_json(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c => out.push(c),
        }
    }
    out
}

/// Format conversation messages as a JSON array string for providers that use
/// the OpenAI-style `messages` format (OpenAI, Ollama, Azure, OpenAI-compatible).
pub fn format_openai_messages(system_prompt: &str, messages: &[(String, String)]) -> String {
    let mut parts = Vec::new();
    if !system_prompt.is_empty() {
        parts.push(format!(
            r#"{{"role":"system","content":"{}"}}"#,
            escape_json(system_prompt)
        ));
    }
    for (role, content) in messages {
        let api_role = match role.as_str() {
            "agent" => "assistant",
            other => other,
        };
        parts.push(format!(
            r#"{{"role":"{}","content":"{}"}}"#,
            api_role,
            escape_json(content)
        ));
    }
    format!("[{}]", parts.join(","))
}
