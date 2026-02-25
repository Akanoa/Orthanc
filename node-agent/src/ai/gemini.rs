use super::{escape_json, AiAdapter};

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
}
