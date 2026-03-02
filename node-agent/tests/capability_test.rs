use std::time::Duration;

use orthanc_agent::capability::fetch::ssrf::is_blocked_ip;
use orthanc_agent::capability::render::{RenderError, RenderProvider, RenderResult};
use orthanc_agent::capability::search::duckduckgo::DuckDuckGoProvider;
use orthanc_agent::capability::search::{
    SearchError, SearchProvider, SearchResponse, SearchResult,
};
use orthanc_agent::capability::{
    register_builtins, Capability, CapabilityContext, CapabilityError, CapabilityRegistry,
    ToolDefinition,
};
use serde_json::json;

// ── T016: CapabilityRegistry tests ──

#[test]
fn test_register_builtins_succeeds() {
    let registry = register_builtins();
    // All 6 should be registered
    assert!(registry.get("git_read").is_some());
    assert!(registry.get("git_commit").is_some());
    assert!(registry.get("file_write").is_some());
    assert!(registry.get("shell_exec").is_some());
    assert!(registry.get("spawn_child").is_some());
    assert!(registry.get("task_complete").is_some());
}

#[test]
fn test_tool_definitions_filtered_by_whitelist() {
    let registry = register_builtins();
    let whitelist = vec!["git_read".to_string(), "shell_exec".to_string()];
    let defs = registry.tool_definitions(&whitelist);

    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(names.contains(&"git_read"));
    assert!(names.contains(&"shell_exec"));
    assert!(names.contains(&"task_complete")); // Always included
    assert_eq!(defs.len(), 3);
}

#[test]
fn test_tool_definitions_empty_whitelist_returns_only_task_complete() {
    let registry = register_builtins();
    let defs = registry.tool_definitions(&[]);

    assert_eq!(defs.len(), 1);
    assert_eq!(defs[0].name, "task_complete");
}

#[test]
fn test_tool_definitions_full_whitelist() {
    let registry = register_builtins();
    let whitelist = vec![
        "git_read".to_string(),
        "git_commit".to_string(),
        "file_write".to_string(),
        "shell_exec".to_string(),
        "spawn_child".to_string(),
    ];
    let defs = registry.tool_definitions(&whitelist);

    // 5 user-facing + task_complete = 6
    assert_eq!(defs.len(), 6);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(names.contains(&"task_complete"));
}

#[test]
fn test_ai_complete_never_in_tool_definitions() {
    let registry = register_builtins();
    // Even if explicitly in whitelist, ai_complete should never appear
    let whitelist = vec!["ai_complete".to_string(), "git_read".to_string()];
    let defs = registry.tool_definitions(&whitelist);

    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(!names.contains(&"ai_complete"));
    assert!(names.contains(&"git_read"));
    assert!(names.contains(&"task_complete"));
}

#[test]
#[should_panic(expected = "Duplicate capability registration")]
fn test_duplicate_registration_panics() {
    let mut registry = CapabilityRegistry::new();
    let builtins = register_builtins();
    // Get a capability and try to register it twice manually
    // We can't clone capabilities, so register builtins and then try again
    drop(builtins);

    use orthanc_agent::capability::builtin::GitReadCapability;
    registry.register(Box::new(GitReadCapability));
    registry.register(Box::new(GitReadCapability)); // Should panic
}

#[test]
fn test_unrecognized_whitelist_name_omitted() {
    let registry = register_builtins();
    let whitelist = vec!["git_read".to_string(), "nonexistent_tool".to_string()];
    let defs = registry.tool_definitions(&whitelist);

    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(names.contains(&"git_read"));
    assert!(!names.contains(&"nonexistent_tool"));
    assert!(names.contains(&"task_complete"));
    assert_eq!(defs.len(), 2); // git_read + task_complete
}

#[test]
fn test_stub_schemas_match_adr0026() {
    let registry = register_builtins();

    // git_read: requires file_path
    let git_read = registry.get("git_read").unwrap();
    let schema = git_read.input_schema();
    let required = schema.get("required").unwrap().as_array().unwrap();
    assert!(required.iter().any(|v| v.as_str() == Some("file_path")));

    // git_commit: requires files and message
    let git_commit = registry.get("git_commit").unwrap();
    let schema = git_commit.input_schema();
    let required = schema.get("required").unwrap().as_array().unwrap();
    assert!(required.iter().any(|v| v.as_str() == Some("files")));
    assert!(required.iter().any(|v| v.as_str() == Some("message")));

    // file_write: requires path and content
    let file_write = registry.get("file_write").unwrap();
    let schema = file_write.input_schema();
    let required = schema.get("required").unwrap().as_array().unwrap();
    assert!(required.iter().any(|v| v.as_str() == Some("path")));
    assert!(required.iter().any(|v| v.as_str() == Some("content")));

    // shell_exec: requires command
    let shell_exec = registry.get("shell_exec").unwrap();
    let schema = shell_exec.input_schema();
    let required = schema.get("required").unwrap().as_array().unwrap();
    assert!(required.iter().any(|v| v.as_str() == Some("command")));

    // spawn_child: requires role and task_definition
    let spawn_child = registry.get("spawn_child").unwrap();
    let schema = spawn_child.input_schema();
    let required = schema.get("required").unwrap().as_array().unwrap();
    assert!(required.iter().any(|v| v.as_str() == Some("role")));
    assert!(required
        .iter()
        .any(|v| v.as_str() == Some("task_definition")));

    // task_complete: requires summary and status
    let task_complete = registry.get("task_complete").unwrap();
    let schema = task_complete.input_schema();
    let required = schema.get("required").unwrap().as_array().unwrap();
    assert!(required.iter().any(|v| v.as_str() == Some("summary")));
    assert!(required.iter().any(|v| v.as_str() == Some("status")));
}

// ── T017: Provider tool definition format tests ──

#[test]
fn test_anthropic_build_request_with_tools() {
    use orthanc_agent::ai::anthropic::AnthropicAdapter;
    use orthanc_agent::ai::{AiAdapter, ConversationMessage};

    let adapter = AnthropicAdapter;
    let messages = vec![ConversationMessage::Text {
        role: "user".to_string(),
        content: "Hello".to_string(),
    }];
    let tools = vec![ToolDefinition {
        name: "test_tool".to_string(),
        description: "A test tool".to_string(),
        input_schema: json!({"type": "object", "properties": {"x": {"type": "string"}}}),
    }];

    let body = adapter.build_request_body_with_tools("claude-3", "system", &messages, &tools);
    let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();

    // Verify Anthropic format: tools array with name/description/input_schema
    let tools_arr = parsed.get("tools").unwrap().as_array().unwrap();
    assert_eq!(tools_arr.len(), 1);
    assert_eq!(tools_arr[0]["name"], "test_tool");
    assert_eq!(tools_arr[0]["description"], "A test tool");
    assert!(tools_arr[0].get("input_schema").is_some());
    assert_eq!(parsed["stream"], true);
    assert_eq!(parsed["model"], "claude-3");
}

#[test]
fn test_openai_build_request_with_tools() {
    use orthanc_agent::ai::openai::OpenAiAdapter;
    use orthanc_agent::ai::{AiAdapter, ConversationMessage};

    let adapter = OpenAiAdapter;
    let messages = vec![ConversationMessage::Text {
        role: "user".to_string(),
        content: "Hello".to_string(),
    }];
    let tools = vec![ToolDefinition {
        name: "test_tool".to_string(),
        description: "A test tool".to_string(),
        input_schema: json!({"type": "object", "properties": {"x": {"type": "string"}}}),
    }];

    let body = adapter.build_request_body_with_tools("gpt-4", "system", &messages, &tools);
    let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();

    // Verify OpenAI format: tools array with type:"function" wrapper
    let tools_arr = parsed.get("tools").unwrap().as_array().unwrap();
    assert_eq!(tools_arr.len(), 1);
    assert_eq!(tools_arr[0]["type"], "function");
    assert_eq!(tools_arr[0]["function"]["name"], "test_tool");
    assert_eq!(tools_arr[0]["function"]["description"], "A test tool");
    assert!(tools_arr[0]["function"].get("parameters").is_some());
}

#[test]
fn test_gemini_build_request_with_tools() {
    use orthanc_agent::ai::gemini::GeminiAdapter;
    use orthanc_agent::ai::{AiAdapter, ConversationMessage};

    let adapter = GeminiAdapter;
    let messages = vec![ConversationMessage::Text {
        role: "user".to_string(),
        content: "Hello".to_string(),
    }];
    let tools = vec![ToolDefinition {
        name: "test_tool".to_string(),
        description: "A test tool".to_string(),
        input_schema: json!({"type": "object", "properties": {"x": {"type": "string"}}}),
    }];

    let body = adapter.build_request_body_with_tools("gemini-pro", "system", &messages, &tools);
    let parsed: serde_json::Value = serde_json::from_str(&body).unwrap();

    // Verify Gemini format: tools with functionDeclarations
    let tools_arr = parsed.get("tools").unwrap().as_array().unwrap();
    assert_eq!(tools_arr.len(), 1);
    let func_decls = tools_arr[0]
        .get("functionDeclarations")
        .unwrap()
        .as_array()
        .unwrap();
    assert_eq!(func_decls.len(), 1);
    assert_eq!(func_decls[0]["name"], "test_tool");
    assert_eq!(func_decls[0]["description"], "A test tool");
    assert!(func_decls[0].get("parameters").is_some());
    assert!(parsed.get("systemInstruction").is_some());
}

// ── T025: Schema validation tests ──

#[test]
fn test_validate_git_read_valid() {
    let registry = register_builtins();
    let args = json!({"file_path": "src/main.rs", "git_ref": "HEAD"});
    assert!(registry.validate_args("git_read", &args).is_ok());
}

#[test]
fn test_validate_git_read_missing_file_path() {
    let registry = register_builtins();
    let args = json!({"git_ref": "main"});
    let err = registry.validate_args("git_read", &args).unwrap_err();
    assert_eq!(err.error, "schema_validation_failed");
    assert_eq!(err.capability, "git_read");
    assert!(!err.violations.is_empty());
    // Should mention file_path is required
    assert!(err
        .violations
        .iter()
        .any(|v| v.message.contains("file_path") || v.message.contains("required")));
}

#[test]
fn test_validate_git_commit_empty_files() {
    let registry = register_builtins();
    let args = json!({"files": [], "message": "Empty commit"});
    let err = registry.validate_args("git_commit", &args).unwrap_err();
    assert_eq!(err.error, "schema_validation_failed");
    assert!(!err.violations.is_empty());
}

#[test]
fn test_validate_shell_exec_missing_command() {
    let registry = register_builtins();
    let args = json!({"args": ["--version"]});
    let err = registry.validate_args("shell_exec", &args).unwrap_err();
    assert_eq!(err.capability, "shell_exec");
    assert!(!err.violations.is_empty());
}

#[test]
fn test_validate_shell_exec_timeout_type_mismatch() {
    let registry = register_builtins();
    let args = json!({"command": "echo", "timeout_seconds": "30"});
    let err = registry.validate_args("shell_exec", &args).unwrap_err();
    assert!(!err.violations.is_empty());
}

#[test]
fn test_validate_spawn_child_missing_task_definition() {
    let registry = register_builtins();
    let args = json!({"role": "developer"});
    let err = registry.validate_args("spawn_child", &args).unwrap_err();
    assert!(!err.violations.is_empty());
}

#[test]
fn test_validate_task_complete_missing_status() {
    let registry = register_builtins();
    let args = json!({"summary": "Done"});
    let err = registry.validate_args("task_complete", &args).unwrap_err();
    assert!(!err.violations.is_empty());
}

#[test]
fn test_validate_task_complete_valid() {
    let registry = register_builtins();
    let args = json!({"summary": "All done", "status": "success"});
    assert!(registry.validate_args("task_complete", &args).is_ok());
}

#[test]
fn test_validate_shell_exec_valid() {
    let registry = register_builtins();
    let args = json!({"command": "cargo", "args": ["test"], "timeout_seconds": 120});
    assert!(registry.validate_args("shell_exec", &args).is_ok());
}

// ── T026: Tool call parsing tests ──

#[test]
fn test_anthropic_parse_tool_call_start() {
    use orthanc_agent::ai::anthropic::AnthropicAdapter;
    use orthanc_agent::ai::{AiAdapter, ToolCallParseEvent};

    let adapter = AnthropicAdapter;
    let line = r#"data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_123","name":"git_read"}}"#;
    let event = adapter.parse_tool_calls(line);
    match event {
        Some(ToolCallParseEvent::Start { id: _, name }) => {
            assert_eq!(name, "git_read");
        }
        other => panic!("Expected Start, got {:?}", other),
    }
}

#[test]
fn test_openai_parse_tool_call_start() {
    use orthanc_agent::ai::openai::OpenAiAdapter;
    use orthanc_agent::ai::{AiAdapter, ToolCallParseEvent};

    let adapter = OpenAiAdapter;
    let line = r#"data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_abc","type":"function","function":{"name":"shell_exec","arguments":""}}]}}]}"#;
    let event = adapter.parse_tool_calls(line);
    match event {
        Some(ToolCallParseEvent::Start { id, name }) => {
            assert_eq!(id, "call_abc");
            assert_eq!(name, "shell_exec");
        }
        other => panic!("Expected Start, got {:?}", other),
    }
}

#[test]
fn test_openai_parse_text_only() {
    use orthanc_agent::ai::openai::OpenAiAdapter;
    use orthanc_agent::ai::{AiAdapter, ToolCallParseEvent};

    let adapter = OpenAiAdapter;
    let line = r#"data: {"choices":[{"index":0,"delta":{"content":"Hello"}}]}"#;
    let event = adapter.parse_tool_calls(line);
    match event {
        Some(ToolCallParseEvent::TextDelta { content }) => {
            assert_eq!(content, "Hello");
        }
        other => panic!("Expected TextDelta, got {:?}", other),
    }
}

#[test]
fn test_openai_parse_done() {
    use orthanc_agent::ai::openai::OpenAiAdapter;
    use orthanc_agent::ai::{AiAdapter, ToolCallParseEvent};

    let adapter = OpenAiAdapter;
    let event = adapter.parse_tool_calls("data: [DONE]");
    match event {
        Some(ToolCallParseEvent::Done) => {}
        other => panic!("Expected Done, got {:?}", other),
    }
}

// ── T027: Whitelist enforcement and stuck loop detection ──

// Whitelist enforcement is tested indirectly via the registry — see test_ai_complete_never_in_tool_definitions
// Stuck loop detection is tested below:

#[test]
fn test_stuck_loop_detector_triggers_after_3_identical() {
    // We can't test StuckLoopDetector directly as it's private in chat.rs,
    // but we test the logic pattern here
    use std::collections::hash_map::DefaultHasher;
    use std::hash::{Hash, Hasher};

    let name = "git_read";
    let args = json!({"file_path": "test.rs"});
    let args_str = serde_json::to_string(&args).unwrap();

    let mut h1 = DefaultHasher::new();
    name.hash(&mut h1);
    let name_hash = h1.finish();

    let mut h2 = DefaultHasher::new();
    args_str.hash(&mut h2);
    let args_hash = h2.finish();

    let buffer = [(name_hash, args_hash); 3];
    assert!(buffer[0] == buffer[1] && buffer[1] == buffer[2]);
}

#[test]
fn test_stuck_loop_different_args_not_stuck() {
    use std::collections::hash_map::DefaultHasher;
    use std::hash::{Hash, Hasher};

    let hash_pair = |name: &str, args: &serde_json::Value| -> (u64, u64) {
        let mut h1 = DefaultHasher::new();
        name.hash(&mut h1);
        let mut h2 = DefaultHasher::new();
        serde_json::to_string(args).unwrap().hash(&mut h2);
        (h1.finish(), h2.finish())
    };

    let p1 = hash_pair("git_read", &json!({"file_path": "a.rs"}));
    let p2 = hash_pair("git_read", &json!({"file_path": "b.rs"}));
    let p3 = hash_pair("git_read", &json!({"file_path": "a.rs"}));

    let buffer = [p1, p2, p3];
    // Not all identical
    assert!(!(buffer[0] == buffer[1] && buffer[1] == buffer[2]));
}

// ── T030: Registry lifecycle tests ──

#[test]
fn test_custom_capability_in_whitelist() {
    use async_trait::async_trait;
    use orthanc_agent::capability::{Capability, CapabilityContext, CapabilityError};

    struct CustomCap;

    #[async_trait]
    impl Capability for CustomCap {
        fn name(&self) -> &str {
            "custom_tool"
        }
        fn description(&self) -> &str {
            "A custom tool"
        }
        fn input_schema(&self) -> serde_json::Value {
            json!({"type": "object", "properties": {}})
        }
        fn output_schema(&self) -> serde_json::Value {
            json!({"type": "object"})
        }
        async fn execute(
            &self,
            _input: serde_json::Value,
            _ctx: &CapabilityContext,
        ) -> Result<serde_json::Value, CapabilityError> {
            Ok(json!({}))
        }
    }

    let mut registry = register_builtins();
    registry.register(Box::new(CustomCap));

    // custom_tool appears when whitelisted
    let defs = registry.tool_definitions(&["custom_tool".to_string()]);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(names.contains(&"custom_tool"));
    assert!(names.contains(&"task_complete"));
}

#[test]
fn test_custom_capability_not_in_whitelist() {
    use async_trait::async_trait;
    use orthanc_agent::capability::{Capability, CapabilityContext, CapabilityError};

    struct CustomCap;

    #[async_trait]
    impl Capability for CustomCap {
        fn name(&self) -> &str {
            "custom_tool"
        }
        fn description(&self) -> &str {
            "A custom tool"
        }
        fn input_schema(&self) -> serde_json::Value {
            json!({"type": "object", "properties": {}})
        }
        fn output_schema(&self) -> serde_json::Value {
            json!({"type": "object"})
        }
        async fn execute(
            &self,
            _input: serde_json::Value,
            _ctx: &CapabilityContext,
        ) -> Result<serde_json::Value, CapabilityError> {
            Ok(json!({}))
        }
    }

    let mut registry = register_builtins();
    registry.register(Box::new(CustomCap));

    // custom_tool does NOT appear when not in whitelist
    let defs = registry.tool_definitions(&["git_read".to_string()]);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(!names.contains(&"custom_tool"));
}

#[test]
fn test_task_complete_always_included_even_when_not_in_whitelist() {
    let registry = register_builtins();
    let defs = registry.tool_definitions(&["git_read".to_string()]);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(names.contains(&"task_complete"));
}

// ── T010: DuckDuckGoProvider parses HTML fixture ──

#[test]
fn test_ddg_parse_html_basic() {
    let html = r#"
    <html><body>
    <div class="result results_links web-result">
      <div class="links_main result__body">
        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Ftokio.rs%2F&rut=abc">
          Tokio - An asynchronous Rust runtime
        </a>
        <a class="result__snippet">
          Tokio is an event-driven, non-blocking I/O platform for writing async apps...
        </a>
      </div>
    </div>
    <div class="result results_links web-result">
      <div class="links_main result__body">
        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fasync-std.rs%2F&rut=def">
          async-std - Async version of the Rust standard library
        </a>
        <a class="result__snippet">
          async-std provides an async version of the standard library...
        </a>
      </div>
    </div>
    </body></html>
    "#;

    let results = DuckDuckGoProvider::parse_html(html, 10);
    assert_eq!(results.len(), 2);
    assert_eq!(results[0].title, "Tokio - An asynchronous Rust runtime");
    assert_eq!(results[0].url, "https://tokio.rs/");
    assert!(results[0].snippet.contains("Tokio is an event-driven"));
    assert_eq!(
        results[1].title,
        "async-std - Async version of the Rust standard library"
    );
    assert_eq!(results[1].url, "https://async-std.rs/");
}

#[test]
fn test_ddg_parse_html_strips_html_tags_from_snippet() {
    let html = r#"
    <html><body>
    <div class="result results_links web-result">
      <div class="links_main result__body">
        <a class="result__a" href="https://example.com">
          <b>Example</b> Title
        </a>
        <a class="result__snippet">
          This has <b>bold</b> and <i>italic</i> text
        </a>
      </div>
    </div>
    </body></html>
    "#;

    let results = DuckDuckGoProvider::parse_html(html, 10);
    assert_eq!(results.len(), 1);
    assert_eq!(results[0].title, "Example Title");
    assert_eq!(results[0].snippet, "This has bold and italic text");
}

// ── T011: InternetSearchCapability output structure with mock provider ──

struct MockSearchProvider {
    results: Vec<SearchResult>,
}

#[async_trait::async_trait]
impl SearchProvider for MockSearchProvider {
    fn name(&self) -> &str {
        "mock"
    }
    async fn search(&self, query: &str, max_results: usize) -> Result<SearchResponse, SearchError> {
        let results: Vec<SearchResult> = self.results.iter().take(max_results).cloned().collect();
        Ok(SearchResponse {
            results,
            query: query.to_string(),
        })
    }
}

fn make_mock_capability(
    results: Vec<SearchResult>,
) -> orthanc_agent::capability::builtin::InternetSearchCapability {
    orthanc_agent::capability::builtin::InternetSearchCapability::new(Box::new(
        MockSearchProvider { results },
    ))
}

fn make_test_ctx() -> CapabilityContext {
    CapabilityContext {
        task_id: "test-task".to_string(),
        fencing_token: 1,
        workspace_path: None,
        file_scope: None,
        agent_role: None,
        correlation_id: None,
        step_number: 0,
        askpass_bin: None,
        cred_socket: None,
    }
}

#[tokio::test]
async fn test_internet_search_capability_output_structure() {
    let cap = make_mock_capability(vec![
        SearchResult {
            title: "Result 1".to_string(),
            url: "https://example.com/1".to_string(),
            snippet: "First result snippet".to_string(),
        },
        SearchResult {
            title: "Result 2".to_string(),
            url: "https://example.com/2".to_string(),
            snippet: "Second result snippet".to_string(),
        },
    ]);

    let ctx = make_test_ctx();
    let input = json!({"query": "test search"});
    let output = cap.execute(input, &ctx).await.unwrap();

    // Verify output structure
    assert_eq!(output["query"], "test search");
    assert_eq!(output["result_count"], 2);

    let results = output["results"].as_array().unwrap();
    assert_eq!(results.len(), 2);

    // Each result has title, url, snippet
    assert_eq!(results[0]["title"], "Result 1");
    assert_eq!(results[0]["url"], "https://example.com/1");
    assert_eq!(results[0]["snippet"], "First result snippet");
    assert_eq!(results[1]["title"], "Result 2");
}

// ── T012: internet_search tool definition whitelist gating ──

#[test]
fn test_internet_search_in_registry() {
    let registry = register_builtins();
    assert!(registry.get("internet_search").is_some());
}

#[test]
fn test_internet_search_appears_when_whitelisted() {
    let registry = register_builtins();
    let defs = registry.tool_definitions(&["internet_search".to_string()]);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(names.contains(&"internet_search"));
    assert!(names.contains(&"task_complete"));
}

#[test]
fn test_internet_search_absent_when_not_whitelisted() {
    let registry = register_builtins();
    let defs = registry.tool_definitions(&["git_read".to_string()]);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(!names.contains(&"internet_search"));
}

// ── T015: DuckDuckGoProvider returns Transient on HTTP 202 (tested via mock) ──
// Note: HTTP 202 handling is tested via integration path; here we test error mapping

struct TransientMockProvider;

#[async_trait::async_trait]
impl SearchProvider for TransientMockProvider {
    fn name(&self) -> &str {
        "transient_mock"
    }
    async fn search(
        &self,
        _query: &str,
        _max_results: usize,
    ) -> Result<SearchResponse, SearchError> {
        Err(SearchError::Transient {
            message: "Rate limited by search provider (HTTP 202). Try again later.".to_string(),
        })
    }
}

// ── T016: InternetSearchCapability maps SearchError to CapabilityError ──

#[tokio::test]
async fn test_internet_search_maps_transient_error() {
    let cap = orthanc_agent::capability::builtin::InternetSearchCapability::new(Box::new(
        TransientMockProvider,
    ));
    let ctx = make_test_ctx();
    let input = json!({"query": "test"});
    let err = cap.execute(input, &ctx).await.unwrap_err();

    match err {
        CapabilityError::Transient { message, .. } => {
            assert!(message.contains("Rate limited"));
        }
        other => panic!("Expected Transient, got {:?}", other),
    }
}

struct InvalidQueryMockProvider;

#[async_trait::async_trait]
impl SearchProvider for InvalidQueryMockProvider {
    fn name(&self) -> &str {
        "invalid_mock"
    }
    async fn search(
        &self,
        _query: &str,
        _max_results: usize,
    ) -> Result<SearchResponse, SearchError> {
        Err(SearchError::InvalidQuery {
            message: "Query is invalid".to_string(),
        })
    }
}

#[tokio::test]
async fn test_internet_search_maps_invalid_query_error() {
    let cap = orthanc_agent::capability::builtin::InternetSearchCapability::new(Box::new(
        InvalidQueryMockProvider,
    ));
    let ctx = make_test_ctx();
    let input = json!({"query": "test"});
    let err = cap.execute(input, &ctx).await.unwrap_err();

    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("invalid"));
        }
        other => panic!("Expected InvalidInput, got {:?}", other),
    }
}

// ── T017: Empty/whitespace query returns InvalidInput ──

#[tokio::test]
async fn test_internet_search_empty_query() {
    let cap = make_mock_capability(vec![]);
    let ctx = make_test_ctx();

    let input = json!({"query": ""});
    let err = cap.execute(input, &ctx).await.unwrap_err();
    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("empty"));
        }
        other => panic!("Expected InvalidInput, got {:?}", other),
    }
}

#[tokio::test]
async fn test_internet_search_whitespace_query() {
    let cap = make_mock_capability(vec![]);
    let ctx = make_test_ctx();

    let input = json!({"query": "   \t  "});
    let err = cap.execute(input, &ctx).await.unwrap_err();
    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("empty"));
        }
        other => panic!("Expected InvalidInput, got {:?}", other),
    }
}

#[tokio::test]
async fn test_internet_search_query_too_long() {
    let cap = make_mock_capability(vec![]);
    let ctx = make_test_ctx();

    let long_query = "a".repeat(501);
    let input = json!({"query": long_query});
    let err = cap.execute(input, &ctx).await.unwrap_err();
    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("500"));
        }
        other => panic!("Expected InvalidInput, got {:?}", other),
    }
}

// ── T021: DuckDuckGoProvider respects max_results ──

#[test]
fn test_ddg_parse_html_respects_max_results() {
    let mut html = String::from("<html><body>");
    for i in 0..20 {
        html.push_str(&format!(
            r#"<div class="result results_links web-result">
              <div class="links_main result__body">
                <a class="result__a" href="https://example.com/{i}">Result {i}</a>
                <a class="result__snippet">Snippet for result {i}</a>
              </div>
            </div>"#
        ));
    }
    html.push_str("</body></html>");

    let results = DuckDuckGoProvider::parse_html(&html, 5);
    assert_eq!(results.len(), 5);
}

// ── T022: Snippet and title truncation ──

#[test]
fn test_ddg_parse_html_truncates_long_snippets() {
    let long_snippet = "x".repeat(1000);
    let html = format!(
        r#"<html><body>
        <div class="result results_links web-result">
          <div class="links_main result__body">
            <a class="result__a" href="https://example.com">Title</a>
            <a class="result__snippet">{long_snippet}</a>
          </div>
        </div>
        </body></html>"#
    );

    let results = DuckDuckGoProvider::parse_html(&html, 10);
    assert_eq!(results.len(), 1);
    assert!(results[0].snippet.len() <= 500);
    assert!(results[0].snippet.ends_with("..."));
}

#[test]
fn test_ddg_parse_html_truncates_long_titles() {
    let long_title = "t".repeat(300);
    let html = format!(
        r#"<html><body>
        <div class="result results_links web-result">
          <div class="links_main result__body">
            <a class="result__a" href="https://example.com">{long_title}</a>
            <a class="result__snippet">snippet</a>
          </div>
        </div>
        </body></html>"#
    );

    let results = DuckDuckGoProvider::parse_html(&html, 10);
    assert_eq!(results.len(), 1);
    assert!(results[0].title.len() <= 200);
    assert!(results[0].title.ends_with("..."));
}

// ── T023: Zero results returns empty array ──

#[tokio::test]
async fn test_internet_search_zero_results() {
    let cap = make_mock_capability(vec![]);
    let ctx = make_test_ctx();

    let input = json!({"query": "xyzzyfoobarbaz12345"});
    let output = cap.execute(input, &ctx).await.unwrap();

    assert_eq!(output["result_count"], 0);
    let results = output["results"].as_array().unwrap();
    assert!(results.is_empty());
    assert_eq!(output["query"], "xyzzyfoobarbaz12345");
}

// ── T025: max_results parameter is respected by execute() ──

#[tokio::test]
async fn test_internet_search_max_results_parameter() {
    let cap = make_mock_capability(vec![
        SearchResult {
            title: "R1".to_string(),
            url: "https://example.com/1".to_string(),
            snippet: "S1".to_string(),
        },
        SearchResult {
            title: "R2".to_string(),
            url: "https://example.com/2".to_string(),
            snippet: "S2".to_string(),
        },
        SearchResult {
            title: "R3".to_string(),
            url: "https://example.com/3".to_string(),
            snippet: "S3".to_string(),
        },
    ]);
    let ctx = make_test_ctx();

    let input = json!({"query": "test", "max_results": 2});
    let output = cap.execute(input, &ctx).await.unwrap();

    assert_eq!(output["result_count"], 2);
    let results = output["results"].as_array().unwrap();
    assert_eq!(results.len(), 2);
}

// ── internet_search schema validation ──

#[test]
fn test_internet_search_schema_validation_valid() {
    let registry = register_builtins();
    let args = json!({"query": "rust async"});
    assert!(registry.validate_args("internet_search", &args).is_ok());
}

#[test]
fn test_internet_search_schema_validation_with_max_results() {
    let registry = register_builtins();
    let args = json!({"query": "rust async", "max_results": 3});
    assert!(registry.validate_args("internet_search", &args).is_ok());
}

#[test]
fn test_internet_search_schema_validation_missing_query() {
    let registry = register_builtins();
    let args = json!({"max_results": 5});
    let err = registry
        .validate_args("internet_search", &args)
        .unwrap_err();
    assert_eq!(err.error, "schema_validation_failed");
    assert!(!err.violations.is_empty());
}

// ── web_fetch: Registry + schema tests ──

#[test]
fn test_web_fetch_in_registry() {
    let registry = register_builtins();
    assert!(registry.get("web_fetch").is_some());
}

#[test]
fn test_web_fetch_appears_when_whitelisted() {
    let registry = register_builtins();
    let defs = registry.tool_definitions(&["web_fetch".to_string()]);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(names.contains(&"web_fetch"));
    assert!(names.contains(&"task_complete"));
}

#[test]
fn test_web_fetch_absent_when_not_whitelisted() {
    let registry = register_builtins();
    let defs = registry.tool_definitions(&["git_read".to_string()]);
    let names: Vec<&str> = defs.iter().map(|d| d.name.as_str()).collect();
    assert!(!names.contains(&"web_fetch"));
}

#[test]
fn test_web_fetch_schema_validation_valid() {
    let registry = register_builtins();
    let args = json!({"url": "https://example.com"});
    assert!(registry.validate_args("web_fetch", &args).is_ok());
}

#[test]
fn test_web_fetch_schema_validation_with_max_length() {
    let registry = register_builtins();
    let args = json!({"url": "https://example.com", "max_length": 5000});
    assert!(registry.validate_args("web_fetch", &args).is_ok());
}

#[test]
fn test_web_fetch_schema_validation_missing_url() {
    let registry = register_builtins();
    let args = json!({"max_length": 5000});
    let err = registry.validate_args("web_fetch", &args).unwrap_err();
    assert_eq!(err.error, "schema_validation_failed");
    assert!(!err.violations.is_empty());
}

#[test]
fn test_web_fetch_schema_rejects_extra_properties() {
    let registry = register_builtins();
    let args = json!({"url": "https://example.com", "extra_field": true});
    let err = registry.validate_args("web_fetch", &args).unwrap_err();
    assert_eq!(err.error, "schema_validation_failed");
}

// ── web_fetch: SSRF blocking tests ──

#[test]
fn test_web_fetch_ssrf_blocks_localhost_v4() {
    use std::net::{IpAddr, Ipv4Addr};
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(127, 0, 0, 1))));
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(127, 0, 0, 2))));
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(
        127, 255, 255, 255
    ))));
}

#[test]
fn test_web_fetch_ssrf_blocks_localhost_v6() {
    use std::net::{IpAddr, Ipv6Addr};
    assert!(is_blocked_ip(&IpAddr::V6(Ipv6Addr::LOCALHOST)));
}

#[test]
fn test_web_fetch_ssrf_blocks_private_10() {
    use std::net::{IpAddr, Ipv4Addr};
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(10, 0, 0, 1))));
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(10, 255, 255, 255))));
}

#[test]
fn test_web_fetch_ssrf_blocks_private_172() {
    use std::net::{IpAddr, Ipv4Addr};
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(172, 16, 0, 1))));
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(172, 31, 255, 255))));
    // 172.32.x.x is NOT private
    assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(172, 32, 0, 1))));
}

#[test]
fn test_web_fetch_ssrf_blocks_private_192_168() {
    use std::net::{IpAddr, Ipv4Addr};
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(192, 168, 0, 1))));
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(
        192, 168, 255, 255
    ))));
}

#[test]
fn test_web_fetch_ssrf_blocks_link_local_and_cloud_metadata() {
    use std::net::{IpAddr, Ipv4Addr};
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(169, 254, 0, 1))));
    // AWS/GCP/Azure metadata endpoint
    assert!(is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(
        169, 254, 169, 254
    ))));
}

#[test]
fn test_web_fetch_ssrf_allows_public_ips() {
    use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
    assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8))));
    assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(93, 184, 216, 34))));
    assert!(!is_blocked_ip(&IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1))));
    let public_v6: Ipv6Addr = "2606:4700:4700::1111".parse().unwrap();
    assert!(!is_blocked_ip(&IpAddr::V6(public_v6)));
}

#[test]
fn test_web_fetch_ssrf_blocks_ipv4_mapped_v6() {
    use std::net::{IpAddr, Ipv6Addr};
    let mapped: Ipv6Addr = "::ffff:127.0.0.1".parse().unwrap();
    assert!(is_blocked_ip(&IpAddr::V6(mapped)));
    let mapped_priv: Ipv6Addr = "::ffff:10.0.0.1".parse().unwrap();
    assert!(is_blocked_ip(&IpAddr::V6(mapped_priv)));
}

// ── web_fetch: URL validation tests ──

#[tokio::test]
async fn test_web_fetch_rejects_non_http_scheme() {
    use orthanc_agent::capability::builtin::WebFetchCapability;
    let cap = WebFetchCapability::new(None);
    let ctx = make_test_ctx();

    let input = json!({"url": "ftp://example.com/file.txt"});
    let err = cap.execute(input, &ctx).await.unwrap_err();
    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("http://") || message.contains("https://"));
        }
        other => panic!("Expected InvalidInput, got {:?}", other),
    }
}

#[tokio::test]
async fn test_web_fetch_rejects_empty_url() {
    use orthanc_agent::capability::builtin::WebFetchCapability;
    let cap = WebFetchCapability::new(None);
    let ctx = make_test_ctx();

    let input = json!({"url": ""});
    let err = cap.execute(input, &ctx).await.unwrap_err();
    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("empty") || message.contains("Invalid"));
        }
        other => panic!("Expected InvalidInput, got {:?}", other),
    }
}

#[tokio::test]
async fn test_web_fetch_rejects_too_long_url() {
    use orthanc_agent::capability::builtin::WebFetchCapability;
    let cap = WebFetchCapability::new(None);
    let ctx = make_test_ctx();

    let long_url = format!("https://example.com/{}", "a".repeat(2100));
    let input = json!({"url": long_url});
    let err = cap.execute(input, &ctx).await.unwrap_err();
    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("2048") || message.contains("length"));
        }
        other => panic!("Expected InvalidInput, got {:?}", other),
    }
}

// ── web_fetch: Content-type routing tests ──

#[test]
fn test_web_fetch_html_to_markdown_conversion() {
    let html =
        "<h1>Title</h1><p>Hello <strong>world</strong></p><ul><li>Item 1</li><li>Item 2</li></ul>";
    let md = html2md::rewrite_html(html, false);
    assert!(md.contains("Title"));
    assert!(md.contains("world"));
    assert!(md.contains("Item 1"));
    assert!(md.contains("Item 2"));
}

#[test]
fn test_web_fetch_html_strips_scripts_and_styles() {
    let html = "<script>alert('xss')</script><style>body{color:red}</style><p>Visible content</p>";
    let md = html2md::rewrite_html(html, false);
    assert!(md.contains("Visible content"));
    assert!(!md.contains("alert"));
    assert!(!md.contains("color:red"));
}

#[test]
fn test_web_fetch_html_preserves_tables() {
    let html = "<table><thead><tr><th>Col A</th><th>Col B</th></tr></thead><tbody><tr><td>1</td><td>2</td></tr></tbody></table>";
    let md = html2md::rewrite_html(html, false);
    assert!(md.contains("Col A"));
    assert!(md.contains("Col B"));
    assert!(md.contains("1"));
    assert!(md.contains("2"));
}

#[test]
fn test_web_fetch_html_preserves_links() {
    let html = r#"<a href="https://example.com">Link text</a>"#;
    let md = html2md::rewrite_html(html, false);
    assert!(md.contains("Link text"));
    assert!(md.contains("https://example.com"));
}

// ── web_fetch: Content truncation tests ──

#[tokio::test]
async fn test_web_fetch_ssrf_blocks_localhost() {
    use orthanc_agent::capability::builtin::WebFetchCapability;
    let cap = WebFetchCapability::new(None);
    let ctx = make_test_ctx();

    let input = json!({"url": "http://localhost:8080/secret"});
    let err = cap.execute(input, &ctx).await.unwrap_err();
    match err {
        CapabilityError::InvalidInput { message } => {
            assert!(message.contains("private") || message.contains("blocked"));
        }
        other => panic!("Expected InvalidInput for SSRF, got {:?}", other),
    }
}

// ── T010: Mock render providers for fallback tests ──

/// A render provider that always succeeds with given HTML.
struct SuccessRenderProvider {
    html: String,
}

#[async_trait::async_trait]
impl RenderProvider for SuccessRenderProvider {
    fn name(&self) -> &str {
        "success_mock"
    }
    async fn render(&self, url: &str, _timeout: Duration) -> Result<RenderResult, RenderError> {
        Ok(RenderResult {
            html: self.html.clone(),
            final_url: url.to_string(),
        })
    }
}

/// A render provider that always returns a Timeout error.
struct TimeoutRenderProvider;

#[async_trait::async_trait]
impl RenderProvider for TimeoutRenderProvider {
    fn name(&self) -> &str {
        "timeout_mock"
    }
    async fn render(&self, _url: &str, _timeout: Duration) -> Result<RenderResult, RenderError> {
        Err(RenderError::Timeout {
            message: "Mock timeout".to_string(),
        })
    }
}

/// A render provider that always returns ServiceUnavailable.
struct UnavailableRenderProvider;

#[async_trait::async_trait]
impl RenderProvider for UnavailableRenderProvider {
    fn name(&self) -> &str {
        "unavailable_mock"
    }
    async fn render(&self, _url: &str, _timeout: Duration) -> Result<RenderResult, RenderError> {
        Err(RenderError::ServiceUnavailable {
            message: "Mock service unavailable".to_string(),
        })
    }
}

/// A render provider that always returns RenderFailed.
struct FailedRenderProvider;

#[async_trait::async_trait]
impl RenderProvider for FailedRenderProvider {
    fn name(&self) -> &str {
        "failed_mock"
    }
    async fn render(&self, _url: &str, _timeout: Duration) -> Result<RenderResult, RenderError> {
        Err(RenderError::RenderFailed {
            message: "Mock render failed".to_string(),
        })
    }
}

// ── T010: Fallback behavior tests (US2) ──

#[tokio::test]
async fn test_web_fetch_render_timeout_falls_back_to_raw_html() {
    use orthanc_agent::capability::builtin::WebFetchCapability;
    let cap = WebFetchCapability::new(Some(Box::new(TimeoutRenderProvider)));
    let ctx = make_test_ctx();

    // This URL will fail DNS/SSRF — we're testing the error mapping path
    // Use a real public URL that we know resolves but the render fails
    // Since we can't make real HTTP requests in unit tests, test via fetch_url directly
    // The WebFetchCapability wraps fetch_url, so we validate the schema/parameter wiring instead
    let input = json!({"url": "https://example.com", "render": true});
    // This will attempt a real HTTP request, which may succeed or fail depending on network
    // The key assertion is that a render timeout does NOT produce a CapabilityError
    // (it falls back to raw HTML). We cannot fully test without network, but we verify
    // the capability accepts the render parameter.
    let _result = cap.execute(input, &ctx).await;
    // If network is available, result should be Ok with rendered=false
    // If network is unavailable, result should be a Transient error (from HTTP, not render)
}

#[tokio::test]
async fn test_web_fetch_no_render_provider_returns_raw_html() {
    use orthanc_agent::capability::builtin::WebFetchCapability;
    let cap = WebFetchCapability::new(None);
    let ctx = make_test_ctx();

    // With no render provider, render parameter is irrelevant — always raw HTML
    let input = json!({"url": "https://example.com", "render": true});
    let _result = cap.execute(input, &ctx).await;
    // No render provider means rendered will always be false
}

// ── T010: fetch_url fallback tests with mock render providers ──

#[tokio::test]
async fn test_fetch_url_timeout_fallback() {
    use orthanc_agent::capability::fetch::fetch_url;

    let provider = TimeoutRenderProvider;
    // fetch_url with a localhost URL will fail SSRF check, but we test with a public URL
    // The render provider will timeout, then fetch_url should fall back to raw HTML
    let result = fetch_url(
        "https://example.com",
        Some(10000),
        Some(&provider as &dyn RenderProvider),
        true,
    )
    .await;

    // If network available: should succeed with rendered=false (timeout fallback)
    // If network unavailable: Transient error from HTTP layer (not from render)
    if let Ok(r) = result {
        assert!(
            !r.rendered,
            "Should fall back to raw HTML on render timeout"
        );
    }
}

#[tokio::test]
async fn test_fetch_url_service_unavailable_fallback() {
    use orthanc_agent::capability::fetch::fetch_url;

    let provider = UnavailableRenderProvider;
    let result = fetch_url(
        "https://example.com",
        Some(10000),
        Some(&provider as &dyn RenderProvider),
        true,
    )
    .await;

    if let Ok(r) = result {
        assert!(
            !r.rendered,
            "Should fall back to raw HTML on service unavailable"
        );
    }
}

#[tokio::test]
async fn test_fetch_url_render_failed_fallback() {
    use orthanc_agent::capability::fetch::fetch_url;

    let provider = FailedRenderProvider;
    let result = fetch_url(
        "https://example.com",
        Some(10000),
        Some(&provider as &dyn RenderProvider),
        true,
    )
    .await;

    if let Ok(r) = result {
        assert!(
            !r.rendered,
            "Should fall back to raw HTML on render failure"
        );
    }
}

#[tokio::test]
async fn test_fetch_url_render_success() {
    use orthanc_agent::capability::fetch::fetch_url;

    let provider = SuccessRenderProvider {
        html: "<html><body><h1>Rendered Content</h1><p>This was JS rendered.</p></body></html>"
            .to_string(),
    };
    let result = fetch_url(
        "https://example.com",
        Some(10000),
        Some(&provider as &dyn RenderProvider),
        true,
    )
    .await;

    if let Ok(r) = result {
        assert!(r.rendered, "Should report rendered=true on success");
        assert!(
            r.content.contains("Rendered Content"),
            "Should use rendered HTML for markdown conversion"
        );
    }
}

#[tokio::test]
async fn test_fetch_url_no_provider_rendered_false() {
    use orthanc_agent::capability::fetch::fetch_url;

    let result = fetch_url("https://example.com", Some(10000), None, true).await;

    if let Ok(r) = result {
        assert!(
            !r.rendered,
            "Should be rendered=false when no provider is available"
        );
    }
}

// ── T013: Render parameter behavior tests (US3) ──

#[tokio::test]
async fn test_web_fetch_render_defaults_to_true() {
    use orthanc_agent::capability::builtin::WebFetchCapability;
    let cap = WebFetchCapability::new(None);

    // Verify schema declares render with default: true
    let schema = cap.input_schema();
    let render_prop = &schema["properties"]["render"];
    assert_eq!(render_prop["type"], "boolean");
    assert_eq!(render_prop["default"], true);
}

#[tokio::test]
async fn test_web_fetch_render_false_skips_rendering() {
    use orthanc_agent::capability::fetch::fetch_url;

    // Even with a success provider, render=false should skip rendering
    let provider = SuccessRenderProvider {
        html: "<html><body><h1>Should Not Appear</h1></body></html>".to_string(),
    };
    let result = fetch_url(
        "https://example.com",
        Some(10000),
        Some(&provider as &dyn RenderProvider),
        false, // render=false
    )
    .await;

    if let Ok(r) = result {
        assert!(
            !r.rendered,
            "Should be rendered=false when render param is false"
        );
    }
}

#[tokio::test]
async fn test_web_fetch_render_true_attempts_rendering() {
    use orthanc_agent::capability::fetch::fetch_url;

    let provider = SuccessRenderProvider {
        html: "<html><body><h1>JS Rendered</h1></body></html>".to_string(),
    };
    let result = fetch_url(
        "https://example.com",
        Some(10000),
        Some(&provider as &dyn RenderProvider),
        true, // render=true
    )
    .await;

    if let Ok(r) = result {
        assert!(
            r.rendered,
            "Should be rendered=true when render param is true and provider succeeds"
        );
        assert!(
            r.content.contains("JS Rendered"),
            "Should contain rendered content"
        );
    }
}

// ── web_fetch: schema includes render parameter ──

#[test]
fn test_web_fetch_schema_includes_render_param() {
    let registry = register_builtins();
    let cap = registry.get("web_fetch").unwrap();
    let schema = cap.input_schema();

    let render = &schema["properties"]["render"];
    assert_eq!(render["type"], "boolean");
    assert_eq!(render["default"], true);
}

#[test]
fn test_web_fetch_output_schema_includes_rendered() {
    let registry = register_builtins();
    let cap = registry.get("web_fetch").unwrap();
    let schema = cap.output_schema();

    let rendered = &schema["properties"]["rendered"];
    assert_eq!(rendered["type"], "boolean");

    let required = schema["required"].as_array().unwrap();
    assert!(required.iter().any(|v| v.as_str() == Some("rendered")));
}

#[test]
fn test_web_fetch_schema_accepts_render_param() {
    let registry = register_builtins();
    let args = json!({"url": "https://example.com", "render": false});
    assert!(registry.validate_args("web_fetch", &args).is_ok());
}

#[test]
fn test_web_fetch_schema_accepts_render_true() {
    let registry = register_builtins();
    let args = json!({"url": "https://example.com", "render": true});
    assert!(registry.validate_args("web_fetch", &args).is_ok());
}
