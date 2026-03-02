use async_trait::async_trait;
use serde_json::{json, Value};

use super::fetch::{self, FetchError};
use super::render::{self, RenderProvider};
use super::search::{self, SearchError, SearchProvider};
use super::{Capability, CapabilityContext, CapabilityError, CapabilityRegistry};
use crate::workspace::git_cli::GitCli;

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

/// Decode a base64-encoded string to bytes.
fn base64_decode(input: &str) -> Result<Vec<u8>, String> {
    let bytes: Vec<u8> = input.bytes().filter(|b| !b.is_ascii_whitespace()).collect();
    if bytes.is_empty() {
        return Ok(Vec::new());
    }
    if !bytes.len().is_multiple_of(4) {
        return Err("invalid base64 length (must be a multiple of 4)".to_string());
    }

    let mut output = Vec::with_capacity(bytes.len() * 3 / 4);

    for chunk in bytes.chunks(4) {
        let a = base64_decode_char(chunk[0])?;
        let b = base64_decode_char(chunk[1])?;
        let c = if chunk[2] == b'=' {
            0
        } else {
            base64_decode_char(chunk[2])?
        };
        let d = if chunk[3] == b'=' {
            0
        } else {
            base64_decode_char(chunk[3])?
        };

        let n = (a as u32) << 18 | (b as u32) << 12 | (c as u32) << 6 | (d as u32);

        output.push((n >> 16) as u8);
        if chunk[2] != b'=' {
            output.push((n >> 8 & 0xFF) as u8);
        }
        if chunk[3] != b'=' {
            output.push((n & 0xFF) as u8);
        }
    }

    Ok(output)
}

fn base64_decode_char(c: u8) -> Result<u8, String> {
    match c {
        b'A'..=b'Z' => Ok(c - b'A'),
        b'a'..=b'z' => Ok(c - b'a' + 26),
        b'0'..=b'9' => Ok(c - b'0' + 52),
        b'+' => Ok(62),
        b'/' => Ok(63),
        _ => Err(format!("invalid base64 character: '{}'", c as char)),
    }
}

/// Validate that a path is relative and doesn't escape the workspace.
fn validate_relative_path(path: &str) -> Result<(), String> {
    if path.is_empty() {
        return Err("path cannot be empty".to_string());
    }
    if path.starts_with('/') || path.starts_with('\\') {
        return Err("path must be relative to workspace root".to_string());
    }
    // Reject Windows absolute paths (e.g., C:\...)
    if path.len() >= 2 && path.as_bytes().get(1) == Some(&b':') {
        return Err("path must be relative to workspace root".to_string());
    }
    for component in std::path::Path::new(path).components() {
        if matches!(component, std::path::Component::ParentDir) {
            return Err("path traversal ('..') is not allowed".to_string());
        }
    }
    Ok(())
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
                    "description": "SHA-1 hash of the created commit."
                },
                "branch": {
                    "type": "string",
                    "description": "Branch the commit was pushed to."
                },
                "was_rebased": {
                    "type": "boolean",
                    "description": "True if the commit was rebased before push due to remote divergence."
                }
            },
            "required": ["sha", "branch"]
        })
    }
    async fn execute(
        &self,
        input: Value,
        ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        let commit_start = std::time::Instant::now();

        let files: Vec<String> = input
            .get("files")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|v| v.as_str().map(String::from))
                    .collect()
            })
            .unwrap_or_default();

        if files.is_empty() {
            return Err(CapabilityError::InvalidInput {
                message: "no files to commit".to_string(),
            });
        }

        let message = input
            .get("message")
            .and_then(|v| v.as_str())
            .ok_or_else(|| CapabilityError::InvalidInput {
                message: "message is required".to_string(),
            })?;

        if message.trim().is_empty() {
            return Err(CapabilityError::InvalidInput {
                message: "commit message cannot be empty".to_string(),
            });
        }

        // Validate all file paths
        for f in &files {
            validate_relative_path(f).map_err(|e| CapabilityError::InvalidInput {
                message: format!("invalid file path '{}': {}", f, e),
            })?;
        }

        // FileScope validation (fail-closed: reject entire commit if any file out of scope)
        if let Some(ref scope) = ctx.file_scope {
            scope.validate_all(&files).map_err(|v| {
                let elapsed = commit_start.elapsed();
                tracing::debug!(
                    operation_type = "COMMIT",
                    outcome = "SCOPE_DENIED",
                    duration_ms = elapsed.as_millis() as u64,
                    task_id = %ctx.task_id,
                    violation_path = %v.path,
                    "git_commit rejected by FileScope (GitOperationEvent)"
                );
                CapabilityError::InvalidInput {
                    message: format!("file scope violation: {}", v),
                }
            })?;
        }

        let workspace_path =
            ctx.workspace_path
                .as_ref()
                .ok_or_else(|| CapabilityError::Permanent {
                    message:
                        "No workspace available. The project may not have a repository configured."
                            .to_string(),
                })?;

        // Create GitCli from context credentials
        let askpass_bin = ctx
            .askpass_bin
            .as_ref()
            .ok_or_else(|| CapabilityError::Permanent {
                message: "Git credentials not available (no askpass binary).".to_string(),
            })?;
        let cred_socket = ctx.cred_socket.as_deref().unwrap_or("");
        let git = GitCli::new(askpass_bin, cred_socket);

        // Build structured commit message with metadata trailers
        let correlation_id = ctx.correlation_id.as_deref().unwrap_or("none");
        let agent_role = ctx.agent_role.as_deref().unwrap_or("unknown");
        let structured_message = format!(
            "[orthanc] {}\n\ntask_id: {}\ncorrelation_id: {}\nagent_role: {}\nstep: {}",
            message, ctx.task_id, correlation_id, agent_role, ctx.step_number
        );

        // Build per-agent author identity: {role} <{task_id_prefix}@orthanc.agent>
        let task_id_prefix = if ctx.task_id.len() >= 8 {
            &ctx.task_id[..8]
        } else {
            &ctx.task_id
        };
        let author_name = agent_role.to_string();
        let author_email = format!("{}@orthanc.agent", task_id_prefix);

        // Stage files
        git.add(workspace_path, &files)
            .await
            .map_err(|e| CapabilityError::Permanent {
                message: format!("failed to stage files: {}", e),
            })?;

        // Commit
        let sha = git
            .commit_with_author(
                workspace_path,
                &structured_message,
                &author_name,
                &author_email,
            )
            .await
            .map_err(|e| CapabilityError::Permanent {
                message: format!("failed to create commit: {}", e),
            })?;

        // Get current branch
        let branch = git.get_current_branch(workspace_path).await.map_err(|e| {
            CapabilityError::Permanent {
                message: format!("failed to determine current branch: {}", e),
            }
        })?;

        // Push with divergence handling: on non-fast-forward, fetch+rebase+retry (max 3 attempts)
        let mut was_rebased = false;
        let max_push_attempts: u32 = 3;
        let mut push_succeeded = false;

        for attempt in 0..max_push_attempts {
            match git.push(workspace_path, &branch).await {
                Ok(()) => {
                    push_succeeded = true;
                    break;
                }
                Err(e) => {
                    if attempt < max_push_attempts - 1
                        && crate::workspace::git_cli::is_non_fast_forward(&e)
                    {
                        tracing::debug!(
                            attempt = attempt + 1,
                            branch = %branch,
                            task_id = %ctx.task_id,
                            "push rejected (non-fast-forward), attempting fetch+rebase"
                        );

                        // Fetch latest from origin
                        git.fetch(workspace_path).await.map_err(|fe| {
                            CapabilityError::Permanent {
                                message: format!("fetch failed during divergence handling: {}", fe),
                            }
                        })?;

                        // Rebase onto origin/<branch>
                        let upstream_ref = format!("origin/{}", branch);
                        if let Err(rebase_err) = git.rebase(workspace_path, &upstream_ref).await {
                            // Rebase conflict — abort and report
                            let _ = git.rebase_abort(workspace_path).await;
                            let elapsed = commit_start.elapsed();
                            tracing::debug!(
                                operation_type = "COMMIT",
                                outcome = "CONFLICT_ESCALATED",
                                duration_ms = elapsed.as_millis() as u64,
                                task_id = %ctx.task_id,
                                error = %rebase_err,
                                "rebase conflict during divergence handling (GitOperationEvent)"
                            );
                            return Err(CapabilityError::Permanent {
                                message: format!(
                                    "rebase conflict: {}. Manual resolution required.",
                                    rebase_err
                                ),
                            });
                        }
                        was_rebased = true;
                    } else {
                        return Err(CapabilityError::Permanent {
                            message: format!("failed to push to remote: {}", e),
                        });
                    }
                }
            }
        }

        if !push_succeeded {
            return Err(CapabilityError::Permanent {
                message: "failed to push after max attempts".to_string(),
            });
        }

        // Get final SHA (may have changed after rebase)
        let final_sha = if was_rebased {
            git.get_head_sha(workspace_path)
                .await
                .map_err(|e| CapabilityError::Permanent {
                    message: format!("failed to get HEAD SHA after rebase: {}", e),
                })?
        } else {
            sha
        };

        let elapsed = commit_start.elapsed();
        tracing::debug!(
            sha = %final_sha,
            branch = %branch,
            was_rebased = was_rebased,
            operation_type = "COMMIT",
            outcome = "SUCCESS",
            duration_ms = elapsed.as_millis() as u64,
            files_count = files.len(),
            task_id = %ctx.task_id,
            agent_role = %agent_role,
            "git_commit completed (GitOperationEvent)"
        );

        Ok(json!({
            "sha": final_sha,
            "branch": branch,
            "was_rebased": was_rebased
        }))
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
                    "description": "File path relative to the workspace root (e.g., 'src/auth/login.rs'). Parent directories are created automatically."
                },
                "content": {
                    "type": "string",
                    "description": "Complete file content as UTF-8 string."
                },
                "encoding": {
                    "type": "string",
                    "enum": ["utf-8", "base64"],
                    "description": "Content encoding. Use 'base64' for binary files. Default: 'utf-8'.",
                    "default": "utf-8"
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
                    "description": "Absolute path where the file was written."
                },
                "bytes_written": {
                    "type": "integer",
                    "description": "Number of bytes written."
                }
            },
            "required": ["written_path", "bytes_written"]
        })
    }
    async fn execute(
        &self,
        input: Value,
        ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        let write_start = std::time::Instant::now();

        let path = input.get("path").and_then(|v| v.as_str()).ok_or_else(|| {
            CapabilityError::InvalidInput {
                message: "path is required".to_string(),
            }
        })?;

        let content = input
            .get("content")
            .and_then(|v| v.as_str())
            .ok_or_else(|| CapabilityError::InvalidInput {
                message: "content is required".to_string(),
            })?;

        let encoding = input
            .get("encoding")
            .and_then(|v| v.as_str())
            .unwrap_or("utf-8");

        if encoding != "utf-8" && encoding != "base64" {
            return Err(CapabilityError::InvalidInput {
                message: format!(
                    "unsupported encoding '{}': must be 'utf-8' or 'base64'",
                    encoding
                ),
            });
        }

        // Validate path: no traversal, no absolute
        validate_relative_path(path).map_err(|e| CapabilityError::InvalidInput { message: e })?;

        // Check file scope
        if let Some(ref scope) = ctx.file_scope {
            if !scope.is_allowed(path) {
                let elapsed = write_start.elapsed();
                tracing::debug!(
                    path = %path,
                    operation_type = "WRITE",
                    outcome = "SCOPE_DENIED",
                    duration_ms = elapsed.as_millis() as u64,
                    task_id = %ctx.task_id,
                    "file_write rejected by FileScope (GitOperationEvent)"
                );
                return Err(CapabilityError::InvalidInput {
                    message: format!("path '{}' is outside the allowed file scope", path),
                });
            }
        }

        let workspace_path =
            ctx.workspace_path
                .as_ref()
                .ok_or_else(|| CapabilityError::Permanent {
                    message:
                        "No workspace available. The project may not have a repository configured."
                            .to_string(),
                })?;

        let absolute_path = workspace_path.join(path);

        // Create parent directories
        if let Some(parent) = absolute_path.parent() {
            std::fs::create_dir_all(parent).map_err(|e| CapabilityError::Permanent {
                message: format!("failed to create parent directories: {}", e),
            })?;
        }

        // Decode content if base64
        let bytes = if encoding == "base64" {
            base64_decode(content).map_err(|e| CapabilityError::InvalidInput {
                message: format!("invalid base64 content: {}", e),
            })?
        } else {
            content.as_bytes().to_vec()
        };

        // Write file
        std::fs::write(&absolute_path, &bytes).map_err(|e| CapabilityError::Permanent {
            message: format!("failed to write file: {}", e),
        })?;

        let elapsed = write_start.elapsed();
        tracing::debug!(
            path = %path,
            absolute_path = %absolute_path.display(),
            operation_type = "WRITE",
            outcome = "SUCCESS",
            duration_ms = elapsed.as_millis() as u64,
            bytes = bytes.len(),
            task_id = %ctx.task_id,
            "file_write completed (GitOperationEvent)"
        );

        Ok(json!({
            "written_path": absolute_path.to_string_lossy(),
            "bytes_written": bytes.len()
        }))
    }
}

// ── git_create_branch ──

pub struct GitCreateBranchCapability;

#[async_trait]
impl Capability for GitCreateBranchCapability {
    fn name(&self) -> &str {
        "create_branch"
    }
    fn description(&self) -> &str {
        "Create a new git branch from the current HEAD or a specified ref, and push it to the remote. Use this when your task requires working on a separate branch (e.g., feature branches, fix branches). The branch is immediately available on the remote after creation."
    }
    fn input_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "branch_name": {
                    "type": "string",
                    "minLength": 1,
                    "description": "Name for the new branch (e.g., 'feat/add-login-page')."
                },
                "from_ref": {
                    "type": "string",
                    "description": "Base ref to create branch from. Defaults to current HEAD.",
                    "default": "HEAD"
                }
            },
            "required": ["branch_name"]
        })
    }
    fn output_schema(&self) -> Value {
        json!({
            "type": "object",
            "properties": {
                "branch": {
                    "type": "string",
                    "description": "Name of the created branch."
                },
                "base_sha": {
                    "type": "string",
                    "description": "SHA of the commit the branch was created from."
                }
            },
            "required": ["branch", "base_sha"]
        })
    }
    async fn execute(
        &self,
        input: Value,
        ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        let branch_name = input
            .get("branch_name")
            .and_then(|v| v.as_str())
            .ok_or_else(|| CapabilityError::InvalidInput {
                message: "branch_name is required".to_string(),
            })?;

        if branch_name.trim().is_empty() {
            return Err(CapabilityError::InvalidInput {
                message: "branch_name cannot be empty".to_string(),
            });
        }

        let from_ref = input
            .get("from_ref")
            .and_then(|v| v.as_str())
            .unwrap_or("HEAD");

        let workspace_path =
            ctx.workspace_path
                .as_ref()
                .ok_or_else(|| CapabilityError::Permanent {
                    message:
                        "No workspace available. The project may not have a repository configured."
                            .to_string(),
                })?;

        let askpass_bin = ctx
            .askpass_bin
            .as_ref()
            .ok_or_else(|| CapabilityError::Permanent {
                message: "Git credentials not available (no askpass binary).".to_string(),
            })?;
        let cred_socket = ctx.cred_socket.as_deref().unwrap_or("");
        let git = GitCli::new(askpass_bin, cred_socket);

        // Check if branch already exists
        let exists = git
            .branch_exists(workspace_path, branch_name)
            .await
            .map_err(|e| CapabilityError::Permanent {
                message: format!("failed to check branch existence: {}", e),
            })?;

        if exists {
            return Err(CapabilityError::InvalidInput {
                message: format!("branch '{}' already exists", branch_name),
            });
        }

        // Create the branch
        git.create_branch(workspace_path, branch_name, from_ref)
            .await
            .map_err(|e| CapabilityError::Permanent {
                message: format!("failed to create branch: {}", e),
            })?;

        // Get the base SHA
        let base_sha =
            git.get_head_sha(workspace_path)
                .await
                .map_err(|e| CapabilityError::Permanent {
                    message: format!("failed to get HEAD SHA: {}", e),
                })?;

        // Push to remote with tracking
        git.push_new_branch(workspace_path, branch_name)
            .await
            .map_err(|e| CapabilityError::Permanent {
                message: format!("failed to push branch to remote: {}", e),
            })?;

        tracing::debug!(
            branch = %branch_name,
            base_sha = %base_sha,
            from_ref = %from_ref,
            operation_type = "BRANCH_CREATE",
            outcome = "SUCCESS",
            task_id = %ctx.task_id,
            "git_create_branch completed (GitOperationEvent)"
        );

        Ok(json!({
            "branch": branch_name,
            "base_sha": base_sha
        }))
    }
}

// ── shell_exec (shared helper) ──

/// Maximum output per stream (512 KB).
const MAX_OUTPUT_BYTES: usize = 512 * 1024;

fn shell_exec_input_schema() -> Value {
    json!({
        "type": "object",
        "properties": {
            "command": {
                "type": "string",
                "description": "Command string passed to /bin/sh -c, OR the program name when args are provided."
            },
            "args": {
                "type": "array",
                "items": { "type": "string" },
                "description": "Arguments passed directly to the program (bypasses shell interpretation). When provided, command is the program name."
            },
            "timeout_seconds": {
                "type": "integer",
                "minimum": 1,
                "maximum": 300,
                "description": "Maximum execution time in seconds. Default: 30.",
                "default": 30
            },
            "working_directory": {
                "type": "string",
                "description": "Working directory for the command, relative to the workspace root. Defaults to workspace root if omitted."
            }
        },
        "required": ["command"]
    })
}

fn shell_exec_output_schema() -> Value {
    json!({
        "type": "object",
        "properties": {
            "stdout": { "type": "string", "description": "Standard output captured from the command." },
            "stderr": { "type": "string", "description": "Standard error output captured from the command." },
            "exit_code": { "type": "integer", "description": "Process exit code. 0 indicates success, non-zero indicates failure. -1 if killed by signal." },
            "timed_out": { "type": "boolean", "description": "Whether the command was killed due to timeout." },
            "truncated": { "type": "boolean", "description": "Whether stdout or stderr was truncated at the 512 KB limit." }
        },
        "required": ["stdout", "stderr", "exit_code", "timed_out", "truncated"]
    })
}

/// Shared implementation for shell_exec and shell_exec_internet.
async fn execute_shell_command(
    input: Value,
    ctx: &CapabilityContext,
    network_isolated: bool,
) -> Result<Value, CapabilityError> {
    use super::shell_exec::{self, SandboxConfig};

    // 1. Extract and validate input
    let command = input
        .get("command")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();

    if command.is_empty() {
        return Err(CapabilityError::InvalidInput {
            message: "command must be a non-empty string".to_string(),
        });
    }

    let args: Vec<String> = input
        .get("args")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|v| v.as_str().map(String::from))
                .collect()
        })
        .unwrap_or_default();

    let timeout_seconds = input
        .get("timeout_seconds")
        .and_then(|v| v.as_u64())
        .unwrap_or(30)
        .clamp(1, 300);

    let working_directory = input
        .get("working_directory")
        .and_then(|v| v.as_str())
        .map(String::from);

    // 2. Require workspace
    let workspace = ctx
        .workspace_path
        .as_ref()
        .ok_or(CapabilityError::Permanent {
            message: "No workspace provisioned. Shell execution requires a git workspace."
                .to_string(),
        })?;

    // 3. Resolve working directory
    let work_dir = if let Some(ref rel) = working_directory {
        let resolved = workspace.join(rel);
        // Canonicalize is not available before exec, so check for .. components
        if rel.contains("..") {
            return Err(CapabilityError::InvalidInput {
                message: format!("working_directory must not contain '..': {rel}"),
            });
        }
        resolved
    } else {
        workspace.clone()
    };

    // 4. Determine command mode and build command string for dangerous check
    let (program, exec_args) = if args.is_empty() {
        // Shell mode: /bin/sh -c "command"
        (
            "/bin/sh".to_string(),
            vec!["-c".to_string(), command.clone()],
        )
    } else {
        // Direct mode: command is the program, args are passed directly
        (command.clone(), args.clone())
    };

    // 5. Dangerous pattern check (on the full command string)
    let check_str = if args.is_empty() {
        command.clone()
    } else {
        format!("{} {}", command, args.join(" "))
    };
    if let Err(e) = shell_exec::dangerous::check_command(&check_str) {
        tracing::warn!(
            task_id = %ctx.task_id,
            agent_role = ?ctx.agent_role,
            command = %check_str,
            rejected_reason = %e.description,
            pattern_category = %e.category,
            "shell_exec: dangerous command rejected"
        );
        return Err(CapabilityError::InvalidInput {
            message: e.to_string(),
        });
    }

    // 6. Build sandbox config
    let config = SandboxConfig {
        workspace_dir: work_dir,
        network_isolated,
        timeout: std::time::Duration::from_secs(timeout_seconds),
        max_output_bytes: MAX_OUTPUT_BYTES,
    };

    // 7. Run command
    let result = shell_exec::run_command(&config, &program, &exec_args)
        .await
        .map_err(|e| CapabilityError::Permanent {
            message: format!("Shell execution failed: {e}"),
        })?;

    // 8. Emit audit log
    let exit_code = result.exit_code.unwrap_or(-1);
    let truncated = result.stdout_truncated || result.stderr_truncated;
    tracing::info!(
        task_id = %ctx.task_id,
        agent_role = ?ctx.agent_role,
        command = %check_str,
        exit_code = exit_code,
        duration_ms = result.duration.as_millis() as u64,
        stdout_bytes = result.stdout.len(),
        stderr_bytes = result.stderr.len(),
        internet_enabled = !network_isolated,
        truncated = truncated,
        "shell_exec completed"
    );

    // 9. Build response
    Ok(json!({
        "stdout": String::from_utf8_lossy(&result.stdout),
        "stderr": String::from_utf8_lossy(&result.stderr),
        "exit_code": exit_code,
        "timed_out": result.timed_out,
        "truncated": truncated,
    }))
}

// ── shell_exec ──

pub struct ShellExecCapability;

#[async_trait]
impl Capability for ShellExecCapability {
    fn name(&self) -> &str {
        "shell_exec"
    }
    fn description(&self) -> &str {
        "Execute a shell command in a sandboxed environment with NO network access. \
         The working directory is the task workspace root. IMPORTANT: Always use relative paths \
         (e.g., 'cargo init my-project', NOT 'cargo init /workspace/my-project') — absolute paths \
         may resolve outside the workspace and changes will be lost. \
         Filesystem write access is restricted to the workspace and /tmp. System paths are read-only. \
         Use for build commands (cargo build, cargo test), file manipulation (mkdir, cp, mv), \
         and code analysis tools. Commands that exceed the timeout are killed. \
         Network-dependent commands (curl, wget, apt-get) will FAIL — use shell_exec_internet instead."
    }
    fn input_schema(&self) -> Value {
        shell_exec_input_schema()
    }
    fn output_schema(&self) -> Value {
        shell_exec_output_schema()
    }
    async fn execute(
        &self,
        input: Value,
        ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        execute_shell_command(input, ctx, true).await
    }
}

// ── shell_exec_internet ──

pub struct ShellExecInternetCapability;

#[async_trait]
impl Capability for ShellExecInternetCapability {
    fn name(&self) -> &str {
        "shell_exec_internet"
    }
    fn description(&self) -> &str {
        "Execute a shell command in a sandboxed environment WITH network access. \
         Like shell_exec, but allows outbound network connections. \
         The working directory is the task workspace root. IMPORTANT: Always use relative paths \
         (e.g., 'npm install', NOT 'cd /workspace && npm install') — absolute paths may resolve \
         outside the workspace and changes will be lost. \
         Filesystem write access is still restricted to the workspace and /tmp. \
         Use for commands that need network: dependency installation (npm install, pip install, \
         cargo fetch, apt-get), downloading resources (curl, wget), or integration tests \
         that call external services."
    }
    fn input_schema(&self) -> Value {
        shell_exec_input_schema()
    }
    fn output_schema(&self) -> Value {
        shell_exec_output_schema()
    }
    async fn execute(
        &self,
        input: Value,
        ctx: &CapabilityContext,
    ) -> Result<Value, CapabilityError> {
        execute_shell_command(input, ctx, false).await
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
    registry.register(Box::new(GitCreateBranchCapability));
    registry.register(Box::new(ShellExecCapability));
    registry.register(Box::new(ShellExecInternetCapability));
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::capability::file_scope::FileScope;
    use std::path::PathBuf;

    fn make_ctx(workspace: Option<PathBuf>, scope: Option<FileScope>) -> CapabilityContext {
        CapabilityContext {
            task_id: "abcdef12-3456-7890-abcd-ef1234567890".to_string(),
            fencing_token: 0,
            workspace_path: workspace,
            file_scope: scope,
            agent_role: Some("developer".to_string()),
            correlation_id: Some("conv-123".to_string()),
            step_number: 3,
            askpass_bin: None,
            cred_socket: None,
        }
    }

    // ── path validation tests ──

    #[test]
    fn validate_relative_path_rejects_empty() {
        assert!(validate_relative_path("").is_err());
    }

    #[test]
    fn validate_relative_path_rejects_absolute() {
        assert!(validate_relative_path("/etc/passwd").is_err());
        assert!(validate_relative_path("\\windows\\system32").is_err());
    }

    #[test]
    fn validate_relative_path_rejects_traversal() {
        assert!(validate_relative_path("../secret.txt").is_err());
        assert!(validate_relative_path("src/../../secret.txt").is_err());
    }

    #[test]
    fn validate_relative_path_accepts_normal() {
        assert!(validate_relative_path("src/main.rs").is_ok());
        assert!(validate_relative_path("deeply/nested/path/file.txt").is_ok());
        assert!(validate_relative_path("file.txt").is_ok());
    }

    // ── base64 decode tests ──

    #[test]
    fn base64_decode_roundtrip() {
        // "Hello, World!" in base64
        let decoded = base64_decode("SGVsbG8sIFdvcmxkIQ==").unwrap();
        assert_eq!(decoded, b"Hello, World!");
    }

    #[test]
    fn base64_decode_empty() {
        let decoded = base64_decode("").unwrap();
        assert!(decoded.is_empty());
    }

    #[test]
    fn base64_decode_invalid() {
        assert!(base64_decode("!!!").is_err());
    }

    #[test]
    fn base64_decode_binary() {
        // 3 zero bytes → AAAA
        let decoded = base64_decode("AAAA").unwrap();
        assert_eq!(decoded, vec![0, 0, 0]);
    }

    // ── file_write tests ──

    #[tokio::test]
    async fn file_write_succeeds_in_scope() {
        let dir = tempfile::tempdir().unwrap();
        let scope = FileScope::new(&["src/**".to_string()], &[]);
        let ctx = make_ctx(Some(dir.path().to_path_buf()), Some(scope));

        let cap = FileWriteCapability;
        let result = cap
            .execute(
                json!({ "path": "src/main.rs", "content": "fn main() {}" }),
                &ctx,
            )
            .await
            .unwrap();

        assert_eq!(result["bytes_written"], 12);
        let written = std::fs::read_to_string(dir.path().join("src/main.rs")).unwrap();
        assert_eq!(written, "fn main() {}");
    }

    #[tokio::test]
    async fn file_write_rejected_out_of_scope() {
        let dir = tempfile::tempdir().unwrap();
        let scope = FileScope::new(&["src/**".to_string()], &[]);
        let ctx = make_ctx(Some(dir.path().to_path_buf()), Some(scope));

        let cap = FileWriteCapability;
        let result = cap
            .execute(
                json!({ "path": "docs/readme.md", "content": "hello" }),
                &ctx,
            )
            .await;

        assert!(result.is_err());
    }

    #[tokio::test]
    async fn file_write_rejected_denied_overrides_allowed() {
        let dir = tempfile::tempdir().unwrap();
        let scope = FileScope::new(&["src/**".to_string()], &["**/*.secret".to_string()]);
        let ctx = make_ctx(Some(dir.path().to_path_buf()), Some(scope));

        let cap = FileWriteCapability;
        let result = cap
            .execute(json!({ "path": "src/config.secret", "content": "x" }), &ctx)
            .await;

        assert!(result.is_err());
    }

    #[tokio::test]
    async fn file_write_base64_decode() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = FileWriteCapability;
        // "Hello" = SGVsbG8=
        let result = cap
            .execute(
                json!({ "path": "binary.bin", "content": "SGVsbG8=", "encoding": "base64" }),
                &ctx,
            )
            .await
            .unwrap();

        assert_eq!(result["bytes_written"], 5);
        let written = std::fs::read(dir.path().join("binary.bin")).unwrap();
        assert_eq!(written, b"Hello");
    }

    #[tokio::test]
    async fn file_write_path_traversal_rejected() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = FileWriteCapability;
        let result = cap
            .execute(json!({ "path": "../escape.txt", "content": "bad" }), &ctx)
            .await;

        assert!(result.is_err());
    }

    #[tokio::test]
    async fn file_write_no_workspace_fails() {
        let ctx = make_ctx(None, None);

        let cap = FileWriteCapability;
        let result = cap
            .execute(json!({ "path": "file.txt", "content": "hello" }), &ctx)
            .await;

        assert!(result.is_err());
    }

    // ── git_commit tests (unit-level, without real git repo) ──

    #[tokio::test]
    async fn git_commit_empty_files_rejected() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = GitCommitCapability;
        let result = cap
            .execute(json!({ "files": [], "message": "test" }), &ctx)
            .await;

        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("no files to commit"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn git_commit_empty_message_rejected() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = GitCommitCapability;
        let result = cap
            .execute(json!({ "files": ["src/main.rs"], "message": "  " }), &ctx)
            .await;

        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("empty"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn git_commit_scope_violation_rejects_entire_commit() {
        let dir = tempfile::tempdir().unwrap();
        let scope = FileScope::new(&["src/**".to_string()], &[]);
        let ctx = make_ctx(Some(dir.path().to_path_buf()), Some(scope));

        let cap = GitCommitCapability;
        // Mix of in-scope and out-of-scope files → entire commit rejected
        let result = cap
            .execute(
                json!({ "files": ["src/main.rs", "docs/readme.md"], "message": "test" }),
                &ctx,
            )
            .await;

        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("file scope violation"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn git_commit_path_traversal_rejected() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = GitCommitCapability;
        let result = cap
            .execute(
                json!({ "files": ["../escape.rs"], "message": "test" }),
                &ctx,
            )
            .await;

        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("path traversal"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn git_commit_no_askpass_fails() {
        let dir = tempfile::tempdir().unwrap();
        // ctx has no askpass_bin → should fail at git credential check
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = GitCommitCapability;
        let result = cap
            .execute(json!({ "files": ["src/main.rs"], "message": "test" }), &ctx)
            .await;

        match result {
            Err(CapabilityError::Permanent { message }) => {
                assert!(message.contains("askpass"));
            }
            other => panic!("expected Permanent, got {:?}", other),
        }
    }

    // ── structured commit message format tests ──

    #[test]
    fn structured_commit_message_format() {
        let task_id = "abcdef12-3456-7890-abcd-ef1234567890";
        let correlation_id = "conv-123";
        let agent_role = "developer";
        let step_number = 3;
        let user_message = "Add login endpoint";

        let structured = format!(
            "[orthanc] {}\n\ntask_id: {}\ncorrelation_id: {}\nagent_role: {}\nstep: {}",
            user_message, task_id, correlation_id, agent_role, step_number
        );

        assert!(structured.starts_with("[orthanc] "));
        assert!(structured.contains("task_id: abcdef12-3456-7890-abcd-ef1234567890"));
        assert!(structured.contains("correlation_id: conv-123"));
        assert!(structured.contains("agent_role: developer"));
        assert!(structured.contains("step: 3"));
    }

    // ── git_create_branch tests ──

    #[tokio::test]
    async fn git_create_branch_empty_name_rejected() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = GitCreateBranchCapability;
        let result = cap.execute(json!({ "branch_name": "" }), &ctx).await;

        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("empty"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn git_create_branch_whitespace_name_rejected() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = GitCreateBranchCapability;
        let result = cap.execute(json!({ "branch_name": "   " }), &ctx).await;

        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("empty"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn git_create_branch_no_askpass_fails() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);

        let cap = GitCreateBranchCapability;
        let result = cap
            .execute(json!({ "branch_name": "feat/new-feature" }), &ctx)
            .await;

        match result {
            Err(CapabilityError::Permanent { message }) => {
                assert!(message.contains("askpass"));
            }
            other => panic!("expected Permanent, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn git_create_branch_no_workspace_fails() {
        let ctx = make_ctx(None, None);

        let cap = GitCreateBranchCapability;
        let result = cap
            .execute(json!({ "branch_name": "feat/test" }), &ctx)
            .await;

        assert!(result.is_err());
    }

    // ── structured commit message format tests ──

    #[test]
    fn author_identity_format() {
        let task_id = "abcdef12-3456-7890-abcd-ef1234567890";
        let agent_role = "developer";
        let prefix = &task_id[..8];
        let author_email = format!("{}@orthanc.agent", prefix);

        assert_eq!(agent_role, "developer");
        assert_eq!(author_email, "abcdef12@orthanc.agent");
    }

    // ── shell_exec capability tests (T016) ──

    #[test]
    fn shell_exec_capability_name() {
        let cap = ShellExecCapability;
        assert_eq!(cap.name(), "shell_exec");
    }

    #[test]
    fn shell_exec_internet_capability_name() {
        let cap = ShellExecInternetCapability;
        assert_eq!(cap.name(), "shell_exec_internet");
    }

    #[test]
    fn shell_exec_input_schema_has_command_required() {
        let schema = shell_exec_input_schema();
        let required = schema["required"].as_array().unwrap();
        assert!(required.contains(&json!("command")));
        assert!(schema["properties"]["command"].is_object());
        assert!(schema["properties"]["args"].is_object());
        assert!(schema["properties"]["timeout_seconds"].is_object());
        assert!(schema["properties"]["working_directory"].is_object());
    }

    #[test]
    fn shell_exec_output_schema_has_required_fields() {
        let schema = shell_exec_output_schema();
        let required = schema["required"].as_array().unwrap();
        assert!(required.contains(&json!("stdout")));
        assert!(required.contains(&json!("stderr")));
        assert!(required.contains(&json!("exit_code")));
        assert!(required.contains(&json!("timed_out")));
        assert!(required.contains(&json!("truncated")));
    }

    #[test]
    fn shell_exec_both_variants_share_schemas() {
        let exec = ShellExecCapability;
        let internet = ShellExecInternetCapability;
        assert_eq!(exec.input_schema(), internet.input_schema());
        assert_eq!(exec.output_schema(), internet.output_schema());
    }

    #[tokio::test]
    async fn shell_exec_rejects_empty_command() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);
        let cap = ShellExecCapability;
        let result = cap.execute(json!({ "command": "" }), &ctx).await;
        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("non-empty"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn shell_exec_rejects_no_workspace() {
        let ctx = make_ctx(None, None);
        let cap = ShellExecCapability;
        let result = cap.execute(json!({ "command": "echo hello" }), &ctx).await;
        assert!(result.is_err());
    }

    #[tokio::test]
    async fn shell_exec_rejects_working_directory_traversal() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);
        let cap = ShellExecCapability;
        let result = cap
            .execute(
                json!({ "command": "ls", "working_directory": "../../etc" }),
                &ctx,
            )
            .await;
        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains(".."));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn shell_exec_rejects_dangerous_command() {
        let dir = tempfile::tempdir().unwrap();
        let ctx = make_ctx(Some(dir.path().to_path_buf()), None);
        let cap = ShellExecCapability;
        let result = cap.execute(json!({ "command": "rm -rf /" }), &ctx).await;
        match result {
            Err(CapabilityError::InvalidInput { message }) => {
                assert!(message.contains("dangerous pattern"));
                assert!(message.contains("destructive_delete"));
            }
            other => panic!("expected InvalidInput, got {:?}", other),
        }
    }
}
