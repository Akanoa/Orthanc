use orthanc_agent::ai::{self, AiAdapter};

fn sample_messages() -> Vec<(String, String)> {
    vec![
        ("user".to_string(), "Hello, how are you?".to_string()),
        ("agent".to_string(), "I'm doing well!".to_string()),
        ("user".to_string(), "Tell me a joke.".to_string()),
    ]
}

// ─── Anthropic ─────────────────────────────────────────────────────────────

mod anthropic {
    use super::*;
    use orthanc_agent::ai::anthropic::AnthropicAdapter;

    #[test]
    fn url_construction() {
        let adapter = AnthropicAdapter;
        assert_eq!(
            adapter.build_url("https://api.anthropic.com", "claude-3"),
            "https://api.anthropic.com/v1/messages"
        );
        // Trailing slash stripped
        assert_eq!(
            adapter.build_url("https://api.anthropic.com/", "claude-3"),
            "https://api.anthropic.com/v1/messages"
        );
    }

    #[test]
    fn auth_headers() {
        let adapter = AnthropicAdapter;
        let headers = adapter.build_auth_headers("sk-test-key");
        assert_eq!(headers.len(), 2);
        assert_eq!(
            headers[0],
            ("x-api-key".to_string(), "sk-test-key".to_string())
        );
        assert_eq!(
            headers[1],
            ("anthropic-version".to_string(), "2023-06-01".to_string())
        );
    }

    #[test]
    fn request_body() {
        let adapter = AnthropicAdapter;
        let body = adapter.build_request_body("claude-3", "You are helpful", &sample_messages());
        let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(parsed["model"], "claude-3");
        assert_eq!(parsed["max_tokens"], 4096);
        assert_eq!(parsed["system"], "You are helpful");
        assert_eq!(parsed["stream"], true);
        assert_eq!(parsed["messages"].as_array().unwrap().len(), 3);
        assert_eq!(parsed["messages"][1]["role"], "assistant");
    }

    #[test]
    fn token_parsing() {
        let adapter = AnthropicAdapter;
        assert_eq!(
            adapter.parse_token_from_line(r#"data: {"delta":{"text":"Hello"}}"#),
            Some("Hello".to_string())
        );
        assert_eq!(
            adapter.parse_token_from_line("event: content_block_start"),
            None
        );
        assert_eq!(adapter.parse_token_from_line(""), None);
    }

    #[test]
    fn done_detection() {
        let adapter = AnthropicAdapter;
        assert!(adapter.is_done("event: message_stop"));
        assert!(!adapter.is_done("event: content_block_start"));
        assert!(!adapter.is_done(r#"data: {"delta":{"text":"hi"}}"#));
    }
}

// ─── OpenAI ────────────────────────────────────────────────────────────────

mod openai {
    use super::*;
    use orthanc_agent::ai::openai::OpenAiAdapter;

    #[test]
    fn url_construction() {
        let adapter = OpenAiAdapter;
        assert_eq!(
            adapter.build_url("https://api.openai.com", "gpt-4"),
            "https://api.openai.com/v1/chat/completions"
        );
    }

    #[test]
    fn auth_headers() {
        let adapter = OpenAiAdapter;
        let headers = adapter.build_auth_headers("sk-openai-key");
        assert_eq!(headers.len(), 1);
        assert_eq!(
            headers[0],
            (
                "Authorization".to_string(),
                "Bearer sk-openai-key".to_string()
            )
        );
    }

    #[test]
    fn request_body() {
        let adapter = OpenAiAdapter;
        let body = adapter.build_request_body("gpt-4", "You are helpful", &sample_messages());
        let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(parsed["model"], "gpt-4");
        assert_eq!(parsed["stream"], true);
        // system prompt + 3 messages = 4
        assert_eq!(parsed["messages"].as_array().unwrap().len(), 4);
        assert_eq!(parsed["messages"][0]["role"], "system");
    }

    #[test]
    fn token_parsing() {
        let adapter = OpenAiAdapter;
        assert_eq!(
            adapter.parse_token_from_line(r#"data: {"choices":[{"delta":{"content":"world"}}]}"#),
            Some("world".to_string())
        );
        assert_eq!(adapter.parse_token_from_line("data: [DONE]"), None);
        assert_eq!(adapter.parse_token_from_line(""), None);
    }

    #[test]
    fn done_detection() {
        let adapter = OpenAiAdapter;
        assert!(adapter.is_done("data: [DONE]"));
        assert!(!adapter.is_done(r#"data: {"choices":[{"delta":{"content":"hi"}}]}"#));
    }
}

// ─── Gemini ────────────────────────────────────────────────────────────────

mod gemini {
    use super::*;
    use orthanc_agent::ai::gemini::GeminiAdapter;

    #[test]
    fn url_construction() {
        let adapter = GeminiAdapter;
        assert_eq!(
            adapter.build_url("https://generativelanguage.googleapis.com", "gemini-pro"),
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-pro:streamGenerateContent?alt=sse"
        );
    }

    #[test]
    fn auth_headers() {
        let adapter = GeminiAdapter;
        let headers = adapter.build_auth_headers("AIza-key");
        assert_eq!(headers.len(), 1);
        assert_eq!(
            headers[0],
            ("x-goog-api-key".to_string(), "AIza-key".to_string())
        );
    }

    #[test]
    fn request_body() {
        let adapter = GeminiAdapter;
        let body = adapter.build_request_body("gemini-pro", "Be concise", &sample_messages());
        let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(parsed["contents"].as_array().unwrap().len(), 3);
        // "agent" role mapped to "model"
        assert_eq!(parsed["contents"][1]["role"], "model");
        assert!(parsed["systemInstruction"]["parts"][0]["text"]
            .as_str()
            .unwrap()
            .contains("Be concise"));
    }

    #[test]
    fn token_parsing() {
        let adapter = GeminiAdapter;
        assert_eq!(
            adapter.parse_token_from_line(
                r#"data: {"candidates":[{"content":{"parts":[{"text":"hi"}]}}]}"#
            ),
            Some("hi".to_string())
        );
        assert_eq!(adapter.parse_token_from_line(""), None);
    }

    #[test]
    fn done_detection() {
        let adapter = GeminiAdapter;
        assert!(adapter.is_done(
            r#"data: {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"done"}]}}]}"#
        ));
        assert!(!adapter.is_done(r#"data: {"candidates":[{"content":{"parts":[{"text":"hi"}]}}]}"#));
    }
}

// ─── Ollama ────────────────────────────────────────────────────────────────

mod ollama {
    use super::*;
    use orthanc_agent::ai::ollama::OllamaAdapter;

    #[test]
    fn url_construction() {
        let adapter = OllamaAdapter;
        assert_eq!(
            adapter.build_url("http://localhost:11434", "llama3"),
            "http://localhost:11434/api/chat"
        );
    }

    #[test]
    fn auth_headers() {
        let adapter = OllamaAdapter;
        let headers = adapter.build_auth_headers("");
        assert!(headers.is_empty());
    }

    #[test]
    fn request_body() {
        let adapter = OllamaAdapter;
        let body = adapter.build_request_body("llama3", "Be helpful", &sample_messages());
        let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(parsed["model"], "llama3");
        assert_eq!(parsed["stream"], true);
        // system + 3 messages = 4
        assert_eq!(parsed["messages"].as_array().unwrap().len(), 4);
    }

    #[test]
    fn token_parsing_ndjson() {
        let adapter = OllamaAdapter;
        assert_eq!(
            adapter.parse_token_from_line(r#"{"message":{"content":"hey"},"done":false}"#),
            Some("hey".to_string())
        );
        assert_eq!(adapter.parse_token_from_line(""), None);
    }

    #[test]
    fn done_detection() {
        let adapter = OllamaAdapter;
        assert!(adapter.is_done(r#"{"message":{"content":""},"done":true}"#));
        assert!(!adapter.is_done(r#"{"message":{"content":"hi"},"done":false}"#));
        assert!(!adapter.is_done(""));
    }
}

// ─── Azure OpenAI ──────────────────────────────────────────────────────────

mod azure {
    use super::*;
    use orthanc_agent::ai::azure::AzureOpenAiAdapter;

    #[test]
    fn url_construction() {
        let adapter = AzureOpenAiAdapter;
        assert_eq!(
            adapter.build_url("https://myresource.openai.azure.com", "gpt-4"),
            "https://myresource.openai.azure.com/openai/deployments/gpt-4/chat/completions?api-version=2024-06-01"
        );
    }

    #[test]
    fn auth_headers() {
        let adapter = AzureOpenAiAdapter;
        let headers = adapter.build_auth_headers("azure-key-123");
        assert_eq!(headers.len(), 1);
        assert_eq!(
            headers[0],
            ("api-key".to_string(), "azure-key-123".to_string())
        );
    }

    #[test]
    fn request_body() {
        let adapter = AzureOpenAiAdapter;
        let body = adapter.build_request_body("gpt-4", "System", &sample_messages());
        let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();
        assert_eq!(parsed["model"], "gpt-4");
        assert_eq!(parsed["stream"], true);
    }

    #[test]
    fn token_parsing_same_as_openai() {
        let adapter = AzureOpenAiAdapter;
        assert_eq!(
            adapter.parse_token_from_line(r#"data: {"choices":[{"delta":{"content":"ok"}}]}"#),
            Some("ok".to_string())
        );
        assert_eq!(adapter.parse_token_from_line("data: [DONE]"), None);
    }

    #[test]
    fn done_detection() {
        let adapter = AzureOpenAiAdapter;
        assert!(adapter.is_done("data: [DONE]"));
    }
}

// ─── OpenAI Compatible ────────────────────────────────────────────────────

mod openai_compat {
    use super::*;
    use orthanc_agent::ai::openai_compat::OpenAiCompatibleAdapter;

    #[test]
    fn delegates_to_openai() {
        let adapter = OpenAiCompatibleAdapter;
        // URL
        assert_eq!(
            adapter.build_url("https://custom-llm.example.com", "custom-model"),
            "https://custom-llm.example.com/v1/chat/completions"
        );
        // Auth
        let headers = adapter.build_auth_headers("key");
        assert_eq!(headers[0].0, "Authorization");
        // Parsing
        assert_eq!(
            adapter.parse_token_from_line(r#"data: {"choices":[{"delta":{"content":"yes"}}]}"#),
            Some("yes".to_string())
        );
        // Done
        assert!(adapter.is_done("data: [DONE]"));
    }
}

// ─── Adapter Registry ──────────────────────────────────────────────────────

mod registry {
    use orthanc_agent::ai;

    #[test]
    fn known_providers() {
        assert!(ai::get_adapter("anthropic").is_some());
        assert!(ai::get_adapter("openai").is_some());
        assert!(ai::get_adapter("gemini").is_some());
        assert!(ai::get_adapter("ollama").is_some());
        assert!(ai::get_adapter("azure_openai").is_some());
        assert!(ai::get_adapter("openai_compatible").is_some());
    }

    #[test]
    fn unknown_provider() {
        assert!(ai::get_adapter("unknown").is_none());
        assert!(ai::get_adapter("").is_none());
    }
}

// ─── JSON Escape ───────────────────────────────────────────────────────────

mod escape {
    use orthanc_agent::ai::escape_json;

    #[test]
    fn special_characters() {
        assert_eq!(escape_json(r#"say "hello""#), r#"say \"hello\""#);
        assert_eq!(escape_json("line1\nline2"), "line1\\nline2");
        assert_eq!(escape_json("tab\there"), "tab\\there");
        assert_eq!(escape_json("back\\slash"), "back\\\\slash");
        assert_eq!(escape_json("cr\rreturn"), "cr\\rreturn");
    }

    #[test]
    fn plain_text() {
        assert_eq!(escape_json("hello world"), "hello world");
    }
}

// ─── Large Payload Test ────────────────────────────────────────────────────

mod large_payload {
    use super::*;
    use orthanc_agent::ai::openai::OpenAiAdapter;

    #[test]
    fn streaming_parser_handles_long_sequences() {
        let adapter = OpenAiAdapter;
        let mut accumulated = String::new();

        // Simulate 1500 tokens arriving as SSE lines
        for i in 0..1500 {
            let line = format!(
                r#"data: {{"choices":[{{"delta":{{"content":"token{} "}}}}]}}"#,
                i
            );
            if let Some(token) = adapter.parse_token_from_line(&line) {
                accumulated.push_str(&token);
            }
        }

        // Verify all tokens parsed
        assert!(accumulated.contains("token0 "));
        assert!(accumulated.contains("token1499 "));
        assert_eq!(accumulated.matches("token").count(), 1500);

        // Done signal still works after long sequence
        assert!(adapter.is_done("data: [DONE]"));
    }
}
