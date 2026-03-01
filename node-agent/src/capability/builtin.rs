use async_trait::async_trait;
use serde_json::{json, Value};

use super::fetch::{self, FetchError};
use super::render::{self, RenderProvider};
use super::search::{self, SearchError, SearchProvider};
use super::{Capability, CapabilityContext, CapabilityError, CapabilityRegistry};

// ── git_read ──

pub struct GitReadCapability;

#[async_trait]
impl Capability for GitReadCapability {
    fn name(&self) -> &str {
        "git_read"
    }
    fn description(&self) -> &str {
        "Read the contents of a file from the git repository. You have read-only access to any file in the task's assigned repository. The file is read from the local workspace snapshot — it reflects the state at the last fetch, not necessarily the latest remote state. Use git_ref to read from a specific commit or tag."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "file_path": {
                    "type": "string",
                    "description": "Path to the file within the repository, relative to the repository root (e.g., 'src/main.rs', 'docs/README.md')"
                },
                "git_ref": {
                    "type": "string",
                    "description": "Git reference to read from: branch name, commit SHA, or tag. Defaults to the current workspace HEAD if omitted.",
                    "default": "HEAD"
                }
            },
            "required": ["file_path"]
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "content": {
                    "type": "string",
                    "description": "The file contents. Text files are returned as UTF-8 strings. Binary files are base64-encoded."
                },
                "encoding": {
                    "type": "string",
                    "enum": ["utf-8", "base64"],
                    "description": "Encoding of the content field. 'utf-8' for text files, 'base64' for binary files."
                }
            },
            "required": ["content", "encoding"]
        })
    }
    async fn execute(
        &self,
        input: Value,
        ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        let read_start = std::time::Instant::now();

        let file_path = input
            .get("file_path")
            .and_then(|v| v.as_str())
            .ok_or_else(|| CapabilityError::InvalidInput {
                message: "file_path is required".to_string(),
            })?;

        let git_ref = input
            .get("git_ref")
            .and_then(|v| v.as_str())
            .unwrap_or("HEAD");

        let workspace_path =
            ctx.workspace_path
                .as_ref()
                .ok_or_else(|| {
                    CapabilityError::Permanent {
                message:
                    "No git workspace available. The project may not have a repository configured."
                        .to_string(),
            }
                })?;

        // Open the repository using git2
        let repo =
            git2::Repository::open(workspace_path).map_err(|e| CapabilityError::Permanent {
                message: format!("Failed to open git repository: {}", e),
            })?;

        // Resolve the reference
        let obj = repo
            .revparse_single(git_ref)
            .map_err(|e| CapabilityError::InvalidInput {
                message: format!("Failed to resolve git ref '{}': {}", git_ref, e),
            })?;

        let commit = obj
            .peel_to_commit()
            .map_err(|e| CapabilityError::InvalidInput {
                message: format!("Ref '{}' does not point to a commit: {}", git_ref, e),
            })?;

        let tree = commit.tree().map_err(|e| CapabilityError::Permanent {
            message: format!("Failed to get tree for commit: {}", e),
        })?;

        // Find the file in the tree
        let entry = tree
            .get_path(std::path::Path::new(file_path))
            .map_err(|e| {
                let elapsed = read_start.elapsed();
                tracing::debug!(
                    file_path = %file_path,
                    git_ref = %git_ref,
                    operation_type = "READ",
                    outcome = "FAILED",
                    duration_ms = elapsed.as_millis() as u64,
                    error = "file not found",
                    "git_read failed (GitOperationEvent)"
                );
                CapabilityError::InvalidInput {
                    message: format!("File '{}' not found at ref '{}': {}", file_path, git_ref, e),
                }
            })?;

        let blob = repo
            .find_blob(entry.id())
            .map_err(|e| CapabilityError::Permanent {
                message: format!("Failed to read file blob: {}", e),
            })?;

        // Determine if content is text or binary
        let content = blob.content();
        let result = if blob.is_binary() {
            use std::io::Write;
            let mut encoded = String::new();
            {
                let mut encoder = base64_encode_writer(&mut encoded);
                encoder
                    .write_all(content)
                    .map_err(|e| CapabilityError::Permanent {
                        message: format!("Failed to base64 encode binary file: {}", e),
                    })?;
            }
            json!({
                "content": encoded,
                "encoding": "base64"
            })
        } else {
            let text = String::from_utf8_lossy(content);
            json!({
                "content": text,
                "encoding": "utf-8"
            })
        };

        let elapsed = read_start.elapsed();
        tracing::debug!(
            file_path = %file_path,
            git_ref = %git_ref,
            operation_type = "READ",
            outcome = "SUCCESS",
            duration_ms = elapsed.as_millis() as u64,
            bytes = content.len(),
            "git_read completed (GitOperationEvent)"
        );

        Ok(result)
    }
}

/// Simple base64 encoder (no external dependency needed).
fn base64_encode_writer(output: &mut String) -> Base64Writer<'_> {
    Base64Writer { output }
}

struct Base64Writer<'a> {
    output: &'a mut String,
}

impl std::io::Write for Base64Writer<'_> {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        // Simple base64 encoding
        const CHARS: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for chunk in buf.chunks(3) {
            let b0 = chunk[0] as u32;
            let b1 = if chunk.len() > 1 { chunk[1] as u32 } else { 0 };
            let b2 = if chunk.len() > 2 { chunk[2] as u32 } else { 0 };
            let n = (b0 << 16) | (b1 << 8) | b2;

            self.output.push(CHARS[(n >> 18 & 63) as usize] as char);
            self.output.push(CHARS[(n >> 12 & 63) as usize] as char);
            if chunk.len() > 1 {
                self.output.push(CHARS[(n >> 6 & 63) as usize] as char);
            } else {
                self.output.push('=');
            }
            if chunk.len() > 2 {
                self.output.push(CHARS[(n & 63) as usize] as char);
            } else {
                self.output.push('=');
            }
        }
        Ok(buf.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

// ── git_commit ──

pub struct GitCommitCapability;

#[async_trait]
impl Capability for GitCommitCapability {
    fn name(&self) -> &str {
        "git_commit"
    }
    fn description(&self) -> &str {
        "Stage the specified files and create a commit on the task's assigned branch. The commit is automatically pushed to the remote. You can only modify files within your assigned file scope — attempts to commit out-of-scope files will be rejected. Provide a clear, descriptive commit message."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "files": {
                    "type": "array",
                    "items": { "type": "string" },
                    "minItems": 1,
                    "description": "File paths to stage for commit, relative to the repository root. All files must be within the task's allowed file scope."
                },
                "message": {
                    "type": "string",
                    "minLength": 1,
                    "description": "Commit message summarizing the changes. Will be prefixed with '[orthanc]' and appended with task metadata automatically."
                }
            },
            "required": ["files", "message"]
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "sha": {
                    "type": "string",
                    "description": "The SHA-1 hash of the created commit."
                }
            },
            "required": ["sha"]
        })
    }
    async fn execute(
        &self,
        _input: Value,
        _ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        Err(CapabilityError::Permanent {
            message: "Capability 'git_commit' is not yet implemented".to_string(),
        })
    }
}

// ── file_write ──

pub struct FileWriteCapability;

#[async_trait]
impl Capability for FileWriteCapability {
    fn name(&self) -> &str {
        "file_write"
    }
    fn description(&self) -> &str {
        "Write content to a file in the task's workspace. The file is created if it doesn't exist or overwritten if it does. This writes to the local workspace only — use git_commit afterward to commit and push the changes. You can only write to files within your assigned workspace scope."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "path": {
                    "type": "string",
                    "description": "File path relative to the workspace root (e.g., 'src/auth/login.rs'). Parent directories are created automatically if they don't exist."
                },
                "content": {
                    "type": "string",
                    "description": "The complete file content to write. For text files, provide the content as a UTF-8 string."
                }
            },
            "required": ["path", "content"]
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "written_path": {
                    "type": "string",
                    "description": "The absolute path where the file was written."
                },
                "bytes_written": {
                    "type": "integer",
                    "description": "Number of bytes written to the file."
                }
            },
            "required": ["written_path", "bytes_written"]
        })
    }
    async fn execute(
        &self,
        _input: Value,
        _ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        Err(CapabilityError::Permanent {
            message: "Capability 'file_write' is not yet implemented".to_string(),
        })
    }
}

// ── shell_exec ──

pub struct ShellExecCapability;

#[async_trait]
impl Capability for ShellExecCapability {
    fn name(&self) -> &str {
        "shell_exec"
    }
    fn description(&self) -> &str {
        "Execute a shell command in a sandboxed environment. IMPORTANT CONSTRAINTS: (1) No network access — commands cannot make HTTP requests, DNS lookups, or any network calls. (2) Restricted filesystem — read-only access except within the task's workspace directory. (3) Configurable timeout — commands that exceed the timeout are killed. Use this for build commands (cargo build, npm install), test execution (cargo test, pytest), file manipulation (mkdir, cp, mv), and code analysis tools."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "command": {
                    "type": "string",
                    "description": "The command to execute (e.g., 'cargo', 'npm', 'python', 'grep'). Must be an executable available in the sandbox PATH."
                },
                "args": {
                    "type": "array",
                    "items": { "type": "string" },
                    "description": "Command-line arguments passed to the command.",
                    "default": []
                },
                "timeout_seconds": {
                    "type": "integer",
                    "minimum": 1,
                    "maximum": 600,
                    "description": "Maximum execution time in seconds. The command is killed if it exceeds this limit.",
                    "default": 30
                },
                "working_directory": {
                    "type": "string",
                    "description": "Working directory for the command, relative to the workspace root. Defaults to the workspace root if omitted."
                }
            },
            "required": ["command"]
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "stdout": { "type": "string", "description": "Standard output captured from the command." },
                "stderr": { "type": "string", "description": "Standard error output captured from the command." },
                "exit_code": { "type": "integer", "description": "Process exit code. 0 indicates success, non-zero indicates failure." }
            },
            "required": ["stdout", "stderr", "exit_code"]
        })
    }
    async fn execute(
        &self,
        _input: Value,
        _ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        Err(CapabilityError::Permanent {
            message: "Capability 'shell_exec' is not yet implemented".to_string(),
        })
    }
}

// ── spawn_child ──

pub struct SpawnChildCapability;

#[async_trait]
impl Capability for SpawnChildCapability {
    fn name(&self) -> &str {
        "spawn_child"
    }
    fn description(&self) -> &str {
        "Spawn child tasks to be executed by other agents. You can only use this tool if you are an organizer-grade agent (Architect, Analyst, or Merge Master). Each child task is assigned to a new Uruk with the specified role, task definition, and capability whitelist. Child results are delivered back to you when they complete. Child tasks count against the task tree quota — spawning beyond the limit will be rejected."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "role": {
                    "type": "string",
                    "description": "The agent role for the child Uruk, from the role taxonomy (e.g., 'developer', 'architect', 'security_assessor', 'designer'). Determines the child's behavioral constraints and default capabilities."
                },
                "task_definition": {
                    "type": "string",
                    "minLength": 1,
                    "description": "Natural language description of the work the child Uruk must accomplish. This becomes the child's task assignment."
                },
                "context_documents": {
                    "type": "array",
                    "items": {
                        "type": "object",
                        "properties": {
                            "path": {
                                "type": "string",
                                "description": "Label or file path for this document (e.g., 'src/auth/login.rs', 'spec: 004/spec.md')"
                            },
                            "type": {
                                "type": "string",
                                "enum": ["source", "spec", "adr", "test", "config", "other"],
                                "description": "Document type, used for labeling in the child's prompt context."
                            },
                            "content": {
                                "type": "string",
                                "description": "The document content to include in the child's scoped context."
                            }
                        },
                        "required": ["path", "type", "content"]
                    },
                    "description": "Scoped context documents to provide to the child Uruk. Executor-grade children receive only these documents as context."
                },
                "capability_whitelist": {
                    "type": "array",
                    "items": { "type": "string" },
                    "description": "List of capability names the child Uruk is permitted to use (e.g., ['git_read', 'git_commit', 'file_write', 'shell_exec']). If omitted, the child receives the default whitelist for its role."
                }
            },
            "required": ["role", "task_definition"]
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "child_task_ids": {
                    "type": "array",
                    "items": { "type": "string" },
                    "description": "UUIDs of the created child tasks. Results will be delivered via child_result entries in working memory when the child completes."
                }
            },
            "required": ["child_task_ids"]
        })
    }
    async fn execute(
        &self,
        _input: Value,
        _ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        Err(CapabilityError::Permanent {
            message: "Capability 'spawn_child' is not yet implemented".to_string(),
        })
    }
}

// ── task_complete ──

pub struct TaskCompleteCapability;

#[async_trait]
impl Capability for TaskCompleteCapability {
    fn name(&self) -> &str {
        "task_complete"
    }
    fn description(&self) -> &str {
        "Signal that the task is complete. Call this tool when you have finished all required work. You MUST call this tool to end the task — simply stating \"I'm done\" in text is not sufficient. Use status \"success\" for full completion, \"partial\" if some work remains, or \"blocked\" if you cannot proceed."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "summary": {
                    "type": "string",
                    "description": "A concise summary of the work completed."
                },
                "artifacts": {
                    "type": "array",
                    "items": { "type": "string" },
                    "description": "List of artifacts produced (file paths, commit SHAs, etc.)."
                },
                "status": {
                    "type": "string",
                    "enum": ["success", "partial", "blocked"],
                    "description": "Overall completion status."
                },
                "blockers": {
                    "type": "array",
                    "items": { "type": "string" },
                    "description": "If status is 'partial' or 'blocked', what prevented full completion."
                }
            },
            "required": ["summary", "status"]
        })
    }
    fn output_schema(&self) -> Value {
        Value::Null
    }
    async fn execute(
        &self,
        input: Value,
        _ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        // task_complete signals completion — return the input as-is
        Ok(input)
    }
}

// ── internet_search ──

pub struct InternetSearchCapability {
    provider: Box<dyn SearchProvider>,
}

impl InternetSearchCapability {
    pub fn new(provider: Box<dyn SearchProvider>) -> Self {
        Self { provider }
    }
}

#[async_trait]
impl Capability for InternetSearchCapability {
    fn name(&self) -> &str {
        "internet_search"
    }
    fn description(&self) -> &str {
        "Search the web for information. Use this tool when you need to find current information, research topics, or verify facts from the internet. Provide a specific, keyword-rich query for best results. Results include title, URL, and a text snippet for each match. Note: search results are from external sources and may not always be accurate — verify important claims."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "query": {
                    "type": "string",
                    "description": "The search query to perform. Be specific and use keywords for best results.",
                    "minLength": 1,
                    "maxLength": 500
                },
                "max_results": {
                    "type": "integer",
                    "description": "Maximum number of results to return. Defaults to 5.",
                    "minimum": 1,
                    "maximum": 10,
                    "default": 5
                }
            },
            "required": ["query"]
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "results": {
                    "type": "array",
                    "items": {
                        "type": "object",
                        "properties": {
                            "title": { "type": "string" },
                            "url": { "type": "string" },
                            "snippet": { "type": "string" }
                        },
                        "required": ["title", "url", "snippet"]
                    }
                },
                "result_count": {
                    "type": "integer",
                    "description": "Number of results returned."
                },
                "query": {
                    "type": "string",
                    "description": "The query that was searched."
                }
            },
            "required": ["results", "result_count", "query"]
        })
    }
    async fn execute(
        &self,
        input: Value,
        _ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        let query = input.get("query").and_then(|v| v.as_str()).unwrap_or("");

        // Validate query
        let trimmed = query.trim();
        if trimmed.is_empty() {
            return Err(CapabilityError::InvalidInput {
                message: "Search query cannot be empty or whitespace-only".to_string(),
            });
        }
        if trimmed.len() > 500 {
            return Err(CapabilityError::InvalidInput {
                message: "Search query exceeds maximum length of 500 characters".to_string(),
            });
        }

        let max_results = input
            .get("max_results")
            .and_then(|v| v.as_u64())
            .map(|v| v.clamp(1, 10) as usize)
            .unwrap_or(5);

        let response = self
            .provider
            .search(trimmed, max_results)
            .await
            .map_err(|e| match e {
                SearchError::Transient { message } => CapabilityError::Transient {
                    message,
                    retry_after_ms: Some(5000),
                },
                SearchError::InvalidQuery { message } => CapabilityError::InvalidInput { message },
            })?;

        let results: Vec<Value> = response
            .results
            .iter()
            .map(|r| {
                json!({
                    "title": r.title,
                    "url": r.url,
                    "snippet": r.snippet
                })
            })
            .collect();

        Ok(json!({
            "results": results,
            "result_count": results.len(),
            "query": response.query
        }))
    }
}

// ── web_fetch ──

pub struct WebFetchCapability {
    render_provider: Option<Box<dyn RenderProvider>>,
}

impl WebFetchCapability {
    pub fn new(render_provider: Option<Box<dyn RenderProvider>>) -> Self {
        Self { render_provider }
    }
}

#[async_trait]
impl Capability for WebFetchCapability {
    fn name(&self) -> &str {
        "web_fetch"
    }
    fn description(&self) -> &str {
        "Fetch a web page and return its content as Markdown (for HTML) or raw text (for JSON, XML, CSV, plain text). JavaScript-rendered pages are fully rendered before content extraction. Use this to read the full content of a URL you already know. Supports only public http:// and https:// pages."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "url": {
                    "type": "string",
                    "description": "The URL to fetch. Must use http:// or https:// scheme.",
                    "minLength": 10,
                    "maxLength": 2048
                },
                "max_length": {
                    "type": "integer",
                    "description": "Maximum number of characters to return. Content exceeding this is truncated. Default: 100000.",
                    "minimum": 1000,
                    "maximum": 100000,
                    "default": 100000
                },
                "render": {
                    "type": "boolean",
                    "description": "Whether to execute JavaScript and render the page before extracting content. Default: true. Set to false for known-static pages to reduce latency.",
                    "default": true
                }
            },
            "required": ["url"],
            "additionalProperties": false
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "content": {
                    "type": "string",
                    "description": "Page content as Markdown (for HTML) or raw text (for JSON/XML/plain text)"
                },
                "url": {
                    "type": "string",
                    "description": "Final URL after following redirects"
                },
                "content_type": {
                    "type": "string",
                    "description": "Original Content-Type header from the server response"
                },
                "truncated": {
                    "type": "boolean",
                    "description": "True if content was truncated to fit max_length"
                },
                "content_length": {
                    "type": "integer",
                    "description": "Length of the returned content in characters"
                },
                "rendered": {
                    "type": "boolean",
                    "description": "True if JavaScript rendering was applied to the returned content. False if raw HTML was used (rendering disabled, unavailable, or failed)."
                }
            },
            "required": ["content", "url", "content_type", "truncated", "content_length", "rendered"]
        })
    }
    async fn execute(
        &self,
        input: Value,
        _ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        let url = input.get("url").and_then(|v| v.as_str()).unwrap_or("");

        let max_length = input
            .get("max_length")
            .and_then(|v| v.as_u64())
            .map(|v| v as usize);

        let render = input
            .get("render")
            .and_then(|v| v.as_bool())
            .unwrap_or(true);

        let result = fetch::fetch_url(url, max_length, self.render_provider.as_deref(), render)
            .await
            .map_err(|e| match e {
                FetchError::InvalidInput(msg) => CapabilityError::InvalidInput { message: msg },
                FetchError::Transient {
                    message,
                    retry_after_ms,
                } => CapabilityError::Transient {
                    message,
                    retry_after_ms: Some(retry_after_ms),
                },
                FetchError::Permanent(msg) => CapabilityError::Permanent { message: msg },
            })?;

        Ok(json!({
            "content": result.content,
            "url": result.final_url,
            "content_type": result.content_type,
            "truncated": result.truncated,
            "content_length": result.content_length,
            "rendered": result.rendered
        }))
    }
}

/// Create a registry with all built-in capabilities registered.
pub fn register_builtins() -> CapabilityRegistry {
    let mut registry = CapabilityRegistry::new();
    registry.register(Box::new(GitReadCapability));
    registry.register(Box::new(GitCommitCapability));
    registry.register(Box::new(FileWriteCapability));
    registry.register(Box::new(ShellExecCapability));
    registry.register(Box::new(SpawnChildCapability));
    registry.register(Box::new(TaskCompleteCapability));
    registry.register(Box::new(InternetSearchCapability::new(
        search::create_search_provider(),
    )));
    registry.register(Box::new(WebFetchCapability::new(
        render::create_render_provider(),
    )));
    registry
}
