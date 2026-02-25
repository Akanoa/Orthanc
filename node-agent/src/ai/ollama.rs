use super::{escape_json, format_openai_messages, AiAdapter};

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
}
