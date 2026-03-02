pub mod builtin;
pub mod fetch;
pub mod file_scope;
pub mod render;
pub mod search;
pub mod shell_exec;
pub mod validation;

use std::collections::HashMap;

use async_trait::async_trait;
use serde_json::Value;
use tracing::warn;

pub use builtin::register_builtins;
pub use validation::ValidationError;

/// Context passed to capability execution.
pub struct CapabilityContext {
    pub task_id: String,
    pub fencing_token: u64,
    /// Workspace path (set when git workspace is provisioned).
    pub workspace_path: Option<std::path::PathBuf>,
    /// File scope restrictions for write operations.
    pub file_scope: Option<file_scope::FileScope>,
    /// Agent role name (e.g., "developer", "architect").
    pub agent_role: Option<String>,
    /// Correlation ID for tracing (mapped from conversation_id).
    pub correlation_id: Option<String>,
    /// Step number in the multi-turn execution loop.
    pub step_number: u32,
    /// Path to the askpass binary (for git CLI credential injection).
    pub askpass_bin: Option<std::path::PathBuf>,
    /// IPC socket path for credential broker.
    pub cred_socket: Option<String>,
}

/// Errors returned by capability execution.
#[derive(Debug)]
pub enum CapabilityError {
    InvalidInput {
        message: String,
    },
    Transient {
        message: String,
        retry_after_ms: Option<u64>,
    },
    Permanent {
        message: String,
    },
    Cancelled,
}

/// A self-describing tool that an AI agent can invoke.
#[async_trait]
pub trait Capability: Send + Sync {
    fn name(&self) -> &str;
    fn description(&self) -> &str;
    fn input_schema(&self) -> Value;
    fn output_schema(&self) -> Value;
    async fn execute(
        &self,
        input: Value,
        ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError>;
}

/// Provider-agnostic representation of a tool definition sent to the AI.
#[derive(Debug, Clone)]
pub struct ToolDefinition {
    pub name: String,
    pub description: String,
    pub input_schema: Value,
}

/// Registry of available capabilities with pre-compiled schema validators.
pub struct CapabilityRegistry {
    capabilities: HashMap<String, Box<dyn Capability>>,
    validators: HashMap<String, jsonschema::Validator>,
}

impl Default for CapabilityRegistry {
    fn default() -> Self {
        Self::new()
    }
}

impl CapabilityRegistry {
    pub fn new() -> Self {
        Self {
            capabilities: HashMap::new(),
            validators: HashMap::new(),
        }
    }

    /// Register a capability. Panics if a capability with the same name already exists.
    pub fn register(&mut self, capability: Box<dyn Capability>) {
        let name = capability.name().to_string();
        if self.capabilities.contains_key(&name) {
            panic!("Duplicate capability registration: {}", name);
        }
        let schema = capability.input_schema();
        let validator = jsonschema::validator_for(&schema)
            .unwrap_or_else(|e| panic!("Invalid schema for capability '{}': {}", name, e));
        self.validators.insert(name.clone(), validator);
        self.capabilities.insert(name, capability);
    }

    /// Look up a capability by name.
    pub fn get(&self, name: &str) -> Option<&dyn Capability> {
        self.capabilities.get(name).map(|c| c.as_ref())
    }

    /// Produce filtered tool definitions based on a whitelist.
    /// - Always includes `task_complete` regardless of whitelist.
    /// - Never includes `ai_complete`.
    /// - Logs a warning for unrecognized capability names.
    pub fn tool_definitions(&self, whitelist: &[String]) -> Vec<ToolDefinition> {
        let mut defs = Vec::new();
        let mut task_complete_included = false;

        for name in whitelist {
            if name == "ai_complete" {
                continue;
            }
            if name == "task_complete" {
                task_complete_included = true;
            }
            match self.capabilities.get(name.as_str()) {
                Some(cap) => {
                    defs.push(ToolDefinition {
                        name: cap.name().to_string(),
                        description: cap.description().to_string(),
                        input_schema: cap.input_schema(),
                    });
                }
                None => {
                    warn!(capability = %name, "unrecognized capability in whitelist, omitting");
                }
            }
        }

        // Always include task_complete
        if !task_complete_included {
            if let Some(cap) = self.capabilities.get("task_complete") {
                defs.push(ToolDefinition {
                    name: cap.name().to_string(),
                    description: cap.description().to_string(),
                    input_schema: cap.input_schema(),
                });
            }
        }

        defs
    }
}
