use super::{escape_json, format_openai_messages, AiAdapter};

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
}
