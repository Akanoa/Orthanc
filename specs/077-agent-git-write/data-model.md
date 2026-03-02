# Data Model: Agent Git Write Capabilities

**Feature**: 077-agent-git-write | **Date**: 2026-03-02

## Entities

### FileScope (Proto → Rust)

Already defined in `proto/orthanc/git/v1/git_operations.proto` lines 111-114.

```
FileScope
├── allowed_paths: Vec<String>   // Glob patterns (e.g., "src/frontend/**")
└── denied_paths: Vec<String>    // Override globs (e.g., "**/*.env", "**/secrets/**")
```

**Validation Rules**:
- Denied paths override allowed paths when a file matches both (FR-003)
- Empty FileScope (both lists empty) = full access (no restrictions, per clarification Q1)
- All paths are relative to repository root, use forward slashes
- Standard glob patterns: `*` (single segment), `**` (any depth), `?` (single char)

**Rust struct** (new: `node-agent/src/capability/file_scope.rs`):
```rust
pub struct FileScope {
    allowed_patterns: Vec<glob::Pattern>,
    denied_patterns: Vec<glob::Pattern>,
}

impl FileScope {
    pub fn new(allowed_paths: &[String], denied_paths: &[String]) -> Self;
    pub fn is_allowed(&self, path: &str) -> bool;
    pub fn validate_all(&self, paths: &[String]) -> Result<(), FileScopeViolation>;
}
```

### CommitMetadata (Constructed at commit time)

Not persisted. Built from CapabilityContext fields for structured commit messages.

```
CommitMetadata
├── task_id: String              // From CapabilityContext
├── correlation_id: String       // From CapabilityContext (mapped from conversation_id)
├── agent_role: String           // From CapabilityContext (e.g., "developer")
└── step_number: u32             // From CapabilityContext (iteration counter)
```

**Commit message format**:
```
[orthanc] <user-provided summary>

task_id: <uuid>
correlation_id: <uuid>
agent_role: <role_name>
step: <step_number>
```

### CommitAuthor (Constructed at commit time)

Derived from agent metadata for git commit author/committer fields.

```
CommitAuthor
├── name: String     // Agent role name (e.g., "developer")
└── email: String    // "<task_id_prefix>@orthanc.agent"
```

### CapabilityContext (Extended)

Existing struct extended with new fields for write operations.

```
CapabilityContext
├── task_id: String                         // EXISTING
├── fencing_token: u64                      // EXISTING
├── workspace_path: Option<PathBuf>         // EXISTING
├── file_scope: Option<FileScope>           // NEW: from WorkspaceConfig
├── agent_role: Option<String>              // NEW: from ChatTaskAssignment
├── correlation_id: Option<String>          // NEW: mapped from conversation_id
└── step_number: u32                        // NEW: tracked in execution loop
```

## Existing Proto Messages (No Changes)

These proto messages already exist and define the wire contracts:

### WorkspaceConfig (proto)
```
WorkspaceConfig
├── repository_url: string       // Git clone URL
├── branch: string               // Target branch (conveyed by control plane)
├── commit_ref: string           // Specific commit to checkout (optional)
├── clone_depth: uint32          // 0=full, 1=shallow
└── file_scope: FileScope        // Allowed/denied path globs
```

### GitOperationEvent (proto)
```
GitOperationEvent
├── operation_id: string
├── operation_type: GitOperationType   // COMMIT, BRANCH_CREATE, READ, etc.
├── uruk_id: string
├── agent_role: string
├── task_id: string
├── correlation_id: string
├── branch: string
├── project_id: string
├── outcome: GitOperationOutcome       // SUCCESS, FAILED, CONFLICT_ESCALATED
├── started_at: Timestamp
├── completed_at: Timestamp
├── error_message: string
└── details: oneof {CommitDetails, BranchCreateDetails, RebaseDetails, ...}
```

### CommitDetails (proto)
```
CommitDetails
├── commit_sha: string
├── parent_sha: string
├── message: string
├── modified_files: repeated string
└── was_rebased: bool
```

## Proto Change Required

### ChatTaskAssignment — add `agent_role` field

```protobuf
message ChatTaskAssignment {
  // ... existing fields 1-10 ...
  string agent_role = 11;  // NEW: role name (e.g., "developer", "architect")
}
```

**Rationale**: The node agent needs the agent's role name to construct structured commit messages (FR-005, FR-015). Currently not available in the task assignment.

## State Transitions

### Workspace State (existing, unchanged)

```
UNPROVISIONED → CLONING → READY
                       ↘ FAILED
```

### Push-with-Divergence Flow (new)

```
PUSH_ATTEMPT
  ├── SUCCESS → return commit SHA
  └── NON_FAST_FORWARD
        → FETCH
        → REBASE
           ├── REBASE_OK → PUSH_ATTEMPT (retry, max 3)
           └── CONFLICT → REBASE_ABORT → return error with conflict files
```

## No Database Changes

All new state is ephemeral (in-memory on node-agent) or already defined in existing proto messages. No Flyway migrations needed.
