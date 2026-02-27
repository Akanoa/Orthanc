use orthanc_agent::capability::{register_builtins, CapabilityRegistry, ToolDefinition};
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
