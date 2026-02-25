use super::{escape_json, AiAdapter};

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
}
